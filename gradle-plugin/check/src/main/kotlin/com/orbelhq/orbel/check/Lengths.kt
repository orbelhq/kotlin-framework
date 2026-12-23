package com.orbelhq.orbel.check

import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtAnonymousInitializer
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDeclarationWithBody
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNamedFunction

private const val MOST_LINES = 20

private const val MOST_LINES_OF_FILE = 300

private const val ROUTING = "com.orbelhq.orbel.routing"

/**
 * A function has 20 lines at most, without its blank lines and its comments. The lines of a list do not count, as cutting
 * one hides it: the routes of a domain, and the domains of a version. A handler written inside counts as a function, and
 * so does the code that is in none: an `init`, a getter, a lambda that a property holds.
 */
internal val lengths =
    Rule { source ->
        val functions = source.all<KtNamedFunction>().mapNotNull { it.bodyExpression }
        val handlers = calls(source.file, "handle").mapNotNull(::lambdaOf)
        (functions + handlers + codeOutOfFunctions(source))
            .map { it to linesOf(source, it) }
            .filter { (_, lines) -> lines > MOST_LINES }
            .map { (body, lines) -> source.finding(body, "a function has $MOST_LINES lines at most, not $lines.") }
    }

/** A file has 300 lines at most. */
internal val fileLengths =
    Rule { source ->
        val lines = source.lineOf(source.file.textLength)
        val message = "a file has $MOST_LINES_OF_FILE lines at most, not $lines."
        if (lines > MOST_LINES_OF_FILE + 1) listOf(Finding(source.path, 1, message)) else emptyList()
    }

private fun codeOutOfFunctions(source: Source): List<PsiElement> {
    val owners = source.all<KtAnonymousInitializer>() + source.all<KtDeclarationWithBody>().filter { it !is KtNamedFunction }
    val outermost =
        owners.filter {
            PsiTreeUtil.getParentOfType(it, KtDeclarationWithBody::class.java, KtAnonymousInitializer::class.java) ==
                null
        }
    val bodies = outermost.mapNotNull { if (it is KtDeclarationWithBody) it.bodyExpression else it.lastChild }
    return bodies - routesOf(source.file).toSet()
}

/** The lists of routes: those of another function of this name are code. */
private fun routesOf(inside: PsiElement): List<KtExpression> {
    val file = inside.containingFile as KtFile
    val isOrbel =
        file.packageFqName.asString() == ROUTING || file.importDirectives.any { it.importedFqName?.asString() == "$ROUTING.routes" }
    return if (isOrbel) calls(inside, "routes").mapNotNull(::lambdaOf) else emptyList()
}

/** The domains of a version, each on its line: one that holds code is no list. */
private fun domainsOf(inside: PsiElement): List<PsiElement> =
    calls(inside, "version")
        .mapNotNull { it.valueArgumentList }
        .filter { PsiTreeUtil.findChildOfType(it, KtLambdaExpression::class.java) == null }

private fun linesOf(
    source: Source,
    body: PsiElement,
): Int {
    val lists = routesOf(body) + domainsOf(body)
    val leaves = PsiTreeUtil.collectElements(body) { it.firstChild == null && it.text.isNotBlank() && !isComment(it) }
    val counted = leaves.filter { leaf -> lists.none { PsiTreeUtil.isAncestor(it, leaf, false) } }
    val lines = counted.flatMap { listOf(it.textRange.startOffset, it.textRange.endOffset) }.map(source::lineOf).toSet()
    val braces = if (body.text.startsWith("{")) 2 else 0
    return lines.size - braces
}

private fun isComment(element: PsiElement): Boolean = PsiTreeUtil.getParentOfType(element, PsiComment::class.java, false) != null

private fun calls(
    inside: PsiElement,
    name: String,
): List<KtCallExpression> =
    PsiTreeUtil.collectElementsOfType(inside, KtCallExpression::class.java).filter { it.calleeExpression?.text == name }

private fun lambdaOf(call: KtCallExpression): KtExpression? =
    PsiTreeUtil.findChildOfType(call.lambdaArguments.firstOrNull(), KtLambdaExpression::class.java)?.bodyExpression
