package com.danylom73.adapter.analysis

import com.danylom73.domain.model.FeatureSelection
import com.danylom73.domain.model.ReferenceFeature
import com.danylom73.domain.model.ReferenceSet
import com.danylom73.domain.model.ReferenceSourceFile
import com.danylom73.domain.port.ReferenceDiscovery
import com.danylom73.domain.port.ReferenceRequest
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.name

class KotlinReferenceDiscovery : ReferenceDiscovery {
    override fun discover(request: ReferenceRequest): ReferenceSet {
        require(Files.isDirectory(request.projectPath)) { "project directory not found: ${request.projectPath}" }
        val projectRoot = request.projectPath.toRealPath()
        val featuresRoot = resolveLocation(projectRoot, request.featuresLocation.trim())
        require(featuresRoot.startsWith(projectRoot)) { "features location must be inside the project: $featuresRoot" }
        request.depth?.let { require(it >= 1) { "depth must be at least 1" } }

        val automatic = request.depth == null
        val candidates = request.depth?.let { directoriesAtDepth(featuresRoot, it) } ?: splitNested(topmostSourceDirectories(featuresRoot))
        val selection = if (request.features.isEmpty()) FeatureSelection.AUTOMATIC else FeatureSelection.EXPLICIT
        val selected = if (selection == FeatureSelection.EXPLICIT) {
            request.features.map { resolveFeature(featuresRoot, it, candidates) }
        } else {
            candidates
        }
        val excluded = request.exclude.map { resolveFeature(featuresRoot, it, candidates) }.toSet()
        val directories = selected.distinct().filterNot { directory -> excluded.any { directory.startsWith(it) } }
        val nestingAllowed = automatic && selection == FeatureSelection.AUTOMATIC
        if (!nestingAllowed) directories.forEach { directory ->
            val nested = directories.firstOrNull { it != directory && directory.startsWith(it) }
            require(nested == null) { "feature ${id(featuresRoot, directory)} is inside feature ${id(featuresRoot, nested!!)}" }
        }

        val features = directories.map { directory ->
            val inner = directories.filter { it != directory && it.startsWith(directory) }
            ReferenceFeature(id(featuresRoot, directory), directory, sources(directory, inner))
        }
        features.filter { it.files.isEmpty() }.takeIf { selection == FeatureSelection.EXPLICIT && it.isNotEmpty() }?.let { empty ->
            throw IllegalArgumentException("features without Kotlin sources: ${empty.joinToString { it.id }}")
        }
        val usable = features.filter { it.files.isNotEmpty() }
        require(usable.size >= 2) {
            "at least two reference features are needed to tell conventions from feature-specific code; found " +
                usable.size + usable.joinToString(prefix = if (usable.isEmpty()) "" else ": ") { it.id }
        }
        return ReferenceSet(projectRoot, featuresRoot, selection, usable)
    }

    private fun resolveLocation(projectRoot: Path, location: String): Path {
        require(location.isNotEmpty()) { "features location must not be blank" }
        val asPath = try {
            Path.of(location).let { if (it.isAbsolute) it else projectRoot.resolve(it) }
        } catch (_: InvalidPathException) {
            null
        }
        if (asPath != null && Files.isDirectory(asPath)) return asPath.toRealPath()
        require(PACKAGE.matches(location)) { "features location not found: $location" }

        val relative = location.replace('.', '/')
        val matches = sourceRoots(projectRoot).map { it.resolve(relative) }.filter(Files::isDirectory)
        require(matches.isNotEmpty()) { "no directory or source package '$location' found in $projectRoot" }
        require(matches.size == 1) {
            "package '$location' exists in several source roots; pass one directory instead:\n" +
                matches.joinToString("\n") { "  ${projectRoot.relativize(it)}" }
        }
        return matches.single().toRealPath()
    }

    private fun sourceRoots(projectRoot: Path): List<Path> = Files.walk(projectRoot, SOURCE_ROOT_SEARCH_DEPTH).use { paths ->
        paths.filter { path ->
            path.isDirectory(NOFOLLOW_LINKS) && path.name in setOf("java", "kotlin") &&
                path.parent?.parent?.name == "src" && !path.parent.name.contains("test", ignoreCase = true) &&
                projectRoot.relativize(path).none { ignored(it.toString()) }
        }.sorted().toList()
    }

