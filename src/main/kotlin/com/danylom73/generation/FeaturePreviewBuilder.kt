package com.danylom73.generation

import com.danylom73.model.FeaturePattern
import com.danylom73.model.FeaturePreview
import com.danylom73.model.PreviewFile
import com.danylom73.model.SourceDeclaration
import java.nio.file.Path

/** Resolves a pattern for a proposed name without creating files. */
class FeaturePreviewBuilder {
    fun build(pattern: FeaturePattern, proposedName: String): FeaturePreview {
        val name = proposedName.trim()
        require(NAME.matches(name)) {
            "new feature name must be UpperCamelCase and contain only letters and digits, e.g. TransactionDetails"
        }

        val forms = name.split(WORD_BOUNDARY).map(String::lowercase)
        val pascal = name
        val camel = forms.first() + forms.drop(1).joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }
        val snake = forms.joinToString("_")
        val replacements = mapOf(
            "{FeatureName}" to pascal,
            "{featureName}" to camel,
            "{feature_name}" to snake,
            "{feature-name}" to forms.joinToString("-"),
            "{FEATURE_NAME}" to snake.uppercase(),
        )

        fun resolve(value: String): String = PLACEHOLDER.replace(value) { replacements.getValue(it.value) }

        val directory = resolve(pattern.rootDirectoryTemplate)
        val rootPath = Path.of(directory)
        require(directory.isNotBlank() && !rootPath.isAbsolute && rootPath.nameCount == 1 &&
            directory !in setOf(".", "..")) {
            "pattern resolves to an invalid feature directory: $directory"
        }

        val files = pattern.files.map { file ->
            val relativePath = Path.of(resolve(file.pathTemplate)).normalize()
            require(!relativePath.isAbsolute && relativePath.none { it.toString() == ".." }) {
                "pattern resolves outside the feature directory: ${file.pathTemplate}"
            }
            PreviewFile(
                sourcePath = file.sourcePath,
                path = rootPath.resolve(relativePath).toString().replace('\\', '/'),
                language = file.language,
                role = file.role,
                packageName = file.packageTemplate?.let(::resolve),
                imports = file.imports.map(::resolve),
                declarations = file.declarations.map { resolveDeclaration(it, ::resolve) },
            )
        }
        require(files.map { it.path }.toSet().size == files.size) {
            "selected files resolve to duplicate paths for feature '$name'"
        }

        return FeaturePreview(name, directory, files)
    }

    private fun resolveDeclaration(declaration: SourceDeclaration, resolve: (String) -> String): SourceDeclaration =
        declaration.copy(
            name = resolve(declaration.name),
            annotations = declaration.annotations.map(resolve),
            constructorAnnotations = declaration.constructorAnnotations.map(resolve),
            typeParameters = declaration.typeParameters?.let(resolve),
            receiverType = declaration.receiverType?.let(resolve),
            parameters = declaration.parameters.map(resolve),
            supertypes = declaration.supertypes.map(resolve),
            type = declaration.type?.let(resolve),
            members = declaration.members.map { resolveDeclaration(it, resolve) },
        )

    private companion object {
        val NAME = Regex("[A-Z][A-Za-z0-9]*")
        val WORD_BOUNDARY = Regex("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")
        val PLACEHOLDER = Regex("\\{(?:FeatureName|featureName|feature_name|feature-name|FEATURE_NAME)\\}")
    }
}
