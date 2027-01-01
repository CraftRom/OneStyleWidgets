package ua.onestyle.widgets.update

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/** Випуск на GitHub. [sha256] — контрольна сума, яку GitHub рахує сам. */
data class Release(
    val version: String, val versionCode: Int, val notes: String, val page: String,
    val apkUrl: String, val size: Long, val sha256: String?, val isPrerelease: Boolean, val publishedAt: Long = 0,
) {
    companion object {
        /** Довжину чисел обмежено, щоб вони вміщалися в Int. */
        private val APK = Regex("""OneStyleWidgets-v(\d{1,3})\.(\d{1,2})\.(\d{1,2})(?:-[0-9A-Za-z.]+)??-build(\d{1,9})\.apk""")

        /** Та сама формула, що в release.yml: з цим числом порівнюється встановлена версія. */
        internal fun versionCode(apkName: String): Int? {
            val (major, minor, patch, build) = APK.matchEntire(apkName)?.destructured ?: return null
            return major.toInt() * 1_000_000 + minor.toInt() * 10_000 + patch.toInt() * 100 + build.toInt() % 100
        }

        /** Відповідь GitHub, від найновішого. Чернетки, випуски без нашого APK і чужі адреси пропускаємо. */
        fun parse(json: String, downloads: String): List<Release> = JSONArray(json).let { a -> List(a.length()) { a.optJSONObject(it) } }
            .mapNotNull { it?.let { o -> one(o, downloads) } }.sortedByDescending { it.versionCode }

        private fun one(o: JSONObject, downloads: String): Release? {
            val assets = o.optJSONArray("assets")
            if (assets == null || o.optBoolean("draft")) return null
            return (0 until assets.length()).mapNotNull(assets::optJSONObject).firstNotNullOfOrNull { a ->
                val code = versionCode(a.optString("name")) ?: return@firstNotNullOfOrNull null
                val url = a.optString("browser_download_url").takeIf { it.startsWith(downloads) } ?: return@firstNotNullOfOrNull null
                Release(
                    version = o.optString("tag_name").removePrefix("v"), versionCode = code,
                    notes = if (o.isNull("body")) "" else o.optString("body"),       // optString зробив би з null слово «null»
                    page = o.optString("html_url"), apkUrl = url, size = a.optLong("size"),
                    sha256 = a.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase(),
                    isPrerelease = o.optBoolean("prerelease"),
                    publishedAt = runCatching { Instant.parse(o.optString("published_at")).toEpochMilli() }.getOrDefault(0),
                )
            }
        }
    }
}

/** Рядок списку змін: заголовок розділу або звичайний текст. */
data class Note(val text: String, val isHeading: Boolean = false)

/** Список змін від git-cliff без розмітки. Заголовок із версією пропускаємо: її екран показує сам. */
fun parseNotes(markdown: String): List<Note> = markdown.lines().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("## ") }.map { line ->
    val clean = line.replace("**", "").replace("`", "")
    when {
        line.startsWith("#") -> Note(clean.trimStart('#', ' '), isHeading = true)
        line.startsWith("- ") || line.startsWith("* ") -> Note("• " + clean.drop(2).trim())
        else -> Note(clean.trimStart('>', ' '))
    }
}
