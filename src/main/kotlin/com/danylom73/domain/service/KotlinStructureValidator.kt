package com.danylom73.domain.service

import com.danylom73.domain.model.KotlinDeclarationSpec
import com.danylom73.domain.model.KotlinFileSpec
import com.danylom73.domain.model.KotlinFunctionBody
import com.danylom73.domain.model.KotlinParameterSpec

class KotlinStructureValidator {
    fun validate(file: KotlinFileSpec, location: String, resolved: Boolean = true) {
        file.packageName?.let { require(it.isNotBlank()) { "$location.packageName must not be blank" } }
        file.imports.forEach { require(it.isNotBlank()) { "$location.imports must not contain blank entries" } }
        require(file.declarations.isNotEmpty()) { "$location.declarations must not be empty" }
        declarations(file.declarations, location, parent = null, resolved = resolved)
    }

    private fun declarations(
        values: List<KotlinDeclarationSpec>,
        location: String,
        parent: KotlinDeclarationSpec?,
        resolved: Boolean,
    ) {
        val seen = mutableSetOf<String>()
        values.forEachIndexed { index, value ->
            val at = "$location.declarations[$index] (${value.name.ifEmpty { value.kind }})"
            require(value.kind in MODIFIERS) { "$at: unsupported declaration kind '${value.kind}'" }
            when {
                value.kind == "init" -> require(value.name.isEmpty()) { "$at: init blocks have no name" }
                value.kind == "object" && "companion" in value.modifiers && value.name.isEmpty() -> Unit
                else -> name(value.name, "$at.name", resolved)
            }
            visibility(value.visibility, at)
            require(value.modifiers.distinct().size == value.modifiers.size) { "$at: duplicate modifiers" }
            require(value.modifiers.all { it in MODIFIERS.getValue(value.kind) }) {
                "$at: unsupported modifiers for ${value.kind}: ${value.modifiers}"
            }
            (value.annotations + value.constructorAnnotations).forEach { require(it.startsWith('@')) { "$at: annotations must start with @" } }
            listOf(value.typeParameters, value.receiverType, value.returns, value.type, value.initializer, value.delegate, value.getter, value.arguments)
                .filterNotNull().forEach { require(it.isNotBlank()) { "$at: code fields must not be blank" } }
            require(value.supertypes.none { it.isBlank() }) { "$at.supertypes must not contain blank entries" }

            require(value.kind == "class" || (value.constructor == null && value.constructorAnnotations.isEmpty() && value.constructorVisibility == null)) {
                "$at: constructor is only valid on class"
            }
            require(value.constructor != null || (value.constructorAnnotations.isEmpty() && value.constructorVisibility == null)) {
                "$at: constructor annotations and visibility require a constructor"
            }
            visibility(value.constructorVisibility, "$at.constructorVisibility")
            require(value.typeParameters == null || value.kind in setOf("class", "interface", "function", "property", "typealias")) {
                "$at: typeParameters are not supported on ${value.kind}"
            }
            require(value.supertypes.isEmpty() || value.kind in CONTAINERS) { "$at: supertypes require a class, interface or object" }
            require(value.members.isEmpty() || value.kind in CONTAINERS) { "$at: members require a class, interface or object" }
            require(value.kind in setOf("function", "init") || value.body == null) { "$at: body is only valid on functions and init blocks" }
            require(value.kind == "function" || (value.parameters == null && value.returns == null)) {
                "$at: parameters and returns are only valid on functions"
            }
            require(value.receiverType == null || value.kind in setOf("function", "property")) { "$at: receiverType requires a function or property" }
            require(value.type == null || value.kind in setOf("property", "typealias")) { "$at: type requires property or typealias" }
            require(value.kind == "property" || listOf(value.mutable, value.initializer, value.delegate, value.getter, value.setterVisibility).all { it == null }) {
                "$at: mutable, initializer, delegate, getter and setterVisibility are only valid on properties"
            }
            require(value.arguments == null || value.kind == "enum-entry") { "$at: arguments are only valid on enum entries" }
            if (value.kind != "init" && (resolved || !value.name.contains("{{"))) {
                require(seen.add(declarationKey(value))) { "$at: duplicate declaration" }
            }

            when (value.kind) {
                "class" -> {
                    parameters(value.constructor.orEmpty(), "$at.constructor", constructor = true, resolved = resolved)
                    if ("data" in value.modifiers) {
                        require(!value.constructor.isNullOrEmpty() && value.constructor.all { it.property != null }) {
                            "$at: data class requires constructor properties"
                        }
                    }
                }
                "function" -> {
                    parameters(value.parameters.orEmpty(), "$at.parameters", constructor = false, resolved = resolved)
                    val abstract = "abstract" in value.modifiers
                    if (abstract) require(parent?.kind in setOf("class", "interface")) { "$at: abstract function requires a class or interface" }
                    require(!abstract || value.body == null) { "$at: abstract function cannot have a body" }
                    require(value.body != null || abstract || parent?.kind == "interface") { "$at: concrete function requires body" }
                    value.body?.let { body(value, it, at, resolved) }
                }
                "init" -> {
                    require(parent?.kind in setOf("class", "object")) { "$at: init block requires a class or object" }
                    val body = requireNotNull(value.body) { "$at: init block requires body" }
                    body(value, body, at, resolved)
                    require(body.`return` == null) { "$at: init block cannot have an expression body" }
                }
                "property" -> {
                    val abstract = "abstract" in value.modifiers || parent?.kind == "interface"
                    val lateinit = "lateinit" in value.modifiers
                    val sources = listOfNotNull(value.initializer, value.delegate).size
                    require(sources <= 1) { "$at: choose initializer or delegate" }
                    require(value.type != null || value.initializer != null || value.delegate != null || value.getter != null) {
                        "$at: property requires a type, initializer, delegate or getter"
                    }
                    require(value.delegate == null || value.getter == null) { "$at: delegated property cannot have a getter" }
                    if (lateinit) {
                        require(value.mutable == true && value.type != null && sources == 0 && value.getter == null) {
                            "$at: lateinit property must be var with a type and no initializer"
                        }
                    }
                    require(abstract || lateinit || sources == 1 || value.getter != null) { "$at: concrete property requires initializer" }
                    require(!abstract || (sources == 0 && value.getter == null) || parent?.kind == "interface" && value.getter != null) {
                        "$at: abstract/interface property cannot have an initializer"
                    }
                    visibility(value.setterVisibility, "$at.setterVisibility")
                    require(value.setterVisibility == null || value.mutable == true) { "$at: setterVisibility requires a mutable property" }
                }
                "typealias" -> require(value.type != null) { "$at: typealias requires type" }
                "enum-entry" -> {
                    require(parent?.kind == "class" && "enum" in parent.modifiers) { "$at: enum-entry requires an enum class" }
                    require(value.visibility == null) { "$at: enum-entry cannot have visibility" }
                }
            }
            if (value.members.isNotEmpty()) declarations(value.members, "$at.members", value, resolved)
        }
    }

