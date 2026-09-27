package com.danylom73.adapter.generation.template

import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.GeneratedFile
import com.danylom73.domain.model.GenerationPlan
import com.danylom73.domain.model.LEGACY_SPEC_VERSION
import com.danylom73.domain.port.FeatureGenerator
import com.danylom73.domain.service.FeatureSpecValidator
import com.danylom73.domain.service.FeatureTemplateEngine
import java.nio.file.InvalidPathException
import java.nio.file.Path

class TemplateFeatureGenerator(
    private val validator: FeatureSpecValidator = FeatureSpecValidator(),
    private val templates: FeatureTemplateEngine = FeatureTemplateEngine(),
) : FeatureGenerator {
    override fun generate(spec: FeatureSpec, variables: Map<String, String>): GenerationPlan {
        validator.validate(spec)
        require(spec.version == LEGACY_SPEC_VERSION) { "template generator requires version $LEGACY_SPEC_VERSION" }
        templates.validateValues(spec.variables, variables)

        val rootDirectory = templates.resolve(spec.output.root, spec.variables, variables, "output.root")
        validateResolvedPath(rootDirectory, "output.root", singleSegment = true)

        val files = spec.files.mapIndexed { index, file ->
            val path = templates.resolve(file.path, spec.variables, variables, "files[$index].path")
                .replace('\\', '/')
            validateResolvedPath(path, "files[$index].path")
            GeneratedFile(
                path = path,
                language = file.language,
                role = file.role,
                content = templates.resolve(requireNotNull(file.content), spec.variables, variables, "files[$index].content"),
            )
        }
        val duplicatePaths = files.groupingBy { it.path }.eachCount().filterValues { it > 1 }.keys
        require(duplicatePaths.isEmpty()) {
            "variables resolve to duplicate file paths: ${duplicatePaths.joinToString()}"
        }

        return GenerationPlan(rootDirectory, variables.toMap(), files)
    }

    private fun validateResolvedPath(value: String, location: String, singleSegment: Boolean = false) {
        try {
            val path = Path.of(value)
            require(value.isNotBlank() && !path.isAbsolute && path.none { it.toString() in setOf(".", "..") }) {
                "$location resolves to an unsafe path: $value"
            }
            require(!singleSegment || path.nameCount == 1) {
                "$location must resolve to one directory name: $value"
            }
        } catch (error: InvalidPathException) {
            throw IllegalArgumentException("$location resolves to an invalid path: $value", error)
        }
    }
}
