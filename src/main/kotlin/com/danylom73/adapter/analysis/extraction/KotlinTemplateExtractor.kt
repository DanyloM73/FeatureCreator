package com.danylom73.adapter.analysis.extraction

import com.danylom73.adapter.generation.KotlinFeatureGenerator
import com.danylom73.adapter.generation.KotlinStructureRenderer
import com.danylom73.adapter.kotlin.KotlinParser
import com.danylom73.domain.model.BASE_PACKAGE_VARIABLE
import com.danylom73.domain.model.ExtractionOptions
import com.danylom73.domain.model.FEATURE_NAME_VARIABLE
import com.danylom73.domain.model.FEATURE_NAME_VARIABLE_TYPE
import com.danylom73.domain.model.FEATURE_SPEC_KIND
import com.danylom73.domain.model.FeatureOutput
import com.danylom73.domain.model.FeatureSpec
import com.danylom73.domain.model.FeatureSpecFile
import com.danylom73.domain.model.FeatureSpecSource
import com.danylom73.domain.model.FeatureVariable
import com.danylom73.domain.model.FeatureSelection
import com.danylom73.domain.model.FileSupport
import com.danylom73.domain.model.FindingKind
import com.danylom73.domain.model.KotlinDeclarationSpec
import com.danylom73.domain.model.KotlinFileSpec
import com.danylom73.domain.model.KotlinFunctionBody
import com.danylom73.domain.model.KotlinParameterSpec
import com.danylom73.domain.model.PACKAGE_VARIABLE_TYPE
import com.danylom73.domain.model.ReferenceFeature
import com.danylom73.domain.model.ReferenceSet
import com.danylom73.domain.model.ReferenceSummary
import com.danylom73.domain.model.SPEC_VERSION
import com.danylom73.domain.model.TemplateExtraction
import com.danylom73.domain.port.TemplateExtractor
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClassBody
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtPrimaryConstructor
import org.jetbrains.kotlin.psi.KtTypeAlias
import kotlin.math.ceil

class KotlinTemplateExtractor : TemplateExtractor {
    override fun extract(references: ReferenceSet, options: ExtractionOptions): TemplateExtraction {
        require(options.minSupport > 0.0 && options.minSupport <= 1.0) { "min support must be greater than 0 and at most 1" }
        require(references.features.size >= 2) { "at least two reference features are required" }
        return KotlinParser().use { parser -> ExtractionRun(references, options, parser).run() }
    }
}

private class ParsedFile(val relativePath: String, val file: KtFile)

