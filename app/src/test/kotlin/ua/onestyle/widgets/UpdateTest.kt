package ua.onestyle.widgets

import android.app.Activity
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.work.testing.WorkManagerTestInitHelper
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.onestyle.widgets.ui.MainActivity
import ua.onestyle.widgets.ui.UpdateActivity
import ua.onestyle.widgets.update.Note
import ua.onestyle.widgets.update.Release
import ua.onestyle.widgets.update.UpdateProblem
import ua.onestyle.widgets.update.UpdateState
import ua.onestyle.widgets.update.UpdateStep
import ua.onestyle.widgets.update.Updater
import ua.onestyle.widgets.update.parseNotes
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/** Оновлення з GitHub: справжній HTTP-сервер на місці GitHub, справжні файли, сеанси встановлення — від Robolectric. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = UK)
class UpdateTest {
    private val apk = ByteArray(300_000) { it.toByte() }
    private val digest = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    @Volatile private var status = 200
    @Volatile private var requests = 0
    @Volatile private var hold = false
    private val gate = CountDownLatch(1)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = Executors.newCachedThreadPool()
        createContext("/api") { e -> requests++; val b = json().toByteArray(); e.sendResponseHeaders(status, b.size.toLong()); e.responseBody.use { it.write(b) } }
        createContext("/files/") { e -> if (hold) gate.await(); e.sendResponseHeaders(200, apk.size.toLong()); e.responseBody.use { it.write(apk) } }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val folder get() = File(app.cacheDir, "updates")
    private val updater by lazy { create() }

    private fun create(xiaomi: Boolean = false) = Updater(app, "$base/api", "$base/files/", xiaomi)

    @Before fun setUp() {
        // Встановлено 1.4.1, збірка 4. FileProvider пам'ятає теки застосунку, а в кожного тесту вони свої
        shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).apply { longVersionCode = 1_040_104; versionName = "v1.4.1-build4" }
        val cache = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (cache.get(null) as MutableMap<*, *>).clear()
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    @After fun tearDown() { gate.countDown(); server.stop(0); Updater.instance = null }

    private fun entry(tag: String, build: Int, pre: Boolean = false, url: String = "$base/files/a.apk") = """
        {"tag_name":"$tag","published_at":"2026-12-31T10:00:00Z","prerelease":$pre,"draft":false,"body":"## [1]\n\n### 🚀 New Features\n\n- Update the app from the app\n\n### 🐛 Bug Fixes\n\n- Keep the hours visible",
         "html_url":"https://github.com/x","assets":[{"name":"notes.txt"},{"name":"OneStyleWidgets-$tag-build$build.apk","size":${apk.size},"digest":"sha256:$digest","browser_download_url":"$url"}]}
    """.replace("\n\n", "\\n\\n")

    private fun json() = "[" + listOf(entry("v1.4.1", 4), entry("v1.5.0", 7), entry("v1.6.0-rc.1", 8, pre = true),
        entry("v1.9.0", 9, url = "https://evil.example/a.apk"), """{"tag_name":"v9.9.9","assets":[]}""", "null", """{"assets":[null]}""").joinToString(",") + "]"

    private fun await(u: Updater = updater, done: (UpdateState) -> Boolean): UpdateState {
        val end = System.nanoTime() + 10_000_000_000
        while (!done(u.state.value) && System.nanoTime() < end) Thread.sleep(5)
        return u.state.value.also { assertTrue("$it", done(it)) }
    }
    private fun idleStep(u: Updater = updater) = await(u) { it.step == UpdateStep.NONE }
    private fun checked(u: Updater = updater): Release { u.check(); idleStep(u); return u.newer().first() }

    @Test fun versionCodeMatchesTheWorkflow() {
        assertEquals(1_050_007, Release.versionCode("OneStyleWidgets-v1.5.0-build7.apk"))
        assertEquals(1_020_317, Release.versionCode("OneStyleWidgets-v1.2.3-build117.apk"))
        assertEquals(1_060_008, Release.versionCode("OneStyleWidgets-v1.6.0-rc.1-build8.apk"))
        for (bad in listOf("OneStyleWidgets-v1.5.0.apk", "OneStyleWidgets-v1.5.0-build99999999999.apk", "app-release.apk")) assertNull(Release.versionCode(bad))
        val workflow = File("../.github/workflows/release.yml").readText()
        assertTrue("10#\$MAJOR * 1000000 + 10#\$MINOR * 10000 + 10#\$PATCH * 100 + BUILD % 100" in workflow)
        assertTrue("apk_name=OneStyleWidgets-\$VERSION_NAME.apk" in workflow)
    }

    @Test fun offersOnlyNewerStableReleases() {
        assertEquals("1.4.1", updater.version)
        updater.check()
        assertEquals(listOf("1.6.0-rc.1", "1.5.0", "1.4.1"), idleStep().releases.map { it.version })
        assertEquals(listOf("1.5.0"), updater.newer().map { it.version })
        // Після перезапуску список є ще до відповіді сервера
        val next = create(); await(next) { it.releases.isNotEmpty() }
        assertEquals(listOf("1.5.0"), next.newer().map { it.version })
    }

    @Test fun automaticCheckIsDailyAndQuiet() {
        status = 500
        updater.checkIfDue(1_000_000_000_000); assertNull(idleStep().problem)
        updater.check(); assertEquals(UpdateProblem.SERVER, idleStep().problem)
        status = 403
        updater.check(); assertEquals(UpdateProblem.LIMIT, idleStep().problem)
        status = 200
        updater.check(); val at = idleStep().checkedAt
        assertEquals(4, requests)
        updater.checkIfDue(at + 3_600_000); assertEquals(UpdateStep.NONE, updater.state.value.step)
        folder.deleteRecursively()                       // система очистила кеш: список треба взяти знову
        updater.checkIfDue(at + 3_600_000); idleStep(); assertEquals(5, requests)
        updater.isAutomatic = false
        updater.checkIfDue(at + 90_000_000); assertEquals(UpdateStep.NONE, updater.state.value.step)
        assertEquals(5, requests)
    }

    @Test fun downloadIsVerified() {
        val good = checked()
        assertArrayEquals(apk, runBlocking { updater.download(good) }.readBytes())
        for (bad in listOf(good.copy(versionCode = 1, sha256 = "00"), good.copy(versionCode = 2, size = 10), good.copy(versionCode = 3, size = 900_000)))
            assertTrue(runCatching { runBlocking { updater.download(bad) } }.isFailure)
        assertTrue(folder.listFiles()!!.none { it.extension == "part" || it.name in listOf("1.apk", "2.apk", "3.apk") })
        // Сума правильна, але це не APK: до встановлення не доходить
        updater.downloadAndInstall(good)
        assertEquals(UpdateProblem.DAMAGED, idleStep().problem)
        assertTrue(app.packageManager.packageInstaller.mySessions.isEmpty())
    }

    @Test fun archiveMustBeNewerAndSignedWithTheSameKey() {
        fun info(name: String, code: Long, key: String) = PackageInfo().apply {
            packageName = name; longVersionCode = code; signingInfo = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(Signature(key))) }
        }
        val release = checked(); val current = info("app", 1_040_104, "aa")
        assertNull(Updater.checkArchive(info("app", 1_050_007, "aa"), current, release))
        assertEquals(UpdateProblem.OTHER_KEY, Updater.checkArchive(info("app", 1_050_007, "bb"), current, release))
        assertEquals(UpdateProblem.DAMAGED, Updater.checkArchive(info("other", 1_050_007, "aa"), current, release))
        assertEquals(UpdateProblem.DAMAGED, Updater.checkArchive(info("app", 1_050_008, "aa"), current, release))
        assertEquals(UpdateProblem.DAMAGED, Updater.checkArchive(info("app", 1_050_007, "aa"), info("app", 1_050_007, "aa"), release))
    }

    @Test fun cancelledCheckCannotReplaceCachedReleases() {
        val real = ua.onestyle.widgets.weather.Http.transport
        val started = CountDownLatch(1)
        try {
            ua.onestyle.widgets.weather.Http.transport = {
                started.countDown()
                gate.await()
                json()
            }
            updater.check()
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS))
            updater.cancel()
            // Друга перевірка чекає завершення першої під тим самим Mutex.
            ua.onestyle.widgets.weather.Http.transport = { throw java.io.IOException("offline") }
            updater.check()
            gate.countDown()
            assertEquals(UpdateProblem.NETWORK, idleStep().problem)
            assertFalse(File(folder, "releases.json").exists())
            assertEquals(0L, create().state.value.checkedAt)
        } finally {
            gate.countDown()
            ua.onestyle.widgets.weather.Http.transport = real
        }
    }

    @Test fun cancelFreesTheScreenAtOnce() {
        val release = checked()
        hold = true
        updater.downloadAndInstall(release); Thread.sleep(200)
        updater.cancel()
        assertEquals(UpdateStep.NONE, updater.state.value.step)      // сервер досі мовчить
        hold = false
        updater.downloadAndInstall(release)
        assertEquals(UpdateStep.DOWNLOADING, updater.state.value.step)
        gate.countDown()
        assertEquals(UpdateProblem.DAMAGED, idleStep().problem)      // друга спроба дійшла до перевірки файлу
    }

    @Test fun lostConnection() {
        val release = checked()
        server.stop(0)
        updater.downloadAndInstall(release); assertEquals(UpdateProblem.NETWORK, idleStep().problem)
        assertTrue(folder.listFiles()!!.none { it.extension == "part" })
        updater.check(); assertEquals(UpdateProblem.NETWORK, idleStep().problem)
        assertEquals(listOf("1.5.0"), updater.newer().map { it.version })      // знайдене оновлення з екрана не зникає
    }

    private fun opened(): Intent? = shadowOf(app as android.app.Application).nextStartedActivity
    private fun installing(xiaomi: Boolean, visible: Boolean = true) = create(xiaomi).also { u ->
        u.setVisible(visible)
        runBlocking { u.startInstall(File(folder, "1050007.apk").apply { parentFile!!.mkdirs(); writeBytes(apk) }) }
    }

    @Test fun hyperOsGetsTheSystemWindow() {
        val u = installing(xiaomi = true)
        val window = opened()!!
        assertEquals(Intent.ACTION_VIEW, window.action)
        assertEquals("application/vnd.android.package-archive", window.type)
        assertTrue(window.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertArrayEquals(apk, app.contentResolver.openInputStream(window.data!!)!!.use { it.readBytes() })
        assertEquals(UpdateStep.INSTALLING, u.state.value.step)
        // Вікно закрили: воно про це не повідомляє, але наш екран знову на передньому плані
        u.setVisible(false); u.setVisible(true)
        assertEquals(UpdateStep.NONE to null, u.state.value.step to u.state.value.problem)
        assertNull(opened())
    }

    @Test fun windowWaitsForTheScreen() {
        val u = installing(xiaomi = true, visible = false)
        assertNull(opened())
        u.setVisible(true); assertEquals(Intent.ACTION_VIEW, opened()!!.action)
        val cancelled = installing(xiaomi = true, visible = false)
        cancelled.cancel(); cancelled.setVisible(true)
        assertNull(opened())
    }

    @Test fun refusedByHumanOrBySystem() {
        fun session() = app.packageManager.packageInstaller.mySessions.single().sessionId
        val refused = installing(xiaomi = false); val first = session()
        refused.onSessionResult(first + 100, PackageInstaller.STATUS_FAILURE, null, null)      // відповідь чужого сеансу
        assertEquals(UpdateStep.INSTALLING, refused.state.value.step)
        refused.onSessionResult(first, PackageInstaller.STATUS_PENDING_USER_ACTION, null, Intent("confirm")); assertEquals("confirm", opened()!!.action)
        refused.onSessionResult(first, PackageInstaller.STATUS_FAILURE_ABORTED, "User rejected", null)
        assertNull(opened()); assertEquals(UpdateStep.NONE, refused.state.value.step)

        val blocked = installing(xiaomi = false)
        blocked.onSessionResult(session(), PackageInstaller.STATUS_FAILURE_ABORTED, "User rejected permissions", null)
        assertEquals(Intent.ACTION_VIEW, opened()!!.action)
        assertEquals(UpdateStep.INSTALLING, blocked.state.value.step)
    }

    @Test fun shellThatForbidsSessions() {
        var strict = false; var refused = false
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext() = this
            override fun getPackageManager(): PackageManager = if (strict && !refused) { refused = true; throw SecurityException("Sessions are not allowed") } else super.getPackageManager()
        }
        val u = Updater(context, "$base/api", "$base/files/", needsInstaller = false)
        u.setVisible(true); strict = true
        runBlocking { u.startInstall(File(folder, "1050007.apk").apply { parentFile!!.mkdirs(); writeBytes(apk) }) }
        assertTrue(refused); assertEquals(Intent.ACTION_VIEW, opened()!!.action)
    }

    @Test fun installedVersionLeavesNoFile() {
        folder.mkdirs()
        val old = File(folder, "1040104.apk").apply { writeBytes(apk) }; val next = File(folder, "1050007.apk").apply { writeBytes(apk) }
        create(); repeat(200) { if (old.exists()) Thread.sleep(10) }
        assertFalse(old.exists()); assertTrue(next.exists())
    }

    @Test fun notes() {
        assertEquals(listOf(Note("🚀 New", true), Note("• [Breaking] Add x"), Note("Note: temporary")), parseNotes("## [0.3.0] - 2026\n\n### 🚀 New\n\n- **[Breaking]** Add `x`\n\n> **Note:** temporary\n"))
        assertEquals("", Release.parse("[${entry("v1.5.0", 7)}]".replace(Regex("\"body\":\"[^\"]*\""), "\"body\":null"), base).single().notes)
    }

    private fun View.all(): Sequence<View> = sequence { yield(this@all); if (this@all is ViewGroup) for (i in 0 until childCount) yieldAll(getChildAt(i).all()) }
    private fun Activity.texts() = window.decorView.all().filterIsInstance<TextView>().filter { it.isShown }.map { it.text.toString() }.toList()
    private fun Activity.find(text: String) = window.decorView.all().filterIsInstance<TextView>().first { it.text.startsWith(text) }
    private fun Activity.shot(name: String) {
        val v = window.decorView
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }.save("screen/$name")
    }

    @Test fun mainScreen() {
        Updater.instance = updater
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup(); val a = controller.get()      // сам перевіряє раз на добу
        idleStep(); idle()
        // Картка нагорі, одразу під назвою, і оновитися можна звідси ж
        assertTrue("${a.texts()}", a.texts().take(3).contains("Доступна версія 1.5.0")); a.shot("update_main")
        assertEquals(1, a.texts().count { it == "Оновити" })
        a.find("Що нового").performClick()
        assertEquals(UpdateActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true); hold = true
        a.find("Оновити").performClick(); idle()
        assertEquals(UpdateStep.DOWNLOADING, updater.state.value.step)
        assertTrue("${a.texts()}", a.texts().any { it.startsWith("Завантажено 0") })
        controller.pause().stop().start().resume(); idle()                // екран перебудувався, завантаження триває
        a.find("Скасувати").performClick(); idle()
        assertEquals(UpdateStep.NONE, updater.state.value.step)
    }

    /** Новіших немає — картка внизу; перевірили кнопкою й знайшли — лишається на місці, а не тікає нагору. */
    @Test fun askedCheckStaysInPlace() {
        updater.isAutomatic = false; Updater.instance = updater
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get(); idle()
        assertTrue("${a.texts()}", a.texts().take(3).none { "ерсія" in it }); a.shot("update_main_none")
        a.find("Перевірити оновлення").performClick(); idleStep(); idle()
        assertTrue("${a.texts()}", a.texts().take(3).none { "ерсія" in it } && a.texts().contains("Доступна версія 1.5.0"))
    }

    @Test fun updateScreen() {
        Updater.instance = updater; updater.check(); idleStep()
        val controller = Robolectric.buildActivity(UpdateActivity::class.java).setup(); val a = controller.get(); idle()
        assertTrue("${a.texts()}", a.texts().containsAll(listOf("Доступна версія 1.5.0", "Що нового у 1.5.0", "• Update the app from the app")) && a.texts().any { it.startsWith("Зараз 1.4.1") })
        a.shot("update")
        // Дозволу ще немає: спершу налаштування, а після повернення завантаження йде саме
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        a.find("Оновити").performClick()
        assertEquals(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, shadowOf(a).nextStartedActivity.action)
        assertEquals(UpdateStep.NONE, updater.state.value.step)
        controller.pause()
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true); hold = true
        controller.resume(); idle()
        assertEquals(UpdateStep.DOWNLOADING, updater.state.value.step)
        assertTrue(a.texts().any { it.startsWith("Завантажено") }); a.shot("update_downloading")
        a.find("Скасувати").performClick(); idle()
        assertEquals(UpdateStep.NONE, updater.state.value.step)

        // Повернулися без дозволу: нічого не починаємо
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
        a.find("Оновити").performClick()
        controller.pause().resume(); idle()
        shadowOf(app.packageManager).setCanRequestPackageInstalls(true); controller.pause().resume(); idle()
        assertEquals(UpdateStep.NONE, updater.state.value.step)
    }

    @Test fun latestVersionScreen() {
        shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).longVersionCode = 1_050_007
        Updater.instance = updater; updater.check(); idleStep()
        val a = Robolectric.buildActivity(UpdateActivity::class.java).setup().get(); idle()
        // Нових немає: показуємо, що змінилося у встановленій
        assertTrue("${a.texts()}", a.texts().containsAll(listOf("У вас остання версія", "Що нового у 1.5.0"))); a.shot("update_none")
        server.stop(0); a.find("Перевірити оновлення").performClick(); idleStep(); idle()
        assertTrue("${a.texts()}", a.texts().containsAll(listOf(a.getString(R.string.net_error), "Не вдалося перевірити оновлення", "Спробувати ще раз")))
        assertFalse(a.texts().contains("У вас остання версія")); a.shot("update_error")
    }
}
