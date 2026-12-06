package com.exehorizon.websitetransfer.core

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream

/** Safe extraction helpers (zip-slip protected, size limited). */
object Archive {
    const val MAX_TOTAL_BYTES = 800L * 1024 * 1024
    const val MAX_ENTRIES = 30_000

    class ArchiveException(message: String) : IOException(message)

    private fun safeTarget(root: File, name: String): File {
        val clean = name.replace('\\', '/').trimStart('/')
        val target = File(root, clean).canonicalFile
        val rootCanon = root.canonicalFile
        if (target.path != rootCanon.path && !target.path.startsWith(rootCanon.path + File.separator)) {
            throw ArchiveException("Blocked unsafe path in archive: $name")
        }
        return target
    }

    /** Extract a zip stream into [dest]. Returns number of files written. */
    fun unzip(input: InputStream, dest: File): Int {
        dest.mkdirs()
        var total = 0L
        var entries = 0
        var files = 0
        ZipInputStream(BufferedInputStream(input)).use { zis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val e = zis.nextEntry ?: break
                entries++
                if (entries > MAX_ENTRIES) throw ArchiveException("Archive has too many entries")
                if (e.name.startsWith("__MACOSX/") || e.name.endsWith(".DS_Store")) continue
                val target = safeTarget(dest, e.name)
                if (e.isDirectory) {
                    target.mkdirs()
                    continue
                }
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { out ->
                    while (true) {
                        val n = zis.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_TOTAL_BYTES) throw ArchiveException("Archive is too large when extracted")
                        out.write(buf, 0, n)
                    }
                }
                files++
            }
        }
        return files
    }

    /**
     * If [dir] contains exactly one directory and nothing else, move its content up one level.
     * Typical for zips of the form project/app.py.
     */
    fun flattenSingleRoot(dir: File) {
        val children = dir.listFiles() ?: return
        if (children.size == 1 && children[0].isDirectory) {
            val inner = children[0]
            val tmp = File(dir, ".flatten_" + System.nanoTime())
            if (!inner.renameTo(tmp)) return
            tmp.listFiles()?.forEach { it.renameTo(File(dir, it.name)) }
            tmp.delete()
        }
    }

    /** Extract a .tar.gz stream into [dest]; [strip] leading path components are removed. */
    fun untarGz(input: InputStream, dest: File, strip: Int = 0): Int {
        dest.mkdirs()
        val din = DataInputStream(BufferedInputStream(GZIPInputStream(BufferedInputStream(input))))
        val header = ByteArray(512)
        var longName: String? = null
        var total = 0L
        var count = 0
        var files = 0
        while (true) {
            try {
                din.readFully(header)
            } catch (e: EOFException) {
                break
            }
            if (header.all { it == 0.toByte() }) break
            count++
            if (count > MAX_ENTRIES) throw ArchiveException("Archive has too many entries")
            var name = cString(header, 0, 100)
            val prefix = cString(header, 345, 155)
            if (prefix.isNotEmpty() && String(header, 257, 5, Charsets.US_ASCII) == "ustar") name = "$prefix/$name"
            val size = parseOctal(header, 124, 12)
            val type = header[156].toInt().toChar()
            val padded = ((size + 511) / 512) * 512

            when (type) {
                'L' -> {
                    val data = ByteArray(size.toInt())
                    din.readFully(data)
                    skipFully(din, padded - size)
                    longName = String(data, Charsets.UTF_8).trimEnd('\u0000')
                    continue
                }
                'x', 'g' -> {
                    skipFully(din, padded)
                    continue
                }
            }
            if (longName != null) {
                name = longName
                longName = null
            }
            val parts = name.replace('\\', '/').split("/").filter { it.isNotEmpty() && it != "." }
            val stripped = parts.drop(strip)
            if (stripped.isEmpty()) {
                skipFully(din, padded)
                continue
            }
            val rel = stripped.joinToString("/")
            if (type == '5') {
                safeTarget(dest, rel).mkdirs()
                skipFully(din, padded)
            } else if (type == '0' || type == '\u0000') {
                val target = safeTarget(dest, rel)
                target.parentFile?.mkdirs()
                total += size
                if (total > MAX_TOTAL_BYTES) throw ArchiveException("Archive is too large when extracted")
                FileOutputStream(target).use { out ->
                    var left = size
                    val buf = ByteArray(64 * 1024)
                    while (left > 0) {
                        val n = din.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n < 0) throw EOFException("Truncated tar")
                        out.write(buf, 0, n)
                        left -= n
                    }
                }
                skipFully(din, padded - size)
                files++
            } else {
                // symlinks, hard links, devices: ignored on purpose
                skipFully(din, padded)
            }
        }
        return files
    }

    private fun cString(b: ByteArray, off: Int, len: Int): String {
        var end = off
        while (end < off + len && b[end] != 0.toByte()) end++
        return String(b, off, end - off, Charsets.UTF_8)
    }

    private fun parseOctal(b: ByteArray, off: Int, len: Int): Long {
        var v = 0L
        for (i in off until off + len) {
            val c = b[i].toInt()
            if (c == 0 || c == ' '.code) {
                if (v == 0L) continue else break
            }
            if (c < '0'.code || c > '7'.code) break
            v = v * 8 + (c - '0'.code)
        }
        return v
    }

    private fun skipFully(din: DataInputStream, n: Long) {
        var left = n
        val buf = ByteArray(8192)
        while (left > 0) {
            val r = din.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (r < 0) throw EOFException("Truncated tar")
            left -= r
        }
    }
}

object Elf {
    /** True when the file is a 64-bit little-endian ELF for AArch64 (EM_AARCH64 = 183). */
    fun isAarch64(file: File): Boolean {
        return try {
            file.inputStream().use { ins ->
                val h = ByteArray(20)
                var read = 0
                while (read < h.size) {
                    val n = ins.read(h, read, h.size - read)
                    if (n < 0) return false
                    read += n
                }
                isAarch64Header(h)
            }
        } catch (e: IOException) {
            false
        }
    }

    fun isAarch64Header(h: ByteArray): Boolean {
        if (h.size < 20) return false
        val magic = h[0] == 0x7F.toByte() && h[1] == 'E'.code.toByte() && h[2] == 'L'.code.toByte() && h[3] == 'F'.code.toByte()
        val is64 = h[4] == 2.toByte()
        val little = h[5] == 1.toByte()
        val machine = (h[18].toInt() and 0xFF) or ((h[19].toInt() and 0xFF) shl 8)
        return magic && is64 && little && machine == 183
    }
}
