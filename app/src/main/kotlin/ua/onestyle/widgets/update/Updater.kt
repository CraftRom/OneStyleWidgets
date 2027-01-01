package ua.onestyle.widgets.update

import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ua.onestyle.widgets.R
import ua.onestyle.widgets.ui.Oem
import ua.onestyle.widgets.weather.Http
import ua.onestyle.widgets.weather.HttpException
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.security.MessageDigest

enum class UpdateProblem(val text: Int) {
    NETWORK(R.string.net_error), LIMIT(R.string.update_err_limit), SERVER(R.string.update_err_server),
    DAMAGED(R.string.update_err_damaged), OTHER_KEY(R.string.update_err_key), INSTALL(R.string.update_err_install),
}

enum class UpdateStep { NONE, CHECKING, DOWNLOADING, INSTALLING }

/** [details] — пояснення системи, чому не встановилося, якщо воно є. */
data class UpdateState(
    val releases: List<Release> = emptyList(), val checkedAt: Long = 0, val step: UpdateStep = UpdateStep.NONE,
    val progress: Float = 0f, val problem: UpdateProblem? = null, val details: String? = null,
)

private class UpdateException(val problem: UpdateProblem, message: String? = null) : IOException(message)

/**
 * Оновлення з випусків на GitHub. Перед встановленням звіряємо контрольну суму, назву пакета, номер версії
 * та ключ підпису; остаточно підпис перевіряє сам Android. Живе разом із процесом: поворот екрана завантаження не обриває.
 */
