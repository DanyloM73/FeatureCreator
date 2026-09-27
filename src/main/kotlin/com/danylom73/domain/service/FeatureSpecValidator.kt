package com.danylom73.domain.service

import com.danylom73.domain.model.CURRENT_SPEC_VERSION
import com.danylom73.domain.model.FEATURE_NAME_VARIABLE_TYPE
import com.danylom73.domain.model.FEATURE_SPEC_KIND
import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.LEGACY_SPEC_VERSION
import com.danylom73.domain.model.STRING_VARIABLE_TYPE
import com.danylom73.domain.model.mapCode
import java.nio.file.Path

class FeatureSpecValidator(
    private val templates: FeatureTemplateEngine = FeatureTemplateEngine(),
) {
    fun validate(spec: FeatureSpec) {
        require(spec.version in setOf(LEGACY_SPEC_VERSION, CURRENT_SPEC_VERSION)) {
            "unsupported feature spec version ${spec.version}; supported versions are $LEGACY_SPEC_VERSION and $CURRENT_SPEC_VERSION"
        }
        require(spec.kind == FEATURE_SPEC_KIND) { "unsupported feature spec kind '${spec.kind}'" }
        require(spec.source.name.isNotBlank()) { "source.name must not be blank" }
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
            require(file.language.isNotBlank()) { "$location.language must not be blank" }
            file.sourcePath?.let { validateRelativePath(it, "$location.sourcePath") }
            validateRelativePath(file.path, "$location.path")
            templates.validate(file.path, spec.variables, "$location.path")
            if (spec.version == LEGACY_SPEC_VERSION) {
                require(file.content != null && file.structure == null) {
                    "$location: version 1 requires content and does not accept structure"
                }
                templates.validate(file.content, spec.variables, "$location.content")
            } else {
                require(file.structure != null && file.content == null) {
                    "$location: version 2 requires structure and does not accept content"
                }
                require(file.language == "kotlin") { "$location.language must be kotlin for version 2" }
                require("{{" in file.path || file.path.endsWith(".kt")) { "$location.path must name a .kt file for version 2" }
                val checkedStructure = file.structure.mapCode("$location.structure") { text, at ->
                    templates.validate(text, spec.variables, at)
                    text
                }
                KotlinStructureValidator().validate(checkedStructure, "$location.structure", resolved = false)
            }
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
        val VARIABLE_TYPES = setOf(FEATURE_NAME_VARIABLE_TYPE, STRING_VARIABLE_TYPE)
        val WINDOWS_ROOT = Regex("^[A-Za-z]:[/\\\\]")
    }
}
