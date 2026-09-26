package com.danylom73.adapter.cli.report

import com.danylom73.domain.model.SourceDeclaration

internal fun StringBuilder.appendDeclaration(declaration: SourceDeclaration, depth: Int) {
    val indent = "  ".repeat(depth)
    declaration.annotations.forEach { appendLine("$indent  $it") }
    val modifiers = declaration.modifiers.joinToString(separator = " ", postfix = if (declaration.modifiers.isEmpty()) "" else " ")
    val receiver = declaration.receiverType?.let { "$it." }.orEmpty()
    val parameters = when {
        declaration.kind == "function" || declaration.kind == "constructor" ->
            declaration.parameters.joinToString(", ", "(", ")")
        declaration.parameters.isNotEmpty() -> declaration.parameters.joinToString(", ", "(", ")")
        else -> ""
    }
    val type = declaration.type?.let { if (declaration.kind == "typealias") " = $it" else ": $it" }.orEmpty()
    val supertypes = declaration.supertypes.takeIf { it.isNotEmpty() }?.joinToString(", ", " : ").orEmpty()
    val signature = when (declaration.kind) {
        "constructor" -> "constructor$parameters"
        "function" -> {
            val typeParameters = declaration.typeParameters?.let { "$it " }.orEmpty()
            "function $typeParameters$receiver${declaration.name}$parameters$type"
        }
        else -> "${declaration.kind} ${declaration.name}${declaration.typeParameters.orEmpty()}$parameters$type$supertypes"
    }
    appendLine("$indent• $modifiers$signature")
    declaration.constructorAnnotations.forEach { appendLine("$indent  constructor annotation: $it") }
    declaration.members.forEach { appendDeclaration(it, depth + 1) }
}
