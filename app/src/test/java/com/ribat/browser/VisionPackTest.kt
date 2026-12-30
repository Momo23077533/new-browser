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
                assertThrows(IllegalArgumentException::class.java) { target.install(file, bad.byteInputStream()) }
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
}
