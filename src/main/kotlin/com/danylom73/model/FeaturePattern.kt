package com.danylom73.model

import java.nio.file.Path

/** A structural template derived only from the source files chosen by the user. */
data class FeaturePattern(
    val referenceFeatureName: String,
    val rootDirectoryTemplate: String,
    val placeholders: Map<String, String>,
    val files: List<PatternFile>,
)

/** A selected file whose textual fields use placeholders where a feature name was recognized. */
data class PatternFile(
    val sourcePath: Path,
    val pathTemplate: String,
    val language: String,
    val role: String?,
    val packageTemplate: String?,
    val imports: List<String>,
    val declarations: List<SourceDeclaration>,
)
