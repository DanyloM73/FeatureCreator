package com.danylom73.adapter.analysis.kotlin.pattern

import com.danylom73.domain.model.KotlinDeclarationSpec
import com.danylom73.domain.model.KotlinFunctionBody
import com.danylom73.domain.model.KotlinParameterSpec
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.*

internal class HolderProfiles(private val session: ExtractionSession) {
    private data class Observable(val property: KtProperty, val kind: String, val valueType: String, val initial: KtExpression?, val call: KtCallExpression?)
    private data class Alias(val property: KtProperty, val producer: Observable, val operation: String?)
    private data class Prepared(val observables: List<Observable>, val aliases: List<Alias>, val state: String? = null, val effect: String? = null, val savedState: KtParameter? = null)
    private val prepared = mutableMapOf<String, Prepared>()

    fun prepare(holder: HolderPattern) = with(session) {
        val symbol = holder.symbol
        val declaration = symbol.declaration as KtClass
        when (holder.kind) {
            "orbit-mvi" -> {
                val orbit = holder.supers.single { it.name == PatternRecognition.ORBIT }
                require(orbit.arguments.size == 2) { "Only the two-parameter Orbit ContainerHost contract is supported" }
                val state = orbit.arguments[0]
                val effect = orbit.arguments[1]
                registerType(state, symbol.source, "state")
                registerType(effect, symbol.source, "message")
                // Also resolve custom base generic arguments (including the input Intent).
                declaration.superTypeListEntries.forEach { entry ->
                    val user = entry.typeReference?.typeElement as? KtUserType
                    user?.typeArguments?.forEach { registerType(it.typeReference!!.text, symbol.source, "message") }
                    require((entry as? KtSuperTypeCallEntry)?.valueArguments.orEmpty().isEmpty()) {
                        "Custom Orbit base constructor arguments require an explicit template"
                    }
                }
                val container = declaration.declarations.filterIsInstance<KtProperty>().singleOrNull { it.name == "container" }
                    ?: throw UnsupportedPattern("Orbit holder must explicitly declare its container")
                val call = terminalCall(container.initializer)
                require(call?.calleeExpression?.text?.let { index.qualifiedName(it, symbol.source) } == "org.orbitmvi.orbit.viewmodel.container") {
                    "Unsupported Orbit container factory; select the ViewModel container extension or author its structure"
                }
                val savedArg = argument(call, "savedStateHandle", 1)
                val saved = savedArg?.let { expression -> declaration.primaryConstructorParameters.singleOrNull { parameter ->
                    parameter.name == expression.text && parameter.typeReference?.text?.let { index.qualifiedName(it, symbol.source) } == "androidx.lifecycle.SavedStateHandle"
                } ?: throw UnsupportedPattern("savedStateHandle must refer to a SavedStateHandle constructor parameter") }
                if (saved != null || holder.supers.any { use -> use.symbol?.declaration?.text?.contains("Parcelable") == true }) {
                    registerType(state, symbol.source, "state")?.parcelable = true
                }
                val initial = argument(call, "initialState", 0)
                prepared[symbol.qualifiedName] = Prepared(listOf(Observable(container, "orbit", state, initial, call)), emptyList(), state, effect, saved)
                val abstractMembers = holder.supers.mapNotNull { it.symbol }.flatMap { it.declaration.declarations }
                    .filter { it.hasModifier(KtTokens.ABSTRACT_KEYWORD) }
                require(abstractMembers.all { it is KtNamedFunction && declaration.declarations.filterIsInstance<KtNamedFunction>().any { own -> own.name == it.name } || it is KtProperty && it.name == "container" }) {
                    "Custom Orbit base has additional abstract requirements; author them explicitly"
                }
            }
            "mavericks", "voyager-state-screen-model" -> {
                val name = if (holder.kind == "mavericks") PatternRecognition.MAVERICKS else PatternRecognition.VOYAGER
                val base = holder.supers.single { it.name == name }
                require(base.arguments.size == 1 && holder.supers.first().name == name) { "Custom state-holder wrappers require an explicit constructor profile" }
                registerType(base.arguments.single(), symbol.source, "state")
                prepared[symbol.qualifiedName] = Prepared(emptyList(), emptyList(), base.arguments.single())
            }
            "compose-presenter" -> {
                val present = declaration.declarations.filterIsInstance<KtNamedFunction>().single { it.name == "present" }
                val state = present.typeReference?.text ?: throw UnsupportedPattern("present() must have an explicit state return type")
                registerType(state, symbol.source, "state")
                prepared[symbol.qualifiedName] = Prepared(emptyList(), emptyList(), state)
            }
            else -> prepareObservables(holder)
        }
        declaration.declarations.filterIsInstance<KtNamedFunction>().filter { it.name in setOf("handleIntent", "onEvent", "accept", "dispatch", "processIntent") }.forEach { method ->
            method.valueParameters.forEach { parameter -> parameter.typeReference?.text?.let { registerType(it, symbol.source, "message") } }
        }
        // A callback in a state is an architectural link; its domain payload fields are still removed.
        targets.values.toList().filter { it.role == "state" }.forEach { target ->
            (target.symbol.declaration as? KtClass)?.primaryConstructorParameters.orEmpty().forEach { parameter ->
                val callback = parameter.typeReference?.typeElement as? KtFunctionType
                if (callback?.returnTypeReference?.text == "Unit") callback.parameters.forEach { parameter ->
                    parameter.typeReference?.text?.let { registerType(it, target.symbol.source, "message") }
                }
            }
        }
    }

