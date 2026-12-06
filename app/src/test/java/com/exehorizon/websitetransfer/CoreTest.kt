package com.exehorizon.websitetransfer

import com.exehorizon.websitetransfer.core.Archive
import com.exehorizon.websitetransfer.core.Elf
import com.exehorizon.websitetransfer.core.PasswordHasher
import com.exehorizon.websitetransfer.core.SafePath
import com.exehorizon.websitetransfer.core.Tunnels
import com.exehorizon.websitetransfer.core.UrlValidator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CoreTest {
    @Test
    fun urlValidatorAcceptsLoopbackOnly() {
        assertEquals("http://127.0.0.1:8080", UrlValidator.validate("http://127.0.0.1:8080").target?.url())
        assertEquals("http://127.0.0.1:4040", UrlValidator.validate("http://localhost:4040").target?.url())
        assertEquals("http://127.0.0.1:3000", UrlValidator.validate("localhost:3000").target?.url())
        assertEquals("http://127.0.0.1:5000", UrlValidator.validate("5000").target?.url())
        assertEquals("https", UrlValidator.validate("https://127.0.0.1:8443").target?.scheme)
    }

    @Test
    fun urlValidatorRejectsBadInput() {
        for (bad in listOf(
            "", "http://example.com:80", "http://127.0.0.1", "http://127.0.0.1:0", "http://127.0.0.1:70000",
            "http://127.0.0.1:80; rm -rf /", "http://user@127.0.0.1:80", "http://127.0.0.1:80 --foo",
            "http://192.168.1.5:8080", "ftp://127.0.0.1:21", "http://localhost.evil.com:80"
        )) {
            assertNull("should reject: $bad", UrlValidator.validate(bad).target)
        }
    }

    @Test
    fun safePathRules() {
        assertNull(SafePath.validateRelative("app.py"))
        assertNull(SafePath.validateRelative("templates/index.html"))
        assertNotNull(SafePath.validateRelative("../etc/passwd"))
        assertNotNull(SafePath.validateRelative("a/../b"))
        assertNotNull(SafePath.validateRelative(".hidden"))
        assertNotNull(SafePath.validateRelative("bad;name.py"))
        assertNotNull(SafePath.validateRelative(""))
        val root = File(System.getProperty("java.io.tmpdir"), "wtb_sp_test").also { it.mkdirs() }
        assertNotNull(SafePath.resolve(root, "x/y.py"))
        assertNull(SafePath.resolve(root, "../outside.txt"))
        assertEquals("evil.py", SafePath.sanitizeSegment("../../evil.py"))
    }

    @Test
    fun passwordHashing() {
        val salt = PasswordHasher.newSalt()
        val h = PasswordHasher.hash("correct horse".toCharArray(), salt, 1000)
        assertTrue(PasswordHasher.verify("correct horse".toCharArray(), salt, 1000, h))
        assertFalse(PasswordHasher.verify("wrong".toCharArray(), salt, 1000, h))
        assertEquals(32, h.size)
    }

    @Test
    fun elfDetection() {
        val h = ByteArray(20)
        h[0] = 0x7F; h[1] = 'E'.code.toByte(); h[2] = 'L'.code.toByte(); h[3] = 'F'.code.toByte()
        h[4] = 2; h[5] = 1; h[18] = 183.toByte(); h[19] = 0
        assertTrue(Elf.isAarch64Header(h))
        h[18] = 62 // x86-64
        assertFalse(Elf.isAarch64Header(h))
    }

    @Test
    fun tunnelUrlParsing() {
        val cf = "INF |  https://quiet-river-1234.trycloudflare.com  |"
        assertEquals("https://quiet-river-1234.trycloudflare.com", Tunnels.parseCloudflareUrl(cf))
        assertNull(Tunnels.parseCloudflareUrl("Requesting new quick Tunnel on https://api.trycloudflare.com/tunnel"))
        val ng = "{\"lvl\":\"info\",\"msg\":\"started tunnel\",\"url\":\"https://ab12.ngrok-free.app\"}"
        assertEquals("https://ab12.ngrok-free.app", Tunnels.parseNgrokUrl(ng))
        assertTrue(Tunnels.isValidNgrokToken("2abcdefghijklmnopqrstuvwxyz_0123"))
        assertFalse(Tunnels.isValidNgrokToken("short"))
        assertFalse(Tunnels.isValidNgrokToken("abcdefghijklmnopqrstuvwxyz\nversion: x"))
    }

    @Test
    fun unzipBlocksZipSlip() {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("../evil.txt")); z.write("x".toByteArray()); z.closeEntry()
        }
        val dest = File(System.getProperty("java.io.tmpdir"), "wtb_zip_test").also { it.mkdirs() }
        try {
            Archive.unzip(ByteArrayInputStream(bos.toByteArray()), dest)
            assertTrue("zip slip must throw", false)
        } catch (e: Archive.ArchiveException) {
            assertTrue(true)
        }
    }

    @Test
    fun unzipAndFlatten() {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("proj/app.py")); z.write("print(1)".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("proj/templates/i.html")); z.write("<p>".toByteArray()); z.closeEntry()
        }
        val dest = File(System.getProperty("java.io.tmpdir"), "wtb_zip_ok_" + System.nanoTime()).also { it.mkdirs() }
        assertEquals(2, Archive.unzip(ByteArrayInputStream(bos.toByteArray()), dest))
        Archive.flattenSingleRoot(dest)
        assertTrue(File(dest, "app.py").isFile)
        assertTrue(File(dest, "templates/i.html").isFile)
    }
}
