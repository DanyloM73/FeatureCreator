package com.danylom73.application

import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.GenerationPlan
import com.danylom73.domain.model.WriteResult
import com.danylom73.domain.port.FeatureGenerator
import com.danylom73.domain.port.FeatureSpecCodec
import com.danylom73.domain.port.FeatureWriter
import java.nio.file.Path

interface FeatureGenerationUseCase {
    fun parse(document: String): FeatureSpec
    fun createPlan(spec: FeatureSpec, variables: Map<String, String>): GenerationPlan
    fun write(plan: GenerationPlan, outputDirectory: Path): WriteResult
}

class DefaultFeatureGenerationUseCase(
    private val codec: FeatureSpecCodec,
    private val generator: FeatureGenerator,
    private val writer: FeatureWriter,
) : FeatureGenerationUseCase {
    override fun parse(document: String): FeatureSpec = codec.decode(document)

    override fun createPlan(spec: FeatureSpec, variables: Map<String, String>): GenerationPlan =
        generator.generate(spec, variables)

    override fun write(plan: GenerationPlan, outputDirectory: Path): WriteResult =
        writer.write(plan, outputDirectory)
}
