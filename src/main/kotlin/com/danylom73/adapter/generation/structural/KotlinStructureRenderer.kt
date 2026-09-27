package com.danylom73.adapter.generation.structural

import com.danylom73.domain.model.KotlinDeclarationSpec
import com.danylom73.domain.model.KotlinFileSpec
import com.danylom73.domain.model.KotlinParameterSpec
import org.jetbrains.kotlin.lexer.KotlinLexer
import org.jetbrains.kotlin.lexer.KtTokens

class KotlinStructureRenderer {
    fun render(file: KotlinFileSpec): String = buildString {
        file.packageName?.let { appendLine("package $it"); appendLine() }
        if (file.imports.isNotEmpty()) {
            file.imports.distinct().forEach { appendLine("import $it") }
            appendLine()
        }
        append(file.declarations.joinToString("\n\n") { declaration(it) })
        appendLine()
    }

    private fun declaration(value: KotlinDeclarationSpec): String = buildString {
        value.annotations.forEach { appendLine(it) }
        val prefix = (listOfNotNull(value.visibility) + value.modifiers).joinToString(" ")
        if (prefix.isNotEmpty()) append("$prefix ")
        when (value.kind) {
            "class", "interface", "object" -> {
                append("${value.kind} ${value.name}${value.typeParameters.orEmpty()}")
                value.constructor?.let { append(it.joinToString(", ", "(", ")", transform = ::parameter)) }
                if (value.supertypes.isNotEmpty()) append(value.supertypes.joinToString(", ", " : "))
                val entries = value.members.filter { it.kind == "enum-entry" }
                val members = value.members.filterNot { it.kind == "enum-entry" }
                if (value.members.isNotEmpty() || "enum" in value.modifiers) {
                    appendLine(" {")
                    if (entries.isNotEmpty()) {
                        appendLine(entries.joinToString(",\n") { indentCode(declaration(it)) } + ";")
                        if (members.isNotEmpty()) appendLine()
                    } else if ("enum" in value.modifiers && members.isNotEmpty()) {
                        appendLine("    ;")
                    }
                    if (members.isNotEmpty()) appendLine(members.joinToString("\n\n") { indentCode(declaration(it)) })
                    append("}")
                }
            }
            "function" -> {
                append("fun ")
                value.typeParameters?.let { append("$it ") }
                value.receiverType?.let { append("$it.") }
                append(value.name)
                append(value.parameters.orEmpty().joinToString(", ", "(", ")", transform = ::parameter))
                append(": ${value.returns}")
                value.body?.let { body ->
                    when {
                        body.empty == true -> append(" {}")
                        body.`return` != null -> append(" = ${body.`return`}")
                        body.code != null -> {
                            appendLine(" {")
                            appendLine(indentCode(body.code.trimEnd()))
                            append("}")
                        }
                    }
                }
            }
            "property" -> {
                append(if (value.mutable == true) "var " else "val ")
                append("${value.name}: ${value.type}")
                value.initializer?.let { append(" = $it") }
                value.delegate?.let { append(" by $it") }
                value.setterVisibility?.let { append("\n    $it set") }
            }
            "typealias" -> append("typealias ${value.name}${value.typeParameters.orEmpty()} = ${value.type}")
            "enum-entry" -> append(value.name)
            else -> error("unsupported declaration kind '${value.kind}'")
        }
    }

    private fun parameter(value: KotlinParameterSpec): String = buildString {
        val prefix = value.annotations + listOfNotNull(value.visibility) + value.modifiers + listOfNotNull(value.property)
        if (prefix.isNotEmpty()) append(prefix.joinToString(" ", postfix = " "))
        append("${value.name}: ${value.type}")
        value.default?.let { append(" = $it") }
    }

    private fun indentCode(code: String): String {
        val lexer = KotlinLexer()
        lexer.start(code)
        val quotes = mutableListOf<Pair<Int, Boolean>>()
        val rawStrings = mutableListOf<IntRange>()
        while (lexer.tokenType != null) {
            when (lexer.tokenType) {
                KtTokens.OPEN_QUOTE -> quotes += lexer.tokenStart to (lexer.tokenText == "\"\"\"")
                KtTokens.CLOSING_QUOTE -> if (quotes.isNotEmpty()) {
                    val (start, raw) = quotes.removeAt(quotes.lastIndex)
                    if (raw) rawStrings += (start + 3)..lexer.tokenStart
                }
            }
            lexer.advance()
        }
        var offset = 0
        return code.split('\n').joinToString("\n") { line ->
            val result = if (rawStrings.any { offset in it }) line else "    $line"
            offset += line.length + 1
            result
        }
    }
}
