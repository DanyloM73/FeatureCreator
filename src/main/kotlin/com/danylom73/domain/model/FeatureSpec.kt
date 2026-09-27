package com.danylom73.domain.model

const val LEGACY_SPEC_VERSION = 1
const val CURRENT_SPEC_VERSION = 2
const val FEATURE_SPEC_KIND = "feature"
const val FEATURE_NAME_VARIABLE_TYPE = "feature-name"
const val STRING_VARIABLE_TYPE = "string"

data class FeatureSpec(
    val version: Int,
    val kind: String,
    val source: FeatureSpecSource,
    val variables: Map<String, FeatureVariable>,
    val output: FeatureOutput,
    val files: List<FeatureSpecFile>,
)

data class FeatureSpecSource(
    val name: String,
)

data class FeatureVariable(
    val type: String,
    val required: Boolean = true,
)

data class FeatureOutput(
    val root: String,
)

data class FeatureSpecFile(
    val sourcePath: String? = null,
    val path: String,
    val language: String,
    val role: String? = null,
    val content: String? = null,
    val structure: KotlinFileSpec? = null,
)
