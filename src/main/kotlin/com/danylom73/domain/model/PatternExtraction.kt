package com.danylom73.domain.model

data class ExtractionDiagnostic(
    val severity: String,
    val code: String,
    val location: String,
    val message: String,
)

data class PatternExtractionResult(
    val spec: FeatureSpec?,
    val patterns: List<String>,
    val diagnostics: List<ExtractionDiagnostic>,
    val contextFiles: List<String>,
) {
    val successful: Boolean get() = spec != null && diagnostics.none { it.severity == "error" }
}
