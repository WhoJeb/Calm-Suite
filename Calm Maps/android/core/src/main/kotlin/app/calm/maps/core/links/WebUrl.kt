package app.calm.maps.core.links

/**
 * A forgiving split of an http(s) URL. Shared links are often pasted with spaces, quotes or
 * degree signs left unencoded, which `java.net.URI` refuses, so this only cuts at the delimiters.
 */
internal class WebUrl private constructor(
    /** The URL as it was written. */
    val text: String,
    val host: String,
    /** Raw (still encoded) path, starting with `/` or empty. */
    val path: String,
    /** Decoded query parameters; the first value wins when a key repeats. */
    val params: Map<String, String>,
    /** Raw fragment, without `#`. */
    val fragment: String,
) {
    /** Decoded, non-empty path segments. */
    val segments: List<String> get() = path.split('/').filter { it.isNotEmpty() }.map { LinkParser.decode(it) }

    /** The host is [domains] or a subdomain of one. */
    fun hostIs(vararg domains: String) = domains.any { host == it || host.endsWith(".$it") }

    companion object {
        private val SCHEME = Regex("^https?://", RegexOption.IGNORE_CASE)

        fun parse(text: String): WebUrl? {
            if (!SCHEME.containsMatchIn(text)) return null
            val rest = text.substring(text.indexOf("://") + 3)
            val fragment = rest.substringAfter('#', "")
            val beforeFragment = rest.substringBefore('#')
            val query = beforeFragment.substringAfter('?', "")
            val beforeQuery = beforeFragment.substringBefore('?')
            val authority = beforeQuery.substringBefore('/')
            val path = beforeQuery.substring(authority.length)
            val host = authority.substringAfterLast('@').substringBefore(':').lowercase()
            if (host.isEmpty()) return null
            return WebUrl(text, host, path, queryParams(query), fragment)
        }

        fun queryParams(query: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            for (pair in query.split('&')) {
                if (pair.isEmpty()) continue
                val key = LinkParser.decode(pair.substringBefore('='))
                if (key !in out) out[key] = LinkParser.decode(pair.substringAfter('=', ""))
            }
            return out
        }
    }
}
