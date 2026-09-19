package com.danylom73.cli

import com.danylom73.model.FeatureFile
import com.danylom73.model.ReferenceFeatureStructure

object StructureReport {
    fun render(structure: ReferenceFeatureStructure): String = buildString {
        val files = structure.files
        appendLine("REFERENCE FEATURE  ${structure.name}")
        appendLine("Project   ${structure.projectRoot}")
        appendLine("Location  ${structure.projectRoot.relativize(structure.featureRoot)}")
        appendLine("Files     ${files.size} ${fileWord(files.size)} · ${summarizeLanguages(files)}")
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

        appendLine()
        append("Roles come from the analysis profile. Source syntax is parsed without resolving project dependencies.")
    }

    private fun summarizeLanguages(files: List<FeatureFile>): String =
        files.groupingBy { it.language }.eachCount().entries
            .sortedBy { it.key }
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
                val name = part.toString()
                current = current.children.getOrPut(name) { TreeNode(name) }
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
            val label = if (child.file == null) {
                "${child.name}/"
            } else {
                val role = child.file?.role?.let { "  · $it" }.orEmpty()
                child.name + role
            }
            appendLine("$prefix$marker$label")
            appendChildren(child, prefix + if (last) "    " else "│   ")
        }
    }

    private fun fileWord(count: Int) = if (count == 1) "file" else "files"

    private class TreeNode(val name: String) {
        val children = mutableMapOf<String, TreeNode>()
        var file: FeatureFile? = null
    }
}
