package org.fossify.gallery.helpers

import java.io.File
import java.util.UUID

/**
 * Saved online topics: one folder of pictures each, under [root]. The folders are the list of topics.
 * New pictures are gathered in a staging folder and moved in at once, so a child never sees a
 * half-filled topic.
 */
class TopicStore(root: File) {
    companion object {
        private const val MAX_NAME_LENGTH = 40
        private val namePattern = Regex("""[\p{L}\p{N}]([\p{L}\p{M}\p{N} '-]*[\p{L}\p{M}\p{N}'])?""")

        /** Shared by all stores: a save may outlive the screen that began it. */
        private val lock = Any()

        /** The name becomes a folder, so no dots or slashes. */
        fun isValidName(name: String) = name.length <= MAX_NAME_LENGTH && namePattern.matches(name)
    }

    private val topics = File(root, "topics")
    private val staging = File(root, "topics-staging")

    fun list(): List<File> = topics.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name.lowercase() }

    fun find(name: String): File? = list().firstOrNull { it.name.equals(name, true) }

    /** An empty folder to gather pictures in. Hand it to [create] or [replace], or delete it. */
    fun newStagingFolder() = File(staging, "new/${UUID.randomUUID()}").apply { mkdirs() }

    /** Where a topic waits while [replace] moves its new pictures in. */
    fun backupOf(name: String) = File(staging, "old/$name")

    /** Turn [staged] into a new topic. Null if the name is taken or moving fails. */
    fun create(name: String, staged: File): File? = synchronized(lock) {
        topics.mkdirs()
        val folder = File(topics, name)
        val isCreated = find(name) == null && staged.renameTo(folder)
        staged.deleteRecursively()
        folder.takeIf { isCreated }
    }

    /** Swap a topic's pictures for [staged]. Null, with the old pictures kept, if it is gone or moving fails. */
    fun replace(name: String, staged: File): File? = synchronized(lock) {
        val folder = find(name)
        val backup = backupOf(name)
        backup.deleteRecursively()
        backup.parentFile?.mkdirs()
        val isBackedUp = folder != null && folder.renameTo(backup)
        val isReplaced = isBackedUp && staged.renameTo(folder)
        if (isBackedUp && !isReplaced) backup.renameTo(folder)
        if (isReplaced) backup.deleteRecursively()
        staged.deleteRecursively()
        folder.takeIf { isReplaced }
    }

    fun delete(name: String) = synchronized(lock) {
        find(name)?.deleteRecursively()
    }

    /** Clean up after the app died during a save. Only at app start, when no save can be running. */
    fun recover() = synchronized(lock) {
        File(staging, "old").listFiles().orEmpty()
            .filter { find(it.name) == null }
            .forEach { it.renameTo(File(topics, it.name)) }
        staging.deleteRecursively()
    }
}