private class ExtractionRun(
    private val references: ReferenceSet,
    private val options: ExtractionOptions,
    private val parser: KotlinParser,
) {
    private val findings = Findings()
    private val renderer = KotlinStructureRenderer()

    private data class Prepared(
        val features: List<ReferenceFeature>,
        val parsed: List<List<ParsedFile>>,
        val required: Int,
        val stems: List<List<Stem>>,
        val folderForm: NameForm,
        val normalizers: List<FeatureNormalizer>,
    ) {
        fun fileKey(item: Inst<ParsedFile>) = normalizers[item.feature].path(item.value.relativePath).substringAfterLast('/')

        fun path(slot: Aligned<ParsedFile>) =
            slot.items.map { normalizers[it.feature].path(it.value.relativePath) }.groupingBy { it }.eachCount().maxBy { it.value }.key
    }

    fun run(): TemplateExtraction {
        val parsed = references.features.associate { feature ->
            feature.id to feature.files.mapNotNull { source ->
                val file = parser.parse(source.relativePath.substringAfterLast('/'), source.content)
                val errors = parser.syntaxErrors(file)
                if (errors.isEmpty()) ParsedFile(source.relativePath, file)
                else null.also { findings.add(FindingKind.WARNING, "${feature.id}/${source.relativePath}", "skipped, syntax errors: ${errors.take(3).joinToString()}") }
            }
        }
        var prepared = prepare(references.features, parsed)
        val unrelated = if (references.selection == FeatureSelection.AUTOMATIC) unrelated(prepared) else emptySet()
        if (unrelated.isNotEmpty() && references.features.size - unrelated.size >= 2) {
            findings.add(FindingKind.WARNING, "references", "left out ${unrelated.size} directories that share no file with the other references: " +
                unrelated.sorted().joinToString())
            prepared = prepare(references.features.filterNot { it.id in unrelated }, parsed)
        }
        return extract(prepared, parsed, unrelated)
    }

    private fun prepare(features: List<ReferenceFeature>, parsedById: Map<String, List<ParsedFile>>): Prepared {
        val parsed = features.map { parsedById.getValue(it.id) }
        val required = maxOf(2, ceil(options.minSupport * features.size - EPSILON).toInt()).coerceAtMost(features.size)
        val stems = StemLearner.learn(parsed.map(::topLevelNames), features.map { it.folderName }, required)
        val folderForm = features.indices.mapNotNull { FeatureNormalizer.folderForm(features[it].folderName, stems[it]) }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: NameForm.LOWER
        val preferences = preferences(parsed, stems, folderForm)
        val normalizers = features.indices.map { index ->
            val root = rootPackage(parsed[index])
            FeatureNormalizer(stems[index], features[index].folderName, folderForm.placeholder, preferences, root,
                folderInPackage = root?.substringAfterLast('.') == features[index].folderName)
        }
        return Prepared(features, parsed, required, stems, folderForm, normalizers)
    }

    private fun unrelated(prepared: Prepared): Set<String> {
        val keys = prepared.parsed.mapIndexed { index, files -> files.map { prepared.fileKey(Inst(index, it)) }.toSet() }
        val support = keys.flatten().groupingBy { it }.eachCount()
        return prepared.features.indices.filter { index -> keys[index].none { support.getValue(it) >= prepared.required } }
            .map { prepared.features[it].id }.toSet()
    }

    private fun extract(prepared: Prepared, parsedById: Map<String, List<ParsedFile>>, unrelated: Set<String>): TemplateExtraction {
        val (features, parsed, required, stems, folderForm, normalizers) = prepared
        val fileSlots = Alignment.byKey(parsed.mapIndexed { index, files -> files.map { Inst(index, it) } }, prepared::fileKey)
        val kept = fileSlots.filter { it.support >= required && '#' !in it.key }
        val generalizer = Generalizer(normalizers, required, findings)
        val files = kept.map { slot ->
            val path = prepared.path(slot)
            val packages = slot.items.map { normalizers[it.feature].packageName(it.value.file.packageFqName.asString()) }
            val imports = Alignment.byKey(slot.items.map { item -> item.value.file.importDirectives.filter { it.importedFqName != null }.map { Inst(item.feature, it) } }) { item ->
                val directive = item.value
                val normalizer = normalizers[item.feature]
                normalizer.qualifiedName(directive.importedFqName!!.asString() + if (directive.isAllUnder) ".*" else "") +
                    (directive.aliasName?.let { " as " + normalizer.identifier(it) } ?: "")
            }.map { ImportCandidate(it.key.substringBefore(" as "), it.key.substringAfter(" as ", "").ifEmpty { null }, it.support) }
            TemplateFile(
                path = path,
                packageName = packages.groupingBy { it }.eachCount().maxBy { it.value }.key.takeIf(String::isNotEmpty),
                imports = imports,
                declarations = generalizer.declarations(slot.items.map { Inst(it.feature, it.value.file.declarations) }, path),
                support = slot.support,
            )
        }.toMutableList()

        val integrity = ReferenceIntegrity(declaredNames(parsed, normalizers, members = false), declaredNames(parsed, normalizers, members = true), findings)
        removeDuplicates(files)
        integrity.apply(files)
        dropInvalidFiles(files, integrity, required, features.map { it.id })
        integrity.requirements(files)

        if (files.isEmpty()) findings.add(FindingKind.ERROR, references.featuresRoot.fileName.toString(), "no file is shared by at least $required of ${features.size} references")
        val spec = files.takeIf { it.isNotEmpty() }?.let { spec(it, folderForm, required, features.map { feature -> feature.id }) }?.let { candidate ->
            try {
                KotlinFeatureGenerator().generate(candidate, sampleValues(candidate))
                candidate
            } catch (failure: IllegalArgumentException) {
                null.also { findings.add(FindingKind.ERROR, "template", "the extracted template is invalid: ${failure.message}") }
            }
        }
        val included = features.indices.map { ReferenceSummary(features[it].id, stems[it].map(Stem::pascal), parsed[it].size) }
        val excluded = references.features.filter { it.id in unrelated }.map { ReferenceSummary(it.id, emptyList(), parsedById.getValue(it.id).size, included = false) }
        return TemplateExtraction(
            spec = spec,
            requiredSupport = required,
            references = included + excluded,
            files = fileSlots.map { slot ->
                val path = prepared.path(slot)
                FileSupport(Findings.display(path), slot.support, slot in kept && files.any { it.path == path })
            },
            findings = findings.items.toList(),
        )
    }

    private fun topLevelNames(files: List<ParsedFile>): Set<String> = files.flatMap { parsed ->
        val declarations = parsed.file.declarations.mapNotNull { declaration ->
            when (declaration) {
                is KtClassOrObject, is KtNamedFunction, is KtTypeAlias -> (declaration as KtNamedDeclaration).name
                else -> null
            }
        }
        declarations + parsed.relativePath.substringAfterLast('/').substringBeforeLast('.')
    }.filter { it.firstOrNull()?.isUpperCase() == true }.toSet()

    private fun rootPackage(files: List<ParsedFile>): String? = files.mapNotNull { parsed ->
        val name = parsed.file.packageFqName.asString()
        val suffix = parsed.relativePath.split('/').dropLast(1).joinToString(".")
        when {
            suffix.isEmpty() -> name
            name == suffix -> ""
            name.endsWith(".$suffix") -> name.removeSuffix(".$suffix")
            else -> null
        }
    }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key?.takeIf(String::isNotEmpty)

    private fun preferences(parsed: List<List<ParsedFile>>, stems: List<List<Stem>>, folderForm: NameForm): FormPreferences {
        val identifiers = mutableMapOf<NameForm, Int>()
        val strings = mutableMapOf<NameForm, Int>()
        parsed.forEachIndexed { index, files ->
            val lowercase = stems[index].filterNot(Stem::singleWord).flatMap { stem ->
                listOf(NameForm.CAMEL, NameForm.SNAKE, NameForm.KEBAB, NameForm.LOWER).map { it to stem.forms.getValue(it) }
            }
            if (lowercase.isEmpty()) return@forEachIndexed
            files.forEach { file ->
                CodeText.tokens(file.file.text).forEach { (type, token) ->
                    when (type) {
                        KtTokens.IDENTIFIER -> lowercase.firstOrNull { it.second == token }?.let { identifiers.merge(it.first, 1, Int::plus) }
                        KtTokens.REGULAR_STRING_PART -> lowercase.forEach { (form, spelling) ->
                            val count = Regex("(?<![A-Za-z0-9])${Regex.escape(spelling)}(?![A-Za-z0-9])").findAll(token).count()
                            if (count > 0) strings.merge(form, count, Int::plus)
                        }
                    }
                }
            }
        }
        return FormPreferences(mapOf(
            NameContext.IDENTIFIER to (identifiers.maxByOrNull { it.value }?.key ?: NameForm.CAMEL),
            NameContext.STRING to (strings.maxByOrNull { it.value }?.key ?: NameForm.SNAKE),
            NameContext.SEGMENT to folderForm,
        ))
    }

    private fun declaredNames(parsed: List<List<ParsedFile>>, normalizers: List<FeatureNormalizer>, members: Boolean): Set<String> =
        parsed.flatMapIndexed { index, files ->
            files.flatMap { file ->
                PsiTreeUtil.findChildrenOfType(file.file, KtNamedDeclaration::class.java)
                    .filter { declaration ->
                        !members || declaration.parent is KtClassBody ||
                            (declaration is KtParameter && declaration.hasValOrVar() && declaration.parent?.parent is KtPrimaryConstructor)
                    }
                    .mapNotNull { it.name }
                    .map { CodeText.lexable(normalizers[index].identifier(it)) }
            }
        }.toSet()

    private fun removeDuplicates(files: MutableList<TemplateFile>) {
        val owners = mutableMapOf<String, TemplateFile>()
        files.sortedByDescending { it.support }.forEach { file ->
            file.declarations.removeIf { declaration ->
                if (declaration.visibility == "private") return@removeIf false
                val key = "${file.packageName}:${declaration.kind == "function"}:${declaration.name}:${declaration.parameters?.map { it.type }}"
                val owner = owners.putIfAbsent(key, file)
                (owner != null && owner !== file).also { duplicate ->
                    if (duplicate) findings.add(FindingKind.WARNING, declaration.location, "also declared in ${Findings.display(owner!!.path)}; kept there")
                }
            }
        }
    }

    private fun dropInvalidFiles(files: MutableList<TemplateFile>, integrity: ReferenceIntegrity, required: Int, sources: List<String>) {
        while (true) {
            val invalid = files.firstNotNullOfOrNull { file ->
                val single = spec(listOf(file), NameForm.LOWER, required, sources)
                try {
                    KotlinFeatureGenerator().generate(single, sampleValues(single))
                    null
                } catch (failure: IllegalArgumentException) {
                    file to failure.message.orEmpty()
                }
            } ?: return
            files.remove(invalid.first)
            findings.add(FindingKind.WARNING, invalid.first.path, "left out: generated code would be invalid (${invalid.second})")
            integrity.apply(files)
        }
    }

    private fun spec(files: List<TemplateFile>, folderForm: NameForm, required: Int, sources: List<String>): FeatureSpec {
        val owners = files.flatMap { file -> file.declarations.filter { it.visibility != "private" }.map { it.name to file.packageName } }
            .filter { (_, packageName) -> packageName != null }.toMap()
        val specFiles = files.map { file ->
            val declarations = file.declarations.map(::declaration)
            FeatureSpecFile(file.path, KotlinFileSpec(file.packageName, imports(file, declarations, owners, required), declarations))
        }
        val usesBasePackage = specFiles.any { file ->
            (listOfNotNull(file.structure.packageName) + file.structure.imports).any { BASE_PACKAGE_PLACEHOLDER in it }
        }
        val variables = linkedMapOf(FEATURE_NAME_VARIABLE to FeatureVariable(FEATURE_NAME_VARIABLE_TYPE))
        if (usesBasePackage) variables[BASE_PACKAGE_VARIABLE] = FeatureVariable(PACKAGE_VARIABLE_TYPE)
        return FeatureSpec(
            version = SPEC_VERSION,
            kind = FEATURE_SPEC_KIND,
            source = FeatureSpecSource(sources, options.minSupport),
            variables = variables,
            output = FeatureOutput(folderForm.placeholder),
            files = specFiles,
        )
    }

    private fun imports(file: TemplateFile, declarations: List<KotlinDeclarationSpec>, owners: Map<String, String?>, required: Int): List<String> {
        val rendered = renderer.render(KotlinFileSpec(null, emptyList(), declarations))
        val referenced = CodeText.references(rendered).map { it.name }.toSet()
        val delegates = " by " in rendered
        val own = owners.filterKeys { CodeText.lexable(it) in referenced }
            .filterValues { it != file.packageName }
            .map { (name, packageName) -> ImportCandidate("$packageName.$name", null, required) }
        val external = file.imports.filterNot { it.alias == null && it.name in owners }
            .groupBy { if (it.path.endsWith(".*")) it.path else it.name }.values
            .flatMap { candidates ->
                val best = candidates.maxBy { it.support }
                if (best.alias == null && best.name.firstOrNull()?.isLowerCase() == true) candidates.filter { it === best || it.support >= required }
                else listOf(best)
            }
            .filter { candidate ->
                when {
                    candidate.path.endsWith(".*") -> candidate.support >= required
                    CodeText.lexable(candidate.name) in referenced -> true
                    candidate.name in DELEGATE_OPERATORS -> delegates && candidate.support >= required
                    else -> candidate.name in IMPLICIT_OPERATORS && candidate.support >= required
                }
            }
            .filterNot { file.packageName != null && it.alias == null && it.packageName == file.packageName }
        return (own + external).map { it.text }.distinct().sorted()
    }

    private fun declaration(value: TemplateDeclaration): KotlinDeclarationSpec = KotlinDeclarationSpec(
        kind = value.kind,
        name = value.name,
        visibility = value.visibility,
        modifiers = value.modifiers.toList(),
        annotations = value.annotations.toList(),
        typeParameters = value.typeParameters,
        constructor = value.constructor?.map(::parameter),
        constructorAnnotations = value.constructorAnnotations.toList(),
        constructorVisibility = value.constructorVisibility,
        supertypes = value.supertypes.toList(),
        members = value.members.map(::declaration),
        parameters = value.parameters?.map(::parameter),
        receiverType = value.receiverType,
        returns = value.returns,
        body = when (val body = value.body) {
            null -> null
            EmptyBody -> KotlinFunctionBody(empty = true)
            SlotBody -> KotlinFunctionBody(slot = true)
            is BlockBody -> if (body.statements.isEmpty()) KotlinFunctionBody(slot = true) else KotlinFunctionBody(code = CodeRenderer.statements(body.statements))
            is ExpressionBody -> KotlinFunctionBody(`return` = CodeRenderer.render(body.code))
        },
        type = value.type,
        mutable = value.mutable.takeIf { it },
        initializer = value.initializer?.let { CodeRenderer.render(it) },
        delegate = value.delegate?.let { CodeRenderer.render(it) },
        getter = value.getter?.let { CodeRenderer.render(it) },
        setterVisibility = value.setterVisibility,
        arguments = value.arguments,
    )

    private fun parameter(value: TemplateParameter) = KotlinParameterSpec(
        name = value.name,
        type = value.type,
        default = value.default?.let { CodeRenderer.render(it) },
        property = value.property,
        visibility = value.visibility,
        modifiers = value.modifiers,
        annotations = value.annotations.toList(),
    )

    private fun sampleValues(spec: FeatureSpec) = buildMap {
        put(FEATURE_NAME_VARIABLE, SAMPLE_NAME)
        if (BASE_PACKAGE_VARIABLE in spec.variables) put(BASE_PACKAGE_VARIABLE, SAMPLE_PACKAGE)
    }

    private companion object {
        const val EPSILON = 1e-9
        const val SAMPLE_NAME = "SampleFeature"
        const val SAMPLE_PACKAGE = "com.example.features"
        val DELEGATE_OPERATORS = setOf("getValue", "setValue", "provideDelegate")
        val IMPLICIT_OPERATORS = setOf(
            "invoke", "get", "set", "contains", "iterator", "next", "hasNext", "plus", "minus", "times", "div", "rem",
            "rangeTo", "compareTo", "unaryPlus", "unaryMinus", "not", "inc", "dec", "plusAssign", "minusAssign",
            "component1", "component2", "component3", "component4", "component5",
        )
    }
}
