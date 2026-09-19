package com.danylom73.model

import java.nio.file.Path

/** The selected pattern with placeholders filled for one proposed feature name. */
data class FeaturePreview(
    val name: String,
    val directory: String,
    val files: List<PreviewFile>,
)

data class PreviewFile(
    val sourcePath: Path,
    val path: String,
    val language: String,
    val role: String?,
    val packageName: String?,
    val imports: List<String>,
    val declarations: List<SourceDeclaration>,
)
