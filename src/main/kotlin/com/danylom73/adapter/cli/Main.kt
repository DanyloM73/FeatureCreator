package com.danylom73.adapter.cli

import com.danylom73.adapter.analysis.KotlinReferenceDiscovery
import com.danylom73.adapter.analysis.extraction.KotlinTemplateExtractor
import com.danylom73.adapter.dsl.yaml.JacksonYamlFeatureSpecCodec
import com.danylom73.adapter.generation.KotlinFeatureGenerator
import com.danylom73.adapter.io.AtomicFeatureWriter
import com.danylom73.application.DefaultFeatureGenerationUseCase
import com.danylom73.application.DefaultTemplateExtractionUseCase
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    val codec = JacksonYamlFeatureSpecCodec()
    val application = CliApplication(
        extraction = DefaultTemplateExtractionUseCase(
            KotlinReferenceDiscovery(), KotlinTemplateExtractor(), codec
        ),
        generation = DefaultFeatureGenerationUseCase(
            codec, KotlinFeatureGenerator(), AtomicFeatureWriter()
        ),
        terminal = SystemCliTerminal(),
    )
    exitProcess(application.run(args))
}
