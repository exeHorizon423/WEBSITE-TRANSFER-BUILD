package com.exehorizon.websitetransfer.core

import android.content.Context
import java.io.File

enum class RuntimeId(val title: String, val dirName: String) {
    CLOUDFLARED("cloudflared (Cloudflare Tunnel)", "cloudflared"),
    NGROK("ngrok agent", "ngrok"),
    NODE("Node.js", "node")
}

class RuntimeStatus(val installed: Boolean, val binary: File?, val version: String?, val sizeBytes: Long)

/**
 * Installs and tracks the optional ARM64 runtimes. Nothing is bundled for these: each one is
 * downloaded the first time it is needed and re-used afterwards.
 */
object Runtimes {
    const val CLOUDFLARED_URL =
        "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-arm64"
    const val NGROK_URL = "https://bin.equinox.io/c/bNyj1mQVY4c/ngrok-v3-stable-linux-arm64.tgz"
    const val NGROK_URL_FALLBACK = "https://ngrok-agent.s3.amazonaws.com/ngrok-v3-stable-linux-arm64.tgz"

    fun root(ctx: Context): File = File(ctx.filesDir, "runtimes").also { it.mkdirs() }
    fun dir(ctx: Context, id: RuntimeId): File = File(root(ctx), id.dirName)
    private fun partDir(ctx: Context): File = File(ctx.cacheDir, "downloads")
    private fun versionFile(ctx: Context, id: RuntimeId) = File(dir(ctx, id), ".version")

    fun binary(ctx: Context, id: RuntimeId): File? {
        val d = dir(ctx, id)
        val f = when (id) {
            RuntimeId.CLOUDFLARED -> File(d, "cloudflared")
            RuntimeId.NGROK -> File(d, "ngrok")
            RuntimeId.NODE -> findNode(d)
        } ?: return null
        return if (f.isFile && f.canExecute()) f else null
    }

    private fun findNode(d: File): File? {
        val direct = File(d, "bin/node")
        if (direct.isFile) return direct
        val flat = File(d, "node")
        if (flat.isFile) return flat
        return null
    }

    fun status(ctx: Context, id: RuntimeId): RuntimeStatus {
        val bin = binary(ctx, id)
        val vf = versionFile(ctx, id)
        val version = if (bin != null && vf.exists()) vf.readText().trim().ifEmpty { null } else null
        return RuntimeStatus(bin != null, bin, version, if (bin != null) folderSize(dir(ctx, id)) else 0)
    }

    fun folderSize(f: File): Long {
        if (f.isFile) return f.length()
        return f.listFiles()?.sumOf { folderSize(it) } ?: 0L
    }

    fun remove(ctx: Context, id: RuntimeId) {
        dir(ctx, id).deleteRecursively()
    }

    fun cacheSize(ctx: Context): Long = folderSize(partDir(ctx))

    fun clearCache(ctx: Context): Long {
        val size = cacheSize(ctx)
        partDir(ctx).listFiles()?.forEach { f ->
            val busy = Downloads.active().any { f.name.startsWith(it.target.name) }
            if (!busy) f.deleteRecursively()
        }
        return size
    }

    fun childEnv(ctx: Context, id: RuntimeId): Map<String, String> {
        val home = File(dir(ctx, id), "home").also { it.mkdirs() }
        val env = HashMap<String, String>()
        env["HOME"] = home.absolutePath
        env["TMPDIR"] = ctx.cacheDir.absolutePath
        env["SSL_CERT_DIR"] = "/system/etc/security/cacerts"
        if (id == RuntimeId.NODE) {
            val lib = File(dir(ctx, id), "lib")
            if (lib.isDirectory) env["LD_LIBRARY_PATH"] = lib.absolutePath
        }
        return env
    }

    /** Starts the download + install in the background. Returns null if one is already running. */
    fun install(ctx: Context, id: RuntimeId, nodeUrl: String? = null, onFinished: (DownloadRecord) -> Unit = {}): DownloadRecord? {
        if (Downloads.hasActive(id.title)) return null
        val appCtx = ctx.applicationContext
        val d = dir(appCtx, id)
        val parts = partDir(appCtx)
        return when (id) {
            RuntimeId.CLOUDFLARED -> {
                val target = File(d, "cloudflared")
                Downloads.start(id.title, CLOUDFLARED_URL, target, parts, { f ->
                    if (!Elf.isAarch64(f)) "Downloaded file is not an ARM64 (AArch64) Linux executable" else null
                }, { rec -> finishInstall(appCtx, id, rec, onFinished) })
            }
            RuntimeId.NGROK -> {
                val archive = File(parts, "ngrok-linux-arm64.tgz")
                val check: (File) -> String? = { f ->
                    if (f.length() < 1024 * 1024) "Downloaded archive looks too small" else null
                }
                Downloads.start(id.title, NGROK_URL, archive, parts, check, { rec ->
                    if (rec.state == DlState.FAILED) {
                        // primary host failed: try the mirror once
                        Downloads.start(id.title, NGROK_URL_FALLBACK, archive, parts, check, { rec2 ->
                            finishNgrok(appCtx, rec2, archive, onFinished)
                        })
                    } else {
                        finishNgrok(appCtx, rec, archive, onFinished)
                    }
                })
            }
            RuntimeId.NODE -> {
                val url = nodeUrl?.trim().orEmpty()
                val name = url.substringAfterLast('/').substringBefore('?').ifEmpty { "node-download" }
                val archive = File(parts, SafePath.sanitizeSegment(name))
                if (!url.startsWith("https://")) {
                    val rec = DownloadRecord(-1, id.title, url, archive)
                    rec.state = DlState.FAILED
                    rec.error = "Enter an https:// URL of an Android ARM64 Node.js build"
                    Downloads.records.add(rec)
                    onFinished(rec)
                    rec
                } else {
                    Downloads.start(id.title, url, archive, parts, { null }, { rec -> finishNode(appCtx, rec, archive, onFinished) })
                }
            }
        }
    }

