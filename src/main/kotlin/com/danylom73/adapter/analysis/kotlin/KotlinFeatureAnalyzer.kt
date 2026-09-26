package com.danylom73.adapter.analysis.kotlin

import com.danylom73.domain.model.CURRENT_SPEC_VERSION
import com.danylom73.domain.model.FEATURE_NAME_VARIABLE_TYPE
import com.danylom73.domain.model.FEATURE_SPEC_KIND
import com.danylom73.domain.model.FeatureOutput
import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.FeatureSpecFile
import com.danylom73.domain.model.FeatureSpecSource
import com.danylom73.domain.model.FeatureVariable
import com.danylom73.domain.model.ReferenceFeatureStructure
import com.danylom73.domain.port.FeatureAnalyzer
import com.danylom73.domain.service.FeatureSpecValidator
import java.nio.file.Path

class KotlinFeatureAnalyzer(
    private val validator: FeatureSpecValidator = FeatureSpecValidator(),
) : FeatureAnalyzer {
    override fun analyze(structure: ReferenceFeatureStructure, selectedPaths: Collection<Path>): FeatureSpec {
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
            "cannot create a spec from files with syntax errors: ${invalid.joinToString { it.relativePath.toString() }}"
        }

        val names = ReferenceNameTemplate(structure.name)
        val spec = FeatureSpec(
            version = CURRENT_SPEC_VERSION,
            kind = FEATURE_SPEC_KIND,
            source = FeatureSpecSource(structure.name),
            variables = linkedMapOf(
                "featureName" to FeatureVariable(type = FEATURE_NAME_VARIABLE_TYPE),
            ),
            output = FeatureOutput(root = names.replace(structure.name)),
            files = selected.map { file ->
                FeatureSpecFile(
                    sourcePath = file.relativePath.joinToString("/") { it.toString() },
                    path = names.replace(file.relativePath.joinToString("/") { it.toString() }),
                    language = file.language.lowercase(),
                    role = file.role,
                    content = names.replaceCode(file.sourceContent),
                )
            },
        )
        validator.validate(spec)
        return spec
    }
}

private class ReferenceNameTemplate(referenceName: String) {
    private val words = referenceName
        .split(Regex("(?<=[a-z0-9])(?=[A-Z])|[^A-Za-z0-9]+"))
        .filter { it.isNotEmpty() }
        .map(String::lowercase)

    init {
        require(words.isNotEmpty()) { "cannot derive a name template from reference feature '$referenceName'" }
    }

    private val pascal = words.joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }
    private val camel = pascal.replaceFirstChar(Char::lowercaseChar)
    private val snake = words.joinToString("_")
    private val kebab = words.joinToString("-")
    private val upperSnake = snake.uppercase()

    private val sourceNames = listOf(pascal, camel, snake, kebab, upperSnake)
        .distinct()
        .sortedByDescending(String::length)
    private val regex = Regex(
        "(?:(?<![A-Za-z0-9])(?:${sourceNames.joinToString("|") { Regex.escape(it) }})" +
            "|(?<=[a-z])${Regex.escape(pascal)})(?=\$|[^A-Za-z0-9]|[A-Z])",
    )

    fun replace(text: String): String = replace(text, preserveLiterals = false)

    fun replaceCode(text: String): String = replace(text, preserveLiterals = true)

    private fun replace(text: String, preserveLiterals: Boolean): String {
        val quoted = if (preserveLiterals) quotedPositions(text) else null
        return regex.replace(text) { match ->
            if (quoted?.get(match.range.first) == true) return@replace match.value
            val before = text.getOrNull(match.range.first - 1)
            val after = text.getOrNull(match.range.last + 1)
            when (match.value) {
                pascal -> "{{ featureName.pascal }}"
                upperSnake -> "{{ featureName.upperSnake }}"
                camel if (camel == snake || camel == kebab) -> when {
                    before == '_' || after == '_' -> "{{ featureName.snake }}"
                    before == '-' || after == '-' -> "{{ featureName.kebab }}"
                    else -> "{{ featureName.camel }}"
                }
                snake -> "{{ featureName.snake }}"
                kebab -> "{{ featureName.kebab }}"
                camel -> "{{ featureName.camel }}"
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
