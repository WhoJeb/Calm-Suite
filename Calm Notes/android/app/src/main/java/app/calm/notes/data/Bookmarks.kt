package app.calm.notes.data

import app.calm.notes.core.jsonOf
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * A pasted link's card (spec §5 `bookmark`): fetched by the CLIENT that pastes
 * it, never by the server. Reads the page's <title> and its Open Graph tags.
 * Only the first 256 KB are read; anything that fails just gives no card.
 */
object Bookmarks {
    private val client = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()

    fun fetch(url: String): JsonObject? = runCatching {
        if (!url.startsWith("https://") && !url.startsWith("http://")) return null
        client.newCall(Request.Builder().url(url).header("User-Agent", "CalmNotes-Android").get().build()).execute().use { res ->
            if (!res.isSuccessful) return null
            val html = res.body?.source()?.let { s -> s.request(256 * 1024); s.buffer.clone().readUtf8() } ?: return null
            parse(url, html)
        }
    }.getOrNull()

    /** Title, description, image and site from HTML (pure, so it is unit-tested). */
    fun parse(url: String, html: String): JsonObject {
        fun meta(name: String): String? {
            val re = Regex("""<meta[^>]+(?:property|name)\s*=\s*["']$name["'][^>]*>""", RegexOption.IGNORE_CASE)
            val tag = re.find(html)?.value ?: return null
            return Regex("""content\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.get(1)?.let(::unescape)
        }
        val title = meta("og:title") ?: Regex("<title[^>]*>([^<]*)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.trim()?.let(::unescape)
        val site = meta("og:site_name") ?: runCatching { java.net.URI(url).host?.removePrefix("www.") }.getOrNull()
        return jsonOf("url" to url, "title" to title, "description" to (meta("og:description") ?: meta("description")), "image_url" to meta("og:image"), "site" to site)
    }

    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
}
