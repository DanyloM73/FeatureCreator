package com.danylom73.analysis

import com.danylom73.model.SourceFileStructure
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

object AndroidKotlinProfile : FeatureAnalysisProfile {
    override val language = "Kotlin"
    override val sourceExtensions = setOf("kt")

    override fun includes(relativePath: Path): Boolean {
        if (relativePath.parent?.any { it.toString().lowercase() in EXCLUDED_DIRECTORIES } == true) return false
        val stem = relativePath.fileName.toString().substringBeforeLast('.').lowercase()
        return EXCLUDED_SUFFIXES.none(stem::endsWith)
    }

    override fun roleOf(relativePath: Path): String? {
        val stem = relativePath.fileName.toString().substringBeforeLast('.')
        return ROLES.firstOrNull { (suffix, _) -> stem.endsWith(suffix, ignoreCase = true) }?.second
    }

    override fun createAnalyzer(): SourceAnalyzer = KotlinSourceAnalyzer()

    private val EXCLUDED_DIRECTORIES = setOf("navigation", "repository", "repositories", "usecase", "usecases")
    private val EXCLUDED_SUFFIXES = listOf(
        "repository", "repositoryimpl", "usecase", "usecaseimpl", "navigation", "navigator", "navgraph",
    )
    private val ROLES = listOf(
        "ViewModel" to "ViewModel",
        "Screen" to "Screen",
        "Activity" to "Activity",
        "Fragment" to "Fragment",
        "Presenter" to "Presenter",
        "Controller" to "Controller",
        "Contract" to "Contract",
        "State" to "State",
        "Intent" to "Intent",
        "Event" to "Event",
        "Effect" to "Effect",
        "Reducer" to "Reducer",
        "Store" to "Store",
        "Model" to "Model",
        "View" to "View",
        "Mapper" to "Mapper",
    )
}
