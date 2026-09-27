package com.danylom73.adapter.analysis.kotlin.pattern

import com.danylom73.adapter.analysis.kotlin.KotlinSourceAnalyzer
import org.jetbrains.kotlin.psi.*
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

internal data class ParsedSource(val path: Path, val file: KtFile, val selectedPath: Path? = null)
internal data class KotlinSymbol(val source: ParsedSource, val declaration: KtClassOrObject, val qualifiedName: String)

/** Source-level lookup only. Never guesses a symbol using a matching name in an unrelated package. */
internal class KotlinProjectIndex(
    private val projectRoot: Path,
    private val parser: KotlinSourceAnalyzer,
    initialSources: List<ParsedSource>,
) {
    private val sources = initialSources.associateBy { it.path.toAbsolutePath().normalize() }.toMutableMap()
    val contextFiles = linkedSetOf<Path>()
    private val paths by lazy {
        Files.walk(projectRoot).use { stream ->
            stream.filter { path ->
                path.toString().endsWith(".kt") && Files.isRegularFile(path, NOFOLLOW_LINKS) &&
                    projectRoot.relativize(path).none { it.toString().startsWith('.') || it.toString() in IGNORED }
            }.sorted().toList()
        }
    }

    fun allSymbols(source: ParsedSource): List<KotlinSymbol> {
        fun nested(declarations: List<KtDeclaration>, prefix: String): List<KotlinSymbol> = declarations.flatMap { declaration ->
            if (declaration !is KtClassOrObject || declaration.name == null || declaration is KtEnumEntry) emptyList()
            else {
                val fq = listOf(prefix, declaration.name!!).filter(String::isNotEmpty).joinToString(".")
                listOf(KotlinSymbol(source, declaration, fq)) + nested(declaration.declarations, fq)
            }
        }
        return nested(source.file.declarations, source.file.packageFqName.asString())
    }

    fun qualifiedName(name: String, source: ParsedSource): String {
        val clean = name.trim().removeSuffix("?")
        val first = clean.substringBefore('.')
        val explicit = source.file.importDirectives.filterNot { it.isAllUnder }.filter {
            (it.aliasName ?: it.importedFqName?.shortName()?.asString()) == first
        }
        require(explicit.size <= 1) { "ambiguous import for $name in ${source.path}" }
        explicit.singleOrNull()?.importedFqName?.asString()?.let { return it + clean.removePrefix(first) }
        BUILTINS[clean]?.let { return it }
        allSymbols(source).firstOrNull { it.qualifiedName.removePrefix(source.file.packageFqName.asString() + ".") == clean }?.let {
            return it.qualifiedName
        }
        if ('.' !in clean) {
            val nested = allSymbols(source).filter { it.declaration.name == clean }
            require(nested.size <= 1) { "ambiguous nested type $clean in ${source.path}; use a qualified type" }
            nested.singleOrNull()?.let { return it.qualifiedName }
        }
        if (first.firstOrNull()?.isLowerCase() == true && '.' in clean) return clean
        val samePackage = listOf(source.file.packageFqName.asString(), clean).filter(String::isNotEmpty).joinToString(".")
        if (find(samePackage) != null) return samePackage
        val stars = source.file.importDirectives.filter { it.isAllUnder }.mapNotNull { it.importedFqName?.asString() }
        val candidates = stars.map { "$it.$clean" }.filter { it in FRAMEWORK_TYPES || find(it) != null }
        require(candidates.size <= 1) { "ambiguous wildcard imports for $name in ${source.path}" }
        return candidates.singleOrNull() ?: BUILTINS[clean] ?: samePackage
    }

    fun resolve(name: String, source: ParsedSource): KotlinSymbol? = find(qualifiedName(name, source))

    private val checkedNames = mutableSetOf<String>()
    fun find(qualifiedName: String): KotlinSymbol? {
        fun lookup(): KotlinSymbol? {
            val found = sources.values.flatMap(::allSymbols).filter { it.qualifiedName == qualifiedName }
            require(found.size <= 1) { "ambiguous source declaration $qualifiedName (multiple source sets)" }
            return found.singleOrNull()?.also { if (it.source.selectedPath == null) contextFiles.add(it.source.path) }
        }
        if (qualifiedName in checkedNames) return lookup()
        // Ordinary class files first, then other files in the exact package (multiple declarations per file).
        val segments = qualifiedName.split('.')
        val packageName = segments.takeWhile { it.firstOrNull()?.isLowerCase() == true }.joinToString(".")
        if (packageName.startsWith("kotlin.") || packageName.startsWith("androidx.") ||
            packageName.startsWith("org.orbitmvi.") || packageName.startsWith("kotlinx.")) return lookup()
        val candidateNames = segments.filter { it.firstOrNull()?.isUpperCase() == true }.map { "$it.kt" }
        val unread = paths.filter { it.toAbsolutePath().normalize() !in sources }
        val candidates = unread.filter { it.fileName.toString() in candidateNames } +
            unread.filter { it.fileName.toString() !in candidateNames && packageDeclaration(it) == packageName }
        candidates.forEach { path ->
            val source = ParsedSource(path, parser.parse(path.fileName.toString(), Files.readString(path)))
            sources[path.toAbsolutePath().normalize()] = source
        }
        checkedNames += qualifiedName
        return lookup()
    }

    private val packages = mutableMapOf<Path, String>()
    private fun packageDeclaration(path: Path): String = packages.getOrPut(path) {
        PACKAGE.find(Files.readString(path))?.groupValues?.get(1).orEmpty()
    }

    companion object {
        private val PACKAGE = Regex("(?m)^\\s*package\\s+([A-Za-z_][A-Za-z0-9_.]*)")
        private val IGNORED = setOf("build", "test", "androidTest", "testFixtures", "generated", "node_modules")
        val FRAMEWORK_TYPES = setOf(
            "androidx.lifecycle.ViewModel", "androidx.lifecycle.SavedStateHandle", "androidx.lifecycle.LiveData",
            "androidx.lifecycle.MutableLiveData", "android.os.Parcelable", "kotlinx.parcelize.Parcelize",
            "org.orbitmvi.orbit.ContainerHost", "org.orbitmvi.orbit.Container", "org.orbitmvi.orbit.viewmodel.container",
            "androidx.compose.runtime.Composable", "androidx.compose.runtime.MutableState", "androidx.compose.runtime.State",
            "androidx.compose.runtime.mutableStateOf", "androidx.compose.ui.Modifier",
            "kotlinx.coroutines.flow.MutableStateFlow", "kotlinx.coroutines.flow.StateFlow", "kotlinx.coroutines.flow.Flow",
            "kotlinx.coroutines.flow.MutableSharedFlow", "kotlinx.coroutines.flow.SharedFlow", "kotlinx.coroutines.channels.Channel",
            "com.airbnb.mvrx.MavericksViewModel", "com.airbnb.mvrx.MavericksState",
            "cafe.adriel.voyager.core.model.StateScreenModel", "cafe.adriel.voyager.core.model.ScreenModel",
            "com.slack.circuit.runtime.presenter.Presenter", "com.slack.circuit.runtime.CircuitUiState",
        )
        val BUILTINS = listOf("Any", "Unit", "Nothing", "String", "Boolean", "Int", "Long", "Float", "Double", "Short", "Byte", "Char", "Number")
            .associateWith { "kotlin.$it" } + listOf("List", "Set", "Map", "Collection", "MutableList", "MutableSet", "MutableMap")
            .associateWith { "kotlin.collections.$it" }
    }
}
