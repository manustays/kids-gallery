package org.fossify.gallery

import org.fossify.gallery.helpers.Pixabay
import org.fossify.gallery.helpers.PixabayException
import org.fossify.gallery.helpers.TopicStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket
import java.net.URL
import kotlin.concurrent.thread

/** What may be searched, shown for review and saved for online topics. */
class OnlineTopicsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val store by lazy { TopicStore(temp.root) }

    private fun hit(
        id: Int = 1,
        web: String = "https://pixabay.com/get/a_640.jpg",
        large: String = "https://pixabay.com/get/a_1280.jpg",
        extra: String = ""
    ) = """{"id":$id,"webformatURL":"$web","largeImageURL":"$large"$extra}"""

    private fun idsOf(vararg hits: String) =
        Pixabay.parse("""{"totalHits":500,"hits":[${hits.joinToString()}]}""", page = 1).pictures.map { it.id }

    private fun staged(vararg files: String): File =
        store.newStagingFolder().apply { files.forEach { File(this, it).writeText(it) } }

    private fun namesIn(topic: String) = store.find(topic)?.list()?.sorted()

    // ----- Pixabay -----

    @Test
    fun searchIsAlwaysSafePhotosOnly() {
        val query = URL(Pixabay.searchUrl("k&y", "Fire trucks", 3)).query.split("&")
        assertTrue(query.containsAll(listOf("safesearch=true", "image_type=photo", "page=3")))
        assertTrue("topic is encoded", query.contains("q=Fire+trucks"))
        assertTrue("key is encoded", query.contains("key=k%26y"))
    }

    @Test
    fun picturesOnlyComeFromPixabay() {
        assertEquals(listOf(1L), idsOf(hit()))
        assertEquals(emptyList<Long>(), idsOf(hit(large = "https://evil.com/a_1280.jpg")))
        assertEquals(emptyList<Long>(), idsOf(hit(web = "https://evil.com/a_640.jpg")))
        assertEquals(emptyList<Long>(), idsOf(hit(large = "https://pixabay.com/get/a.svg")))

        assertTrue(Pixabay.isAllowedUrl("https://cdn.pixabay.com/a.jpg"))
        assertFalse(Pixabay.isAllowedUrl("http://pixabay.com/a.jpg"))
        assertFalse(Pixabay.isAllowedUrl("https://notpixabay.com/a.jpg"))
        assertFalse(Pixabay.isAllowedUrl("https://pixabay.com.evil.com/a.jpg"))
        assertFalse(Pixabay.isAllowedUrl("https://pixabay.com@evil.com/a.jpg"))
        assertFalse(Pixabay.isAllowedUrl("not a url"))
    }

    @Test
    fun flaggedPicturesAreDroppedAndMissingFlagsAreNot() {
        val ids = idsOf(
            hit(1),
            hit(2, extra = ""","isAiGenerated":true"""),
            hit(3, extra = ""","isLowQuality":true"""),
            hit(4, extra = ""","isGRated":false"""),
            hit(5, extra = ""","isAiGenerated":false,"isLowQuality":false,"isGRated":true""")
        )
        assertEquals(listOf(1L, 5L), ids)
    }

    @Test
    fun reviewUsesSmallPicturesAndSavesLargeOnes() {
        val picture = Pixabay.parse("""{"totalHits":1,"hits":[${hit(7)}]}""", page = 1).pictures.single()
        assertEquals("https://pixabay.com/get/a_640.jpg", picture.previewUrl)
        assertEquals("https://pixabay.com/get/a_1280.jpg", picture.largeUrl)
        assertEquals("7.jpg", picture.fileName)
    }

    @Test
    fun brokenAnswersAreAnErrorNotACrash() {
        listOf("", "<html>", "[]", "{}").forEach {
            assertThrows(it, PixabayException::class.java) { Pixabay.parse(it, page = 1) }
        }
    }

    @Test
    fun pagesStartOverAfterTheLastOne() {
        assertEquals(2, Pixabay.nextPage(page = 1, totalHits = 500))
        assertEquals(1, Pixabay.nextPage(page = 10, totalHits = 500))
        assertEquals("a part-filled last page counts", 2, Pixabay.nextPage(page = 1, totalHits = 51))
        assertEquals(1, Pixabay.nextPage(page = 1, totalHits = 50))
    }

    @Test
    fun downloadsRefuseForeignRedirectsAndHugeFiles() {
        val server = ServerSocket(0)
        val base = "http://localhost:${server.localPort}"
        thread(isDaemon = true) {
            while (!server.isClosed) {
                runCatching {
                    server.accept().use { socket ->
                        val request = socket.getInputStream().bufferedReader()
                        val path = request.readLine().split(" ")[1]
                        generateSequence { request.readLine() }.takeWhile { it.isNotEmpty() }.count()
                        val answer = when (path) {
                            "/away" -> "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:${server.localPort}/ok"
                            "/near" -> "HTTP/1.1 302 Found\r\nLocation: /ok"
                            else -> "HTTP/1.1 200 OK"
                        }
                        val body = "0123456789"
                        val head = "$answer\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n"
                        socket.getOutputStream().write((head + body).toByteArray())
                    }
                }
            }
        }
        val isLocal = { url: String -> url.startsWith(base) }
        fun get(path: String, max: Int = 10) = String(Pixabay.fetch("$base$path", max, isLocal))

        assertEquals("0123456789", get("/ok"))
        assertEquals("0123456789", get("/near"))
        assertThrows(PixabayException::class.java) { get("/away") }
        assertThrows(PixabayException::class.java) { get("/ok", max = 9) }
        server.close()
    }

    // ----- Saved topics -----

    @Test
    fun topicNamesAreSafeFolderNames() {
        listOf("Fire trucks", "T-Rex", "Baby's 1st", "हाथी", "x".repeat(40)).forEach {
            assertTrue(it, TopicStore.isValidName(it))
        }
        listOf("", " ", "../x", "a/b", ".hidden", "a.b", " x", "x ", "-", "a\nb", "x".repeat(41)).forEach {
            assertFalse(it, TopicStore.isValidName(it))
        }
    }

    @Test
    fun aNewTopicNeedsAFreeName() {
        assertNotNull(store.create("Trucks", staged("1.jpg")))
        assertEquals(listOf("1.jpg"), namesIn("Trucks"))
        assertNull("name taken, ignoring case", store.create("trucks", staged("2.jpg")))
        assertEquals(listOf("1.jpg"), namesIn("Trucks"))
    }

    @Test
    fun newPicturesReplaceTheOldOnes() {
        store.create("Trucks", staged("1.jpg", "2.jpg"))
        assertNotNull(store.replace("Trucks", staged("3.jpg")))
        assertEquals(listOf("3.jpg"), namesIn("Trucks"))
        assertEquals("backups don't show as topics", listOf("Trucks"), store.list().map { it.name })
    }

    @Test
    fun aFailedReplaceKeepsTheOldPictures() {
        store.create("Trucks", staged("1.jpg"))
        assertNull(store.replace("Trucks", File(temp.root, "missing")))
        assertEquals(listOf("1.jpg"), namesIn("Trucks"))
    }

    @Test
    fun aLateSaveDoesNotBringBackADeletedTopic() {
        store.create("Trucks", staged("1.jpg"))
        val late = staged("2.jpg")
        store.delete("Trucks")
        assertNull(store.replace("Trucks", late))
        assertEquals(emptyList<File>(), store.list())
    }

    @Test
    fun anInterruptedReplaceIsUndoneAtTheNextStart() {
        store.create("Trucks", staged("1.jpg"))
        staged("2.jpg")
        // the app died after the old folder moved away and before the new one moved in
        val backup = store.backupOf("Trucks").apply { parentFile!!.mkdirs() }
        assertTrue(store.find("Trucks")!!.renameTo(backup))
        assertEquals(emptyList<File>(), store.list())

        TopicStore(temp.root).recover()
        assertEquals(listOf("1.jpg"), namesIn("Trucks"))
        assertEquals("nothing left behind", listOf("topics"), temp.root.list()!!.toList())
    }
}
