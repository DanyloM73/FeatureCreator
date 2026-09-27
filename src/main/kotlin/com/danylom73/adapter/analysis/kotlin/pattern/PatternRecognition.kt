package com.danylom73.adapter.analysis.kotlin.pattern

import org.jetbrains.kotlin.psi.*

internal data class SuperUse(val name: String, val arguments: List<String>, val symbol: KotlinSymbol?)
internal data class HolderPattern(val symbol: KotlinSymbol, val kind: String, val supers: List<SuperUse>)

internal class PatternRecognition(private val index: KotlinProjectIndex) {
    fun supers(symbol: KotlinSymbol): List<SuperUse> {
        val result = mutableListOf<SuperUse>()
        fun visit(current: KotlinSymbol, bindings: Map<String, String>, chain: Set<String>) {
            require(current.qualifiedName !in chain) { "cyclic inheritance at ${current.qualifiedName}" }
            require(chain.size < 16) { "inheritance is too deep at ${current.qualifiedName}" }
            current.declaration.superTypeListEntries.forEach { entry ->
                val userType = entry.typeReference?.typeElement as? KtUserType ?: return@forEach
                val rawName = userType.text.substringBefore('<')
                val name = index.qualifiedName(rawName, current.source)
                val arguments = userType.typeArguments.map { argument ->
                    qualify(argument.typeReference?.text ?: "*", current.source, bindings)
                }
                val base = if (name in KotlinProjectIndex.FRAMEWORK_TYPES) null else index.find(name)
                result += SuperUse(name, arguments, base)
                base?.let {
                    val parameters = (it.declaration as? KtClass)?.typeParameters.orEmpty()
                    visit(it, parameters.mapIndexedNotNull { i, parameter ->
                        arguments.getOrNull(i)?.let { value -> parameter.name!! to value }
                    }.toMap(), chain + current.qualifiedName)
                }
            }
        }
        visit(symbol, emptyMap(), emptySet())
        return result
    }

    fun recognize(symbol: KotlinSymbol): HolderPattern? {
        val declaration = symbol.declaration as? KtClass ?: return null
        if (declaration.isInterface() || declaration.typeParameters.isNotEmpty()) return null
        val supers = supers(symbol)
        val names = supers.map { it.name }
        val kind = when {
            ORBIT in names -> "orbit-mvi"
            MAVERICKS in names -> "mavericks"
            VOYAGER in names -> "voyager-state-screen-model"
            names.any { it == CIRCUIT || it.endsWith(".Presenter") } && declaration.declarations.filterIsInstance<KtNamedFunction>().any {
                it.name == "present" && it.annotationEntries.any { a -> a.shortName?.asString() == "Composable" }
            } -> "compose-presenter"
            VIEWMODEL in names -> "viewmodel"
            names.any { it == "cafe.adriel.voyager.core.model.ScreenModel" } -> "plain-state-holder"
            declaration.declarations.filterIsInstance<KtProperty>().any { property ->
                property.initializer?.let { terminalCall(it)?.calleeExpression?.text } in setOf("MutableStateFlow", "MutableLiveData", "MutableSharedFlow")
            } && declaration.superTypeListEntries.isEmpty() -> "plain-state-holder"
            else -> return null
        }
        return HolderPattern(symbol, kind, supers)
    }

    fun qualify(text: String, source: ParsedSource, bindings: Map<String, String> = emptyMap()): String =
        TYPE_TOKEN.replace(text) { match ->
            val token = match.value
            bindings[token] ?: if (token in TYPE_WORDS) token else index.qualifiedName(token, source)
        }

    companion object {
        const val VIEWMODEL = "androidx.lifecycle.ViewModel"
        const val ORBIT = "org.orbitmvi.orbit.ContainerHost"
        const val MAVERICKS = "com.airbnb.mvrx.MavericksViewModel"
        const val VOYAGER = "cafe.adriel.voyager.core.model.StateScreenModel"
        const val CIRCUIT = "com.slack.circuit.runtime.presenter.Presenter"
        val TYPE_TOKEN = Regex("[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*")
        val TYPE_WORDS = setOf("suspend", "in", "out", "reified", "dynamic")
    }
}

internal fun terminalCall(expression: KtExpression?): KtCallExpression? = when (expression) {
    is KtCallExpression -> expression
    is KtDotQualifiedExpression -> terminalCall(expression.selectorExpression)
    is KtParenthesizedExpression -> terminalCall(expression.expression)
    else -> null
}

internal fun argument(call: KtCallExpression?, name: String, position: Int): KtExpression? =
    call?.valueArguments?.firstOrNull { it.getArgumentName()?.asName?.asString() == name }?.getArgumentExpression()
        ?: call?.valueArguments?.getOrNull(position)?.takeIf { !it.isNamed() }?.getArgumentExpression()

internal fun typeArguments(type: String): List<String> {
    val inner = type.substringAfter('<', "").substringBeforeLast('>', "")
    if (inner.isBlank()) return emptyList()
    var depth = 0
    val parts = mutableListOf<String>()
    var start = 0
    inner.forEachIndexed { index, char ->
        when (char) {
            '<', '(' -> depth++
            '>', ')' -> depth--
            ',' -> if (depth == 0) { parts += inner.substring(start, index).trim(); start = index + 1 }
        }
    }
    parts += inner.substring(start).trim()
    return parts.filter(String::isNotEmpty)
}
