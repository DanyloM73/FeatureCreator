package com.danylom73.adapter.cli

import com.danylom73.domain.model.ReferenceFeatureStructure
import java.nio.file.Path

object FileSelection {
    private val RANGE = Regex("(\\d+)\\s*-\\s*(\\d+)")

    fun choices(structure: ReferenceFeatureStructure): String = buildString {
        appendLine("SELECT FILES")
        appendLine("────────────")
        structure.files.forEachIndexed { index, file ->
            appendLine("  ${index + 1}. ${file.relativePath}  · ${file.role ?: "Unclassified"}")
        }
    }.trimEnd()

    fun resolve(structure: ReferenceFeatureStructure, input: String): List<Path> {
        if (input.trim() == "all") return structure.files.map { it.relativePath }
        val tokens = input.split(',').map(String::trim)
        require(tokens.isNotEmpty() && tokens.all(String::isNotEmpty)) {
            "select one or more files by number or relative path"
        }

        val selected = mutableSetOf<Path>()
        for (token in tokens) {
            val range = RANGE.matchEntire(token)
            when {
                range != null -> {
                    val first = range.groupValues[1].toIntOrNull()
                    val last = range.groupValues[2].toIntOrNull()
                    require(first != null && last != null && first <= last) { "invalid file range: $token" }
                    for (number in first..last) selected.add(fileAt(structure, number))
                }
                token.all(Char::isDigit) -> {
                    val number = token.toIntOrNull()
                    require(number != null) { "invalid file number: $token" }
                    selected.add(fileAt(structure, number))
                }
                else -> {
                    val file = structure.files.find { it.relativePath.joinToString("/") == token }
                    require(file != null) { "file is not in the analyzed feature: $token" }
                    selected.add(file.relativePath)
                }
            }
        }
        return structure.files.map { it.relativePath }.filter { it in selected }
    }

    private fun fileAt(structure: ReferenceFeatureStructure, number: Int): Path {
        require(number in 1..structure.files.size) {
            "file number $number is outside the available range 1..${structure.files.size}"
        }
        return structure.files[number - 1].relativePath
    }
}
