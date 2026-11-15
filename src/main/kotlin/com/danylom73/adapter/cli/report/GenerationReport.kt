package com.danylom73.adapter.cli.report

import com.danylom73.domain.model.GenerationPlan

object GenerationReport {
    fun summary(plan: GenerationPlan): String = buildString {
        appendHeader(plan)
        plan.files.forEachIndexed { index, file -> appendLine("${index + 1}. ${plan.rootDirectory}/${file.path}") }
    }.trimEnd()

    private fun StringBuilder.appendHeader(plan: GenerationPlan) {
        appendLine("GENERATION PLAN")
        appendLine("Root   ${plan.rootDirectory}/")
        appendLine("Files  ${plan.files.size}")
        plan.variables.forEach { (name, value) -> appendLine("$name  $value") }
        appendLine()
    }

    fun render(plan: GenerationPlan): String = buildString {
        appendHeader(plan)
        plan.files.forEachIndexed { index, file ->
            appendLine("${index + 1}. ${plan.rootDirectory}/${file.path}")
            appendLine()
            appendLine(file.content.trimEnd())
            appendLine()
        }
    }.trimEnd()
}
