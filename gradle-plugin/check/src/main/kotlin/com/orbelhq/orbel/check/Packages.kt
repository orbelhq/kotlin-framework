package com.orbelhq.orbel.check

import java.nio.file.Path

/** The package of a file is the one that its folder says, after the package of the project, which folders may repeat. */
internal val packages =
    Rule { source ->
        val folders =
            source.folder.path
                .relativize(source.path)
                .map(Path::toString)
                .dropLast(1)
        val root = source.project.root.split('.')
        val inside = if (folders.take(root.size) == root) folders.drop(root.size) else folders
        val expected = (root + source.folder.prefix + inside).filter(String::isNotEmpty).joinToString(".")
        if (source.packageName == expected) {
            emptyList()
        } else {
            listOf(source.finding(source.file.packageDirective ?: source.file, "the package of this folder is $expected."))
        }
    }
