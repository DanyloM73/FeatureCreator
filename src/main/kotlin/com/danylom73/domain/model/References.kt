package com.danylom73.domain.model

import java.nio.file.Path

enum class FeatureSelection { AUTOMATIC, EXPLICIT }

data class ReferenceSourceFile(
    val relativePath: String,
    val content: String,
)

data class ReferenceFeature(
    val id: String,
    val directory: Path,
    val files: List<ReferenceSourceFile>,
) {
    val folderName: String get() = id.substringAfterLast('/')
}

data class ReferenceSet(
    val projectRoot: Path,
    val featuresRoot: Path,
    val selection: FeatureSelection,
    val features: List<ReferenceFeature>,
)
