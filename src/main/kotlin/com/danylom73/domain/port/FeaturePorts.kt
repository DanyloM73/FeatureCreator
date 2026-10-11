package com.danylom73.domain.port

import com.danylom73.domain.model.ExtractionOptions
import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.GenerationPlan
import com.danylom73.domain.model.ReferenceSet
import com.danylom73.domain.model.TemplateExtraction
import com.danylom73.domain.model.WriteResult
import java.nio.file.Path

data class ReferenceRequest(
    val projectPath: Path,
    val featuresLocation: String,
    val features: List<String> = emptyList(),
    val exclude: List<String> = emptyList(),
    val depth: Int? = null,
)

interface ReferenceDiscovery {
    fun discover(request: ReferenceRequest): ReferenceSet
}

interface TemplateExtractor {
    fun extract(references: ReferenceSet, options: ExtractionOptions): TemplateExtraction
}

interface FeatureSpecCodec {
    fun encode(spec: FeatureSpec): String
    fun decode(document: String): FeatureSpec
}

interface FeatureGenerator {
    fun generate(spec: FeatureSpec, variables: Map<String, String>): GenerationPlan
}

interface FeatureWriter {
    fun write(plan: GenerationPlan, outputDirectory: Path): WriteResult
}
