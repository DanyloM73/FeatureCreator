package com.danylom73.adapter.analysis.extraction

import com.danylom73.adapter.kotlin.indentKotlin

internal sealed interface Code

internal class TextCode(val text: String) : Code

internal class CallCode(
    val receiver: Code?,
    val operator: String,
    val callee: String,
    val typeArguments: String,
    val parenthesized: Boolean,
    val arguments: MutableList<Argument>,
    val trailing: List<Code>,
) : Code

internal class Argument(val name: String?, val value: Code, val spread: Boolean)

internal class LambdaCode(val parameters: String?, val statements: MutableList<Stmt>, val inline: Boolean) : Code

internal class WhenCode(val subject: String?, val entries: MutableList<WhenEntry>, var needsElse: Boolean) : Code

internal class WhenEntry(val condition: String, val body: LambdaCode)

internal class IfCode(val condition: String, val then: LambdaCode, val otherwise: LambdaCode?) : Code

internal class Stmt(val prefix: String, val code: Code, val declares: Set<String>)

internal sealed interface TemplateBody
internal object EmptyBody : TemplateBody
internal object SlotBody : TemplateBody
internal class BlockBody(val statements: MutableList<Stmt>) : TemplateBody
internal class ExpressionBody(val code: Code) : TemplateBody

internal class TemplateParameter(
    val name: String,
    val type: String,
    var default: Code?,
    val property: String?,
    val visibility: String?,
    val modifiers: List<String>,
    val annotations: MutableList<String>,
    var fallbackDefault: Code? = null,
)

internal class TemplateDeclaration(
    val kind: String,
    val name: String,
    val location: String,
    val visibility: String? = null,
    val modifiers: MutableList<String> = mutableListOf(),
    val annotations: MutableList<String> = mutableListOf(),
    val typeParameters: String? = null,
    var constructor: MutableList<TemplateParameter>? = null,
    val constructorAnnotations: MutableList<String> = mutableListOf(),
    val constructorVisibility: String? = null,
    val supertypes: MutableList<String> = mutableListOf(),
    val members: MutableList<TemplateDeclaration> = mutableListOf(),
    val parameters: MutableList<TemplateParameter>? = null,
    val receiverType: String? = null,
    val returns: String? = null,
    var body: TemplateBody? = null,
    val type: String? = null,
    val mutable: Boolean = false,
    var initializer: Code? = null,
    var delegate: Code? = null,
    var getter: Code? = null,
    val setterVisibility: String? = null,
    val arguments: String? = null,
)

internal class ImportCandidate(val path: String, val alias: String?, val support: Int) {
    val name: String get() = alias ?: CodeText.segments(path).last()
    val packageName: String get() = CodeText.segments(path).dropLast(1).joinToString(".")
    val text: String get() = path + (alias?.let { " as $it" } ?: "")
}

internal class TemplateFile(
    val path: String,
    val packageName: String?,
    val imports: List<ImportCandidate>,
    val declarations: MutableList<TemplateDeclaration>,
    val support: Int,
)

internal object CodeRenderer {
    private const val MAX_INLINE = 72

    fun render(code: Code, elideLambdas: Boolean = false): String = when (code) {
        is TextCode -> code.text
        is LambdaCode -> if (elideLambdas) "{}" else lambda(code)
        is WhenCode -> if (elideLambdas) "when${code.subject?.let { " ($it)" }.orEmpty()} {}" else whenCode(code)
        is IfCode -> if (elideLambdas) "if (${code.condition}) {}" else ifCode(code)
        is CallCode -> buildString {
            code.receiver?.let { append(render(it, elideLambdas)).append(code.operator) }
            append(code.callee).append(code.typeArguments)
            val arguments = code.arguments.map { argument ->
                argument.name?.let { "$it = " }.orEmpty() + (if (argument.spread) "*" else "") + render(argument.value, elideLambdas)
            }
            if (code.parenthesized || arguments.isNotEmpty() || code.trailing.isEmpty()) {
                val inline = arguments.joinToString(", ")
                if ('\n' !in inline && Findings.display(inline).length <= MAX_INLINE) append("($inline)")
                else append("(\n").append(arguments.joinToString("") { indentKotlin("$it,") + "\n" }).append(")")
            }
            code.trailing.forEach { append(' ').append(render(it, elideLambdas)) }
        }
    }

    fun statement(statement: Stmt, elideLambdas: Boolean = false): String = statement.prefix + render(statement.code, elideLambdas)

    fun statements(statements: List<Stmt>): String = statements.joinToString("\n") { statement(it) }

    private fun whenCode(code: WhenCode): String {
        val entries = code.entries.map { entry ->
            val body = entry.body.statements.map { statement(it) }
            when {
                body.isEmpty() -> "${entry.condition} -> {}"
                body.size == 1 && '\n' !in body.single() -> "${entry.condition} -> ${body.single()}"
                else -> "${entry.condition} -> {\n" + body.joinToString("\n") { indentKotlin(it) } + "\n}"
            }
        } + if (code.needsElse && code.entries.none { it.condition == "else" }) listOf("else -> {}") else emptyList()
        return "when${code.subject?.let { " ($it)" }.orEmpty()} {\n" + entries.joinToString("\n") { indentKotlin(it) } + "\n}"
    }

    private fun ifCode(code: IfCode): String {
        fun block(branch: LambdaCode) = if (branch.statements.isEmpty()) "{}" else "{\n" + branch.statements.joinToString("\n") { indentKotlin(statement(it)) } + "\n}"
        return "if (${code.condition}) ${block(code.then)}" + code.otherwise?.let { " else ${block(it)}" }.orEmpty()
    }

    private fun lambda(code: LambdaCode): String {
        val head = code.parameters?.let { "{ $it ->" } ?: "{"
        if (code.statements.isEmpty()) return code.parameters?.let { "{ $it -> }" } ?: "{}"
        val body = code.statements.map { statement(it) }
        if (code.inline && body.size == 1 && '\n' !in body.single()) return "$head ${body.single()} }"
        return head + "\n" + body.joinToString("\n") { indentKotlin(it) } + "\n}"
    }
}

internal object Hollow {
    fun lambdas(code: Code): List<LambdaCode> = when (code) {
        is CallCode -> code.arguments.mapNotNull { it.value as? LambdaCode } + code.trailing.filterIsInstance<LambdaCode>()
        else -> emptyList()
    }

    fun isHollow(code: Code): Boolean = lambdas(code).let { it.isNotEmpty() && it.all { lambda -> lambda.statements.isEmpty() } }
}
