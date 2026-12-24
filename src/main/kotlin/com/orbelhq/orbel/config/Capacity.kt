package com.orbelhq.orbel.config

import com.sun.management.UnixOperatingSystemMXBean
import java.lang.management.ManagementFactory

/** What a connection may hold of the memory: the headers of its request, twice as they are read, and its own state. */
private const val BYTES_OF_CONNECTION = 16_384L

/** The open files of the process. Windows gives no limit. */
private val openFiles: Long =
    (ManagementFactory.getOperatingSystemMXBean() as? UnixOperatingSystemMXBean)?.maxFileDescriptorCount ?: Long.MAX_VALUE

/** The connections that fit in a fourth of the memory, and leave a fourth of the open files to the database and the rest. */
internal fun affordableConnections(
    memory: Long = Runtime.getRuntime().maxMemory(),
    files: Long = openFiles,
): Int = minOf(memory / 4 / BYTES_OF_CONNECTION, files / 4 * 3).coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
