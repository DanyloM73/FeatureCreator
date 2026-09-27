package com.danylom73.application

import com.danylom73.domain.model.PatternExtractionResult
import com.danylom73.domain.model.ReferenceFeatureStructure
import com.danylom73.domain.port.PatternExtractor
import java.nio.file.Path

class FeatureExtractionUseCase(private val extractor: PatternExtractor) {
    fun extract(structure: ReferenceFeatureStructure, selectedPaths: Collection<Path>): PatternExtractionResult =
        extractor.extract(structure, selectedPaths)
}
