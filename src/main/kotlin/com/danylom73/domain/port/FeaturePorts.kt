package com.danylom73.domain.port

import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.GenerationPlan
import com.danylom73.domain.model.ReferenceFeatureStructure
import com.danylom73.domain.model.WriteResult
import java.nio.file.Path

data class FeatureDiscoveryRequest(
    val projectPath: Path,
    val featuresPath: Path,
    val featureName: String,
)

interface FeatureDiscovery {
    fun discover(request: FeatureDiscoveryRequest): ReferenceFeatureStructure
}

interface FeatureAnalyzer {
    fun analyze(structure: ReferenceFeatureStructure, selectedPaths: Collection<Path>): FeatureSpec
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
