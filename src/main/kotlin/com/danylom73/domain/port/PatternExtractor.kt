package com.danylom73.domain.port

import com.danylom73.domain.model.PatternExtractionResult
import com.danylom73.domain.model.ReferenceFeatureStructure
import java.nio.file.Path

interface PatternExtractor {
    fun extract(structure: ReferenceFeatureStructure, selectedPaths: Collection<Path>): PatternExtractionResult
}
