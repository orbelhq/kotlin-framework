package com.orbelhq.orbel.check

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import java.nio.file.Path

/** What a rule refuses, and where. */
public data class Finding(
    val file: Path,
    val line: Int,
    val message: String,
) {
    /** As a terminal and an editor make a link of it. */
    override fun toString(): String = "$file:$line: $message"
}

/** Looks for what the linters of the language do not know. Nothing in a source turns a rule off. */
internal fun interface Rule {
    fun check(source: Source): List<Finding>
}

internal fun Source.finding(
    element: PsiElement,
    message: String,
): Finding = Finding(path, lineOf(element.textRange.startOffset), message)
