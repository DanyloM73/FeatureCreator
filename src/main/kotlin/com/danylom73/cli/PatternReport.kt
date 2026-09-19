package com.danylom73.cli

import com.danylom73.model.FeaturePattern
import com.danylom73.model.FeaturePreview

object PatternReport {
    fun render(pattern: FeaturePattern, preview: FeaturePreview): String = buildString {
        val previewFiles = preview.files.associateBy { it.sourcePath }
        appendLine("FEATURE PATTERN  ${pattern.referenceFeatureName}")
        appendLine("New feature  ${preview.name}")
        appendLine("Selected files  ${pattern.files.size}")
        appendLine("Root directory  ${pattern.rootDirectoryTemplate}/ → ${preview.directory}/")
        appendLine()
        appendLine("NAME PLACEHOLDERS")
        appendLine("─────────────────")
        pattern.placeholders.forEach { (placeholder, example) ->
            appendLine("  $placeholder = $example")
        }

        appendLine()
        appendLine("TEMPLATE FILES")
        appendLine("──────────────")
        pattern.files.forEachIndexed { index, file ->
            val target = previewFiles.getValue(file.sourcePath)
            if (index > 0) appendLine()
            appendLine("${index + 1}. ${pattern.rootDirectoryTemplate}/${file.pathTemplate}")
            appendLine("   From    ${file.sourcePath}")
            appendLine("   Target  ${target.path}")
            appendLine("   ${file.language} · ${file.role ?: "Unclassified"}")
            file.packageTemplate?.let { appendLine("   Package  $it → ${target.packageName}") }
            if (target.declarations.isNotEmpty()) {
                appendLine("   Target declarations (${target.declarations.size})")
                target.declarations.forEach { appendDeclaration(it, depth = 2) }
            }
            if (target.imports.isNotEmpty()) {
                appendLine("   Target imports (${target.imports.size})")
                target.imports.forEach { appendLine("     • $it") }
            }
        }

        appendLine()
        append("Pattern preview only. Referenced types may require other files. No files were written.")
    }
}
