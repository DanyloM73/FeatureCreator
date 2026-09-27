package com.danylom73.adapter.generation.structural

import com.danylom73.adapter.analysis.kotlin.KotlinSourceAnalyzer
import com.danylom73.domain.model.CURRENT_SPEC_VERSION
import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.GeneratedFile
import com.danylom73.domain.model.GenerationPlan
import com.danylom73.domain.model.mapCode
import com.danylom73.domain.port.FeatureGenerator
import com.danylom73.domain.service.FeatureSpecValidator
import com.danylom73.domain.service.FeatureTemplateEngine
import com.danylom73.domain.service.KotlinStructureValidator

class StructuralFeatureGenerator(
    private val validator: FeatureSpecValidator = FeatureSpecValidator(),
    private val templates: FeatureTemplateEngine = FeatureTemplateEngine(),
    private val structures: KotlinStructureValidator = KotlinStructureValidator(),
    private val renderer: KotlinStructureRenderer = KotlinStructureRenderer(),
) : FeatureGenerator {
    override fun generate(spec: FeatureSpec, variables: Map<String, String>): GenerationPlan {
        validator.validate(spec)
        require(spec.version == CURRENT_SPEC_VERSION) { "structural generator requires version $CURRENT_SPEC_VERSION" }
        templates.validateValues(spec.variables, variables)
        fun resolve(text: String, at: String) = templates.resolve(text, spec.variables, variables, at)

        val resolved = spec.copy(
            output = spec.output.copy(root = resolve(spec.output.root, "output.root")),
            files = spec.files.mapIndexed { index, file ->
                file.copy(
                    path = resolve(file.path, "files[$index].path").replace('\\', '/'),
                    structure = requireNotNull(file.structure).mapCode("files[$index].structure", ::resolve),
                )
            },
        )

        validator.validate(resolved)
        val declarations = mutableSetOf<String>()
        val files = KotlinSourceAnalyzer().use { syntax ->
            resolved.files.mapIndexed { index, file ->
                val structure = requireNotNull(file.structure)
                structures.validate(structure, "files[$index].structure")
                structure.declarations.filter { it.visibility != "private" }.forEach { declaration ->
                    val key = "${structure.packageName.orEmpty()}:${KotlinStructureValidator.declarationKey(declaration)}"
                    require(declarations.add(key)) { "duplicate top-level declaration '${declaration.name}' in ${file.path}" }
                }
                val content = renderer.render(structure)
                val errors = syntax.analyze(file.path.substringAfterLast('/'), content).syntaxErrors
                require(errors.isEmpty()) { "invalid generated Kotlin in ${file.path}: ${errors.joinToString()}" }
                GeneratedFile(file.path, file.language, file.role, content)
            }
        }
        return GenerationPlan(resolved.output.root, variables.toMap(), files)
    }
}
