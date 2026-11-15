package com.danylom73.adapter.analysis.extraction

import com.danylom73.domain.model.FindingKind

internal class ReferenceIntegrity(
    private val featureNames: Set<String>,
    private val memberNames: Set<String>,
    private val findings: Findings,
) {
    private var restored = false

    fun apply(files: MutableList<TemplateFile>) {
        do {
            val known = knownNames(files)
            val signatures = signatures(files)
            var changed = false
            files.forEach { file -> if (prune(file.declarations, Scope(known, signatures, importedNames(file)))) changed = true }
            if (restored) {
                restored = false
                changed = true
            }
            files.removeAll { file ->
                file.declarations.isEmpty().also { empty -> if (empty) findings.add(FindingKind.REMOVED_BY_REFERENCE, file.path, "nothing left in the file") }
            }
        } while (changed)
    }

    private class Signature(val location: String, val parameters: List<TemplateParameter>)

   private class Scope(
        val known: Set<String>,
        val signatures: Map<String, List<Signature>>,
        val imported: Set<String>,
        val locals: Set<String> = emptySet(),
    ) {
        fun with(names: Collection<String>): Scope = if (names.isEmpty()) this else Scope(known, signatures, imported, locals + names)
    }

    private fun importedNames(file: TemplateFile): Set<String> =
        file.imports.filter { !it.path.endsWith(".*") && "{{" !in it.path }.map { CodeText.lexable(it.name) }.toSet()

    private fun prune(declarations: MutableList<TemplateDeclaration>, outer: Scope): Boolean {
        var changed = false
        val iterator = declarations.listIterator()
        while (iterator.hasNext()) {
            val declaration = iterator.next()
            val scope = outer.with((declaration.constructor.orEmpty() + declaration.parameters.orEmpty()).map { CodeText.lexable(it.name) })
            val header = listOfNotNull(declaration.typeParameters, declaration.receiverType, declaration.returns, declaration.type, declaration.arguments)
            val values = listOfNotNull(declaration.initializer, declaration.delegate, declaration.getter)
            val problem = header.firstNotNullOfOrNull { broken(it, scope) }
                ?: values.firstNotNullOfOrNull { broken(CodeRenderer.render(it, elideLambdas = true), scope) ?: argumentProblem(it, scope) }
            if (problem != null) {
                iterator.remove()
                report(declaration.location, problem)
                changed = true
                continue
            }
            changed = removeBroken(declaration.annotations, declaration.location, scope) || changed
            changed = removeBroken(declaration.constructorAnnotations, declaration.location, scope) || changed
            if (removeBroken(declaration.supertypes, declaration.location, scope)) {
                changed = true
                if (declaration.members.removeIf { "override" in it.modifiers && it.name !in ANY_MEMBERS }) {
                    findings.add(FindingKind.REMOVED_BY_REFERENCE, declaration.location, "overriding members removed together with their supertype")
                }
            }
            if (declaration.kind in setOf("class", "interface", "object") && declaration.supertypes.isEmpty() &&
                declaration.members.removeIf { "override" in it.modifiers && it.name !in ANY_MEMBERS }
            ) {
                findings.add(FindingKind.REMOVED_BY_REFERENCE, declaration.location, "overriding members removed: no common supertype to override")
                changed = true
            }
            declaration.constructor?.let { changed = parameters(it, declaration.location, scope) || changed }
            declaration.parameters?.let { changed = parameters(it, declaration.location, scope) || changed }
            if (declaration.kind == "class" && "data" in declaration.modifiers && declaration.constructor.orEmpty().let { it.isEmpty() || it.any { parameter -> parameter.property == null } }) {
                declaration.modifiers.remove("data")
                findings.add(FindingKind.WARNING, declaration.location, "no common properties left in the data class constructor; generated as a regular class")
                changed = true
            }
            values.forEach { changed = code(it, declaration.location, scope) || changed }
            when (val body = declaration.body) {
                is BlockBody -> {
                    changed = statements(body.statements, declaration.location, scope) || changed
                    if (body.statements.isEmpty()) {
                        if (declaration.kind == "init") {
                            iterator.remove()
                            continue
                        }
                        declaration.body = SlotBody
                    }
                }
                is ExpressionBody -> {
                    val bodyProblem = broken(CodeRenderer.render(body.code, elideLambdas = true), scope) ?: argumentProblem(body.code, scope)
                    if (bodyProblem != null) {
                        declaration.body = SlotBody
                        report(declaration.location, bodyProblem, "body")
                        changed = true
                    } else {
                        changed = code(body.code, declaration.location, scope) || changed
                    }
                }
                else -> Unit
            }
            changed = prune(declaration.members, scope) || changed
        }
        return changed
    }

    private fun parameters(parameters: MutableList<TemplateParameter>, location: String, scope: Scope): Boolean {
        var changed = parameters.removeIf { parameter ->
            broken(parameter.type, scope)?.also { report("$location(${parameter.name})", it, "parameter") } != null
        }
        parameters.forEach { parameter ->
            changed = removeBroken(parameter.annotations, location, scope) || changed
            val default = parameter.default ?: return@forEach
            val problem = broken(CodeRenderer.render(default, elideLambdas = true), scope) ?: argumentProblem(default, scope)
            if (problem != null) {
                parameter.default = null
                report("$location(${parameter.name})", problem, "default value")
                changed = true
            } else {
                changed = code(default, location, scope) || changed
            }
        }
        return changed
    }

    private fun statements(statements: MutableList<Stmt>, location: String, outer: Scope): Boolean {
        var changed = false
        var visible = outer
        val iterator = statements.iterator()
        while (iterator.hasNext()) {
            val statement = iterator.next()
            val scope = visible.with(statement.declares)
            val head = CodeRenderer.statement(statement, elideLambdas = true)
            val problem = broken(head, scope) ?: argumentProblem(statement.code, scope)
            if (problem != null) {
                iterator.remove()
                report(location, problem, "statement `${head.lineSequence().first().take(MAX_SNIPPET)}`")
                changed = true
                continue
            }
            val filled = Hollow.lambdas(statement.code).any { it.statements.isNotEmpty() }
            if (code(statement.code, location, scope)) {
                changed = true
                if (filled && Hollow.isHollow(statement.code)) {
                    iterator.remove()
                    findings.add(FindingKind.REMOVED_BY_REFERENCE, location, "statement `${head.lineSequence().first().take(MAX_SNIPPET)}` has nothing left inside")
                    continue
                }
            }
            visible = scope
        }
        return changed
    }

    private fun code(code: Code, location: String, scope: Scope): Boolean = when (code) {
        is TextCode -> false
        is LambdaCode -> statements(code.statements, location, scope.with(lambdaParameters(code.parameters)))
        is IfCode -> statements(code.then.statements, location, scope) or (code.otherwise?.let { statements(it.statements, location, scope) } ?: false)
        is WhenCode -> {
            var changed = false
            val iterator = code.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                val problem = broken(entry.condition, scope)
                if (problem != null) {
                    iterator.remove()
                    code.needsElse = true
                    report(location, problem, "`when` branch `${entry.condition}`")
                    changed = true
                } else {
                    changed = statements(entry.body.statements, location, scope) || changed
                }
            }
            changed
        }
        is CallCode -> {
            var changed = false
            accepted(scope.signatures[CodeText.lexable(code.callee)])?.let { accepted ->
                changed = code.arguments.removeIf { argument -> argument.name != null && CodeText.lexable(argument.name) !in accepted }
            }
            code.receiver?.let { changed = code(it, location, scope) || changed }
            code.arguments.forEach { changed = code(it.value, location, scope) || changed }
            code.trailing.forEach { changed = code(it, location, scope) || changed }
            changed
        }
    }

    private fun accepted(signatures: List<Signature>?): Set<String>? =
        signatures?.flatMap { signature -> signature.parameters.map { CodeText.lexable(it.name) } }?.toSet()

    private fun argumentProblem(code: Code, scope: Scope): String? = when (code) {
        is CallCode -> {
            val signatures = scope.signatures[CodeText.lexable(code.callee)]
            val accepted = accepted(signatures)
            val positional = code.arguments.count { it.name == null }
            when {
                accepted != null && positional > accepted.size -> code.callee
                signatures?.size == 1 && !complete(code, signatures.single()) -> code.callee
                else -> (listOfNotNull(code.receiver) + code.arguments.map { it.value }).firstNotNullOfOrNull { argumentProblem(it, scope) }
            }
        }
        else -> null
    }

    private fun complete(call: CallCode, signature: Signature): Boolean {
        val parameters = signature.parameters
        if (parameters.any { "vararg" in it.modifiers } || call.arguments.any { it.spread }) return true
        val positional = call.arguments.count { it.name == null }
        val named = call.arguments.mapNotNull { argument -> argument.name?.let(CodeText::lexable) }.toSet()
        val lastByTrailing = parameters.size - call.trailing.size
        val missing = parameters.filterIndexed { index, parameter ->
            parameter.default == null && index >= positional && index < lastByTrailing && CodeText.lexable(parameter.name) !in named
        }
        missing.forEach { parameter ->
            val fallback = parameter.fallbackDefault ?: return false
            parameter.default = fallback
            parameter.fallbackDefault = null
            restored = true
            findings.add(FindingKind.WARNING, "${signature.location}(${parameter.name})",
                "the template calls it without this argument; the default value some references use is kept")
        }
        return true
    }

    private fun removeBroken(texts: MutableList<String>, location: String, scope: Scope): Boolean =
        texts.removeIf { text -> broken(text, scope)?.also { report(location, it, "`$text`") } != null }

    private fun broken(text: String, scope: Scope): String? {
        val bound = CodeText.bindings(text)
        return CodeText.references(text).firstOrNull { reference ->
            val name = reference.name
            when {
                name in scope.known || name in scope.locals || name in bound -> false
                !reference.selector && name in scope.imported -> false
                CodeText.hasMarker(name) -> !external(reference)
                !reference.selector -> name in featureNames
                else -> reference.receiver != null && name in memberNames &&
                    (reference.receiver in featureNames || CodeText.hasMarker(reference.receiver) || reference.receiver in setOf("it", "this"))
            }
        }?.name
    }

    private fun external(reference: CodeText.Reference): Boolean {
        val receiver = reference.receiver ?: return false
        return reference.selector && !CodeText.hasMarker(receiver) && receiver !in featureNames && receiver !in setOf("it", "this")
    }

    fun requirements(files: List<TemplateFile>) {
        val seen = mutableSetOf<String>()
        fun check(text: String, location: String) {
            CodeText.references(text).filter { CodeText.hasMarker(it.name) && external(it) && seen.add(it.qualified) }.forEach {
                findings.add(FindingKind.REQUIREMENT, location, "uses ${CodeText.readable(it.qualified)}; the target project must declare it")
            }
        }
        fun declaration(declaration: TemplateDeclaration) {
            val texts = declaration.annotations + declaration.constructorAnnotations + declaration.supertypes +
                listOfNotNull(declaration.typeParameters, declaration.receiverType, declaration.returns, declaration.type, declaration.arguments) +
                listOfNotNull(declaration.initializer, declaration.delegate, declaration.getter).map { CodeRenderer.render(it) } +
                (declaration.constructor.orEmpty() + declaration.parameters.orEmpty()).flatMap { p -> p.annotations + p.type + listOfNotNull(p.default?.let { CodeRenderer.render(it) }) } +
                when (val body = declaration.body) {
                    is BlockBody -> listOf(CodeRenderer.statements(body.statements))
                    is ExpressionBody -> listOf(CodeRenderer.render(body.code))
                    else -> emptyList()
                }
            texts.forEach { check(it, declaration.location) }
            declaration.members.forEach(::declaration)
        }
        files.forEach { file -> file.declarations.forEach(::declaration) }
    }

    private fun knownNames(files: List<TemplateFile>): Set<String> {
        val names = mutableSetOf("Companion")
        fun declaration(declaration: TemplateDeclaration) {
            if (declaration.name.isNotEmpty()) names += CodeText.lexable(declaration.name)
            declaration.constructor.orEmpty().filter { it.property != null }.forEach { names += CodeText.lexable(it.name) }
            declaration.members.forEach(::declaration)
        }
        files.forEach { file -> file.declarations.forEach(::declaration) }
        return names
    }

    private fun signatures(files: List<TemplateFile>): Map<String, List<Signature>> {
        val signatures = mutableMapOf<String, MutableList<Signature>>()
        fun declaration(declaration: TemplateDeclaration) {
            val name = CodeText.lexable(declaration.name)
            if (CodeText.hasMarker(name)) {
                val parameters = when (declaration.kind) {
                    "function" -> declaration.parameters
                    "class" -> declaration.constructor ?: emptyList()
                    else -> null
                }
                parameters?.let { signatures.getOrPut(name) { mutableListOf() } += Signature(declaration.location, it) }
            }
            declaration.members.forEach(::declaration)
        }
        files.forEach { file -> file.declarations.forEach(::declaration) }
        return signatures
    }

    private fun lambdaParameters(parameters: String?): List<String> = parameters.orEmpty().split(',').mapNotNull { part ->
        part.substringBefore(':').trim().trim('(', ')').trim().takeIf { it.isNotEmpty() && it != "_" }?.let(CodeText::lexable)
    }

    private fun report(location: String, name: String, what: String? = null) {
        val subject = what?.let { "$it refers to" } ?: "refers to"
        findings.add(FindingKind.REMOVED_BY_REFERENCE, location, "$subject ${CodeText.readable(name)}, which the template does not contain")
    }

    private companion object {
        const val MAX_SNIPPET = 80
        val ANY_MEMBERS = setOf("toString", "equals", "hashCode")
    }
}
