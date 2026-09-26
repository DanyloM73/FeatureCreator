package com.danylom73.domain.port

import com.danylom73.domain.model.SourceFileStructure
import java.nio.file.Path

interface FeatureAnalysisProfile {
    val language: String
    val sourceExtensions: Set<String>

    fun includes(relativePath: Path): Boolean
    fun roleOf(relativePath: Path): String?
    fun createAnalyzer(): SourceAnalyzer
}

interface SourceAnalyzer : AutoCloseable {
    fun analyze(fileName: String, source: String): SourceFileStructure
}
