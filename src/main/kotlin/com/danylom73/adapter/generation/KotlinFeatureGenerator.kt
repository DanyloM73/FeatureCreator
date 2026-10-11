package com.danylom73.adapter.generation

import com.danylom73.adapter.kotlin.KotlinParser
import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.GeneratedFile
import com.danylom73.domain.model.GenerationPlan
import com.danylom73.domain.model.mapCode
import com.danylom73.domain.port.FeatureGenerator
import com.danylom73.domain.service.FeatureSpecValidator
import com.danylom73.domain.service.FeatureTemplateEngine
import com.danylom73.domain.service.KotlinStructureValidator

class KotlinFeatureGenerator(
    private val validator: FeatureSpecValidator = FeatureSpecValidator(),
    private val templates: FeatureTemplateEngine = FeatureTemplateEngine(),
    private val structures: KotlinStructureValidator = KotlinStructureValidator(),
    private val renderer: KotlinStructureRenderer = KotlinStructureRenderer(),
) : FeatureGenerator {
    override fun generate(spec: FeatureSpec, variables: Map<String, String>): GenerationPlan {
        validator.validate(spec)
        templates.validateValues(spec.variables, variables)
        fun resolve(text: String, at: String) = templates.resolve(text, spec.variables, variables, at)

        val root = resolve(spec.output.root, "output.root")
        val declarations = mutableSetOf<String>()
        val files = KotlinParser().use { parser ->
            spec.files.mapIndexed { index, file ->
                val path = resolve(file.path, "files[$index].path").replace('\\', '/')
                val structure = file.structure.mapCode("files[$index].structure", ::resolve)
                structures.validate(structure, "files[$index].structure")
                structure.declarations.filter { it.visibility != "private" }.forEach { declaration ->
                    val key = "${structure.packageName.orEmpty()}:${KotlinStructureValidator.declarationKey(declaration)}"
                    require(declarations.add(key)) { "duplicate top-level declaration '${declaration.name}' in $path" }
                }
                val content = renderer.render(structure)
                val errors = parser.syntaxErrors(parser.parse(path.substringAfterLast('/'), content))
                require(errors.isEmpty()) { "invalid generated Kotlin in $path: ${errors.joinToString()}" }
                GeneratedFile(path, content)
            }
        }
        return GenerationPlan(root, variables.toMap(), files)
    }
}
