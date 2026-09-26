package com.danylom73.domain.model

import java.nio.file.Path

data class SourceDeclaration(
    val kind: String,
    val name: String,
    val modifiers: List<String> = emptyList(),
    val annotations: List<String> = emptyList(),
    val constructorAnnotations: List<String> = emptyList(),
    val typeParameters: String? = null,
    val receiverType: String? = null,
    val parameters: List<String> = emptyList(),
    val supertypes: List<String> = emptyList(),
    val type: String? = null,
    val members: List<SourceDeclaration> = emptyList(),
)

data class FeatureFile(
    val relativePath: Path,
    val language: String,
    val sizeBytes: Long,
    val packageName: String?,
    val role: String?,
    val sourceContent: String,
    val imports: List<String> = emptyList(),
    val declarations: List<SourceDeclaration> = emptyList(),
    val syntaxErrors: List<String> = emptyList(),
)

data class ReferenceFeatureStructure(
    val projectRoot: Path,
    val featuresRoot: Path,
    val featureRoot: Path,
    val name: String,
    val files: List<FeatureFile>,
)

data class SourceFileStructure(
    val packageName: String?,
    val imports: List<String>,
    val declarations: List<SourceDeclaration>,
    val syntaxErrors: List<String>,
)
