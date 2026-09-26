package com.danylom73.domain.model

data class GenerationPlan(
    val rootDirectory: String,
    val variables: Map<String, String>,
    val files: List<GeneratedFile>,
)

data class GeneratedFile(
    val path: String,
    val language: String,
    val role: String?,
    val content: String,
)

data class WriteResult(
    val rootDirectory: String,
    val filesWritten: Int,
)
