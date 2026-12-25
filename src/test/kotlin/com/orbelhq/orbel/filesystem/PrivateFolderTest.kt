package com.orbelhq.orbel.filesystem

import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PrivateFolderTest {
    private val path = Files.createTempDirectory("orbel")

    @Test
    fun `tells one alone of the calls at once that it deleted the file`() =
        waiting {
            val folder = PrivateFolder(path)
            // Many times, since the calls may follow each other by luck.
            repeat(50) {
                folder.write("a.json", "text")
                val deletions = List(12) { async(Dispatchers.IO) { folder.delete("a.json") } }.awaitAll()
                assertEquals(1, deletions.count { it })
            }
            assertEquals(emptyList(), folder.names())
        }

    @Test
    fun `deletes nothing without the file or the folder`() {
        assertFalse(PrivateFolder(path).delete("a.json"))
        assertFalse(PrivateFolder(path.resolve("missing")).delete("a.json"))
    }
}
