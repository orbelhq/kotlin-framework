package com.orbelhq.orbel.check

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression
import org.jetbrains.kotlin.psi.KtClassLikeDeclaration
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtPackageDirective
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtUserType

private val blanks = Regex("""[\s`]""")

/** What a file declares outside any class. */
internal class Declared(
    val source: Source,
    val element: KtNamedDeclaration,
) {
    val isPrivate: Boolean = element.hasModifier(KtTokens.PRIVATE_KEYWORD)
    val isExtension: Boolean = (element as? KtCallableDeclaration)?.receiverTypeReference != null
}

/** Finds what a name means: the files of a package see each other without an import. */
internal class Names(
    sources: List<Source>,
) {
    val all: List<Declared> =
        sources.flatMap { source ->
            source.file.declarations
                .filterIsInstance<KtNamedDeclaration>()
                .map { Declared(source, it) }
        }

    private val byName = all.groupBy { "${it.source.packageName}.${it.element.name}" }

    /** What a whole name is, or what it is inside: `shop.users.User.Status` is in `shop.users.User`. */
    fun whole(name: String): Declared? =
        generateSequence(name) { it.substringBeforeLast('.', "") }
            .takeWhile(String::isNotEmpty)
            .firstNotNullOfOrNull { byName[it] }
            ?.find { !it.isPrivate }

    /** The declaration of a whole name and no other, inside a class too: `shop.users.User.Status`. */
    fun exactly(name: String): Declared? {
        val outer = whole(name) ?: return null
        val inner = name.removePrefix("${outer.source.packageName}.${outer.element.name}").split('.').drop(1)
        return inner
            .fold(outer.element as KtNamedDeclaration?) { element, part ->
                (element as? KtClassOrObject)?.declarations?.filterIsInstance<KtClassOrObject>()?.find { it.name == part }
            }?.let { Declared(outer.source, it) }
    }

    /** What a call makes or runs, or null when it is the method of a value. */
    fun calledBy(
        source: Source,
        call: KtCallExpression,
    ): Declared? {
        val whole = wholeNameOf(source, call)
        return if (whole == null) (call.calleeExpression as? KtNameReferenceExpression)?.let { of(source, it) } else exactly(whole)
    }

    /** The whole name of what is called, that the call or an import writes. A name alone may be of the package of the file. */
    fun wholeNameOf(
        source: Source,
        call: KtCallExpression,
    ): String? {
        val name = call.calleeExpression?.text.orEmpty()
        val qualified = (call.parent as? KtQualifiedExpression)?.takeIf { it.selectorExpression == call }
        val owner = qualified?.receiverExpression?.text?.replace(blanks, "") ?: return source.importOf(name)
        val first = owner.substringBefore('.')
        val start = if (isValue(call, first)) "" else startOf(source, first)
        return "$start${owner.removePrefix(first)}.$name"
    }

    /** What a whole name starts with: a class of the package, one that the file imports, or a package. */
    private fun startOf(
        source: Source,
        first: String,
    ): String = "${source.packageName}.$first".takeIf { exactly(it) != null } ?: source.importOf(first) ?: first

    /** What another file of the package gives to a name, unless the file gives it another meaning. */
    fun beside(
        source: Source,
        name: KtNameReferenceExpression,
    ): Declared? = if (isInHeader(name) || means(source, name)) null else near(source, name).find { it.source != source && !it.isPrivate }

    /** What a name is, wherever it is declared. */
    fun of(
        source: Source,
        name: KtNameReferenceExpression,
    ): Declared? =
        source.importOf(name.getReferencedName())?.let(::whole) ?: near(source, name).find { it.source == source } ?: beside(source, name)

    /** What any file of the package calls by this name. A name after a value or a type is that of an extension. */
    private fun near(
        source: Source,
        name: KtNameReferenceExpression,
    ): List<Declared> = byName["${source.packageName}.${name.getReferencedName()}"].orEmpty().filter { it.isExtension || !isMember(name) }

    fun inside(element: PsiElement): Collection<KtNameReferenceExpression> =
        PsiTreeUtil.findChildrenOfType(element, KtNameReferenceExpression::class.java)
}

/** Whether the file gives the name another meaning. A value never hides the function of a type: `user.toResponse()`. */
private fun means(
    source: Source,
    name: KtNameReferenceExpression,
): Boolean {
    val text = name.getReferencedName()
    val isDeclared = source.importOf(text) != null || source.all<KtNamedFunction>().any { it.name == text }
    return isDeclared || (!isMember(name) && isOwnName(source, name))
}

private fun isOwnName(
    source: Source,
    name: KtNameReferenceExpression,
): Boolean {
    val text = name.getReferencedName()
    return source.all<KtClassLikeDeclaration>().any { it.name == text } || isValue(name, text)
}

/** Whether the name follows a value or a type: `user.toResponse()`, `User::toResponse`. */
private fun isMember(name: KtNameReferenceExpression): Boolean {
    val whole = (name.parent as? KtCallExpression)?.takeIf { it.calleeExpression == name } ?: name
    return when (val parent = whole.parent) {
        is KtQualifiedExpression -> parent.selectorExpression == whole
        is KtCallableReferenceExpression -> parent.callableReference == whole && parent.receiverExpression != null
        is KtUserType -> parent.qualifier != null
        else -> false
    }
}

internal fun isInHeader(name: PsiElement): Boolean =
    PsiTreeUtil.getParentOfType(name, KtImportDirective::class.java, KtPackageDirective::class.java) != null
