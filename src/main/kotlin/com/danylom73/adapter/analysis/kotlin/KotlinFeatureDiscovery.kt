package com.danylom73.adapter.analysis.kotlin

import com.danylom73.domain.model.FeatureFile
import com.danylom73.domain.model.ReferenceFeatureStructure
import com.danylom73.domain.port.FeatureAnalysisProfile
import com.danylom73.domain.port.FeatureDiscovery
import com.danylom73.domain.port.FeatureDiscoveryRequest
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

class KotlinFeatureDiscovery(
    private val profile: FeatureAnalysisProfile = AndroidKotlinProfile,
) : FeatureDiscovery {
    override fun discover(request: FeatureDiscoveryRequest): ReferenceFeatureStructure {
        val projectPath = request.projectPath
        val featuresPath = request.featuresPath
        require(Files.isDirectory(projectPath)) { "project directory not found: $projectPath" }
        val projectRoot = projectPath.toRealPath()
        val candidate = if (featuresPath.isAbsolute) featuresPath else projectRoot.resolve(featuresPath)
        require(Files.isDirectory(candidate)) { "features directory not found: $candidate" }
        val featuresRoot = candidate.toRealPath()
        require(featuresRoot.startsWith(projectRoot)) {
            "features directory must be inside the project: $featuresRoot"
        }

        val requestedName = request.featureName.trim()
        require(requestedName.isNotEmpty() && requestedName !in setOf(".", "..") &&
            '/' !in requestedName && '\\' !in requestedName) {
            "feature name must be a single directory name"
        }

        val directories = Files.list(featuresRoot).use { children ->
            children
                .filter { Files.isDirectory(it, NOFOLLOW_LINKS) && !isIgnored(it.fileName.toString()) }
                .sorted()
                .toList()
        }
        val exact = directories.find { it.fileName.toString() == requestedName }
        val matches = directories.filter { it.fileName.toString().equals(requestedName, ignoreCase = true) }
        val featureRoot = exact ?: when (matches.size) {
            1 -> matches.single()
            0 -> throw IllegalArgumentException(
                "reference feature '$requestedName' not found. Available features: " +
                    directories.joinToString { it.fileName.toString() }.ifEmpty { "none" },
            )
            else -> throw IllegalArgumentException("reference feature '$requestedName' is ambiguous")
        }

        val files = scanFiles(featureRoot)
        require(files.isNotEmpty()) {
            "reference feature '${featureRoot.fileName}' contains no supported ${profile.language} source files"
        }
        return ReferenceFeatureStructure(projectRoot, featuresRoot, featureRoot, featureRoot.fileName.toString(), files)
    }

    private fun scanFiles(featureRoot: Path): List<FeatureFile> {
        val paths = mutableListOf<Path>()
        Files.walkFileTree(featureRoot, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
                if (dir != featureRoot && isIgnored(dir.fileName.toString())) {
                    FileVisitResult.SKIP_SUBTREE
                } else {
                    FileVisitResult.CONTINUE
                }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                val extension = file.fileName.toString().substringAfterLast('.', "").lowercase()
                if (attrs.isRegularFile && !isIgnored(file.fileName.toString()) &&
                    extension in profile.sourceExtensions && profile.includes(featureRoot.relativize(file))) {
                    paths.add(file)
                }
                return FileVisitResult.CONTINUE
            }
        })

        if (paths.isEmpty()) return emptyList()

        return profile.createAnalyzer().use { analyzer ->
            paths.sorted().map { path ->
                val relativePath = featureRoot.relativize(path)
                val content = Files.readString(path)
                val source = analyzer.analyze(path.fileName.toString(), content)
                FeatureFile(
                    relativePath = relativePath,
                    language = profile.language,
                    sizeBytes = Files.size(path),
                    packageName = source.packageName,
                    role = profile.roleOf(relativePath),
                    sourceContent = content,
                    imports = source.imports,
                    declarations = source.declarations,
                    syntaxErrors = source.syntaxErrors,
                )
            }
        }
    }

    private fun isIgnored(name: String): Boolean = name.startsWith('.') || name in IGNORED_DIRECTORIES

    private companion object {
        val IGNORED_DIRECTORIES = setOf("build", "test", "androidTest", "generated")
    }
}
