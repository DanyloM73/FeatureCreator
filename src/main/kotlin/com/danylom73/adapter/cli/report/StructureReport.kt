package com.danylom73.adapter.cli.report

import com.danylom73.domain.model.FeatureFile
import com.danylom73.domain.model.ReferenceFeatureStructure

object StructureReport {
    fun render(structure: ReferenceFeatureStructure): String = buildString {
        val files = structure.files
        appendLine("REFERENCE FEATURE  ${structure.name}")
        appendLine("Project   ${structure.projectRoot}")
        appendLine("Location  ${structure.projectRoot.relativize(structure.featureRoot)}")
        appendLine("Files     ${files.size} ${if (files.size == 1) "file" else "files"} · ${summarizeLanguages(files)}")
        appendLine("Roles     ${summarizeRoles(files)}")
        appendLine()
        appendLine("FILE TREE")
        appendLine("─────────")
        appendTree(structure)
        appendLine()
        appendLine("FILE DETAILS")
        appendLine("────────────")
        files.forEachIndexed { index, file ->
            if (index > 0) appendLine()
            appendLine("${index + 1}. ${file.relativePath}")
            appendLine("   ${file.language} · ${file.role ?: "Unclassified"} · ${file.sizeBytes} B")
            file.packageName?.let { appendLine("   Package  $it") }
            if (file.declarations.isNotEmpty()) {
                appendLine("   Declarations (${file.declarations.size})")
                file.declarations.forEach { appendDeclaration(it, depth = 2) }
            }
            if (file.imports.isNotEmpty()) {
                appendLine("   Imports (${file.imports.size})")
                file.imports.forEach { appendLine("     • $it") }
            }
            if (file.syntaxErrors.isNotEmpty()) {
                appendLine("   Syntax errors (${file.syntaxErrors.size})")
                file.syntaxErrors.forEach { appendLine("     • $it") }
            }
        }
    }

    private fun summarizeLanguages(files: List<FeatureFile>): String =
        files.groupingBy { it.language }.eachCount().entries.sortedBy { it.key }
            .joinToString(" · ") { "${it.value} ${it.key}" }

    private fun summarizeRoles(files: List<FeatureFile>): String =
        files.groupingBy { it.role ?: "Unclassified" }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .joinToString(" · ") { "${it.key} ${it.value}" }

    private fun StringBuilder.appendTree(structure: ReferenceFeatureStructure) {
        val root = TreeNode(structure.name)
        for (file in structure.files) {
            var current = root
            for (part in file.relativePath) {
                current = current.children.getOrPut(part.toString()) { TreeNode(part.toString()) }
            }
            current.file = file
        }
        appendLine("${root.name}/")
        appendChildren(root, "")
    }

    private fun StringBuilder.appendChildren(parent: TreeNode, prefix: String) {
        val children = parent.children.values.sortedWith(
            compareBy<TreeNode> { it.file != null }.thenBy { it.name.lowercase() }.thenBy { it.name },
        )
        children.forEachIndexed { index, child ->
            val last = index == children.lastIndex
            val marker = if (last) "└── " else "├── "
            val label = if (child.file == null) "${child.name}/" else child.name + child.file?.role?.let { "  · $it" }.orEmpty()
            appendLine("$prefix$marker$label")
            appendChildren(child, prefix + if (last) "    " else "│   ")
        }
    }

    private class TreeNode(val name: String) {
        val children = mutableMapOf<String, TreeNode>()
        var file: FeatureFile? = null
    }
}
