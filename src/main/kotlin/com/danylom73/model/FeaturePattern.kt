package com.danylom73.model

import java.nio.file.Path

data class FeaturePattern(
    val referenceFeatureName: String,
    val rootDirectoryTemplate: String,
    val placeholders: Map<String, String>,
    val files: List<PatternFile>,
)

data class PatternFile(
    val sourcePath: Path,
    val pathTemplate: String,
    val language: String,
    val role: String?,
    val packageTemplate: String?,
    val imports: List<String>,
    val declarations: List<SourceDeclaration>,
)
