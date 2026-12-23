package com.orbelhq.orbel.check

import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtPostfixExpression

private val silencers = setOf("Suppress", "SuppressWarnings", "SuppressLint")

private val silencingComment = Regex("ktlint-disable|noinspection|detekt:|@formatter:off")

/** What would turn a check off, instead of what it asks for. */
internal val escapes =
    Rule { source ->
        val annotations = source.all<KtAnnotationEntry>().filter { it.shortName?.asString() in silencers }
        val comments = source.all<PsiComment>().filter { silencingComment.containsMatchIn(it.text) }
        val aliases = source.all<KtImportDirective>().filter { it.importedName?.asString() != it.importedFqName?.shortName()?.asString() }
        val renamed = aliases.filter { it.importedFqName?.shortName()?.asString() in silencers }
        (annotations + comments + renamed).map { source.finding(it, "a check is not turned off: change what it refuses.") }
    }

/** `value!!` throws an error that says nothing: the type of the value has the answer. */
internal val assertions =
    Rule { source ->
        source
            .all<KtPostfixExpression>()
            .filter { it.operationToken == KtTokens.EXCLEXCL }
            .map { source.finding(it, "`!!` hides a missing value: use `?:`, `?.let` or another type.") }
    }
