package com.danylom73.adapter.cli.report

import com.danylom73.domain.model.PatternExtractionResult

object ExtractionReport {
    fun render(result: PatternExtractionResult): String = buildString {
        appendLine("STATIC PATTERN EXTRACTION")
        appendLine("Profiles: ${result.patterns.joinToString().ifEmpty { "none" }}")
        appendLine("Result: ${if (result.successful) "v2 skeleton ready for review" else "no template written; resolve the errors below"}")
        if (result.contextFiles.isNotEmpty()) {
            appendLine("Context sources (read only):")
            result.contextFiles.forEach { appendLine("  $it") }
        }
        result.diagnostics.forEach { diagnostic ->
            appendLine("${diagnostic.severity.uppercase()} [${diagnostic.code}] ${diagnostic.location}")
            appendLine("  ${diagnostic.message}")
        }
        appendLine("Scope: source profiles and syntax checks, not whole-project type resolution or an Android build.")
    }.trimEnd()
}
