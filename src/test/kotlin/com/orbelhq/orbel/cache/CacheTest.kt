package com.orbelhq.orbel.cache

import com.orbelhq.orbel.testing.Hand
import com.orbelhq.orbel.testing.waiting
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.getPosixFilePermissions
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

class CacheTest {
    private val folder = Files.createTempDirectory("orbel").resolve("cache")
    private val clock = Hand()
    private val cache = Cache(folder, clock)

    @Test
    fun `keeps a value for its time`() =
        waiting {
            assertNull(cache.get<String>("a"))
            cache.set("a", listOf(1, 2), 1.minutes)
            assertEquals(listOf(1, 2), cache.get<List<Int>>("a"))
            clock.ahead = 2.minutes
            assertNull(cache.get<List<Int>>("a"))
            assertFailsWith<IllegalArgumentException> { cache.set("a", 1, Duration.ZERO) }
        }

    @Test
    fun `gives nothing for a damaged file nor for the value of another type`() =
        waiting {
            cache.set("a", "text", 1.minutes)
            assertNull(cache.get<Int>("a"))
            folder.listDirectoryEntries().single().writeText("{")
            assertNull(cache.get<String>("a"))
            cache.prune()
            assertEquals(emptyList(), folder.listDirectoryEntries())
        }

    @Test
    fun `loads a value once for those who ask for it together`() =
        waiting {
            val loads = AtomicInteger()

            suspend fun load() =
                cache.remember("a", 1.hours) {
                    delay(20.milliseconds)
                    loads.incrementAndGet()
                }
            assertEquals(List(20) { 1 }, withContext(Dispatchers.Default) { List(20) { async { load() } }.awaitAll() })
            assertFailsWith<IllegalStateException> { cache.remember<Int>("b", 1.hours) { error("no") } }
            assertEquals(2, cache.remember("b", 1.hours) { loads.incrementAndGet() })
        }

    @Test
    fun `removes a key, what has expired, or everything that it wrote`() =
        waiting {
            cache.set("a", 1, 1.minutes)
            cache.set("b", 2, 1.hours)
            assertTrue(cache.delete("a"))
            assertFalse(cache.delete("a"))
            cache.set("a", 1, 1.minutes)
            folder.resolve("notes.txt").writeText("mine")
            cache.set("c", 3, 1.minutes)
            clock.ahead = 2.minutes
            assertFalse(cache.delete("c"))
            assertEquals(3, folder.listDirectoryEntries().size)
            cache.prune()
            assertEquals(2, folder.listDirectoryEntries().size)
            cache.clear()
            assertEquals(listOf("notes.txt"), folder.listDirectoryEntries().map { "${it.fileName}" })
        }

    @Test
    fun `lets nobody else read its files`() =
        waiting {
            cache.set("a", 1, 1.minutes)
            val rights =
                (
                    listOf(
                        folder,
                    ) + folder.listDirectoryEntries()
                ).map { PosixFilePermissions.toString(it.getPosixFilePermissions()) }
            assertEquals(listOf("rwx------", "rw-------"), rights)
        }
}
