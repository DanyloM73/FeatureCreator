package com.danylom73.domain.service

import com.danylom73.domain.model.FEATURE_NAME_VARIABLE_TYPE
import com.danylom73.domain.model.FeatureVariable
import com.danylom73.domain.model.STRING_VARIABLE_TYPE

class FeatureTemplateEngine {
    fun validate(template: String, variables: Map<String, FeatureVariable>, location: String) {
        references(template, location).forEach { reference ->
            val variable = variables[reference.name]
                ?: throw IllegalArgumentException("unknown variable '${reference.name}' in $location")
            validateTransform(reference, variable, location)
        }
    }

    fun resolve(
        template: String,
        variables: Map<String, FeatureVariable>,
        values: Map<String, String>,
        location: String,
    ): String {
        validate(template, variables, location)
        return PLACEHOLDER.replace(template) { match ->
            val reference = reference(match)
            val value = values[reference.name]
                ?: throw IllegalArgumentException("missing value for variable '${reference.name}'")
            transform(value, variables.getValue(reference.name), reference.transform)
        }
    }

    fun validateValues(variables: Map<String, FeatureVariable>, values: Map<String, String>) {
        val unknown = values.keys - variables.keys
        require(unknown.isEmpty()) { "unknown variable values: ${unknown.sorted().joinToString()}" }
        val missing = variables.filterValues { it.required }.keys - values.keys
        require(missing.isEmpty()) { "missing required variable values: ${missing.sorted().joinToString()}" }
        values.forEach { (name, value) ->
            require(value.isNotBlank()) { "variable '$name' must not be blank" }
            when (variables.getValue(name).type) {
                FEATURE_NAME_VARIABLE_TYPE -> require(FEATURE_NAME.matches(value)) {
                    "variable '$name' must be UpperCamelCase and contain only letters and digits"
                }
                STRING_VARIABLE_TYPE -> Unit
            }
        }
    }

    private fun references(template: String, location: String): List<TemplateReference> {
        val matches = PLACEHOLDER.findAll(template).toList()
        val withoutPlaceholders = PLACEHOLDER.replace(template, "")
        require("{{" !in withoutPlaceholders && "}}" !in withoutPlaceholders) {
            "malformed placeholder in $location"
        }
        return matches.map(::reference)
    }

    private fun reference(match: MatchResult): TemplateReference = TemplateReference(
        name = match.groupValues[1],
        transform = match.groupValues[2].ifEmpty { null },
    )

    private fun validateTransform(reference: TemplateReference, variable: FeatureVariable, location: String) {
        val supported = when (variable.type) {
            FEATURE_NAME_VARIABLE_TYPE -> FEATURE_NAME_TRANSFORMS
            STRING_VARIABLE_TYPE -> STRING_TRANSFORMS
            else -> throw IllegalArgumentException("unsupported variable type '${variable.type}' in $location")
        }
        require(reference.transform in supported) {
            val suffix = reference.transform?.let { ".$it" }.orEmpty()
            "unsupported placeholder '${reference.name}$suffix' in $location"
        }
    }

    private fun transform(value: String, variable: FeatureVariable, transform: String?): String = when (variable.type) {
        FEATURE_NAME_VARIABLE_TYPE -> {
            val forms = FeatureNameForms(value)
            when (transform) {
                "pascal" -> forms.pascal
                "camel" -> forms.camel
                "snake" -> forms.snake
                "kebab" -> forms.kebab
                "upperSnake" -> forms.upperSnake
                else -> error("validated feature-name transform is missing")
            }
        }
        STRING_VARIABLE_TYPE -> value
        else -> error("validated variable type is unsupported")
    }

    private data class TemplateReference(val name: String, val transform: String?)

    private data class FeatureNameForms(val pascal: String) {
        private val words = pascal.split(WORD_BOUNDARY).map(String::lowercase)
        val camel = words.first() + words.drop(1).joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }
        val snake = words.joinToString("_")
        val kebab = words.joinToString("-")
        val upperSnake = snake.uppercase()
    }

    private companion object {
        val PLACEHOLDER = Regex("\\{\\{\\s*([A-Za-z][A-Za-z0-9]*)(?:\\.([A-Za-z][A-Za-z0-9]*))?\\s*}}")
        val FEATURE_NAME = Regex("[A-Z][A-Za-z0-9]*")
        val WORD_BOUNDARY = Regex("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")
        val FEATURE_NAME_TRANSFORMS = setOf("pascal", "camel", "snake", "kebab", "upperSnake")
        val STRING_TRANSFORMS = setOf(null, "raw")
    }
}
