package com.danylom73.application

import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.ReferenceFeatureStructure
import com.danylom73.domain.port.FeatureAnalyzer
import com.danylom73.domain.port.FeatureDiscovery
import com.danylom73.domain.port.FeatureDiscoveryRequest
import com.danylom73.domain.port.FeatureSpecCodec
import java.nio.file.Path

interface FeatureAnalysisUseCase {
    fun inspect(request: FeatureDiscoveryRequest): ReferenceFeatureStructure
    fun createSpec(structure: ReferenceFeatureStructure, selectedPaths: Collection<Path>): FeatureSpec
    fun serialize(spec: FeatureSpec): String
}

class DefaultFeatureAnalysisUseCase(
    private val discovery: FeatureDiscovery,
    private val analyzer: FeatureAnalyzer,
    private val codec: FeatureSpecCodec,
) : FeatureAnalysisUseCase {
    override fun inspect(request: FeatureDiscoveryRequest): ReferenceFeatureStructure = discovery.discover(request)

    override fun createSpec(
        structure: ReferenceFeatureStructure,
        selectedPaths: Collection<Path>,
    ): FeatureSpec = analyzer.analyze(structure, selectedPaths)

    override fun serialize(spec: FeatureSpec): String = codec.encode(spec)
}