    private fun prepareObservables(holder: HolderPattern) = with(session) {
        val properties = holder.symbol.declaration.declarations.filterIsInstance<KtProperty>()
        val publicProperties = properties.filterNot { it.hasModifier(KtTokens.PRIVATE_KEYWORD) }
        fun expression(property: KtProperty) = property.initializer ?: property.getter?.bodyExpression ?: property.delegateExpression
        fun alias(property: KtProperty): Pair<String, String?>? {
            val expr = expression(property)
            if (expr is KtNameReferenceExpression) return expr.getReferencedName() to null
            if (expr is KtDotQualifiedExpression && expr.receiverExpression is KtNameReferenceExpression) {
                val operation = terminalCall(expr)?.calleeExpression?.text
                if (operation in setOf("asStateFlow", "asSharedFlow", "receiveAsFlow")) return expr.receiverExpression.text to operation
            }
            return null
        }
        val publicAliases = publicProperties.mapNotNull { property -> alias(property)?.takeIf { pair -> properties.any { it.name == pair.first } }?.let { property to it } }
        val kept = properties.filter { property -> property in publicProperties || publicAliases.any { it.second.first == property.name } }
        val observables = kept.mapNotNull { property ->
            if (publicAliases.any { it.first == property }) return@mapNotNull null
            val expr = expression(property)
            val call = terminalCall(expr)
            val factory = call?.calleeExpression?.text?.let { index.qualifiedName(it, holder.symbol.source) }
            val declaredType = property.typeReference?.text
            val declaredOuter = declaredType?.substringBefore('<')?.let { index.qualifiedName(it, holder.symbol.source) }
            val kind = when (factory) {
                "kotlinx.coroutines.flow.MutableStateFlow" -> "state-flow"
                "kotlinx.coroutines.flow.MutableSharedFlow" -> "shared-flow"
                "kotlinx.coroutines.channels.Channel" -> "channel"
                "androidx.lifecycle.MutableLiveData" -> "live-data"
                "androidx.compose.runtime.mutableStateOf" -> if (property.hasDelegate()) "compose-delegate" else "compose-state"
                else -> when {
                    call?.calleeExpression?.text == "stateIn" && declaredOuter in setOf(null, "kotlinx.coroutines.flow.StateFlow") -> "derived-state-flow"
                    declaredOuter == "androidx.lifecycle.LiveData" -> "derived-live-data"
                    declaredOuter == "kotlinx.coroutines.flow.Flow" -> "derived-flow"
                    declaredType in setOf("Boolean", "String", "Int", "Long", "Float", "Double") -> "value"
                    else -> null
                }
            }
            if (kind == null) {
                warn("PROPERTY_OMITTED", holder.symbol.qualifiedName, "${property.name}: unsupported/inferred business property removed")
                return@mapNotNull null
            }
            val initial = if (kind == "derived-state-flow") argument(call, "initialValue", 2) else argument(call, "value", 0)
            val elementType = if (kind in setOf("value", "compose-delegate") && declaredType != null) declaredType
                else declaredType?.let(::typeArguments)?.singleOrNull() ?: call?.typeArguments?.singleOrNull()?.typeReference?.text ?: inferType(initial, holder.symbol.source)
                ?: throw UnsupportedPattern("Cannot establish ${property.name}'s state type; add an explicit source type or author v2")
            registerType(elementType, holder.symbol.source, if (kind in setOf("channel", "shared-flow")) "message" else "state")
            Observable(property, kind, elementType, initial, call)
        }
        val aliases = publicAliases.map { (property, alias) ->
            val producer = observables.singleOrNull { it.property.name == alias.first }
                ?: throw UnsupportedPattern("${property.name} refers to an unsupported state producer ${alias.first}")
            require(when (alias.second) {
                "asStateFlow" -> producer.kind == "state-flow"
                "asSharedFlow" -> producer.kind == "shared-flow"
                "receiveAsFlow" -> producer.kind == "channel"
                null -> producer.kind in setOf("state-flow", "derived-state-flow", "shared-flow", "live-data", "derived-live-data")
                else -> false
            }) { "${property.name}: unsupported alias operation ${alias.second} on ${producer.kind}" }
            Alias(property, producer, alias.second)
        }
        prepared[holder.symbol.qualifiedName] = Prepared(observables, aliases)
    }

