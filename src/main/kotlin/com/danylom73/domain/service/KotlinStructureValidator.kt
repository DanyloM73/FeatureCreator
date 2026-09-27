package com.danylom73.domain.service

import com.danylom73.domain.model.KotlinDeclarationSpec
import com.danylom73.domain.model.KotlinFileSpec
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
            val at = "$location.declarations[$index] (${value.name})"
            name(value.name, "$at.name", resolved)
            require(value.kind in MODIFIERS) { "$at: unsupported declaration kind '${value.kind}'" }
            visibility(value.visibility, at)
            require(value.modifiers.distinct().size == value.modifiers.size) { "$at: duplicate modifiers" }
            require(value.modifiers.all { it in MODIFIERS.getValue(value.kind) }) {
                "$at: unsupported modifiers for ${value.kind}: ${value.modifiers}"
            }
            value.annotations.forEach { require(it.startsWith('@')) { "$at: annotations must start with @" } }
            listOf(value.typeParameters, value.receiverType, value.returns, value.type, value.initializer, value.delegate)
                .filterNotNull().forEach { require(it.isNotBlank()) { "$at: code fields must not be blank" } }
            require(value.supertypes.none { it.isBlank() }) { "$at.supertypes must not contain blank entries" }

            require(value.constructor == null || value.kind == "class") { "$at: constructor is only valid on class" }
            require(value.typeParameters == null || value.kind in setOf("class", "interface", "function", "typealias")) {
                "$at: typeParameters are not supported on ${value.kind}"
            }
            require(value.supertypes.isEmpty() || value.kind in CONTAINERS) { "$at: supertypes require a class, interface or object" }
            require(value.members.isEmpty() || value.kind in CONTAINERS) { "$at: members require a class, interface or object" }
            require(value.kind == "function" ||
                (value.parameters == null && value.receiverType == null && value.returns == null && value.body == null)) {
                "$at: parameters, receiverType, returns and body are only valid on functions"
            }
            require(value.type == null || value.kind in setOf("property", "typealias")) { "$at: type requires property or typealias" }
            require(value.kind == "property" || (value.mutable == null && value.initializer == null && value.delegate == null && value.setterVisibility == null)) {
                "$at: mutable, initializer, delegate and setterVisibility are only valid on properties"
            }
            if (resolved || !value.name.contains("{{")) {
                require(seen.add(declarationKey(value))) { "$at: duplicate declaration" }
            }

            when (value.kind) {
                "class" -> {
                    parameters(value.constructor.orEmpty(), "$at.constructor", constructor = true, resolved = resolved)
                    if ("data" in value.modifiers) {
                        require(!value.constructor.isNullOrEmpty() && value.constructor.all { it.property != null }) {
                            "$at: data class requires constructor properties; use a normal class for an empty state"
                        }
                    }
                }
                "function" -> {
                    require(value.returns != null) { "$at: function requires explicit returns" }
                    parameters(value.parameters.orEmpty(), "$at.parameters", constructor = false, resolved = resolved)
                    val abstract = "abstract" in value.modifiers
                    if (abstract) require(parent?.kind in setOf("class", "interface")) { "$at: abstract function requires a class or interface" }
                    require(!abstract || value.body == null) { "$at: abstract function cannot have a body" }
                    require(value.body != null || abstract || parent?.kind == "interface") { "$at: concrete function requires body" }
                    value.body?.let { body ->
                        require(listOf(body.empty, body.`return`, body.code).count { it != null } == 1) {
                            "$at.body must have exactly one of empty, return or code"
                        }
                        body.empty?.let {
                            require(it) { "$at.body.empty must be true" }
                            if (resolved || !value.returns.contains("{{")) {
                                require(value.returns in setOf("Unit", "kotlin.Unit")) { "$at: empty body requires Unit return type" }
                            }
                        }
                        body.`return`?.let { require(it.isNotBlank()) { "$at.body.return must not be blank" } }
                        body.code?.let { require(it.isNotBlank()) { "$at.body.code must not be blank" } }
                    }
                }
                "property" -> {
                    require(value.type != null) { "$at: property requires explicit type" }
                    require(value.initializer == null || value.delegate == null) { "$at: choose initializer or delegate" }
                    visibility(value.setterVisibility, "$at.setterVisibility")
                    require(value.setterVisibility == null || value.mutable == true) { "$at: setterVisibility requires a mutable property" }
                    val abstract = "abstract" in value.modifiers
                    if (abstract) require(parent?.kind in setOf("class", "interface")) { "$at: abstract property requires a class or interface" }
                    require(value.initializer != null || value.delegate != null || abstract || parent?.kind == "interface") {
                        "$at: concrete property requires initializer"
                    }
                    require(value.initializer == null || (!abstract && parent?.kind != "interface")) {
                        "$at: abstract/interface property cannot have an initializer"
                    }
                    require(value.delegate == null || (!abstract && parent?.kind != "interface")) { "$at: abstract/interface property cannot have a delegate" }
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
            val allowed = if (constructor) setOf("vararg", "override") else setOf("vararg", "noinline", "crossinline")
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
            "property" -> "property:${value.name}"
            else -> "type:${value.name}"
        }

        private val NAME = Regex("[A-Za-z_][A-Za-z0-9_]*|`[^`\\r\\n]+`")
        private val PLACEHOLDER = Regex("\\{\\{.*?}}")
        private val CONTAINERS = setOf("class", "interface", "object")
        private val MODIFIERS = mapOf(
            "class" to setOf("data", "sealed", "enum", "open", "abstract", "inner", "value", "annotation"),
            "interface" to setOf("sealed", "fun"),
            "object" to setOf("data"),
            "function" to setOf("override", "open", "final", "abstract", "suspend", "inline", "tailrec", "operator", "infix"),
            "property" to setOf("override", "open", "final", "abstract", "const"),
            "typealias" to emptySet(),
            "enum-entry" to emptySet(),
        )
    }
}
