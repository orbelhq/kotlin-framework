package com.orbelhq.orbel.check

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtClassOrObject

/**
 * What leads to the tables: what names the storage or the application, and what uses it, through any number of files. The files
 * whose name says a role stop the chain: a service is what the others call instead of the tables.
 */
internal class Stores(
    private val names: Names,
    private val isFree: (Source) -> Boolean,
) {
    private val found: Set<Declared> = follow(names.all.filter { isFree(it.source) && namesStorage(it.source, it.element) }.toSet())

    operator fun contains(declared: Declared): Boolean = declared in found

    /** Whether a part of a file names the storage, the application or what leads to them. */
    fun isNamedIn(
        source: Source,
        element: PsiElement,
    ): Boolean = namesStorage(source, element) || uses(source, element) { it in this }

    /** Whether a part of a file names the storage or the application themselves. */
    fun namesStorage(
        source: Source,
        element: PsiElement,
    ): Boolean {
        val isWritten = source.references.any { isIn(it.name, storage + APPLICATION) && PsiTreeUtil.isAncestor(element, it.element, false) }
        return isWritten || names.inside(element).any { isIn(source.importOf(it.getReferencedName()).orEmpty(), storage + APPLICATION) }
    }

    /** Whether it is a class that names the storage, such as in its constructor. */
    fun isAskedBy(declared: Declared): Boolean = declared.element is KtClassOrObject && namesStorage(declared.source, declared.element)

    private tailrec fun follow(known: Set<Declared>): Set<Declared> {
        val next =
            names.all.filter {
                it !in known && isFree(it.source) &&
                    uses(it.source, it.element) { used -> used in known }
            }
        return if (next.isEmpty()) known else follow(known + next)
    }

    private fun uses(
        source: Source,
        element: PsiElement,
        isKnown: (Declared) -> Boolean,
    ): Boolean {
        val written =
            source.references
                .filter {
                    PsiTreeUtil.isAncestor(
                        element,
                        it.element,
                        false,
                    )
                }.mapNotNull { names.whole(pathOf(it.name)) }
        return written.any(isKnown) || names.inside(element).any { name -> names.of(source, name)?.let(isKnown) == true }
    }
}

private val identifiers = Regex("""^\w+(\.\w+)*""")

/** The names that a reference starts with, without its calls: `shop.c.C` of `shop.c.C()`. */
internal fun pathOf(name: String): String = identifiers.find(name)?.value.orEmpty()