    fun emit(holder: HolderPattern, out: Output): KotlinDeclarationSpec = with(session) {
        val source = holder.symbol.source
        val declaration = holder.symbol.declaration as KtClass
        val target = targets.getValue(holder.symbol.qualifiedName)
        val config = prepared[holder.symbol.qualifiedName] ?: throw UnsupportedPattern("Holder analysis failed")
        val members = mutableListOf<KotlinDeclarationSpec>()
        var constructor: List<KotlinParameterSpec>? = null
        val supers = when (holder.kind) {
            "orbit-mvi" -> {
                val state = type(config.state!!, source, out)
                val effect = type(config.effect!!, source, out)
                val saved = config.savedState?.let { parameter ->
                    constructor = listOf(KotlinParameterSpec(parameter.name!!, imported("androidx.lifecycle.SavedStateHandle", out)))
                    ", savedStateHandle = ${parameter.name}"
                }.orEmpty()
                out.imports += "org.orbitmvi.orbit.viewmodel.container"
                members += KotlinDeclarationSpec("property", "container", modifiers = listOf("override"),
                    type = "${imported("org.orbitmvi.orbit.Container", out)}<$state, $effect>",
                    initializer = "container<$state, $effect>(initialState = ${initial(config.state, source, out, config.observables.single().initial)}$saved)")
                declaration.superTypeListEntries.map { entry ->
                    type(entry.typeReference!!.text, source, out, allowInfrastructure = true) + if (entry is KtSuperTypeCallEntry) "()" else ""
                }
            }
            "mavericks" -> {
                val state = type(config.state!!, source, out)
                constructor = listOf(KotlinParameterSpec("initialState", state, default = initial(config.state, source, out)))
                listOf("${imported(PatternRecognition.MAVERICKS, out)}<$state>(initialState)")
            }
            "voyager-state-screen-model" -> listOf("${imported(PatternRecognition.VOYAGER, out)}<${type(config.state!!, source, out)}>(${initial(config.state, source, out)})")
            "compose-presenter" -> {
                members += KotlinDeclarationSpec("function", "present", modifiers = listOf("override"), annotations = listOf("@${imported("androidx.compose.runtime.Composable", out)}"),
                    returns = type(config.state!!, source, out), body = KotlinFunctionBody(`return` = initial(config.state, source, out)))
                declaration.superTypeListEntries.map { type(it.typeReference!!.text, source, out, allowInfrastructure = true) }
            }
            else -> {
                require(declaration.superTypeListEntries.all { entry ->
                    index.qualifiedName(entry.typeReference!!.text, source) in setOf(PatternRecognition.VIEWMODEL, "cafe.adriel.voyager.core.model.ScreenModel")
                }) { "Additional ViewModel interfaces/custom inheritance require explicit implementations" }
                declaration.superTypeListEntries.map { type(it.typeReference!!.text, source, out) + if (it is KtSuperTypeCallEntry) "()" else "" }
            }
        }
        config.observables.filter { it.kind != "orbit" }.forEach { observable ->
            val element = type(observable.valueType, source, out)
            val (propertyType, initializer) = when (observable.kind) {
                "state-flow" -> "${imported("kotlinx.coroutines.flow.MutableStateFlow", out)}<$element>" to "MutableStateFlow(${initial(observable.valueType, source, out, observable.initial)})"
                "derived-state-flow" -> {
                    out.imports += "kotlinx.coroutines.flow.asStateFlow"
                    imported("kotlinx.coroutines.flow.MutableStateFlow", out)
                    warn("PIPELINE_REPLACED", holder.symbol.qualifiedName, "${observable.property.name}: replaced business flow pipeline with an initialized StateFlow; sharing/timing is not inferred")
                    "${imported("kotlinx.coroutines.flow.StateFlow", out)}<$element>" to "MutableStateFlow<${element}>(${initial(observable.valueType, source, out, observable.initial)}).asStateFlow()"
                }
                "channel" -> {
                    val options = channelOptions(observable.call)
                    "${imported("kotlinx.coroutines.channels.Channel", out)}<$element>" to "Channel<$element>($options)"
                }
                "shared-flow" -> "${imported("kotlinx.coroutines.flow.MutableSharedFlow", out)}<$element>" to "MutableSharedFlow<$element>(${sharedFlowOptions(observable.call)})"
                "live-data", "derived-live-data" -> {
                    imported("androidx.lifecycle.MutableLiveData", out)
                    val typeName = if (observable.kind == "live-data") "androidx.lifecycle.MutableLiveData" else "androidx.lifecycle.LiveData"
                    "${imported(typeName, out)}<$element>" to if (observable.initial == null && observable.kind == "live-data") "MutableLiveData<$element>()" else "MutableLiveData(${initial(observable.valueType, source, out, observable.initial)})"
                }
                "derived-flow" -> {
                    out.imports += "kotlinx.coroutines.flow.flowOf"
                    "${imported("kotlinx.coroutines.flow.Flow", out)}<$element>" to "flowOf(${initial(observable.valueType, source, out, observable.initial)})"
                }
                "compose-state", "compose-delegate" -> {
                    out.imports += "androidx.compose.runtime.mutableStateOf"
                    if (observable.kind == "compose-delegate") {
                        out.imports += "androidx.compose.runtime.getValue"
                        if (observable.property.isVar) out.imports += "androidx.compose.runtime.setValue"
                    }
                    (if (observable.kind == "compose-delegate") element else "${imported("androidx.compose.runtime.MutableState", out)}<$element>") to "mutableStateOf(${initial(observable.valueType, source, out, observable.initial)})"
                }
                "value" -> element to initial(observable.valueType, source, out)
                else -> throw UnsupportedPattern("unknown observable profile")
            }
            val delegated = observable.kind == "compose-delegate"
            val declaredType = observable.property.typeReference?.text
            val exposedType = if (declaredType != null && !delegated) type(declaredType, source, out) else propertyType
            members += KotlinDeclarationSpec("property", observable.property.name!!, visibility = ExtractionSession.visibility(observable.property), type = exposedType,
                mutable = observable.property.isVar, initializer = initializer.takeUnless { delegated }, delegate = initializer.takeIf { delegated },
                setterVisibility = observable.property.setter?.let(ExtractionSession::visibility))
            patterns += observable.kind
        }
        config.aliases.forEach { alias ->
            val element = type(alias.producer.valueType, source, out)
            val producerName = alias.producer.property.name!!
            val defaultType = when (alias.producer.kind) { "channel" -> "kotlinx.coroutines.flow.Flow"; "shared-flow" -> "kotlinx.coroutines.flow.SharedFlow"; "live-data" -> "androidx.lifecycle.LiveData"; else -> "kotlinx.coroutines.flow.StateFlow" }
            val propertyType = alias.property.typeReference?.text?.let { type(it, source, out) } ?: "${imported(defaultType, out)}<$element>"
            val initializer = if (alias.operation == null) producerName else {
                out.imports += "kotlinx.coroutines.flow.${alias.operation}"
                "$producerName.${alias.operation}()"
            }
            members += KotlinDeclarationSpec("property", alias.property.name!!, visibility = ExtractionSession.visibility(alias.property), type = propertyType, initializer = initializer)
        }
        declaration.declarations.filterIsInstance<KtNamedFunction>().filterNot { holder.kind == "compose-presenter" && it.name == "present" }.forEach { method ->
            function(method, source, out, required = method.hasModifier(KtTokens.OVERRIDE_KEYWORD))?.let { members += it }
        }
        warn("HOLDER_REDUCED", holder.symbol.qualifiedName, "Removed business constructor dependencies, DI annotations/factories, init blocks and method implementations; retained recognized state/event contracts")
        KotlinDeclarationSpec("class", target.name, visibility = ExtractionSession.visibility(declaration), constructor = constructor, supertypes = supers, members = members)
    }

    private fun channelOptions(call: KtCallExpression?): String {
        require(call?.lambdaArguments.orEmpty().isEmpty()) { "Channel cleanup lambdas require an explicit template" }
        return call?.valueArguments.orEmpty().joinToString(", ") { argument ->
            val name = argument.getArgumentName()?.asName?.asString()
            val value = argument.getArgumentExpression()?.text.orEmpty()
            require(name == null || name == "capacity") { "Unsupported Channel option $name" }
            require(value.matches(Regex("[0-9_]+")) || value in setOf("Channel.BUFFERED", "Channel.RENDEZVOUS", "Channel.CONFLATED", "Channel.UNLIMITED")) { "Channel capacity is not a known constant" }
            (name?.let { "$it = " }.orEmpty()) + value
        }
    }

    private fun sharedFlowOptions(call: KtCallExpression?): String = call?.valueArguments.orEmpty().joinToString(", ") { argument ->
        val name = argument.getArgumentName()?.asName?.asString()
        val value = argument.getArgumentExpression()?.text.orEmpty()
        require(name in setOf("replay", "extraBufferCapacity") && value.matches(Regex("[0-9_]+"))) { "SharedFlow option $name requires an explicit template" }
        "$name = $value"
    }
}
