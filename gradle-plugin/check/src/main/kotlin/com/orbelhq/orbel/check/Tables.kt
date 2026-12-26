package com.orbelhq.orbel.check

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.KtValueArgumentName

/** The members of an application that give its tables. No import renames a member, whatever holds the application. */
private val givers = setOf("database", "replica")

/** What only the settings of a database have, `config.database.url`: the database itself has none of them. */
private val settings = setOf("url", "readUrl", "maxConnections", "timeout")

/** Where a file uses the tables of an application, instead of giving it to a service or to an adapter. */
internal fun openedBy(
    source: Source,
    domains: Domains,
): List<PsiElement> {
    val tables = source.all<KtCallExpression>().filter { it.calleeExpression?.text == "table" }
    val databases = source.all<KtNameReferenceExpression>().filter { it.getReferencedName() in givers && isOpened(it, source, domains) }
    return (tables + databases).distinctBy { source.lineOf(it.textRange.startOffset) }
}

private fun isOpened(
    name: KtNameReferenceExpression,
    source: Source,
    domains: Domains,
): Boolean {
    val qualified = (name.parent as? KtQualifiedExpression)?.takeIf { it.selectorExpression == name }
    val isOther = if (qualified == null) isOwn(name) else isPackage(source, qualified)
    return !isOther && isUsed(qualified ?: name, source, domains)
}

private fun isUsed(
    database: PsiElement,
    source: Source,
    domains: Domains,
): Boolean = !isSettings(database) && callOf(database)?.let { keeps(it, source, domains) } != true

/** A name of the file itself, the label of an argument or a part of its header. */
private fun isOwn(name: KtNameReferenceExpression): Boolean =
    name.parent is KtValueArgumentName || isInHeader(name) || isValue(name, name.getReferencedName())

private fun isPackage(
    source: Source,
    whole: KtQualifiedExpression,
): Boolean {
    val receiver = whole.receiverExpression.text
    return source.placeOf(receiver) != null && !isValue(whole, receiver.substringBefore('.'))
}

private fun isSettings(database: PsiElement): Boolean {
    val next = database.parent as? KtQualifiedExpression
    return next?.receiverExpression == database && next.selectorExpression?.text in settings
}

/** What is called with it: `DatabaseSessions(app.database)`. */
private fun callOf(database: PsiElement): KtCallExpression? = (database.parent as? KtValueArgument)?.parent?.parent as? KtCallExpression

/**
 * Whether the call makes a class that asks for the storage and keeps it: that of Orbel, or one of another file. A function may
 * give it back, `with(app.database) { ... }`, and so does a class that takes anything, `Pair(app.database, 1)`.
 */
private fun keeps(
    call: KtCallExpression,
    source: Source,
    domains: Domains,
): Boolean {
    if (domains.names.wholeNameOf(source, call) == SESSIONS) return true
    val made = domains.names.calledBy(source, call) ?: return false
    return made.source != source && domains.stores.isAskedBy(made)
}
