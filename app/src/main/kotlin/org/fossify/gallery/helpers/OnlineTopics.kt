package org.fossify.gallery.helpers

import android.content.Context
import android.graphics.BitmapFactory
import org.fossify.gallery.extensions.config
import org.fossify.gallery.extensions.directoryDB
import org.fossify.gallery.extensions.mediaDB
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Pictures for a parent to review, each with its downloaded thumbnail. */
data class ReviewBatch(val pictures: List<Pair<OnlinePicture, File>>, val nextPage: Int)

/**
 * Folders of pictures from the internet. Everything here except [topics], [counts] and [sync] is
 * slow, so call it in the background. Only parent settings may search: Pixabay is not for children.
 */
class OnlineTopics(anyContext: Context) {
    private companion object {
        const val BATCH_SIZE = 30
        const val MAX_EMPTY_PAGES = 3
        const val DOWNLOADS_AT_ONCE = 6
        const val MAX_SIDE = 1280
        const val MAX_PICTURE_BYTES = 5 * 1024 * 1024
        const val MAX_SEARCH_BYTES = 1024 * 1024
        val cacheMs = TimeUnit.HOURS.toMillis(24)
    }

    private val context = anyContext.applicationContext
    private val config = context.config

    // Not filesDir: commons keeps its recycle bin there. Not backed up either, so no pictures or key in the cloud.
    private val root = context.noBackupFilesDir
    private val store = TopicStore(root)
    private val keyFile = File(root, "pixabay_key")

    var key: String
        get() = if (keyFile.exists()) keyFile.readText() else ""
        set(value) = keyFile.writeText(value)

    fun topics(): List<File> = store.list()

    /** Topic folders and how many pictures each holds. */
    fun counts(): Map<String, Int> = topics().associate { it.absolutePath to it.list().orEmpty().size }

    fun isTopic(path: String) = path.startsWith("${root.absolutePath}/")

    /** A topic's next batch to review. Skips pages where the filters left nothing; empty if none has any. */
    fun search(topic: String, page: Int): ReviewBatch {
        var result = searchPage(topic, page)
        repeat(MAX_EMPTY_PAGES) {
            if (result.pictures.isEmpty() && result.nextPage != 1) result = searchPage(topic, result.nextPage)
        }

        val previews = File(context.cacheDir, "pixabay-previews").apply {
            deleteRecursively()
            mkdirs()
        }
        val wanted = result.pictures.take(BATCH_SIZE)
        val loaded = wanted.downloadTo(previews, OnlinePicture::previewUrl)
        if (wanted.isNotEmpty() && loaded.isEmpty()) throw PixabayException(PixabayException.Problem.FAILED)
        return ReviewBatch(loaded, result.nextPage)
    }

    private fun searchPage(topic: String, page: Int): ResultPage {
        val cache = File(context.cacheDir, "pixabay-searches").apply { mkdirs() }
        val oldest = System.currentTimeMillis() - cacheMs
        cache.listFiles().orEmpty().filter { it.lastModified() < oldest }.forEach { it.delete() }

        val cached = File(cache, "${topic.lowercase()}-$page.json")
        if (cached.exists()) return Pixabay.parse(cached.readText(), page)

        val json = try {
            String(Pixabay.fetch(Pixabay.searchUrl(key, topic, page), MAX_SEARCH_BYTES))
        } catch (e: PixabayException) {
            // fewer results than last time
            if (e.problem == PixabayException.Problem.NO_SUCH_PAGE && page > 1) return searchPage(topic, 1)
            throw e
        }
        return Pixabay.parse(json, page).also { cached.writeText(json) }
    }

    /** Fetch the full pictures into a new staging folder. Some may be missing: count them. */
    fun download(pictures: List<OnlinePicture>): File =
        store.newStagingFolder().also { pictures.downloadTo(it, OnlinePicture::largeUrl) }

    private fun List<OnlinePicture>.downloadTo(
        folder: File,
        url: (OnlinePicture) -> String
    ): List<Pair<OnlinePicture, File>> {
        val pool = Executors.newFixedThreadPool(DOWNLOADS_AT_ONCE)
        try {
            val jobs = map { picture ->
                Callable {
                    val file = File(folder, picture.fileName)
                    (picture to file).takeIf { downloadPicture(url(picture), file) }
                }
            }
            return pool.invokeAll(jobs).mapNotNull { it.get() }
        } finally {
            pool.shutdown()
        }
    }

    private fun downloadPicture(url: String, file: File): Boolean {
        val isSaved = try {
            file.writeBytes(Pixabay.fetch(url, MAX_PICTURE_BYTES))
            isPicture(file)
        } catch (_: IOException) {
            false
        }
        if (!isSaved) file.delete()
        return isSaved
    }

    private fun isPicture(file: File): Boolean {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        return size.outWidth in 1..MAX_SIDE && size.outHeight in 1..MAX_SIDE
    }

    /** Show [staged] to the child as [topic]. False, with nothing changed, if that isn't possible any more. */
    fun save(topic: String, staged: File, isNew: Boolean, nextPage: Int): Boolean {
        val folder = (if (isNew) store.create(topic, staged) else store.replace(topic, staged)) ?: return false
        config.saveTopicPage(topic, nextPage)
        // Only a new one: the parent may have hidden an old one.
        if (isNew) config.whitelistedFolders += folder.absolutePath
        forget(folder)
        sync()
        return true
    }

    fun delete(topic: File) {
        store.delete(topic.name)
        config.saveTopicPage(topic.name, 1)
        forget(topic)
        sync()
    }

    /** Drop what the gallery's database remembers of a topic; the next scan adds what is there. */
    private fun forget(folder: File) {
        context.mediaDB.getMediaFromPath(folder.absolutePath).forEach { context.mediaDB.deleteMediumPath(it.path) }
        context.directoryDB.deleteDirPath(folder.absolutePath)
    }

    /** At app start, before anything can be saving. */
    fun recover() {
        store.recover()
        sync()
    }

    /**
     * Make the gallery's folder lists match the topics that exist. They differ after a delete, or when
     * Android restored the settings from a backup, which never holds the pictures.
     */
    private fun sync() {
        val existing = topics().map { it.absolutePath }.toSet()
        val included = config.includedFolders.filterNot(::isTopic).toSet() + existing
        val visible = config.whitelistedFolders.filterNot { isTopic(it) && it !in existing }.toSet()
        if (included != config.includedFolders) config.includedFolders = included.toMutableSet()
        if (visible != config.whitelistedFolders) config.whitelistedFolders = visible
    }
}
