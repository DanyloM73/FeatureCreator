package com.danylom73.adapter.generation

import com.danylom73.adapter.generation.structural.StructuralFeatureGenerator
import com.danylom73.adapter.generation.template.TemplateFeatureGenerator
import com.danylom73.domain.model.CURRENT_SPEC_VERSION
import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.GenerationPlan
import com.danylom73.domain.model.LEGACY_SPEC_VERSION
import com.danylom73.domain.port.FeatureGenerator

class VersionedFeatureGenerator(
    private val legacy: FeatureGenerator = TemplateFeatureGenerator(),
    private val structural: FeatureGenerator = StructuralFeatureGenerator(),
) : FeatureGenerator {
    override fun generate(spec: FeatureSpec, variables: Map<String, String>): GenerationPlan = when (spec.version) {
        LEGACY_SPEC_VERSION -> legacy.generate(spec, variables)
        CURRENT_SPEC_VERSION -> structural.generate(spec, variables)
        else -> throw IllegalArgumentException("unsupported feature spec version ${spec.version}")
    }
}
