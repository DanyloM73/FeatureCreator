package com.danylom73.application

import com.danylom73.domain.model.ExtractionOptions
import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.ReferenceSet
import com.danylom73.domain.model.TemplateExtraction
import com.danylom73.domain.port.FeatureSpecCodec
import com.danylom73.domain.port.ReferenceDiscovery
import com.danylom73.domain.port.ReferenceRequest
import com.danylom73.domain.port.TemplateExtractor

interface TemplateExtractionUseCase {
    fun discover(request: ReferenceRequest): ReferenceSet
    fun extract(references: ReferenceSet, options: ExtractionOptions): TemplateExtraction
    fun serialize(spec: FeatureSpec): String
}

class DefaultTemplateExtractionUseCase(
    private val discovery: ReferenceDiscovery,
    private val extractor: TemplateExtractor,
    private val codec: FeatureSpecCodec,
) : TemplateExtractionUseCase {
    override fun discover(request: ReferenceRequest): ReferenceSet = discovery.discover(request)

    override fun extract(references: ReferenceSet, options: ExtractionOptions): TemplateExtraction =
        extractor.extract(references, options)

    override fun serialize(spec: FeatureSpec): String = codec.encode(spec)
}