    private fun body(value: KotlinDeclarationSpec, body: KotlinFunctionBody, at: String, resolved: Boolean) {
        require(listOf(body.empty, body.`return`, body.code, body.slot).count { it != null } == 1) {
            "$at.body must have exactly one of empty, return, code or slot"
        }
        body.empty?.let {
            require(it) { "$at.body.empty must be true" }
            val returns = value.returns
            if (returns != null && (resolved || !returns.contains("{{"))) {
                require(returns in UNIT) { "$at: empty body requires Unit return type" }
            }
        }
        body.slot?.let { require(it) { "$at.body.slot must be true" } }
        body.`return`?.let { require(it.isNotBlank()) { "$at.body.return must not be blank" } }
        body.code?.let { require(it.isNotBlank()) { "$at.body.code must not be blank" } }
    }

    private fun parameters(values: List<KotlinParameterSpec>, at: String, constructor: Boolean, resolved: Boolean) {
        val seen = mutableSetOf<String>()
        values.forEachIndexed { index, value ->
            val location = "$at[$index]"
            name(value.name, "$location.name", resolved)
            require(seen.add(value.name)) { "$location: duplicate parameter '${value.name}'" }
            require(value.type.isNotBlank()) { "$location.type must not be blank" }
            require(value.default == null || value.default.isNotBlank()) { "$location.default must not be blank" }
            require(value.property == null || (constructor && value.property in setOf("val", "var"))) {
                "$location: property must be val or var and is only valid in a constructor"
            }
            visibility(value.visibility, location)
            require(value.visibility == null || value.property != null) { "$location: visibility requires a constructor property" }
            val allowed = if (constructor) setOf("vararg", "override", "open") else setOf("vararg", "noinline", "crossinline")
            require(value.modifiers.all { it in allowed } && value.modifiers.distinct().size == value.modifiers.size) {
                "$location: invalid parameter modifiers"
            }
            require("override" !in value.modifiers || value.property != null) { "$location: override requires a constructor property" }
            value.annotations.forEach { require(it.startsWith('@')) { "$location: annotations must start with @" } }
        }
    }

    private fun name(value: String, at: String, resolved: Boolean) {
        val checked = if (resolved) value else PLACEHOLDER.replace(value, "TemplateValue")
        require(NAME.matches(checked)) { "$at: invalid Kotlin identifier '$value'" }
    }

    private fun visibility(value: String?, at: String) {
        require(value == null || value in setOf("public", "internal", "protected", "private")) { "$at: invalid visibility '$value'" }
    }

    companion object {
        fun declarationKey(value: KotlinDeclarationSpec): String = when (value.kind) {
            "function" -> "function:${value.receiverType}:${value.name}:${value.parameters.orEmpty().map { it.type }}"
            "property" -> "property:${value.receiverType}:${value.name}"
            else -> "type:${value.name.ifEmpty { "Companion" }}"
        }

        private val UNIT = setOf("Unit", "kotlin.Unit")
        private val NAME = Regex("[A-Za-z_][A-Za-z0-9_]*|`[^`\\r\\n]+`")
        private val PLACEHOLDER = Regex("\\{\\{.*?}}")
        private val CONTAINERS = setOf("class", "interface", "object")
        private val MODIFIERS = mapOf(
            "class" to setOf("data", "sealed", "enum", "open", "abstract", "inner", "value", "annotation", "final"),
            "interface" to setOf("sealed", "fun"),
            "object" to setOf("data", "companion"),
            "function" to setOf("override", "open", "final", "abstract", "suspend", "inline", "tailrec", "operator", "infix"),
            "property" to setOf("override", "open", "final", "abstract", "const", "lateinit"),
            "typealias" to emptySet(),
            "enum-entry" to emptySet(),
            "init" to emptySet(),
        )
    }
}
