package com.danylom73.analysis

import com.danylom73.model.FeaturePattern
import com.danylom73.model.PatternFile
import com.danylom73.model.ReferenceFeatureStructure
import com.danylom73.model.SourceDeclaration
import java.nio.file.Path

class FeaturePatternBuilder {
    fun build(structure: ReferenceFeatureStructure, selectedPaths: Collection<Path>): FeaturePattern {
        require(selectedPaths.isNotEmpty()) { "select at least one source file" }
        val availablePaths = structure.files.map { it.relativePath }.toSet()
        val unknownPaths = selectedPaths.filterNot { it in availablePaths }
        require(unknownPaths.isEmpty()) {
            "files do not belong to the analyzed feature: ${unknownPaths.joinToString()}"
        }

        val selectedPathSet = selectedPaths.toSet()
        val selected = structure.files.filter { it.relativePath in selectedPathSet }
        val invalid = selected.filter { it.syntaxErrors.isNotEmpty() }
        require(invalid.isEmpty()) {
            "cannot create a pattern from files with syntax errors: ${invalid.joinToString { it.relativePath.toString() }}"
        }

        val names = FeatureNameTemplate(structure.name)
        return FeaturePattern(
            referenceFeatureName = structure.name,
            rootDirectoryTemplate = names.replace(structure.name),
            placeholders = names.placeholders,
            files = selected.map { file ->
                PatternFile(
                    sourcePath = file.relativePath,
                    pathTemplate = names.replace(file.relativePath.joinToString("/") { it.toString() }),
                    language = file.language,
                    role = file.role,
                    packageTemplate = file.packageName?.let(names::replace),
                    imports = file.imports.map(names::replaceCode),
                    declarations = file.declarations.map(names::replaceDeclaration),
                )
            },
        )
    }
}

private class FeatureNameTemplate(referenceName: String) {
    private val words = referenceName
        .split(Regex("(?<=[a-z0-9])(?=[A-Z])|[^A-Za-z0-9]+"))
        .filter { it.isNotEmpty() }
        .map(String::lowercase)

    init {
        require(words.isNotEmpty()) { "cannot derive a name pattern from reference feature '$referenceName'" }
    }

    private val pascal = words.joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }
    private val camel = pascal.replaceFirstChar(Char::lowercaseChar)
    private val snake = words.joinToString("_")
    private val kebab = words.joinToString("-")
    private val upperSnake = snake.uppercase()

    val placeholders: Map<String, String> = linkedMapOf(
        "{FeatureName}" to pascal,
        "{featureName}" to camel,
        "{feature_name}" to snake,
        "{feature-name}" to kebab,
        "{FEATURE_NAME}" to upperSnake,
    )

    private val sourceNames = listOf(pascal, camel, snake, kebab, upperSnake)
        .distinct()
        .sortedByDescending(String::length)
    private val regex = Regex(
        "(?:(?<![A-Za-z0-9])(?:${sourceNames.joinToString("|") { Regex.escape(it) }})" +
            "|(?<=[a-z])${Regex.escape(pascal)})(?=\$|[^A-Za-z0-9]|[A-Z])",
    )

    fun replace(text: String): String = replace(text, preserveLiterals = false)

    fun replaceCode(text: String): String = replace(text, preserveLiterals = true)

    fun replaceDeclaration(declaration: SourceDeclaration): SourceDeclaration = declaration.copy(
        name = replaceCode(declaration.name),
        annotations = declaration.annotations.map(::replaceCode),
        constructorAnnotations = declaration.constructorAnnotations.map(::replaceCode),
        typeParameters = declaration.typeParameters?.let(::replaceCode),
        receiverType = declaration.receiverType?.let(::replaceCode),
        parameters = declaration.parameters.map(::replaceCode),
        supertypes = declaration.supertypes.map(::replaceCode),
        type = declaration.type?.let(::replaceCode),
        members = declaration.members.map(::replaceDeclaration),
    )

    private fun replace(text: String, preserveLiterals: Boolean): String {
        val quoted = if (preserveLiterals) quotedPositions(text) else null
        return regex.replace(text) { match ->
            if (quoted?.get(match.range.first) == true) return@replace match.value
            val before = text.getOrNull(match.range.first - 1)
            val after = text.getOrNull(match.range.last + 1)
            when {
                match.value == pascal -> "{FeatureName}"
                match.value == upperSnake -> "{FEATURE_NAME}"
                match.value == camel && (camel == snake || camel == kebab) -> when {
                    before == '_' || after == '_' -> "{feature_name}"
                    before == '-' || after == '-' -> "{feature-name}"
                    else -> "{featureName}"
                }
                match.value == snake -> "{feature_name}"
                match.value == kebab -> "{feature-name}"
                match.value == camel -> "{featureName}"
                else -> match.value
            }
        }
    }

    private fun quotedPositions(text: String): BooleanArray {
        val quoted = BooleanArray(text.length)
        var index = 0
        while (index < text.length) {
            val triple = text.startsWith("\"\"\"", index)
            val quote = text[index]
            if (!triple && quote != '"' && quote != '\'') {
                index++
                continue
            }
            val start = index
            index += if (triple) 3 else 1
            while (index < text.length) {
                if (triple && text.startsWith("\"\"\"", index)) {
                    index += 3
                    break
                }
                if (!triple && text[index] == '\\') {
                    index += 2
                    continue
                }
                if (!triple && text[index] == quote) {
                    index++
                    break
                }
                index++
            }
            for (position in start until index.coerceAtMost(text.length)) quoted[position] = true
        }
        return quoted
    }
}
