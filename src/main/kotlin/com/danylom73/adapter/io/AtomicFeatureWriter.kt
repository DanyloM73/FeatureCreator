package com.danylom73.adapter.io

import com.danylom73.domain.model.GenerationPlan
import com.danylom73.domain.model.WriteResult
import com.danylom73.domain.port.FeatureWriter
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE

class AtomicFeatureWriter : FeatureWriter {
    override fun write(plan: GenerationPlan, outputDirectory: Path): WriteResult {
        Files.createDirectories(outputDirectory)
        val base = outputDirectory.toRealPath()
        val target = base.resolve(plan.rootDirectory).normalize()
        require(target.parent == base) { "feature root must be a direct child of the output directory" }
        require(Files.notExists(target)) { "target feature directory already exists: $target" }

        val staging = Files.createTempDirectory(base, ".featurecreator-")
        try {
            plan.files.forEach { file ->
                val destination = staging.resolve(file.path).normalize()
                require(destination.startsWith(staging) && destination != staging) {
                    "generated file resolves outside the feature directory: ${file.path}"
                }
                Files.createDirectories(destination.parent)
                Files.writeString(destination, file.content)
            }
            try {
                Files.move(staging, target, ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(staging, target)
            }
        } finally {
            if (Files.exists(staging)) deleteTree(staging)
        }
        return WriteResult(target.toString(), plan.files.size)
    }

    private fun deleteTree(root: Path) {
        Files.walk(root).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }
}
