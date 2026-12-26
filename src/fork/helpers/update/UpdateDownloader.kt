package desu.inugram.helpers.update

import android.util.Log
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.FileLoader
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.TLRPC
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

// https download into the path FileLoader would use, reporting through the same
// notifications so the update ui cannot tell the difference
internal object UpdateDownloader {
    private class Job {
        @Volatile
        var cancelled = false

        @Volatile
        var progress = 0f
    }

    private val jobs = ConcurrentHashMap<String, Job>()

    fun isDownloading(document: TLRPC.Document): Boolean = jobs.containsKey(FileLoader.getAttachFileName(document))

    fun progress(document: TLRPC.Document): Float = jobs[FileLoader.getAttachFileName(document)]?.progress ?: 0f

    fun cancel(document: TLRPC.Document) {
        jobs.remove(FileLoader.getAttachFileName(document))?.cancelled = true
    }

    fun start(document: TLRPC.Document, url: String) {
        val name = FileLoader.getAttachFileName(document)
        val target = FileLoader.getInstance(UserConfig.selectedAccount).getPathToAttach(document, true)
        if (target.exists()) {
            post(NotificationCenter.fileLoaded, name, target)
            return
        }
        val job = Job()
        if (jobs.putIfAbsent(name, job) != null) return
        Thread {
            val part = File(target.path + "." + System.nanoTime() + ".part")
            try {
                download(document, url, part, name, job)
                if (!job.cancelled && !part.renameTo(target)) throw IOException("rename failed")
                if (jobs.remove(name, job)) post(NotificationCenter.fileLoaded, name, target)
            } catch (e: Exception) {
                Log.d("inugram", "update download failed", e)
                if (jobs.remove(name, job)) post(NotificationCenter.fileLoadFailed, name, 0)
            } finally {
                part.delete()
            }
        }.start()
    }

    private fun download(document: TLRPC.Document, url: String, part: File, name: String, job: Job) {
        part.parentFile?.mkdirs()
        val digest = MessageDigest.getInstance("SHA-256")
        val connection = GithubReleases.open(url)
        var loaded = 0L
        try {
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var percent = -1
                    while (!job.cancelled) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        loaded += read
                        job.progress = loaded / document.size.toFloat()
                        val next = (job.progress * 100).toInt()
                        if (next != percent) {
                            percent = next
                            post(NotificationCenter.fileLoadProgressChanged, name, loaded, document.size)
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        if (job.cancelled) return
        if (loaded != document.size) throw IOException("size mismatch: $loaded of ${document.size}")
        val expected = String(document.file_reference)
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (expected.isNotEmpty() && expected != actual) throw IOException("checksum mismatch")
    }

    private fun post(id: Int, vararg args: Any) {
        AndroidUtilities.runOnUIThread {
            for (account in 0 until UserConfig.MAX_ACCOUNT_COUNT) {
                NotificationCenter.getInstance(account).postNotificationName(id, *args)
            }
        }
    }
}
