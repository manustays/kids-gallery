package org.fossify.gallery.helpers

import com.google.gson.Gson
import com.google.gson.JsonParseException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder

/** A search result good enough to show a parent. */
data class OnlinePicture(val id: Long, val previewUrl: String, val largeUrl: String, val extension: String) {
    val fileName get() = "$id.$extension"
}

data class ResultPage(val pictures: List<OnlinePicture>, val nextPage: Int)

/** Carries no address: that would hold the parent's key. */
class PixabayException(val problem: Problem) : IOException(problem.name) {
    enum class Problem { WRONG_KEY, BUSY, NO_SUCH_PAGE, FAILED }
}

/**
 * Search on pixabay.com, for parents only. Rules to keep: https://pixabay.com/api/docs/ asks to cache
 * searches for 24 hours, to say where pictures come from, and not to link to them for good.
 */
object Pixabay {
    private const val API = "https://pixabay.com/api/"
    private const val HOST = "pixabay.com"
    private const val PAGE_SIZE = 50
    private const val TIMEOUT_MS = 15_000
    private const val MAX_REDIRECTS = 3
    private const val HTTP_TOO_MANY_REQUESTS = 429
    private const val MAX_ERROR_BYTES = 1_000
    private val redirectCodes = setOf(
        HttpURLConnection.HTTP_MOVED_PERM,
        HttpURLConnection.HTTP_MOVED_TEMP,
        HttpURLConnection.HTTP_SEE_OTHER
    )

    /** The flags are not in Pixabay's documentation, so they may go missing. */
    private class Hit(
        val id: Long = 0,
        val webformatURL: String? = null,
        val largeImageURL: String? = null,
        val isAiGenerated: Boolean? = null,
        val isLowQuality: Boolean? = null,
        val isGRated: Boolean? = null
    )

    private class Answer(val totalHits: Int = 0, val hits: List<Hit>? = null)

    /** Photos fit for all ages, always: neither is a setting. */
    fun searchUrl(key: String, topic: String, page: Int): String {
        val parameters = mapOf(
            "key" to key,
            "q" to topic,
            "image_type" to "photo",
            "safesearch" to "true",
            "per_page" to "$PAGE_SIZE",
            "page" to "$page"
        )
        return parameters.entries.joinToString("&", prefix = "$API?") { (name, value) ->
            "$name=${URLEncoder.encode(value, "UTF-8")}"
        }
    }

    fun parse(json: String, page: Int): ResultPage {
        val answer = try {
            Gson().fromJson(json, Answer::class.java)
        } catch (_: JsonParseException) {
            null
        }
        val hits = answer?.hits ?: throw PixabayException(PixabayException.Problem.FAILED)
        return ResultPage(hits.mapNotNull(::toPicture).distinctBy { it.id }, nextPage(page, answer.totalHits))
    }

    private fun toPicture(hit: Hit): OnlinePicture? {
        val preview = hit.webformatURL?.takeIf(::isAllowedUrl)
        val large = hit.largeImageURL?.takeIf(::isAllowedUrl)
        val isUnwanted = hit.isAiGenerated == true || hit.isLowQuality == true || hit.isGRated == false
        if (preview == null || large == null || isUnwanted) return null
        val extension = when (URI(large).path.substringAfterLast('.').lowercase()) {
            "jpg", "jpeg" -> "jpg"
            "png" -> "png"
            else -> return null
        }
        return OnlinePicture(hit.id, preview, large, extension)
    }

    /** Back to the first page after the last one. */
    fun nextPage(page: Int, totalHits: Int) = if (page * PAGE_SIZE < totalHits) page + 1 else 1

    fun isAllowedUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        return uri.scheme == "https" && uri.userInfo == null && (host == HOST || host.endsWith(".$HOST"))
    }

    /** Download at most [maxBytes], checking every address on the way, redirects too. */
    fun fetch(url: String, maxBytes: Int, isAllowed: (String) -> Boolean = ::isAllowedUrl): ByteArray = try {
        follow(url, maxBytes, isAllowed, MAX_REDIRECTS)
    } catch (e: PixabayException) {
        throw e
    } catch (_: IOException) {
        // the original's message may hold the address, and so the key
        throw PixabayException(PixabayException.Problem.FAILED)
    }

    private fun follow(address: String, maxBytes: Int, isAllowed: (String) -> Boolean, redirectsLeft: Int): ByteArray {
        if (redirectsLeft < 0 || !isAllowed(address)) throw IOException("Address refused")
        val connection = open(address)
        try {
            val code = connection.responseCode
            if (code == HttpURLConnection.HTTP_OK) return connection.inputStream.use { it.readUpTo(maxBytes) }
            if (code !in redirectCodes) throw PixabayException(problemOf(code, connection))
            val next = URL(URL(address), connection.getHeaderField("Location").orEmpty()).toString()
            return follow(next, maxBytes, isAllowed, redirectsLeft - 1)
        } finally {
            connection.disconnect()
        }
    }

    private fun open(address: String) = (URL(address).openConnection() as HttpURLConnection).apply {
        connectTimeout = TIMEOUT_MS
        readTimeout = TIMEOUT_MS
        instanceFollowRedirects = false
        // Android's default names the phone's model
        setRequestProperty("User-Agent", "KidsGallery")
    }

    private fun problemOf(code: Int, connection: HttpURLConnection): PixabayException.Problem {
        if (code == HTTP_TOO_MANY_REQUESTS) return PixabayException.Problem.BUSY
        if (code != HttpURLConnection.HTTP_BAD_REQUEST) return PixabayException.Problem.FAILED
        val message = connection.errorStream?.use { String(it.readUpTo(MAX_ERROR_BYTES)) }.orEmpty()
        return when {
            message.contains("API key") -> PixabayException.Problem.WRONG_KEY
            message.contains("out of valid range") -> PixabayException.Problem.NO_SUCH_PAGE
            else -> PixabayException.Problem.FAILED
        }
    }

    private fun InputStream.readUpTo(maxBytes: Int): ByteArray {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = read(buffer)
            if (count < 0) return bytes.toByteArray()
            bytes.write(buffer, 0, count)
            if (bytes.size() > maxBytes) throw IOException("Too large")
        }
    }
}
