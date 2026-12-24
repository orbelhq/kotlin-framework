package com.orbelhq.orbel.cache

import com.orbelhq.orbel.codec.sha256Hex
import com.orbelhq.orbel.filesystem.PrivateFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.serializer
import java.nio.file.Path
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** What a file holds. */
@Serializable
private data class Entry(
    /** In milliseconds since 1970. */
    val expires: Long,
    val value: JsonElement,
)

private val entryName = Regex("""[\da-f]{64}\.json""")

/** The hash makes any key a safe name. */
private fun nameOf(key: String): String = "${sha256Hex(key)}.json"

/**
 * Keeps values for a time in files, one per key, under `storage/cache` (`CACHE_PATH`): every process of the machine
 * shares them, and `orbel cache clear` removes them.
 */
public class Cache(
    path: Path,
    private val clock: Clock = Clock.System,
) {
    private val folder = PrivateFolder(path)
    private val turns = Turns()

    /** The value of a key, `null` when it is missing, when its time is over, or when its class has changed. */
    public suspend inline fun <reified T : Any> get(key: String): T? = get(key, serializer<T>())

    /** Keeps a value for a time. */
    public suspend inline fun <reified T : Any> set(
        key: String,
        value: T,
        lifetime: Duration,
    ): Unit = set(key, Kept(value, serializer<T>()), lifetime)

    /**
     * The value of a key, or what `load` gives, then kept: `cache.remember("rates", 1.minutes) { fetchRates() }`. The
     * calls of a process at the same time wait for one load; one that fails is not kept.
     */
    public suspend inline fun <reified T : Any> remember(
        key: String,
        lifetime: Duration,
        noinline load: suspend () -> T,
    ): T = remember(key, lifetime, Load(load, serializer<T>()))

    /**
     * Removes a key, once its value has changed, and tells whether its value was there, its time not over: of two calls
     * at once, one alone gets `true`. It waits for the load that runs, whose value is older.
     */
    public suspend fun delete(key: String): Boolean = turns.wait(key) { disk { remove(nameOf(key)) } }

    /** Removes every key. The files that the cache did not write stay. */
    public suspend fun clear(): Unit = disk { entries().forEach(folder::delete) }

    /** Removes the values whose time is over and the damaged files. The server does it every hour. */
    public suspend fun prune(): Unit = disk { entries().filter { read(it) == null }.forEach(folder::delete) }

    @PublishedApi
    internal suspend fun <T : Any> get(
        key: String,
        serializer: KSerializer<T>,
    ): T? {
        val value = disk { read(nameOf(key)) } ?: return null
        return decoded { Json.decodeFromJsonElement(serializer, value) }
    }

    @PublishedApi
    internal suspend fun <T : Any> set(
        key: String,
        kept: Kept<T>,
        lifetime: Duration,
    ): Unit = turns.wait(key) { write(key, kept, lifetime) }

    @PublishedApi
    internal suspend fun <T : Any> remember(
        key: String,
        lifetime: Duration,
        load: Load<T>,
    ): T =
        get(key, load.serializer) ?: turns.wait(key) {
            get(key, load.serializer) ?: load.run().also { write(key, Kept(it, load.serializer), lifetime) }
        }

    private suspend fun <T : Any> write(
        key: String,
        kept: Kept<T>,
        lifetime: Duration,
    ) {
        require(lifetime >= 1.milliseconds) { "The cache keeps a value for one millisecond or more." }
        val expires = clock.now() + lifetime
        val text = Json.encodeToString(Entry(expires.toEpochMilliseconds(), Json.encodeToJsonElement(kept.serializer, kept.value)))
        disk { folder.write(nameOf(key), text) }
    }

    private fun entries(): List<String> = folder.names().filter(entryName::matches)

    private fun remove(name: String): Boolean {
        val isKept = read(name) != null
        return folder.delete(name) && isKept
    }

    private fun read(name: String): JsonElement? {
        val entry = folder.read(name)?.let { decoded { Json.decodeFromString<Entry>(it) } }
        return entry?.takeIf { it.expires > clock.now().toEpochMilliseconds() && it.value != JsonNull }?.value
    }
}

/** A value and how it is written. */
@PublishedApi
internal class Kept<T : Any>(
    val value: T,
    val serializer: KSerializer<T>,
)

/** What gives a value that is not kept yet, and how it is written. */
@PublishedApi
internal class Load<T : Any>(
    val run: suspend () -> T,
    val serializer: KSerializer<T>,
)

private suspend fun <R> disk(work: () -> R): R = withContext(Dispatchers.IO) { work() }

/** A damaged file, or the value of another version of the API, holds nothing: the next one replaces it. */
private fun <T> decoded(decode: () -> T): T? =
    try {
        decode()
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
