package com.orbelhq.orbel.check

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtCallableDeclaration
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtUserType

/** Whether a name stands for a value where it is written: with a parameter `app`, `app.database` is no package. */
internal fun isValue(
    element: PsiElement,
    name: String,
): Boolean =
    element !is KtUserType && generateSequence(element.parent) { it.parent }.any { scope -> valuesOf(scope).any { it.name == name } }

/** The values that a part of the code gives to what is inside it. */
private fun valuesOf(scope: PsiElement): List<KtNamedDeclaration> {
    val own = PsiTreeUtil.getChildrenOfTypeAsList(scope, KtProperty::class.java)
    return own +
        when (scope) {
            is KtNamedFunction, is KtFunctionLiteral -> (scope as KtCallableDeclaration).valueParameters
            is KtClassOrObject -> scope.primaryConstructorParameters + scope.declarations.filterIsInstance<KtProperty>()
            else -> PsiTreeUtil.getChildrenOfTypeAsList(scope, KtParameter::class.java)
        }
}
