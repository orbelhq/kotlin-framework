package com.orbelhq.orbel.check

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCatchClause
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtThrowExpression
import org.jetbrains.kotlin.psi.KtTryExpression

private val broad = setOf("Throwable", "Exception", "RuntimeException", "IllegalStateException", "CancellationException")

/** The functions of the language that run a lambda at once, where a suspended call is one of their caller. */
private val inPlace =
    (
        "let also run apply with use forEach forEachIndexed map mapNotNull mapIndexed mapValues mapKeys flatMap filter filterNot any all " +
            "none count find first firstOrNull firstNotNullOfOrNull sumOf fold associate associateWith associateBy groupBy partition " +
            "repeat buildList buildMap buildSet buildString runCatching getOrPut getOrElse ifEmpty takeIf takeUnless lazy synchronized"
    ).split(' ')

/**
 * A coroutine that is cancelled gets a `CancellationException`, which goes up to whoever cancelled it. A broad `catch`
 * and `runCatching` stop it: the request of a client that left would go on.
 */
internal val cancellation =
    Rule { source ->
        val catches = source.all<KtCatchClause>().filter { isSuspending(it) && swallows(it) }
        val calls = source.all<KtCallExpression>().filter { it.calleeExpression?.text == "runCatching" && isSuspending(it) }
        (catches + calls).map {
            source.finding(it, "a cancellation is caught here: catch CancellationException first, and throw it again.")
        }
    }

private fun swallows(clause: KtCatchClause): Boolean {
    val attempt = clause.parent as? KtTryExpression
    val earlier = attempt?.catchClauses.orEmpty().takeWhile { it != clause }
    return typeOf(clause) in broad && !lets(clause) && earlier.none { typeOf(it) == "CancellationException" }
}

private fun typeOf(clause: KtCatchClause): String? =
    clause.catchParameter
        ?.typeReference
        ?.text
        ?.substringAfterLast('.')

/** Whether the cancellation goes on: the clause throws it again, or asks its coroutine first. */
private fun lets(clause: KtCatchClause): Boolean {
    val body = clause.catchBody
    val rethrows =
        PsiTreeUtil.findChildrenOfType(body, KtThrowExpression::class.java).any {
            it.parent == body &&
                it.thrownExpression?.text == clause.catchParameter?.name
        }
    val asks = PsiTreeUtil.findChildrenOfType(body, KtCallExpression::class.java).any { it.calleeExpression?.text == "ensureActive" }
    return rethrows || asks
}

/**
 * Whether the code may be suspended: a `suspend fun`, or a lambda. Only its type tells of a lambda, which the parser
 * does not know: that of a function of the language runs where it is written, and any other one may be a coroutine.
 */
private fun isSuspending(element: PsiElement): Boolean =
    when (val owner = PsiTreeUtil.getParentOfType(element, KtNamedFunction::class.java, KtLambdaExpression::class.java)) {
        is KtNamedFunction -> owner.hasModifier(KtTokens.SUSPEND_KEYWORD)
        is KtLambdaExpression -> calledBy(owner) !in inPlace || isSuspending(owner)
        else -> false
    }

private fun calledBy(lambda: KtLambdaExpression): String? =
    PsiTreeUtil.getParentOfType(lambda, KtCallExpression::class.java)?.calleeExpression?.text