    private fun topmostSourceDirectories(root: Path): List<Path> {
        val result = mutableListOf<Path>()
        fun visit(directory: Path) {
            if (children(directory).any { !it.isDirectory(NOFOLLOW_LINKS) && it.extension == "kt" }) {
                result.add(directory)
                return
            }
            subdirectories(directory).forEach(::visit)
        }
        subdirectories(root).forEach(::visit)
        return result
    }

    private fun splitNested(candidates: List<Path>): List<Path> {
        val layers = candidates.flatMap { subdirectories(it).map { child -> child.name } }
            .groupingBy { it }.eachCount().filterValues { it >= 2 }.keys

        fun featureLike(directory: Path) = hasSources(directory) && subdirectories(directory).any { it.name in layers }
        fun containsFeatureLike(directory: Path): Boolean = featureLike(directory) || subdirectories(directory).any(::containsFeatureLike)
        fun topmost(directory: Path) = if (hasSources(directory)) listOf(directory) else topmostSourceDirectories(directory)
        fun split(directory: Path): List<Path> {
            val groups = subdirectories(directory).filter { it.name !in layers && containsFeatureLike(it) }
            return listOf(directory) + groups.flatMap(::topmost).flatMap(::split)
        }
        return candidates.flatMap(::split).sorted()
    }

    private fun hasSources(directory: Path) = children(directory).any { !it.isDirectory(NOFOLLOW_LINKS) && it.extension == "kt" }

    private fun directoriesAtDepth(root: Path, depth: Int): List<Path> {
        var level = listOf(root)
        repeat(depth) { level = level.flatMap(::subdirectories) }
        return level.filter { sources(it).isNotEmpty() }
    }

    private fun resolveFeature(root: Path, entry: String, candidates: List<Path>): Path {
        val normalized = entry.trim().replace('\\', '/').trim('/')
        require(normalized.isNotEmpty() && normalized.split('/').none { it == ".." || it == "." }) { "invalid feature: $entry" }
        val direct = root.resolve(normalized)
        if (Files.isDirectory(direct, NOFOLLOW_LINKS)) return direct.toRealPath()
        val byName = candidates.filter { it.name == normalized }
        require(byName.size <= 1) { "feature name '$entry' is ambiguous: ${byName.joinToString { id(root, it) }}" }
        return byName.singleOrNull() ?: throw IllegalArgumentException(
            "feature '$entry' not found. Available: " + candidates.take(MAX_LISTED).joinToString { id(root, it) } +
                if (candidates.size > MAX_LISTED) ", …" else "",
        )
    }

    private fun sources(directory: Path, skip: List<Path> = emptyList()): List<ReferenceSourceFile> = Files.walk(directory).use { paths ->
        paths.filter { path ->
            path.extension == "kt" && Files.isRegularFile(path, NOFOLLOW_LINKS) &&
                directory.relativize(path).parent?.none { ignored(it.toString()) } != false &&
                skip.none { path.startsWith(it) }
        }.sorted().toList()
    }.map { path ->
        ReferenceSourceFile(directory.relativize(path).joinToString("/"), Files.readString(path))
    }

    private fun children(directory: Path): List<Path> = Files.list(directory).use { it.sorted().toList() }

    private fun subdirectories(directory: Path): List<Path> =
        children(directory).filter { it.isDirectory(NOFOLLOW_LINKS) && !ignored(it.name) }

    private fun id(root: Path, directory: Path): String = root.relativize(directory).joinToString("/")

    private fun ignored(name: String): Boolean = name.startsWith('.') || name in IGNORED

    private companion object {
        const val SOURCE_ROOT_SEARCH_DEPTH = 8
        const val MAX_LISTED = 20
        val PACKAGE = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")
        val IGNORED = setOf("build", "generated", "node_modules", "test", "androidTest", "testFixtures")
    }
}
