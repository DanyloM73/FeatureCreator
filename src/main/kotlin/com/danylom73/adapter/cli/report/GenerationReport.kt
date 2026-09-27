package com.danylom73.adapter.cli.report

import com.danylom73.domain.model.GenerationPlan

object GenerationReport {
    fun render(plan: GenerationPlan): String = buildString {
        appendLine("GENERATION PLAN")
        appendLine("Root   ${plan.rootDirectory}/")
        appendLine("Files  ${plan.files.size}")
        plan.variables.forEach { (name, value) -> appendLine("$name  $value") }
        appendLine()
        plan.files.forEachIndexed { index, file ->
            appendLine("${index + 1}. ${plan.rootDirectory}/${file.path}  · ${file.language} · ${file.role ?: "Unclassified"}")
            appendLine()
            appendLine(file.content.trimEnd())
            appendLine()
        }
    }.trimEnd()
}
