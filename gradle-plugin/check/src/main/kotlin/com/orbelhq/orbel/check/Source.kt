package com.orbelhq.orbel.check

import io.github.detekt.psi.absolutePath
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtPackageDirective
import org.jetbrains.kotlin.psi.KtUserType
import java.nio.file.Path
import kotlin.io.path.nameWithoutExtension

/** Where the sources of a project are, and the package that all of them share. */
public data class Project(
    /** The package that no folder repeats: `shop` for `shop.users`. */
    val root: String,
    /** The folders whose packages start at the root: `src/main/kotlin`. */
    val folders: List<Folder>,
) {
    /** The rules of the layers are those of a project: the modules of Orbel have other names. */
    internal val isOrbel: Boolean = root.startsWith("com.orbelhq.orbel")
}

/** A folder of sources, and the package of the files right inside it, after the root: `database.seeds`. */
public data class Folder(
    val path: Path,
    val prefix: String = "",
    /** The tests of a layer may use what the layer may not. */
    val isTest: Boolean = false,
)

/** A name that a file uses from another package, and where. */
internal data class Reference(
    val name: String,
    val element: PsiElement,
)

/** A parsed file of a project. */
internal class Source(
    val project: Project,
    val folder: Folder,
    val file: KtFile,
) {
    val path: Path = file.absolutePath()

    /** The name of the file, without its extension: `UserService`. */
    val name: String = path.nameWithoutExtension

    val packageName: String = file.packageFqName.asString()

    /** The package after the root, in parts: `orders`, `domain`, `values`. */
    val place: List<String> = placeOf(packageName) ?: emptyList()

    /** What the file imports, what it names by its whole path, and what the language reaches without an import. */
    val references: List<Reference> by lazy { imports() + qualifiedNames() + reached() }

    fun placeOf(name: String): List<String>? =
        when {
            name == project.root -> emptyList()
            name.startsWith("${project.root}.") -> name.removePrefix("${project.root}.").split('.')
            else -> null
        }

    /** The whole name that an import gives to a name of the file. */
    fun importOf(name: String): String? = importedNames[name]

    private val importedNames by lazy {
        all<KtImportDirective>().associate { "${it.importedName}" to "${it.importedFqName}" }
    }

    fun lineOf(offset: Int): Int = file.text.substring(0, offset).count { it == '\n' } + 1

    inline fun <reified T : PsiElement> all(): Collection<T> = PsiTreeUtil.findChildrenOfType(file, T::class.java)

    private fun imports() =
        all<KtImportDirective>().mapNotNull { directive ->
            directive.importedFqName?.let { Reference(it.asString(), directive) }
        }

    private fun qualifiedNames() =
        paths().filter { reference ->
            startsWithPackage(reference.name) && !isValue(reference.element, reference.name.substringBefore('.'))
        }

    private fun paths() =
        (all<KtDotQualifiedExpression>() + all<KtUserType>())
            .filter(::isOutermost)
            .map { Reference(it.text.replace("`", "").replace(blanks, ""), it) }

    private fun reached(): List<Reference> {
        val calls = all<KtCallExpression>().filter { it.parent !is KtDotQualifiedExpression && it.calleeExpression?.text in functions }
        val named = paths().filter { platform.containsMatchIn(it.name) }.map { Reference("java.lang.${it.name}", it.element) }
        return calls.map { Reference("kotlin.io.${it.calleeExpression?.text}", it) } + named
    }

    private fun isOutermost(element: PsiElement) =
        element.parent !is KtDotQualifiedExpression && PsiTreeUtil.findFirstParent(element, true, ::isHeader) == null

    private fun isHeader(element: PsiElement) = element is KtImportDirective || element is KtPackageDirective

    private fun startsWithPackage(name: String) = placeOf(name) != null || packageStart.containsMatchIn(name)

    private companion object {
        /** A package of the platform or of a library, or any other one before the name of a class. */
        val packageStart = Regex("""^((java|javax|jakarta|kotlin|kotlinx|com|org|io)\.\w+\.\w+|([a-z]\w*\.)+[A-Z])""")

        val blanks = Regex("\\s")

        val functions = setOf("print", "println", "readln", "readlnOrNull")

        /** The process, its threads and the reflection, which `java.lang` gives to every file. */
        val platform = Regex("""^(System\.|Runtime\.|ProcessBuilder\(|Thread\.(sleep|current|of|start)|Class\.forName)""")
    }
}
