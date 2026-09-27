package com.danylom73.adapter.analysis.kotlin.pattern

import com.danylom73.adapter.analysis.kotlin.KotlinSourceAnalyzer
import com.danylom73.adapter.generation.structural.StructuralFeatureGenerator
import com.danylom73.domain.model.*
import com.danylom73.domain.port.PatternExtractor
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.*
import java.nio.file.Path

/** Conservative source profiles. Source implementations are evidence, never output templates. */
class KotlinPatternExtractor : PatternExtractor {
    override fun extract(structure: ReferenceFeatureStructure, selectedPaths: Collection<Path>): PatternExtractionResult =
        KotlinSourceAnalyzer().use { parser -> ExtractionSession(structure, selectedPaths, parser).extract() }
}

internal class ExtractionSession(
    val structure: ReferenceFeatureStructure,
    selectedPaths: Collection<Path>,
    val parser: KotlinSourceAnalyzer,
) {
    val diagnostics = mutableListOf<ExtractionDiagnostic>()
    val patterns = linkedSetOf<String>()
    private val selected = structure.files.filter { it.relativePath in selectedPaths }
    val sources = selected.map { ParsedSource(structure.featureRoot.resolve(it.relativePath), parser.parse(it.relativePath.fileName.toString(), it.sourceContent), it.relativePath) }
    val index = KotlinProjectIndex(structure.projectRoot, parser, sources)
    val recognition = PatternRecognition(index)
    val targets = linkedMapOf<String, Target>()
    val holders = mutableListOf<HolderPattern>()
    private val outputs = linkedMapOf<String, Output>()
    private var stem = ""
    private var packageRoot = ""
    private var generatedPackageRoot = ""

    init {
        require(selectedPaths.isNotEmpty()) { "select at least one file" }
        require(selectedPaths.all { path -> structure.files.any { it.relativePath == path } }) { "selected file is outside the feature" }
    }

    fun extract(): PatternExtractionResult {
        try {
            selected.filter { it.syntaxErrors.isNotEmpty() }.forEach { error("SOURCE_SYNTAX", it.relativePath.toString(), it.syntaxErrors.joinToString()) }
            if (diagnostics.any { it.severity == "error" }) return result(null)
            sources.flatMap(index::allSymbols).filter { it.declaration.parent is KtFile }.forEach { symbol ->
                recognition.recognize(symbol)?.let { holders += it }
            }
            val stems = holders.map { it.symbol.declaration.name!!.removeSuffix("ViewModel").removeSuffix("Presenter").removeSuffix("ScreenModel") }
            stem = if (stems.isEmpty()) pascal(structure.name) else stems.minBy(String::length).takeIf { shortest -> stems.all { it.startsWith(shortest) } }
                ?: throw UnsupportedPattern("Several unrelated holders selected (${stems.joinToString()}); select one feature at a time")
            val rootCandidates = sources.map { source ->
                val suffix = source.selectedPath!!.parent?.joinToString(".").orEmpty()
                source.file.packageFqName.asString().let { if (suffix.isEmpty()) it else it.removeSuffix(".$suffix") }
            }.distinct()
            require(rootCandidates.size == 1) { "selected files do not share a package layout; split the extraction or author the v2 template" }
            packageRoot = rootCandidates.single()
            generatedPackageRoot = packageRoot.substringBeforeLast('.', "").let {
                listOf(it, "{{ featureName.camel }}").filter(String::isNotEmpty).joinToString(".")
            }
            holders.forEach { register(it.symbol, "holder") }
            val profiles = HolderProfiles(this)
            holders.forEach { holder -> guard(holder.symbol.qualifiedName) { profiles.prepare(holder) } }

            // Explicitly selected message/state files also work without a holder. Names are a hint only here.
            sources.flatMap(index::allSymbols).filter { it.declaration.parent is KtFile && it.qualifiedName !in targets }.forEach { symbol ->
                val name = symbol.declaration.name.orEmpty()
                if (name.endsWith("State") || name.endsWith("UiState") || name.endsWith("Model") && !name.endsWith("ViewModel") && !name.endsWith("ScreenModel")) register(symbol, "state")
                else if (listOf("Intent", "Event", "Effect", "Action").any(name::endsWith)) register(symbol, "message")
            }
            holders.forEach { holder -> guard(holder.symbol.qualifiedName) {
                val output = output(targets.getValue(holder.symbol.qualifiedName))
                output.declarations += profiles.emit(holder, output)
                patterns += holder.kind
            } }

            sources.forEach { source -> guard(source.path.toString()) { emitFunctions(source) } }

            sources.forEach { source ->
                val remaining = source.file.declarations.filter { declaration ->
                    declaration is KtClassOrObject && index.allSymbols(source).firstOrNull { it.declaration == declaration }?.qualifiedName !in targets
                }
                remaining.forEach { declaration ->
                    if (declaration.hasModifier(KtTokens.PRIVATE_KEYWORD)) warn("DECLARATION_OMITTED", source.path.toString(), "${(declaration as? KtNamedDeclaration)?.name}: private implementation helper removed")
                    else if (listOf("UseCase", "Repository", "Service", "Factory").any { (declaration as? KtNamedDeclaration)?.name?.endsWith(it) == true })
                        warn("DECLARATION_OMITTED", source.path.toString(), "${(declaration as KtNamedDeclaration).name}: business/creation dependency removed")
                    else if (declaration is KtClass && declaration.isInterface()) guard(source.path.toString()) { emitContract(source, declaration) }
                    else if (declaration is KtClassOrObject && declaration.name?.endsWith("Reducer") == true) guard(source.path.toString()) { emitReducer(source, declaration) }
                    else if (listOf("ViewModel", "Presenter", "ScreenModel", "Store", "Controller").any { (declaration as? KtNamedDeclaration)?.name?.endsWith(it) == true })
                        error("UNKNOWN_ARCHITECTURE", source.path.toString(), "${(declaration as KtNamedDeclaration).name}: inheritance/contracts do not match a supported profile")
                    else warn("DECLARATION_OMITTED", source.path.toString(), "${(declaration as? KtNamedDeclaration)?.name}: unsupported helper declaration was omitted")
                }
            }
            val handled = mutableSetOf<String>()
            while (true) {
                val target = targets.values.firstOrNull { it.role != "holder" && it.symbol.qualifiedName !in handled } ?: break
                handled += target.symbol.qualifiedName
                guard(target.symbol.qualifiedName) {
                    val reduced = model(target)
                    if (target.nested) {
                        val owner = (target.symbol.declaration.parent as KtClassBody).parent as KtClassOrObject
                        val ownerTarget = targets.values.single { it.symbol.declaration == owner }
                        val ownerOutput = output(ownerTarget)
                        val position = ownerOutput.declarations.indexOfFirst { it.name == ownerTarget.name }
                        require(position >= 0) { "Nested state owner ${owner.name} was not generated" }
                        val parent = ownerOutput.declarations[position]
                        if (parent.members.none { it.name == reduced.name }) ownerOutput.declarations[position] = parent.copy(members = parent.members + reduced)
                    } else output(target).declarations += reduced
                }
            }
            val files = outputs.values.filter { it.declarations.isNotEmpty() }.map { output ->
                require(output.imports.groupBy { it.substringAfterLast('.') }.values.none { it.size > 1 }) {
                    "Conflicting import names in ${output.path}; an explicit import alias is required"
                }
                FeatureSpecFile(sourcePath = output.sourcePath, path = output.path, language = "kotlin", role = output.role,
                    structure = KotlinFileSpec(output.packageName, output.imports.sorted(), output.declarations.toList()))
            }
            if (files.isEmpty()) error("NO_SUPPORTED_PATTERN", structure.name, "No supported Kotlin feature declarations were found")
            if (diagnostics.any { it.severity == "error" }) return result(null)
            val spec = FeatureSpec(CURRENT_SPEC_VERSION, FEATURE_SPEC_KIND, FeatureSpecSource(structure.name),
                mapOf("featureName" to FeatureVariable(FEATURE_NAME_VARIABLE_TYPE)), FeatureOutput("{{ featureName.camel }}"), files)
            // The extracted contract must be usable by the same generator as a hand-written one.
            StructuralFeatureGenerator().generate(spec, mapOf("featureName" to "ExtractedFeature"))
            return result(spec)
        } catch (failure: IllegalArgumentException) {
            error("EXTRACTION_UNSUPPORTED", structure.name, failure.message ?: "unsupported source structure")
            return result(null)
        }
    }

    fun register(symbol: KotlinSymbol, role: String): Target {
        targets[symbol.qualifiedName]?.let { return it }
        // Nested states remain nested; references use their original owner in this first profile.
        val parent = symbol.declaration.parent as? KtClassBody
        val owner = parent?.parent as? KtClassOrObject
        if (owner != null && owner !is KtObjectDeclaration) {
            val ownerSymbol = index.allSymbols(symbol.source).first { it.declaration == owner }
            if (ownerSymbol.qualifiedName in targets) {
                val existing = targets.getValue(ownerSymbol.qualifiedName)
                return Target(symbol, role, "${existing.name}.${symbol.declaration.name}", existing.packageName, existing.path, nested = true)
                    .also { targets[symbol.qualifiedName] = it }
            }
        }
        val selectedPath = symbol.source.selectedPath
        val originalName = symbol.declaration.name ?: throw UnsupportedPattern("anonymous declarations cannot be extracted")
        val name = rename(originalName).let { renamed ->
            if (selectedPath == null && renamed == originalName) "{{ featureName.pascal }}$originalName" else renamed
        }
        val pkg = if (selectedPath == null) "$generatedPackageRoot.model" else packageFor(symbol.source)
        val path = selectedPath?.joinToString("/")?.let(::rename) ?: "model/$name.kt"
        val target = Target(symbol, role, name, pkg, path)
        targets[symbol.qualifiedName] = target
        if (selectedPath == null) warn("RELATED_TYPE_ADDED", symbol.source.path.toString(), "Added minimal $role $originalName referenced by a selected architecture contract")
        return target
    }

    fun registerType(text: String, source: ParsedSource, role: String): Target? {
        var found: Target? = null
        PatternRecognition.TYPE_TOKEN.findAll(text).forEach { match ->
            val token = match.value
            if (token in PatternRecognition.TYPE_WORDS) return@forEach
            val fq = index.qualifiedName(token, source)
            if (fq !in KotlinProjectIndex.FRAMEWORK_TYPES && fq !in WRAPPERS && !fq.startsWith("kotlin.")) {
                val symbol = index.find(fq) ?: throw UnsupportedPattern("Cannot resolve architectural type $token from ${source.path}; include its source in the project")
                found = register(symbol, role)
            }
        }
        return found
    }

    fun type(text: String, source: ParsedSource, out: Output, allowInfrastructure: Boolean = false): String =
        PatternRecognition.TYPE_TOKEN.replace(text) { match ->
            val token = match.value
            if (token in PatternRecognition.TYPE_WORDS || text.drop(match.range.last + 1).trimStart().startsWith(':')) token
            else {
                val fq = index.qualifiedName(token, source)
                val target = targets[fq]
                if (target != null) reference(target, out)
                else if (fq.startsWith("kotlin.") || fq in KotlinProjectIndex.FRAMEWORK_TYPES || fq in WRAPPERS || allowInfrastructure && index.find(fq) != null) imported(fq, out)
                else throw UnsupportedPattern("Type $token is not part of the generated contract")
            }
        }

    fun imported(fq: String, out: Output): String {
        if (fq !in KotlinProjectIndex.BUILTINS.values && fq.substringBeforeLast('.') != out.packageName) out.imports += fq
        return fq.substringAfterLast('.')
    }

    fun reference(target: Target, out: Output): String {
        if (target.packageName != out.packageName) {
            var root = target
            while (root.nested) {
                val owner = (root.symbol.declaration.parent as KtClassBody).parent as KtClassOrObject
                root = targets.values.single { it.symbol.declaration == owner }
            }
            out.imports += "${root.packageName}.${root.name}"
        }
        return target.name
    }

    fun initial(text: String, source: ParsedSource, out: Output, original: KtExpression? = null): String {
        val raw = text.trim()
        val plain = raw.substringBefore('<').substringAfterLast('.').removeSuffix("?")
        val rendered = type(raw, source, out)
        if (raw.endsWith('?')) return "null"
        when (plain) {
            "Boolean" -> return "false"
            "String" -> return "\"\""
            "Int", "Short", "Byte" -> return "0"
            "Long" -> return "0L"
            "Float" -> return "0f"
            "Double" -> return "0.0"
            "Char" -> return "'\\u0000'"
            "List", "Collection" -> return "emptyList()"
            "Set" -> return "emptySet()"
            "Map" -> return "emptyMap()"
            "MutableList" -> return "mutableListOf()"
            "MutableSet" -> return "mutableSetOf()"
            "MutableMap" -> return "mutableMapOf()"
            "PagingData" -> return "${imported("androidx.paging.PagingData", out)}.empty()"
            "Unit" -> return "Unit"
        }
        val target = targets[index.qualifiedName(raw, source)] ?: throw UnsupportedPattern("No minimal initial value for $text")
        val declaration = target.symbol.declaration
        if (declaration is KtObjectDeclaration) return rendered
        if (declaration.hasModifier(KtTokens.SEALED_KEYWORD) || (declaration as? KtClass)?.isInterface() == true || (declaration as? KtClass)?.isEnum() == true) {
            val expression = original?.text?.trim().orEmpty()
            val branchName = expression.substringBefore('(').substringAfterLast('.')
            val branch = declaration.declarations.filterIsInstance<KtClassOrObject>().firstOrNull { it.name == branchName }
            if (branch != null) return "$rendered.$branchName" + if (branch is KtObjectDeclaration || branch is KtEnumEntry) "" else "()"
            throw UnsupportedPattern("$text is sealed/interface/enum; its initial branch cannot be established from the initializer")
        }
        return "$rendered()"
    }

    fun inferType(expression: KtExpression?, source: ParsedSource): String? {
        val text = expression?.text?.trim() ?: return null
        if (text == "true" || text == "false") return "Boolean"
        if (expression is KtStringTemplateExpression) return "String"
        if (text.matches(Regex("-?[0-9_]+[lL]"))) return "Long"
        if (text.matches(Regex("-?[0-9_]+"))) return "Int"
        val call = terminalCall(expression)
        if (call != null) {
            val callee = call.calleeExpression?.text ?: return null
            val args = call.typeArguments.mapNotNull { it.typeReference?.text }
            if (callee in setOf("emptyList", "emptySet", "emptyMap", "mutableListOf", "mutableSetOf", "mutableMapOf") && args.isNotEmpty()) {
                val type = mapOf("emptyList" to "List", "emptySet" to "Set", "emptyMap" to "Map", "mutableListOf" to "MutableList", "mutableSetOf" to "MutableSet", "mutableMapOf" to "MutableMap").getValue(callee)
                return "$type<${args.joinToString()}>"
            }
            if (expression is KtDotQualifiedExpression && callee in setOf("initial", "empty")) {
                return expression.receiverExpression.text + if (args.isEmpty()) "" else args.joinToString(", ", "<", ">")
            }
            val candidate = (expression as? KtDotQualifiedExpression)?.let { "${it.receiverExpression.text}.$callee" } ?: callee
            if (index.resolve(candidate, source) != null) return candidate
        }
        if (expression is KtDotQualifiedExpression) {
            val symbol = index.resolve(text, source)
            if (symbol?.declaration is KtObjectDeclaration) return text.substringBeforeLast('.')
        }
        return null
    }

    fun function(function: KtNamedFunction, source: ParsedSource, out: Output, required: Boolean = false): KotlinDeclarationSpec? {
        if (function.hasModifier(KtTokens.PRIVATE_KEYWORD)) return null
        if (function.typeParameters.isNotEmpty() || function.receiverTypeReference != null) {
            if (required) throw UnsupportedPattern("Generic or extension override ${function.name} needs an explicit template")
            warn("METHOD_OMITTED", source.path.toString(), "${function.name}: generic/extension API is not inferred")
            return null
        }
        val returns = function.typeReference?.text ?: if (function.hasBlockBody() || !function.hasBody()) "Unit" else null
        if (returns !in setOf("Unit", "kotlin.Unit")) {
            if (required) throw UnsupportedPattern("Override ${function.name} returns $returns; no behavior can be inferred")
            warn("METHOD_OMITTED", source.path.toString(), "${function.name}: non-Unit or inferred expression result requires a manual implementation")
            return null
        }
        return try {
            val parameters = function.valueParameters.map { parameter ->
                KotlinParameterSpec(parameter.name!!, type(requireNotNull(parameter.typeReference).text, source, out))
            }
            KotlinDeclarationSpec("function", function.name!!, visibility = visibility(function),
                modifiers = listOfNotNull("override".takeIf { required }, "suspend".takeIf { function.hasModifier(KtTokens.SUSPEND_KEYWORD) }),
                parameters = parameters, returns = "Unit", body = KotlinFunctionBody(empty = true))
        } catch (failure: UnsupportedPattern) {
            if (required) throw failure
            warn("METHOD_OMITTED", source.path.toString(), "${function.name}: ${failure.message}")
            null
        }
    }

    private fun model(target: Target): KotlinDeclarationSpec {
        val declaration = target.symbol.declaration
        val out = output(target)
        fun reduce(current: KtClassOrObject, name: String, parent: String? = null, parentInterface: Boolean = false, inheritedParcelable: Boolean = false): KotlinDeclarationSpec {
            val klass = current as? KtClass
            val kind = when { current is KtEnumEntry -> "enum-entry"; current is KtObjectDeclaration -> "object"; klass?.isInterface() == true -> "interface"; else -> "class" }
            val modifiers = listOfNotNull("sealed".takeIf { current.hasModifier(KtTokens.SEALED_KEYWORD) }, "enum".takeIf { klass?.isEnum() == true })
            val parcelable = inheritedParcelable || parent == null && (target.parcelable || current.superTypeListEntries.any { index.qualifiedName(it.typeReference?.text.orEmpty(), target.symbol.source) == "android.os.Parcelable" })
            val supers = if (parent != null && kind != "enum-entry") listOf(parent + if (parentInterface) "" else "()")
                else if (parcelable) listOf(imported("android.os.Parcelable", out)) else current.superTypeListEntries.mapNotNull {
                    val fq = index.qualifiedName(it.typeReference?.text.orEmpty(), target.symbol.source)
                    fq.takeIf { it in setOf("com.airbnb.mvrx.MavericksState", "com.slack.circuit.runtime.CircuitUiState") }?.let { imported(it, out) }
                }
            val nested = current.declarations.filterIsInstance<KtClassOrObject>().filterNot { it is KtObjectDeclaration && it.isCompanion() }.map {
                reduce(it, it.name!!, if ("sealed" in modifiers || "enum" in modifiers) name else null, klass?.isInterface() == true, parcelable && "sealed" in modifiers)
            }
            val fields = klass?.primaryConstructorParameters.orEmpty().filter { it.typeReference?.text?.contains("->") == true && it.typeReference?.text?.substringAfterLast("->")?.trim() == "Unit" }.map {
                val callback = it.typeReference?.typeElement as? KtFunctionType
                val arity = callback?.parameters?.size ?: 0
                val emptyCallback = if (arity <= 1) "{}" else List(arity) { "_" }.joinToString(", ", "{ ", " -> }")
                KotlinParameterSpec(it.name!!, type(it.typeReference!!.text, target.symbol.source, out), default = emptyCallback, property = "val")
            }
            val mavericks = "MavericksState" in supers && kind == "class" && "sealed" !in modifiers
            // Mavericks validates the data-class state contract at runtime, beyond Kotlin type checking.
            val constructor = if (mavericks && fields.isEmpty()) listOf(KotlinParameterSpec("initialized", "Boolean", default = "false", property = "val")) else fields
            return KotlinDeclarationSpec(kind, name, modifiers = modifiers + if (mavericks) listOf("data") else emptyList(), annotations = if (parcelable && "sealed" !in modifiers && kind in setOf("class", "object")) listOf("@${imported("kotlinx.parcelize.Parcelize", out)}") else emptyList(),
                constructor = constructor.takeIf { it.isNotEmpty() }, supertypes = supers, members = nested)
        }
        warn("MODEL_REDUCED", target.symbol.source.path.toString(), "${declaration.name}: removed data fields, payloads, factories and implementations; retained type hierarchy and supported callbacks")
        return reduce(declaration, if (target.nested) declaration.name!! else target.name)
    }

    private fun emitFunctions(source: ParsedSource) {
        val functions = source.file.declarations.filterIsInstance<KtNamedFunction>()
        val composables = functions.filter { function -> function.annotationEntries.any { it.shortName?.asString() == "Composable" } &&
            function.annotationEntries.none { it.shortName?.asString()?.contains("Preview") == true } && !function.hasModifier(KtTokens.PRIVATE_KEYWORD) }
        if (composables.isEmpty()) {
            functions.filter { it.name in setOf("reduce", "reducer", "update") }.forEach { function ->
                val out = output(source, "Reducer")
                out.declarations += reducerFunction(function, source, out)
                patterns += "identity-reducer"
            }
            return
        }
        val out = output(source, "Compose")
        composables.forEach { function ->
            val parameters = function.valueParameters.mapNotNull { parameter ->
                try { KotlinParameterSpec(parameter.name!!, type(parameter.typeReference?.text ?: throw UnsupportedPattern("inferred parameter type"), source, out)) }
                catch (_: UnsupportedPattern) { warn("UI_PARAMETER_REMOVED", source.path.toString(), "${function.name}.${parameter.name}: removed UI/business dependency"); null }
            }.toMutableList()
            val calledNames = PsiTreeUtil.findChildrenOfType(function, KtCallExpression::class.java).flatMap { call ->
                call.typeArguments.mapNotNull { it.typeReference?.text }
            }
            val holder = holders.singleOrNull { candidate ->
                function.valueParameters.any { it.typeReference?.text?.let { type -> index.qualifiedName(type, source) } == candidate.symbol.qualifiedName } ||
                    calledNames.any { index.qualifiedName(it, source) == candidate.symbol.qualifiedName }
            }
            var body = KotlinFunctionBody(empty = true)
            if (holder != null) {
                val target = targets.getValue(holder.symbol.qualifiedName)
                val parameterName = function.valueParameters.firstOrNull { it.typeReference?.text?.let { index.qualifiedName(it, source) } == holder.symbol.qualifiedName }?.name ?: "viewModel"
                if (parameters.none { it.name == parameterName }) parameters += KotlinParameterSpec(parameterName, reference(target, out))
                if (holder.kind == "orbit-mvi") {
                    out.imports += "org.orbitmvi.orbit.compose.collectAsState"
                    body = KotlinFunctionBody(code = "val state = $parameterName.collectAsState().value")
                } else {
                    val state = output(target).declarations.flatMap { it.members }.firstOrNull { it.visibility != "private" && it.type?.startsWith("StateFlow<") == true }
                    if (state != null) {
                        out.imports += "androidx.compose.runtime.collectAsState"
                        body = KotlinFunctionBody(code = "val state = $parameterName.${state.name}.collectAsState().value")
                    }
                }
            }
            out.declarations += KotlinDeclarationSpec("function", rename(function.name!!), visibility = visibility(function),
                annotations = listOf("@${imported("androidx.compose.runtime.Composable", out)}"), parameters = parameters, returns = "Unit", body = body)
            warn("UI_REDUCED", source.path.toString(), "${function.name}: removed UI, navigation, DI defaults and effect handling; retained safe parameters and recognized state subscription")
        }
        patterns += "compose-ui"
    }

    private fun emitContract(source: ParsedSource, declaration: KtClass) {
        val out = output(source, "Contract")
        require(declaration.superTypeListEntries.isEmpty() && declaration.typeParameters.isEmpty()) { "Generic/inherited contract ${declaration.name} requires an explicit template" }
        val functions = declaration.declarations.filterIsInstance<KtNamedFunction>().map {
            function(it, source, out, required = true)!!.copy(modifiers = emptyList(), body = null)
        }
        require(declaration.declarations.all { it is KtNamedFunction }) { "Contract ${declaration.name} contains unsupported properties or nested declarations" }
        out.declarations += KotlinDeclarationSpec("interface", rename(declaration.name!!), members = functions)
        patterns += "interface-contract"
    }

    private fun emitReducer(source: ParsedSource, declaration: KtClassOrObject) {
        require(declaration.superTypeListEntries.isEmpty()) { "Framework reducer ${declaration.name} requires a framework-specific profile" }
        val out = output(source, "Reducer")
        val methods = declaration.declarations.filterIsInstance<KtNamedFunction>().filterNot { it.hasModifier(KtTokens.PRIVATE_KEYWORD) }
        require(methods.isNotEmpty()) { "Reducer ${declaration.name} has no reducible public functions" }
        out.declarations += KotlinDeclarationSpec(if (declaration is KtObjectDeclaration) "object" else "class", rename(declaration.name!!),
            members = methods.map { reducerFunction(it, source, out) })
        patterns += "identity-reducer"
    }

    private fun reducerFunction(function: KtNamedFunction, source: ParsedSource, out: Output): KotlinDeclarationSpec {
        require(function.typeParameters.isEmpty()) { "Generic reducer requires an explicit template" }
        val returns = function.typeReference?.text ?: throw UnsupportedPattern("Reducer ${function.name} needs an explicit return type")
        val parameter = function.valueParameters.filter { it.typeReference?.text == returns }
        val receiver = function.receiverTypeReference?.text
        require(parameter.size == 1 || receiver == returns && parameter.isEmpty()) { "Reducer ${function.name} must return its single input state type" }
        registerType(returns, source, "state")
        function.valueParameters.filter { it !in parameter }.forEach { registerType(it.typeReference!!.text, source, "message") }
        return KotlinDeclarationSpec("function", rename(function.name!!), parameters = function.valueParameters.map { KotlinParameterSpec(it.name!!, type(it.typeReference!!.text, source, out)) },
            receiverType = receiver?.let { type(it, source, out) }, returns = type(returns, source, out), body = KotlinFunctionBody(`return` = parameter.singleOrNull()?.name ?: "this"))
    }

    fun output(target: Target): Output = outputs.getOrPut(target.path) {
        Output(target.path, target.packageName, target.role, target.symbol.source.selectedPath?.joinToString("/"))
    }
    private fun output(source: ParsedSource, role: String): Output {
        val path = rename(source.selectedPath!!.joinToString("/"))
        return outputs.getOrPut(path) { Output(path, packageFor(source), role, source.selectedPath.joinToString("/")) }
    }
    private fun packageFor(source: ParsedSource) = source.file.packageFqName.asString().replaceFirst(packageRoot, generatedPackageRoot)
    private fun rename(value: String): String = value.replace(stem, "{{ featureName.pascal }}")
    fun warn(code: String, location: String, message: String) { diagnostics += ExtractionDiagnostic("warning", code, location, message) }
    fun error(code: String, location: String, message: String) { diagnostics += ExtractionDiagnostic("error", code, location, message) }
    fun guard(location: String, action: () -> Unit) { try { action() } catch (failure: IllegalArgumentException) { error("UNSUPPORTED_PATTERN", location, failure.message.orEmpty()) } }
    private fun result(spec: FeatureSpec?) = PatternExtractionResult(spec, patterns.toList(), diagnostics.toList(), index.contextFiles.map(Path::toString).sorted())

    companion object {
        val WRAPPERS = setOf("androidx.paging.PagingData", "kotlinx.coroutines.channels.BufferOverflow")
        fun visibility(declaration: KtDeclaration): String? = when {
            declaration.hasModifier(KtTokens.PRIVATE_KEYWORD) -> "private"
            declaration.hasModifier(KtTokens.PROTECTED_KEYWORD) -> "protected"
            declaration.hasModifier(KtTokens.INTERNAL_KEYWORD) -> "internal"
            else -> null
        }
        private fun pascal(value: String) = value.split(Regex("[^A-Za-z0-9]+")).joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }
    }
}

internal class UnsupportedPattern(message: String) : IllegalArgumentException(message)
internal data class Target(val symbol: KotlinSymbol, val role: String, val name: String, val packageName: String, val path: String, val nested: Boolean = false, var parcelable: Boolean = false)
internal data class Output(val path: String, val packageName: String, val role: String, val sourcePath: String?, val imports: MutableSet<String> = linkedSetOf(), val declarations: MutableList<KotlinDeclarationSpec> = mutableListOf())
