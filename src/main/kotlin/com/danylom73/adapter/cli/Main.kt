package com.danylom73.adapter.cli

import com.danylom73.adapter.analysis.kotlin.KotlinFeatureAnalyzer
import com.danylom73.adapter.analysis.kotlin.KotlinFeatureDiscovery
import com.danylom73.adapter.analysis.kotlin.pattern.KotlinPatternExtractor
import com.danylom73.adapter.dsl.yaml.JacksonYamlFeatureSpecCodec
import com.danylom73.adapter.generation.VersionedFeatureGenerator
import com.danylom73.adapter.io.AtomicFeatureWriter
import com.danylom73.application.DefaultFeatureAnalysisUseCase
import com.danylom73.application.DefaultFeatureGenerationUseCase
import com.danylom73.application.FeatureExtractionUseCase
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val codec = JacksonYamlFeatureSpecCodec()
    val application = CliApplication(
        analysis = DefaultFeatureAnalysisUseCase(
            discovery = KotlinFeatureDiscovery(),
            analyzer = KotlinFeatureAnalyzer(),
            codec = codec,
        ),
        generation = DefaultFeatureGenerationUseCase(
            codec = codec,
            generator = VersionedFeatureGenerator(),
            writer = AtomicFeatureWriter(),
        ),
        terminal = SystemCliTerminal(),
        extraction = FeatureExtractionUseCase(KotlinPatternExtractor()),
    )
    exitProcess(application.run(args))
}
