package com.exehorizon.websitetransfer.core

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class DlState { QUEUED, RUNNING, DONE, FAILED, CANCELLED }

class DownloadRecord(val id: Long, val title: String, val url: String, val target: File) {
    @Volatile var state: DlState = DlState.QUEUED
    @Volatile var bytes: Long = 0
    @Volatile var total: Long = -1
    @Volatile var attempt: Int = 0
    @Volatile var error: String? = null
    @Volatile var startedAt: Long = System.currentTimeMillis()
    val cancelFlag = AtomicBoolean(false)

    val percent: Int get() = if (total > 0) ((bytes * 100) / total).toInt().coerceIn(0, 100) else -1
}

/** Resumable HTTPS downloader with retries. */
object Downloads {
    val records = CopyOnWriteArrayList<DownloadRecord>()
    private val pool = Executors.newCachedThreadPool()
    private var nextId = 1L
    private const val MAX_ATTEMPTS = 3
    private const val MAX_REDIRECTS = 8

    fun active(): List<DownloadRecord> = records.filter { it.state == DlState.QUEUED || it.state == DlState.RUNNING }

    fun hasActive(title: String): Boolean = active().any { it.title == title }

    /**
     * Starts a download into [target]. [partDir] holds the resumable .part file.
     * [afterDownload] receives the finished file and returns an error string or null.
     */
    @Synchronized
    fun start(
        title: String,
        url: String,
        target: File,
        partDir: File,
        afterDownload: (File) -> String?,
        onFinished: (DownloadRecord) -> Unit
    ): DownloadRecord {
        val rec = DownloadRecord(nextId++, title, url, target)
        records.add(rec)
        while (records.size > 40) {
            val old = records.firstOrNull { it.state != DlState.RUNNING && it.state != DlState.QUEUED }
            if (old != null) records.remove(old) else break
        }
        pool.execute {
            run(rec, partDir, afterDownload)
            onFinished(rec)
        }
        return rec
    }

    fun cancel(rec: DownloadRecord) {
        rec.cancelFlag.set(true)
    }

    private fun run(rec: DownloadRecord, partDir: File, afterDownload: (File) -> String?) {
        if (!rec.url.startsWith("https://")) {
            rec.state = DlState.FAILED
            rec.error = "Only https:// downloads are allowed"
            return
        }
        partDir.mkdirs()
        val part = File(partDir, rec.target.name + ".part")
        rec.state = DlState.RUNNING
        var lastError: String? = null
        for (attempt in 1..MAX_ATTEMPTS) {
            rec.attempt = attempt
            if (rec.cancelFlag.get()) break
            try {
                transfer(rec, part)
                if (rec.cancelFlag.get()) break
                val problem = afterDownload(part)
                if (problem != null) {
                    part.delete()
                    rec.state = DlState.FAILED
                    rec.error = problem
                    return
                }
                rec.target.parentFile?.mkdirs()
                if (rec.target.exists()) rec.target.delete()
                if (!part.renameTo(rec.target)) {
                    part.copyTo(rec.target, overwrite = true)
                    part.delete()
                }
                rec.state = DlState.DONE
                rec.error = null
                return
            } catch (e: Exception) {
                lastError = e.message ?: e.toString()
                if (attempt < MAX_ATTEMPTS && !rec.cancelFlag.get()) {
                    try { Thread.sleep(2000L * attempt) } catch (ie: InterruptedException) { break }
                }
            }
        }
        if (rec.cancelFlag.get()) {
            rec.state = DlState.CANCELLED
            rec.error = "Cancelled"
            part.delete()
        } else {
            rec.state = DlState.FAILED
            rec.error = lastError ?: "Download failed"
        }
    }

    private fun connect(startUrl: String, resumeFrom: Long): HttpURLConnection {
        var current = URL(startUrl)
        var redirects = 0
        while (true) {
            val c = current.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", "WebsiteTransferAndBuild/1.0 (Android)")
            c.setRequestProperty("Accept-Encoding", "identity")
            if (resumeFrom > 0) c.setRequestProperty("Range", "bytes=$resumeFrom-")
            val code = c.responseCode
            if (code in intArrayOf(301, 302, 303, 307, 308)) {
                val loc = c.getHeaderField("Location") ?: throw IOException("Redirect without Location")
                c.disconnect()
                if (++redirects > MAX_REDIRECTS) throw IOException("Too many redirects")
                val next = URL(current, loc)
                if (next.protocol != "https") throw IOException("Refusing non-https redirect")
                current = next
                continue
            }
            return c
        }
    }

    private fun transfer(rec: DownloadRecord, part: File) {
        var resume = if (part.exists()) part.length() else 0L
        var conn = connect(rec.url, resume)
        if (conn.responseCode == 416) {
            conn.disconnect()
            part.delete()
            resume = 0
            conn = connect(rec.url, 0)
        }
        val code = conn.responseCode
        if (code != 200 && code != 206) {
            conn.disconnect()
            throw IOException("Server returned HTTP $code")
        }
        val append = code == 206 && resume > 0
        if (!append) {
            resume = 0
            if (part.exists()) part.delete()
        }
        val len = conn.contentLengthLong
        rec.total = if (len > 0) len + resume else -1
        rec.bytes = resume
        conn.inputStream.use { input ->
            FileOutputStream(part, append).use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    if (rec.cancelFlag.get()) return
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    rec.bytes += n
                }
            }
        }
        conn.disconnect()
        if (rec.total > 0 && rec.bytes < rec.total) throw IOException("Connection closed early (${rec.bytes}/${rec.total} bytes)")
    }
}
