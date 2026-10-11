package com.danylom73.domain.service

import com.danylom73.domain.model.FEATURE_NAME_VARIABLE_TYPE
import com.danylom73.domain.model.FEATURE_SPEC_KIND
import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.PACKAGE_VARIABLE_TYPE
import com.danylom73.domain.model.SPEC_VERSION
import com.danylom73.domain.model.STRING_VARIABLE_TYPE
import com.danylom73.domain.model.mapCode
import java.nio.file.Path

class FeatureSpecValidator(
    private val templates: FeatureTemplateEngine = FeatureTemplateEngine(),
    private val structures: KotlinStructureValidator = KotlinStructureValidator(),
) {
    fun validate(spec: FeatureSpec) {
        require(spec.version == SPEC_VERSION) {
            "unsupported feature spec version ${spec.version}; only version $SPEC_VERSION templates created by 'extract' are supported"
        }
        require(spec.kind == FEATURE_SPEC_KIND) { "unsupported feature spec kind '${spec.kind}'" }
        spec.source?.let { source ->
            require(source.features.isNotEmpty() && source.features.none(String::isBlank)) { "source.features must list reference features" }
            require(source.minSupport > 0.0 && source.minSupport <= 1.0) { "source.minSupport must be in (0, 1]" }
        }
        require(spec.variables.isNotEmpty()) { "variables must not be empty" }
        spec.variables.forEach { (name, variable) ->
            require(VARIABLE_NAME.matches(name)) { "invalid variable name '$name'" }
            require(variable.type in VARIABLE_TYPES) { "unsupported variable type '${variable.type}' for '$name'" }
        }

        require(spec.output.root.isNotBlank()) { "output.root must not be blank" }
        validateRelativePath(spec.output.root, "output.root", singleSegment = true)
        templates.validate(spec.output.root, spec.variables, "output.root")

        require(spec.files.isNotEmpty()) { "files must not be empty" }
        spec.files.forEachIndexed { index, file ->
            val location = "files[$index]"
            require(file.path.isNotBlank()) { "$location.path must not be blank" }
            validateRelativePath(file.path, "$location.path")
            require(file.path.endsWith(".kt")) { "$location.path must name a .kt file" }
            templates.validate(file.path, spec.variables, "$location.path")
            val checked = file.structure.mapCode("$location.structure") { text, at ->
                templates.validate(text, spec.variables, at)
                text
            }
            structures.validate(checked, "$location.structure", resolved = false)
        }
        val duplicatePaths = spec.files.groupingBy { it.path }.eachCount().filterValues { it > 1 }.keys
        require(duplicatePaths.isEmpty()) { "duplicate file paths: ${duplicatePaths.joinToString()}" }
    }

    private fun validateRelativePath(value: String, location: String, singleSegment: Boolean = false) {
        try {
            Path.of(value)
        } catch (error: java.nio.file.InvalidPathException) {
            throw IllegalArgumentException("$location is an invalid path", error)
        }
        require(!value.startsWith('/') && !value.startsWith('\\') && !WINDOWS_ROOT.containsMatchIn(value)) {
            "$location must be a relative path"
        }
        val segments = value.replace('\\', '/').split('/')
        require(segments.none { it.isBlank() || it == "." || it == ".." }) {
            "$location contains an unsafe path segment"
        }
        require(!singleSegment || segments.size == 1) { "$location must contain one directory name" }
    }

    private companion object {
        val VARIABLE_NAME = Regex("[A-Za-z][A-Za-z0-9]*")
        val VARIABLE_TYPES = setOf(FEATURE_NAME_VARIABLE_TYPE, PACKAGE_VARIABLE_TYPE, STRING_VARIABLE_TYPE)
        val WINDOWS_ROOT = Regex("^[A-Za-z]:[/\\\\]")
    }
}
