package com.danylom73.domain.model

const val SPEC_VERSION = 3
const val FEATURE_SPEC_KIND = "feature"

const val FEATURE_NAME_VARIABLE = "featureName"
const val BASE_PACKAGE_VARIABLE = "basePackage"

const val FEATURE_NAME_VARIABLE_TYPE = "feature-name"
const val PACKAGE_VARIABLE_TYPE = "package"
const val STRING_VARIABLE_TYPE = "string"

data class FeatureSpec(
    val version: Int,
    val kind: String,
    val source: FeatureSpecSource? = null,
    val variables: Map<String, FeatureVariable>,
    val output: FeatureOutput,
    val files: List<FeatureSpecFile>,
)

data class FeatureSpecSource(
    val features: List<String>,
    val minSupport: Double,
)

data class FeatureVariable(
    val type: String,
    val required: Boolean = true,
)

data class FeatureOutput(
    val root: String,
)

data class FeatureSpecFile(
    val path: String,
    val structure: KotlinFileSpec,
)