class Updater internal constructor(
    context: Context,
    private val api: String = "https://api.github.com/repos/$REPOSITORY/releases?per_page=20",
    private val downloads: String = "https://github.com/$REPOSITORY/releases/download/",
    /** MIUI та HyperOS обмежують встановлення через сеанс, тож там одразу відкриваємо звичайне системне вікно. */
    private val needsInstaller: Boolean = Oem.current == Oem.XIAOMI,
) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val folder = File(app.cacheDir, "updates")
    private val saved = File(folder, "releases.json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Скасована робота ще може писати у файл: наступна чекає, доки вона справді закінчиться. */
    private val busy = Mutex()
    private var work: Job? = null
    @Volatile private var connection: HttpURLConnection? = null

    /** Сеанс, чиєї відповіді чекаємо; null — невідомо (процес щойно почався), [NO_SESSION] — жодного. */
    @Volatile private var session: Int? = null
    @Volatile private var apk: File? = null
    private var isConfirmShown = false

    /** Системне вікно, яке про результат не повідомляє: повернулися з нього — отже, його закрили. */
    private var isInstallerShown = false
    private var isVisible = false
    private var waiting: Intent? = null

    private val installed: PackageInfo get() = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    private val installedCode = installed.longVersionCode

    /** «v1.5.0-build7» → «1.5.0». */
    val version = installed.versionName.orEmpty().removePrefix("v").replace(Regex("-build\\d+$"), "")

    private val _state = MutableStateFlow(UpdateState(checkedAt = prefs.getLong("checked", 0)))
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** Новіші за встановлену, від найновішої: зміни показуємо й за пропущені версії. */
    fun newer(s: UpdateState = state.value) = s.releases.filter { !it.isPrerelease && it.versionCode > installedCode }

    /** Випуск, який зараз стоїть: його зміни показуємо, коли новіших немає. */
    fun current(s: UpdateState = state.value) = s.releases.firstOrNull { it.versionCode.toLong() == installedCode }

    var isAutomatic: Boolean
        get() = prefs.getBoolean("auto", true)
        set(v) = prefs.edit { putBoolean("auto", v) }

    init {
        scope.launch {
            // Файл уже встановленої версії більше не потрібен
            folder.listFiles { f -> f.extension == "apk" && (f.nameWithoutExtension.toLongOrNull() ?: 0) <= installedCode }?.forEach(File::delete)
            val releases = runCatching { Release.parse(saved.readText(), downloads) }.getOrNull() ?: return@launch
            _state.update { if (it.releases.isEmpty()) it.copy(releases = releases) else it }
        }
    }

    /** Не частіше ніж раз на добу й лише коли застосунок відкрито. */
    fun checkIfDue(now: Long = System.currentTimeMillis()) {
        // Кеш могла очистити система: без списку випусків недавня перевірка означала б «оновлень немає»
        if (isAutomatic && (now - prefs.getLong("checked", 0) !in 0 until DAY || !saved.exists())) check(quiet = true)
    }

    /** [quiet] — без повідомлення про помилку: про цю перевірку ніхто не просив. */
    fun check(quiet: Boolean = false) = start(UpdateStep.CHECKING, UpdateProblem.SERVER, quiet) {
        val json = Http.get(api)
        currentCoroutineContext().ensureActive()
        val releases = Release.parse(json, downloads)
        val now = System.currentTimeMillis()
        val temp = File(folder, "releases.json.tmp")
        val ready = runCatching { folder.mkdirs(); temp.writeText(json) }.isSuccess
        try {
            val context = currentCoroutineContext()
            synchronized(this) {
                context.ensureActive()
                if (ready && temp.renameTo(saved)) prefs.edit { putLong("checked", now) }
                _state.update { it.copy(releases = releases, checkedAt = now, step = UpdateStep.NONE) }
            }
        } finally {
            temp.delete()
        }
    }

    fun canInstall() = app.packageManager.canRequestPackageInstalls()

    fun downloadAndInstall(release: Release) = start(UpdateStep.DOWNLOADING, UpdateProblem.INSTALL) {
        session = NO_SESSION
        val file = download(release)
        verify(file, release)
        startInstall(file)
    }

    private fun start(step: UpdateStep, unknown: UpdateProblem, quiet: Boolean = false, block: suspend () -> Unit): Unit = synchronized(this) {
        if (_state.value.step != UpdateStep.NONE) return
        _state.update { it.copy(step = step, progress = 0f, problem = null, details = null) }
        work = scope.launch {
            busy.withLock {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Після скасування запис у закритий сеанс теж падає, але report цю помилку вже не покаже
                    report { it.copy(step = UpdateStep.NONE, problem = if (quiet) null else problemOf(e, unknown), details = e.message) }
                    Log.w(TAG, "$step: ${e.javaClass.simpleName} ${e.message}")
                }
            }
        }
    }

    private fun problemOf(e: Exception, unknown: UpdateProblem) = when {
        e is UpdateException -> e.problem
        e is HttpException -> if (e.code == 403 || e.code == 429) UpdateProblem.LIMIT else UpdateProblem.SERVER
        e is IOException -> UpdateProblem.NETWORK
        else -> unknown
    }

    /** Скасована робота стану вже не змінює: його задав [cancel], а може, і нова спроба. */
    private suspend fun report(change: (UpdateState) -> UpdateState) {
        val context = currentCoroutineContext()
        synchronized(this) { context.ensureActive(); _state.update(change) }
    }

    /** Стан змінюємо одразу: читання, що зависло, триває до тайм-ауту, а деякі оболонки закривають вікно без відповіді. */
    fun cancel() {
        val old = connection
        val step = synchronized(this) {
            work?.cancel()
            session = NO_SESSION; waiting = null; isInstallerShown = false
            _state.getAndUpdate { it.copy(step = UpdateStep.NONE, problem = null, details = null) }.step
        }
        scope.launch {
            runCatching { old?.disconnect() }
            if (step == UpdateStep.INSTALLING) busy.withLock { if (_state.value.step == UpdateStep.NONE) abandonSessions() }
        }
    }

    private fun abandonSessions() = app.packageManager.packageInstaller.run { mySessions.forEach { runCatching { abandonSession(it.sessionId) } } }

    internal suspend fun download(release: Release): File {
        folder.mkdirs()
        val target = File(folder, "${release.versionCode}.apk")
        folder.listFiles { f -> f.extension in listOf("apk", "part") && f != target }?.forEach(File::delete)
        if (target.exists() && release.sha256 != null && sha256(target) == release.sha256) return target

        val part = File(folder, "${target.name}.part")
        val c = Http.open(release.apkUrl)
        connection = c
        try {
            if (c.responseCode != 200) throw HttpException(c.responseCode)
            var done = 0L
            c.inputStream.use { input -> part.outputStream().use { output ->
                val buffer = ByteArray(BUFFER)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    done += n
                    if (done > release.size) throw UpdateException(UpdateProblem.DAMAGED)
                    output.write(buffer, 0, n)
                    report { it.copy(progress = done.toFloat() / release.size) }
                }
            } }
            if (done != release.size || release.sha256 != null && sha256(part) != release.sha256) throw UpdateException(UpdateProblem.DAMAGED)
            target.delete()
            if (!part.renameTo(target)) throw UpdateException(UpdateProblem.INSTALL)
            return target
        } finally {
            connection = null
            c.disconnect()
            part.delete()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun verify(file: File, release: Release) {
        val new = app.packageManager.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES)
        val problem = if (new == null) UpdateProblem.DAMAGED else checkArchive(new, installed, release)
        if (problem != null) { file.delete(); throw UpdateException(problem) }
    }

    internal suspend fun startInstall(file: File) {
        report { it.copy(step = UpdateStep.INSTALLING) }
        apk = file
        isConfirmShown = false
        if (needsInstaller) return openInstaller()
        try {
            install(file)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Оболонки відмовляють по-різному: забороняють сеанси чи скаржаться, що їх забагато. Системне вікно працює й там
            Log.w(TAG, "Сеанс не вдався: $e")
            currentCoroutineContext().ensureActive()
            openInstaller(e.message)
        }
    }

    private suspend fun install(file: File) {
        val installer = app.packageManager.packageInstaller
        abandonSessions()                                // обірвана спроба тримала б місце
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(file.length())
            // Якщо попередню версію теж встановили звідси, Android може обійтися без запиту
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        })
        val context = currentCoroutineContext()
        try {
            installer.openSession(id).use { s ->
                s.openWrite("base.apk", 0, file.length()).use { out -> file.inputStream().use { it.copyTo(out) }; s.fsync(out) }
                // MUTABLE: система дописує до наміру результат
                val result = PendingIntent.getBroadcast(app, id, Intent(app, InstallReceiver::class.java), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                synchronized(this) { context.ensureActive(); session = id; s.commit(result.intentSender) }
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    /** [confirm] — вікно, у якому людина підтверджує оновлення. Відповідь скасованого сеансу може прийти вже під час нової спроби. */
    internal fun onSessionResult(id: Int, status: Int, message: String?, confirm: Intent?) {
        if (session.let { it != null && it != id }) return
        when {
            status == PackageInstaller.STATUS_PENDING_USER_ACTION && confirm != null -> { isConfirmShown = true; show(confirm) }
            status == PackageInstaller.STATUS_SUCCESS -> finish(null)
            // Відмовила людина, а не система без жодного вікна
            status == PackageInstaller.STATUS_FAILURE_ABORTED && isConfirmShown -> finish(null)
            else -> { Log.w(TAG, "Сеанс: $status $message"); openInstaller(message) }
        }
    }

    /** Звичайне системне вікно: працює й там, де оболонка обмежує сеанси. */
    private fun openInstaller(reason: String? = null) {
        val file = apk?.takeIf { it.exists() } ?: return finish(UpdateProblem.INSTALL, reason)
        session = NO_SESSION
        runCatching { abandonSessions() }                // інакше незавершений сеанс міг би згодом показати друге вікно
        val uri = runCatching { FileProvider.getUriForFile(app, "${app.packageName}.files", file) }.getOrElse { return finish(UpdateProblem.INSTALL, it.message) }
        show(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .apply { clipData = ClipData.newRawUri("", uri) })
    }

    /** Згорнутому застосунку Android мовчки не дає відкрити вікно, тож показуємо його після повернення. */
    private fun show(window: Intent) {
        val isInstaller = window.action == Intent.ACTION_VIEW
        synchronized(this) {
            if (!isVisible) { waiting = window; return }
            waiting = null
            isInstallerShown = isInstaller
        }
        runCatching { app.startActivity(window.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure {
            Log.w(TAG, "Вікно не відкрилося: $it")
            if (isInstaller) finish(UpdateProblem.INSTALL, it.message) else openInstaller(it.message)
        }
    }

    /** Екран оновлень на передньому плані чи ні. */
    fun setVisible(visible: Boolean) {
        val (closed, window) = synchronized(this) {
            isVisible = visible
            (visible && isInstallerShown) to waiting.takeIf { visible }
        }
        if (closed) finish(null)
        window?.let(::show)
    }

    private fun finish(problem: UpdateProblem?, reason: String? = null) = synchronized(this) {
        isInstallerShown = false
        _state.update { it.copy(step = UpdateStep.NONE, problem = problem, details = reason) }
    }

    companion object {
        const val REPOSITORY = "CraftRom/OneStyleWidgets"
        private const val TAG = "Updater"
        private const val DAY = 24 * 3_600_000L
        private const val BUFFER = 64 * 1024
        private const val NO_SESSION = -1

        internal fun checkArchive(new: PackageInfo, current: PackageInfo, release: Release): UpdateProblem? = when {
            new.packageName != current.packageName || new.longVersionCode != release.versionCode.toLong() || new.longVersionCode <= current.longVersionCode -> UpdateProblem.DAMAGED
            signers(new).isEmpty() || signers(new) != signers(current) -> UpdateProblem.OTHER_KEY
            else -> null
        }

        private fun signers(p: PackageInfo) = p.signingInfo?.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet()

        /** Тримає лише контекст застосунку. Підміняють лише тести. */
        @android.annotation.SuppressLint("StaticFieldLeak")
        @Volatile internal var instance: Updater? = null
        fun get(context: Context): Updater = instance ?: synchronized(this) { instance ?: Updater(context).also { instance = it } }
    }
}
