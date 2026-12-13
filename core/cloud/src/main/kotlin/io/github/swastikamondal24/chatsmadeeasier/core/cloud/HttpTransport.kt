package io.github.swastikamondal24.chatsmadeeasier.core.cloud

import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.URI
import java.net.URISyntaxException
import javax.net.ssl.HttpsURLConnection

/** One POST: where to, which headers, and the JSON body. */
class HttpRequest(val url: String, val headers: Map<String, String>, val body: String) {
    // The headers hold the API key: never print them.
    override fun toString(): String = "HttpRequest($url, ${body.length} chars)"
}

/** The status code, and for an error up to [HttpTransport.MAX_ERROR_CHARS] of the error body. */
class HttpResult(val status: Int, val errorBody: String = "")

/**
 * Sends one request and hands each line of a successful reply to [onLine] as
 * it arrives (streaming). An interface so tests pass a fake that replays
 * recorded lines, with no network at all.
 *
 * (Python: a callable `post(request, on_line) -> (status, error_body)`.)
 */
fun interface HttpTransport {
    /** @throws IOException on any network failure. [onLine] may throw to stop reading. */
    fun post(request: HttpRequest, onLine: (String) -> Unit): HttpResult

    companion object {
        const val MAX_ERROR_CHARS = 4_000
    }
}

/**
 * The real transport: the JDK's HttpsURLConnection (Android ships the same
 * class), so no HTTP library is added.
 *
 * Guards:
 * - HTTPS only, and only to a host in [allowedHosts]. A URL with a user part,
 *   a port or another scheme is refused before any connection is made.
 * - Redirects are not followed, so a reply cannot send the key elsewhere.
 * - No caching, and nothing is logged.
 * - Timeouts: 15 s to connect, 120 s between bytes of the reply.
 */
class UrlConnectionTransport(private val allowedHosts: Set<String> = CloudProvider.HOSTS) : HttpTransport {
    override fun post(request: HttpRequest, onLine: (String) -> Unit): HttpResult {
        val uri = checkedUri(request.url)
        val connection = uri.toURL().openConnection() as HttpsURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.doOutput = true
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            for ((name, value) in request.headers) connection.setRequestProperty(name, value)
            val bytes = request.body.toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val status = connection.responseCode
            if (status !in 200..299) {
                val error = connection.errorStream?.use { stream ->
                    val buffer = CharArray(HttpTransport.MAX_ERROR_CHARS)
                    val n = InputStreamReader(stream, Charsets.UTF_8).read(buffer)
                    if (n > 0) String(buffer, 0, n) else ""
                }.orEmpty()
                return HttpResult(status, error)
            }
            BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    onLine(line)
                }
            }
            return HttpResult(status)
        } finally {
            connection.disconnect()
        }
    }

    private fun checkedUri(url: String): URI {
        val uri = try {
            URI(url)
        } catch (e: URISyntaxException) {
            throw IOException("bad url", e)
        }
        if (uri.scheme != "https" || uri.rawUserInfo != null || uri.port != -1 || uri.host !in allowedHosts) {
            throw IOException("host not allowed")
        }
        return uri
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 120_000
    }
}
