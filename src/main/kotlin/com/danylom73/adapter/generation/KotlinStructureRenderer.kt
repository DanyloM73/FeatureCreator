package com.danylom73.adapter.generation

import com.danylom73.adapter.kotlin.indentKotlin
import com.danylom73.domain.model.KotlinDeclarationSpec
import com.danylom73.domain.model.KotlinFileSpec
import com.danylom73.domain.model.KotlinFunctionBody
import com.danylom73.domain.model.KotlinParameterSpec

class KotlinStructureRenderer {
    fun render(file: KotlinFileSpec): String = buildString {
        file.packageName?.let { appendLine("package $it"); appendLine() }
        if (file.imports.isNotEmpty()) {
            file.imports.distinct().sorted().forEach { appendLine("import $it") }
            appendLine()
        }
        append(file.declarations.joinToString("\n\n") { declaration(it) })
        appendLine()
    }

    private fun declaration(value: KotlinDeclarationSpec): String = buildString {
        value.annotations.forEach { appendLine(it) }
        val prefix = (listOfNotNull(value.visibility) + value.modifiers).joinToString(" ").let { if (it.isEmpty()) it else "$it " }
        append(prefix)
        when (value.kind) {
            "class", "interface", "object" -> container(value, prefix)
            "function" -> function(value, prefix)
            "property" -> property(value)
            "init" -> append("init").append(block(value.body))
            "typealias" -> append("typealias ${value.name}${value.typeParameters.orEmpty()} = ${value.type}")
            "enum-entry" -> append(value.name).append(value.arguments?.let { "($it)" }.orEmpty())
            else -> error("unsupported declaration kind '${value.kind}'")
        }
    }

    private fun StringBuilder.container(value: KotlinDeclarationSpec, prefix: String) {
        val companion = "companion" in value.modifiers
        val start = buildString {
            append(value.kind)
            if (!companion || value.name !in setOf("", "Companion")) append(" ${value.name}")
            append(value.typeParameters.orEmpty())
            val keyword = listOfNotNull(value.constructorVisibility) + value.constructorAnnotations
            if (value.constructor != null && keyword.isNotEmpty()) append(" ${keyword.joinToString(" ")} constructor")
        }
        val end = if (value.supertypes.isEmpty()) "" else value.supertypes.joinToString(", ", " : ")
        append(header(prefix, start, value.constructor, "$end {"))
        if (value.members.isEmpty() && "enum" !in value.modifiers) {
            setLength(length - 2)
            return
        }
        appendLine()
        val entries = value.members.filter { it.kind == "enum-entry" }
        val members = value.members.filterNot { it.kind == "enum-entry" }
        if (entries.isNotEmpty()) {
            appendLine(entries.joinToString(",\n") { indentKotlin(declaration(it)) } + ";")
            if (members.isNotEmpty()) appendLine()
        } else if ("enum" in value.modifiers && members.isNotEmpty()) {
            appendLine("    ;")
        }
        if (members.isNotEmpty()) appendLine(members.joinToString("\n\n") { indentKotlin(declaration(it)) })
        append("}")
    }

    private fun StringBuilder.function(value: KotlinDeclarationSpec, prefix: String) {
        val start = buildString {
            append("fun ")
            value.typeParameters?.let { append("$it ") }
            value.receiverType?.let { append("$it.") }
            append(value.name)
        }
        val returns = value.returns?.let { ": $it" }.orEmpty()
        val body = value.body
        val tail = when {
            body == null -> ""
            body.`return` != null -> " = ${body.`return`}"
            body.slot == true && value.returns != null && value.returns !in UNIT -> " = TODO()"
            else -> block(body)
        }
        append(header(prefix, start, value.parameters.orEmpty(), returns + tail))
    }

    private fun header(prefix: String, start: String, parameters: List<KotlinParameterSpec>?, end: String): String {
        if (parameters == null) return start + end
        val rendered = parameters.map(::parameter)
        val inline = start + rendered.joinToString(", ", "(", ")") + end
        val firstLine = prefix + inline.lineSequence().first()
        if (rendered.isEmpty() || (firstLine.length <= MAX_LINE && rendered.none { '\n' in it })) return inline
        return start + "(\n" + rendered.joinToString("") { indentKotlin("$it,") + "\n" } + ")" + end
    }

    private fun StringBuilder.property(value: KotlinDeclarationSpec) {
        append(if (value.mutable == true) "var " else "val ")
        value.typeParameters?.let { append("$it ") }
        value.receiverType?.let { append("$it.") }
        append(value.name)
        value.type?.let { append(": $it") }
        value.initializer?.let { append(" = $it") }
        value.delegate?.let { append(" by $it") }
        value.getter?.let { append("\n    get() = $it") }
        value.setterVisibility?.let { append("\n    $it set") }
    }

    private fun block(body: KotlinFunctionBody?): String {
        val code = body?.code ?: return " {}"
        return " {\n${indentKotlin(code.trimEnd())}\n}"
    }

    private fun parameter(value: KotlinParameterSpec): String = buildString {
        val prefix = value.annotations + listOfNotNull(value.visibility) + value.modifiers + listOfNotNull(value.property)
        if (prefix.isNotEmpty()) append(prefix.joinToString(" ", postfix = " "))
        append("${value.name}: ${value.type}")
        value.default?.let { append(" = $it") }
    }

    private companion object {
        const val MAX_LINE = 100
        val UNIT = setOf("Unit", "kotlin.Unit")
    }
}
