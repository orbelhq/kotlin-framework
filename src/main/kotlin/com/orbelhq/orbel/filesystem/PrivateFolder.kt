package com.orbelhq.orbel.filesystem

import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** A folder of small files that the user of the process alone reads. Its functions wait for the disk. */
public class PrivateFolder(
    private val path: Path,
) {
    /** The text of a file, `null` when there is none. */
    public fun read(name: String): String? =
        try {
            path.resolve(name).readText()
        } catch (_: NoSuchFileException) {
            null
        }

    /** Writes a file whole: who reads it at the same time gets the old text or the new one. */
    public fun write(
        name: String,
        text: String,
    ) {
        create()
        val draft = Files.createTempFile(path, name, ".tmp")
        try {
            draft.writeText(text)
            Files.move(draft, path.resolve(name), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(draft)
        }
    }

    /**
     * Removes a file, and tells whether it was there: of two calls at once, one alone gets `true`. The file is renamed
     * first: on macOS, several removals of a file at once can all succeed, and a rename has one winner.
     */
    public fun delete(name: String): Boolean {
        val claimed = path.resolve("${UUID.randomUUID()}.tmp")
        try {
            Files.move(path.resolve(name), claimed, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: NoSuchFileException) {
            return false
        }
        Files.delete(claimed)
        return true
    }

    public fun names(): List<String> = if (path.exists()) path.listDirectoryEntries().map { it.name } else emptyList()

    private fun create() {
        val isPosix = "posix" in path.fileSystem.supportedFileAttributeViews()
        val rights = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
        Files.createDirectories(path, *listOf(rights).filter { isPosix }.toTypedArray())
    }
}
