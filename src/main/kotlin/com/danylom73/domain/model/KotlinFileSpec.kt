package com.danylom73.domain.model

data class KotlinFileSpec(
    val packageName: String? = null,
    val imports: List<String> = emptyList(),
    val declarations: List<KotlinDeclarationSpec>,
)

data class KotlinDeclarationSpec(
    val kind: String,
    val name: String = "",
    val visibility: String? = null,
    val modifiers: List<String> = emptyList(),
    val annotations: List<String> = emptyList(),
    val typeParameters: String? = null,
    val constructor: List<KotlinParameterSpec>? = null,
    val constructorAnnotations: List<String> = emptyList(),
    val constructorVisibility: String? = null,
    val supertypes: List<String> = emptyList(),
    val members: List<KotlinDeclarationSpec> = emptyList(),
    val parameters: List<KotlinParameterSpec>? = null,
    val receiverType: String? = null,
    val returns: String? = null,
    val body: KotlinFunctionBody? = null,
    val type: String? = null,
    val mutable: Boolean? = null,
    val initializer: String? = null,
    val delegate: String? = null,
    val getter: String? = null,
    val setterVisibility: String? = null,
    val arguments: String? = null,
)

data class KotlinParameterSpec(
    val name: String,
    val type: String,
    val default: String? = null,
    val property: String? = null,
    val visibility: String? = null,
    val modifiers: List<String> = emptyList(),
    val annotations: List<String> = emptyList(),
)

data class KotlinFunctionBody(
    val empty: Boolean? = null,
    val `return`: String? = null,
    val code: String? = null,
    val slot: Boolean? = null,
)

fun KotlinFileSpec.mapCode(location: String, transform: (String, String) -> String): KotlinFileSpec {
    fun parameter(value: KotlinParameterSpec, at: String): KotlinParameterSpec = value.copy(
        name = transform(value.name, "$at.name"),
        type = transform(value.type, "$at.type"),
        default = value.default?.let { transform(it, "$at.default") },
        annotations = value.annotations.mapIndexed { i, it -> transform(it, "$at.annotations[$i]") },
    )

    fun declaration(value: KotlinDeclarationSpec, at: String): KotlinDeclarationSpec = value.copy(
        name = transform(value.name, "$at.name"),
        annotations = value.annotations.mapIndexed { i, it -> transform(it, "$at.annotations[$i]") },
        typeParameters = value.typeParameters?.let { transform(it, "$at.typeParameters") },
        constructor = value.constructor?.mapIndexed { i, it -> parameter(it, "$at.constructor[$i]") },
        constructorAnnotations = value.constructorAnnotations.mapIndexed { i, it -> transform(it, "$at.constructorAnnotations[$i]") },
        supertypes = value.supertypes.mapIndexed { i, it -> transform(it, "$at.supertypes[$i]") },
        members = value.members.mapIndexed { i, it -> declaration(it, "$at.members[$i]") },
        parameters = value.parameters?.mapIndexed { i, it -> parameter(it, "$at.parameters[$i]") },
        receiverType = value.receiverType?.let { transform(it, "$at.receiverType") },
        returns = value.returns?.let { transform(it, "$at.returns") },
        body = value.body?.let { body ->
            body.copy(
                `return` = body.`return`?.let { transform(it, "$at.body.return") },
                code = body.code?.let { transform(it, "$at.body.code") },
            )
        },
        type = value.type?.let { transform(it, "$at.type") },
        initializer = value.initializer?.let { transform(it, "$at.initializer") },
        delegate = value.delegate?.let { transform(it, "$at.delegate") },
        getter = value.getter?.let { transform(it, "$at.getter") },
        arguments = value.arguments?.let { transform(it, "$at.arguments") },
    )

    return copy(
        packageName = packageName?.let { transform(it, "$location.packageName") },
        imports = imports.mapIndexed { i, it -> transform(it, "$location.imports[$i]") },
        declarations = declarations.mapIndexed { i, it -> declaration(it, "$location.declarations[$i]") },
    )
}
