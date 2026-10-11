package com.danylom73.adapter.dsl.yaml

import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.KotlinDeclarationSpec
import com.danylom73.domain.model.KotlinParameterSpec
import com.danylom73.domain.port.FeatureSpecCodec
import com.danylom73.domain.service.FeatureSpecValidator
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.StreamReadFeature
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator
import com.fasterxml.jackson.module.kotlin.readValue
import com.fasterxml.jackson.module.kotlin.registerKotlinModule

class JacksonYamlFeatureSpecCodec(
    private val validator: FeatureSpecValidator = FeatureSpecValidator(),
) : FeatureSpecCodec {
    private val mapper = ObjectMapper(
        YAMLFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
            .enable(YAMLGenerator.Feature.LITERAL_BLOCK_STYLE)
            .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES)
            .disable(YAMLGenerator.Feature.SPLIT_LINES)
            .enable(YAMLGenerator.Feature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS)
            .build(),
    )
        .registerKotlinModule()
        .setDefaultPropertyInclusion(JsonInclude.Include.NON_EMPTY)
        .addMixIn(KotlinDeclarationSpec::class.java, DeclarationInclusion::class.java)
        .enable(SerializationFeature.INDENT_OUTPUT)
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)

    override fun encode(spec: FeatureSpec): String {
        validator.validate(spec)
        return mapper.writeValueAsString(spec)
    }

    override fun decode(document: String): FeatureSpec {
        require(document.isNotBlank()) { "feature spec YAML must not be blank" }
        val spec = try {
            mapper.readValue<FeatureSpec>(document)
        } catch (error: JsonProcessingException) {
            val position = error.location?.let { " at line ${it.lineNr}, column ${it.columnNr}" }.orEmpty()
            throw IllegalArgumentException("invalid feature spec YAML$position: ${error.originalMessage}", error)
        }
        validator.validate(spec)
        return spec
    }

    private abstract class DeclarationInclusion {
        @get:JsonInclude(JsonInclude.Include.NON_NULL)
        abstract val constructor: List<KotlinParameterSpec>?
    }
}