    private fun finishNgrok(ctx: Context, rec: DownloadRecord, archive: File, onFinished: (DownloadRecord) -> Unit) {
        if (rec.state != DlState.DONE) {
            onFinished(rec)
            return
        }
        try {
            val d = dir(ctx, RuntimeId.NGROK)
            d.deleteRecursively()
            d.mkdirs()
            archive.inputStream().use { Archive.untarGz(it, d) }
            archive.delete()
            val bin = File(d, "ngrok")
            if (!bin.isFile) fail(rec, "The archive does not contain an 'ngrok' executable")
            else if (!Elf.isAarch64(bin)) fail(rec, "ngrok binary is not ARM64")
            else verifyAndMark(ctx, RuntimeId.NGROK, bin, listOf(bin.absolutePath, "version"), rec)
        } catch (e: Exception) {
            fail(rec, "Install failed: ${e.message}")
        }
        onFinished(rec)
    }

    private fun finishNode(ctx: Context, rec: DownloadRecord, archive: File, onFinished: (DownloadRecord) -> Unit) {
        if (rec.state != DlState.DONE) {
            onFinished(rec)
            return
        }
        try {
            val d = dir(ctx, RuntimeId.NODE)
            d.deleteRecursively()
            d.mkdirs()
            val lower = archive.name.lowercase()
            when {
                lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> {
                    archive.inputStream().use { Archive.untarGz(it, d) }
                    Archive.flattenSingleRoot(d)
                }
                lower.endsWith(".zip") -> {
                    archive.inputStream().use { Archive.unzip(it, d) }
                    Archive.flattenSingleRoot(d)
                }
                else -> {
                    File(d, "bin").mkdirs()
                    archive.copyTo(File(d, "bin/node"), overwrite = true)
                }
            }
            archive.delete()
            val bin = findNode(d)
            if (bin == null) fail(rec, "No bin/node executable found in the download")
            else if (!Elf.isAarch64(bin)) fail(rec, "The node binary is not an Android/Linux ARM64 executable")
            else verifyAndMark(ctx, RuntimeId.NODE, bin, listOf(bin.absolutePath, "--version"), rec)
        } catch (e: Exception) {
            fail(rec, "Install failed: ${e.message}")
        }
        onFinished(rec)
    }

    private fun finishInstall(ctx: Context, id: RuntimeId, rec: DownloadRecord, onFinished: (DownloadRecord) -> Unit) {
        if (rec.state == DlState.DONE) {
            val bin = binaryFile(ctx, id)
            verifyAndMark(ctx, id, bin, listOf(bin.absolutePath, "--version"), rec)
        }
        onFinished(rec)
    }

    private fun binaryFile(ctx: Context, id: RuntimeId): File =
        if (id == RuntimeId.CLOUDFLARED) File(dir(ctx, id), "cloudflared") else File(dir(ctx, id), id.dirName)

    private fun fail(rec: DownloadRecord, msg: String) {
        rec.state = DlState.FAILED
        rec.error = msg
    }

    /** chmod +x, run once to prove the binary really executes on this device, record version. */
    private fun verifyAndMark(ctx: Context, id: RuntimeId, bin: File, cmd: List<String>, rec: DownloadRecord) {
        bin.setReadable(true, false)
        bin.setExecutable(true, false)
        val (code, out) = ManagedProcess.runOnce(cmd, childEnv(ctx, id), 15)
        if (code != 0) {
            val reason = if (out.contains("Permission denied", true) || out.contains("EACCES"))
                "Android refused to execute the binary (Permission denied). This device/OS blocks running downloaded executables from app storage."
            else "Binary failed its self-test (exit $code): ${out.take(300)}"
            versionFile(ctx, id).delete()
            bin.delete()
            fail(rec, reason)
            return
        }
        versionFile(ctx, id).writeText(out.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty())
    }
}
