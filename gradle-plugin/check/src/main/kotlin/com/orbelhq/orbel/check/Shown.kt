package com.orbelhq.orbel.check

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtConstantExpression
import org.jetbrains.kotlin.psi.KtFunction
import org.jetbrains.kotlin.psi.KtFunctionType
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectLiteralExpression
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtStringTemplateExpression
import org.jetbrains.kotlin.psi.KtTypeAlias

/** What may hold the tables, or the application, and that a controller calls. It sees no other file that leads to them. */
private val holders = setOf(Role.SERVICE, Role.MIDDLEWARE)

/** What a file shows of the tables that it holds: by a type that names them, or without a type that says what it is. */
internal fun shownBy(
    source: Source,
    domains: Domains,
): List<Finding> {
    if (domains.role(source) !in holders) return emptyList()
    val shown = source.all<KtNamedDeclaration>().filter(::isShown)
    val given = shown.filter { declaration -> typesOf(declaration).any { domains.stores.isNamedIn(source, it) } }
    val untyped = if (domains.stores.isNamedIn(source, source.file)) shown.filter(::isUntyped) else emptyList()
    return given.map { source.finding(it, GIVEN) } + untyped.map { source.finding(it, UNTYPED) }
}

private fun isShown(declaration: KtNamedDeclaration): Boolean {
    val around = generateSequence<PsiElement>(declaration) { it.parent }
    val isHidden = around.any { it is KtNamedDeclaration && it.hasModifier(KtTokens.PRIVATE_KEYWORD) }
    return !isHidden && around.drop(1).none { isBody(it, declaration) }
}

/** Whether what is inside it is its own, and seen by no one else. */
private fun isBody(
    around: PsiElement,
    declaration: KtNamedDeclaration,
): Boolean =
    when (around) {
        is KtObjectLiteralExpression, is KtProperty -> true
        is KtFunction -> !isOwnParameter(declaration, around)
        else -> false
    }

/** `class Page(val rows: Rows)`: the property is a parameter of the constructor. */
private fun isOwnParameter(
    declaration: KtNamedDeclaration,
    function: KtFunction,
) = declaration is KtParameter && declaration.hasValOrVar() && function.valueParameters.any { it == declaration }

/** The types by which a declaration gives something: its own, and those that a function gives to the code it receives. */
private fun typesOf(declaration: KtNamedDeclaration): List<PsiElement> =
    when (declaration) {
        is KtParameter -> listOfNotNull(declaration.typeReference)
        is KtProperty -> listOfNotNull(declaration.typeReference)
        is KtTypeAlias -> listOfNotNull(declaration.getTypeReference())
        is KtNamedFunction -> listOfNotNull(declaration.typeReference) + declaration.valueParameters.flatMap(::givenTo)
        is KtClassOrObject -> declaration.superTypeListEntries.mapNotNull { it.typeReference }
        else -> emptyList()
    }

private fun givenTo(parameter: KtParameter): Collection<PsiElement> =
    PsiTreeUtil.findChildrenOfType(parameter.typeReference, KtFunctionType::class.java)

private fun isUntyped(declaration: KtNamedDeclaration): Boolean =
    when (declaration) {
        is KtNamedFunction -> declaration.typeReference == null && !declaration.hasBlockBody() && declaration.hasBody()
        is KtProperty -> declaration.typeReference == null && !isLiteral(declaration)
        else -> false
    }

private fun isLiteral(property: KtProperty) =
    property.initializer is KtConstantExpression || property.initializer is KtStringTemplateExpression

private const val GIVEN = "make this private: who reads it would reach the tables."

private const val UNTYPED = "write the type of this, or make it private: a file that holds tables says what it gives."
