package nl.giejay.android.tv.immich.api

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.IOException

/** Scope credentials to one explicitly configured scheme and authority and unambiguous API path. */
internal class ImmichHttpsPolicy(server: String) {
    private val origin = validatedServer(server)

    fun authenticate(request: Request, apiKey: String): Request {
        if (!matchesApi(request.url) || hasUrlCredentials(request.url) ||
            request.header("Host") != null || !validKey(apiKey)) {
            throw IOException("Request rejected by Immich HTTPS policy")
        }
        return request.newBuilder().header("x-api-key", apiKey.trim(' ')).build()
    }

    private fun matchesApi(url: HttpUrl): Boolean {
        val configuredOrigin = origin ?: return false
        val configuredPath = configuredOrigin.encodedPath.trimEnd('/') + "/api/"
        val sameAuthority = url.host == configuredOrigin.host && url.port == configuredOrigin.port
        return url.scheme == configuredOrigin.scheme && sameAuthority && url.fragment == null &&
            url.toString().length <= MAX_REQUEST_URL_LENGTH &&
            safePath(url.encodedPath) && url.encodedPath.startsWith(configuredPath)
    }

    private fun hasUrlCredentials(url: HttpUrl): Boolean {
        // Restrict decoded names without banning encoded query values such as folder paths.
        return hasUserInfo(url) || url.encodedQuery?.contains(';') == true ||
            url.queryParameterNames.any {
                !queryName.matches(it) || it.lowercase(java.util.Locale.ROOT) in credentialNames
            }
    }

    companion object {
        const val MAX_SERVER_LENGTH = 2048
        const val MAX_KEY_LENGTH = 512
        const val MAX_KEY_INPUT_LENGTH = 1024
        const val MAX_REQUEST_URL_LENGTH = 8192
        private val segment = Regex("[A-Za-z0-9._~-]+")
        private val dnsLabel = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
        private val portPattern = Regex("[1-9][0-9]{0,4}")
        private val ipv6Chars = Regex("[0-9A-Fa-f:.]+")
        private val queryName = Regex("[A-Za-z0-9_-]+")
        private val credentialNames = setOf("apikey", "api_key", "x-api-key", "access_token", "token")
        private val numericLabel = Regex("(?:[0-9]+|0[xX][0-9A-Fa-f]+)")
        private fun hasUserInfo(url: HttpUrl) = url.username.isNotEmpty() || url.password.isNotEmpty()

        private fun safePath(path: String): Boolean {
            if (path == "/") return true
            if (!path.startsWith('/')) return false
            val parts = path.substring(1).removeSuffix("/").split('/')
            return parts.all { segment.matches(it) && it != "." && it != ".." }
        }

        private fun safeHost(host: String): Boolean {
            if (host.length !in 1..253) return false
            val labels = host.split('.')
            if (labels.any { !dnsLabel.matches(it) }) return false
            if (numericLabel.matches(labels.last())) {
                return labels.size == 4 && labels.all {
                    it.matches(Regex("0|[1-9][0-9]{0,2}")) && (it.toIntOrNull() ?: 256) <= 255
                }
            }
            return true
        }

        fun validatedServer(server: String): HttpUrl? {
            // Validate before HttpUrl normalizes whitespace, paths or delimiters.
            if (server.length > MAX_SERVER_LENGTH || server.any { it !in ' '..'~' }) return null
            val input = server.trim(' ')
            val scheme = input.substringBefore("://").lowercase(java.util.Locale.ROOT)
            if (scheme !in setOf("http", "https") || !input.startsWith("$scheme://", ignoreCase = true) ||
                input.any { it == ' ' || it == '\\' || it == '%' || it == '@' || it == '?' || it == '#' }) return null
            val rest = input.substring(scheme.length + 3)
            val authority = rest.substringBefore('/')
            val path = "/" + rest.substringAfter('/', "")
            if (!safePath(path) || authority.isEmpty()) return null
            val rawHost: String
            val rawPort: String?
            val ipv6 = authority.startsWith('[')
            if (ipv6) {
                val end = authority.indexOf(']')
                if (end < 0) return null
                rawHost = authority.substring(1, end)
                if (!rawHost.contains(':') || !ipv6Chars.matches(rawHost)) return null
                val suffix = authority.substring(end + 1)
                if (suffix.isNotEmpty() && !suffix.startsWith(':')) return null
                rawPort = if (suffix.isEmpty()) null else suffix.substring(1)
            } else {
                rawHost = authority.substringBefore(':')
                rawPort = if (authority.contains(':')) authority.substringAfter(':') else null
                if (!safeHost(rawHost)) return null
            }
            if (rawPort != null && (!portPattern.matches(rawPort) ||
                    (rawPort.toIntOrNull() ?: 65536) !in 1..65535)) return null
            val url = input.toHttpUrlOrNull() ?: return null
            if (url.scheme != scheme || hasUserInfo(url) || url.query != null || url.fragment != null ||
                url.encodedPath != path || url.port != (rawPort?.toInt() ?: if (scheme == "https") 443 else 80)) return null
            if (!ipv6 && !url.host.equals(rawHost, ignoreCase = true)) return null
            return url
        }

        fun validKey(key: String): Boolean {
            if (key.length > MAX_KEY_INPUT_LENGTH || key.any { it !in ' '..'~' }) return false
            val trimmed = key.trim(' ')
            return trimmed.length in 1..MAX_KEY_LENGTH && trimmed.all { it in '!'..'~' }
        }
    }
}
