// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class VisionPackTest {
    @Test fun partialOrCorruptDownloadsNeverReplaceVerifiedWeight() {
        val dir = Files.createTempDirectory("vision").toFile()
        val file = File(dir, "test.weights")
        val target = VisionFile("test", "", 3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        try {
            assertFalse(target.verified(file))
            target.install(file, "abc".byteInputStream())
            for (bad in listOf("ab", "abcd", "abe")) {
                assertThrows(PackFailure::class.java) { target.install(file, bad.byteInputStream()) }
                assertTrue(target.verified(file))
                assertEquals(1, dir.listFiles()!!.size)
            }
            file.writeText("xyz")
            assertFalse(target.verified(file))
        } finally { dir.deleteRecursively() }
    }

    @Test fun peopleAndFacesMatchByPosition() {
        val body = Region(.4f, .5f, .25f, .6f)
        assertTrue(body.containsHead(Region(.4f, .28f, .12f, .12f)))
        assertFalse(body.containsHead(Region(.7f, .28f, .12f, .12f)))
        assertEquals(1f, body.overlap(body), .0001f)
        assertEquals(0f, body.overlap(body.copy(x = .9f)), .0001f)
    }

    @Test fun redirectsAreCheckedBeforeConnectingAndStreamsAreClosed() {
        val dir = Files.createTempDirectory("vision").toFile()
        val file = File(dir, "face.weights")
        val item = VisionFile("face", "https://huggingface.co/download", 3,
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        try {
            for (url in listOf("http://huggingface.co/a", "https://evil.test/", "https://hf.co.evil.test/",
                "https://user@huggingface.co/a", "https://huggingface.co:8443/a")) {
                var calls = 0
                val error = assertThrows(PackFailure::class.java) {
                    item.download(file) { calls++; PackResponse(302, url) }
                }
                assertEquals(1, calls)
                assertEquals("redirect", error.stage)
            }
            var closed = 0
            item.download(file) { url ->
                if (url.host == "huggingface.co") PackResponse(307, "https://cdn.hf.co/tensor") { closed++ }
                else PackResponse(200, body = "abc".byteInputStream()) { closed++ }
            }
            assertEquals(2, closed)
            assertTrue(item.verified(file))
        } finally { dir.deleteRecursively() }
    }

    @Test fun retriesTransportOnceWithoutLeakingExceptionMessages() {
        val dir = Files.createTempDirectory("vision").toFile()
        try {
            val pack = VisionPack(dir) { error("No graph expected") }
            val reports = mutableListOf<String>()
            val error = assertThrows(PackFailure::class.java) {
                pack.prepare(true, { throw java.net.SocketTimeoutException("signed-url") },
                    { PackResponse(403) }) { reports += it.detail }
            }
            assertEquals(listOf("face:connect · timeout"), reports)
            assertEquals("face:response · HTTP 403", error.detail)
        } finally { dir.deleteRecursively() }
    }

    @Test fun integrityErrorsAreNeverRetriedThroughAnotherTransport() {
        val dir = Files.createTempDirectory("vision").toFile()
        try {
            val pack = VisionPack(dir) { error("No graph expected") }
            val error = assertThrows(PackFailure::class.java) {
                pack.prepare(true, { PackResponse(200, body = "bad".byteInputStream()) },
                    { throw AssertionError("unexpected fallback") }) {}
            }
            assertEquals("face:write · truncated", error.detail)
            assertTrue(dir.listFiles()!!.isEmpty())
        } finally { dir.deleteRecursively() }
    }
}
