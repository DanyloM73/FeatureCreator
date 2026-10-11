package com.danylom73.domain.model

const val DEFAULT_MIN_SUPPORT = 0.5

data class ExtractionOptions(
    val minSupport: Double = DEFAULT_MIN_SUPPORT,
)

data class ReferenceSummary(
    val id: String,
    val stems: List<String>,
    val files: Int,
    val included: Boolean = true,
)

data class FileSupport(
    val path: String,
    val support: Int,
    val kept: Boolean,
)

enum class FindingKind {
    SLOT,
    DROPPED,
    REMOVED_BY_REFERENCE,
    REQUIREMENT,
    WARNING,
    ERROR,
}

data class ExtractionFinding(
    val kind: FindingKind,
    val location: String,
    val message: String,
)

data class TemplateExtraction(
    val spec: FeatureSpec?,
    val requiredSupport: Int,
    val references: List<ReferenceSummary>,
    val files: List<FileSupport>,
    val findings: List<ExtractionFinding>,
) {
    val successful: Boolean get() = spec != null && findings.none { it.kind == FindingKind.ERROR }
}
