package com.danylom73.adapter.analysis.extraction

import com.danylom73.domain.model.FindingKind
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.tree.TokenSet
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtModifierKeywordToken
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.*
import java.util.IdentityHashMap

internal class Generalizer(
    private val normalizers: List<FeatureNormalizer>,
    private val required: Int,
    private val findings: Findings,
) {
    private val texts = IdentityHashMap<PsiElement, NormalizedText>()

    class StatementsResult(val statements: MutableList<Stmt>, val complete: Boolean, val dropped: Int)

    fun text(inst: Inst<PsiElement>): NormalizedText =
        texts.getOrPut(inst.value) { CodeText.normalize(inst.value, normalizers[inst.feature]) }

    fun declarations(groups: List<Inst<List<KtDeclaration>>>, location: String): MutableList<TemplateDeclaration> {
        val sequences = groups.map { group -> group.value.map { Inst(group.feature, it) }.filter { key(it) != null } }
        return Alignment.byKey(sequences) { key(it)!! }.mapNotNull { slot ->
            val at = join(location, label(slot.items.first()))
            when {
                slot.support < required -> dropped(at, "present in ${slot.support} of ${normalizers.size} references")
                slot.items.first().value is KtSecondaryConstructor -> null.also { findings.add(FindingKind.WARNING, at, "secondary constructors are not supported") }
                else -> declaration(slot.items, at)
            }
        }.toMutableList()
    }

    @Suppress("UNCHECKED_CAST")
    private fun declaration(items: List<Inst<KtDeclaration>>, at: String): TemplateDeclaration? {
        val kind = majority(items) { kindOf(it.value) }?.value ?: return dropped(at, "declared as different kinds")
        val chosen = items.filter { kindOf(it.value) == kind }
        if (chosen.map { it.feature }.distinct().size < required) return dropped(at, "declared as different kinds")
        return when (kind) {
            "class", "interface", "object", "companion" -> container(chosen as List<Inst<KtClassOrObject>>, kind, at)
            "enum-entry" -> enumEntry(chosen as List<Inst<KtEnumEntry>>, at)
            "function" -> function(chosen as List<Inst<KtNamedFunction>>, at)
            "property" -> property(chosen as List<Inst<KtProperty>>, at)
            "typealias" -> typeAlias(chosen as List<Inst<KtTypeAlias>>, at)
            "init" -> initializer(chosen as List<Inst<KtAnonymousInitializer>>, at)
            else -> null
        }
    }

    private fun container(items: List<Inst<KtClassOrObject>>, kind: String, at: String): TemplateDeclaration? {
        val first = items.first()
        val name = if (kind == "companion") first.value.name?.takeIf { it != "Companion" }?.let { id(first, it) }.orEmpty() else id(first, first.value.name!!)
        val header = header(items, CONTAINER_MODIFIERS.getValue(kind))
        if (kind == "companion") header.modifiers.add(0, "companion")
        val typeParameters = optionalText(items) { it.typeParameterList } ?: return dropped(at, "type parameters differ")
        var constructor: MutableList<TemplateParameter>? = null
        var constructorAnnotations = mutableListOf<String>()
        var constructorVisibility: String? = null
        if (kind == "class") {
            val withPrimary = items.filter { (it.value as KtClass).primaryConstructor != null }
            if (withPrimary.size >= agree(items.size)) {
                constructor = parameters(withPrimary.map { Inst(it.feature, (it.value as KtClass).primaryConstructorParameters) }, constructor = true, at)
                val constructors = withPrimary.map { Inst(it.feature, (it.value as KtClass).primaryConstructor!!) }
                constructorAnnotations = presentTexts(constructors.map { Inst(it.feature, it.value.annotationEntries) })
                constructorVisibility = mostCommon(constructors) { visibilityOf(it.value) }
            }
        }
        val supertypes = supertypes(items, at)
        val members = declarations(items.map { Inst(it.feature, it.value.declarations) }, at)
        if ("data" in header.modifiers && kind == "class" && (constructor.isNullOrEmpty() || constructor.any { it.property == null })) {
            header.modifiers.remove("data")
            findings.add(FindingKind.WARNING, at, "no common properties in the data class constructor; generated as a regular class")
        }
        return TemplateDeclaration(
            kind = if (kind == "companion") "object" else kind, name = name, location = at,
            visibility = header.visibility, modifiers = header.modifiers, annotations = header.annotations,
            typeParameters = typeParameters.value, constructor = constructor, constructorAnnotations = constructorAnnotations,
            constructorVisibility = constructorVisibility, supertypes = supertypes, members = members,
        )
    }

    private fun supertypes(items: List<Inst<KtClassOrObject>>, at: String): MutableList<String> {
        val sequences = items.map { item -> item.value.superTypeListEntries.map { Inst(item.feature, it) } }
        return Alignment.byKey(sequences) { entry -> (entry.value.typeReference?.let { text(Inst(entry.feature, it)).key } ?: text(entry).key).substringBefore('<') }
            .mapNotNull { slot ->
                val entry = text(slot.items.first()).display
                if (slot.support < required) return@mapNotNull null.also { findings.add(FindingKind.DROPPED, at, "supertype $entry is present in ${slot.support} references") }
                majority(slot.items) { text(it).key }?.let { choice ->
                    val chosen = slot.items.first { text(it).key == choice.value }
                    if (text(chosen).representable) return@mapNotNull text(chosen).display
                }
                commonSupertype(slot.items, at)?.also {
                    findings.add(FindingKind.WARNING, at, "supertype ${entry.substringBefore('<').substringBefore('(')} is written differently in the references; generalized to $it")
                } ?: null.also { findings.add(FindingKind.DROPPED, at, "supertype $entry is called with different arguments") }
            }.toMutableList()
    }

    private fun commonSupertype(items: List<Inst<KtSuperTypeListEntry>>, at: String): String? {
        if (items.count { it.value is KtDelegatedSuperTypeEntry } >= agree(items.size)) return null
        val type = commonType(items.mapNotNull { item -> item.value.typeReference?.let { Inst(item.feature, it) } }) ?: return null
        val calls = items.mapNotNull { item -> (item.value as? KtSuperTypeCallEntry)?.let { Inst(item.feature, it) } }
        if (calls.size < agree(items.size)) return type
        val arguments = superArguments(calls, at) ?: return null
        return CodeRenderer.render(CallCode(null, "", type, "", true, arguments, emptyList()))
    }

    private fun commonType(types: List<Inst<KtTypeReference>>): String? {
        val users = types.mapNotNull { item -> (item.value.typeElement as? KtUserType)?.let { Inst(item.feature, it) } }
        if (users.isEmpty() || users.size < agree(types.size)) return null
        val arity = majority(users) { it.value.typeArguments.size }?.value ?: return null
        val withArity = users.filter { it.value.typeArguments.size == arity }
        val base = text(withArity.first()).display.substringBefore('<').trim()
        if (arity == 0) return base
        val arguments = (0 until arity).map { index ->
            val options = withArity.map { text(Inst(it.feature, it.value.typeArguments[index])) }.filter { it.representable }.groupBy { it.key }.values
            val best = options.maxWithOrNull(compareBy<List<NormalizedText>> { it.size }.thenBy { if (CodeText.hasMarker(CodeText.lexable(it.first().display))) 1 else 0 })
                ?: return null
            best.first().display
        }
        return "$base<${arguments.joinToString(", ")}>"
    }

    private fun superArguments(calls: List<Inst<KtSuperTypeCallEntry>>, at: String): MutableList<Argument>? {
        val count = majority(calls) { call -> call.value.valueArguments.count { !it.isNamed() } }?.value ?: return null
        val members = calls.filter { call -> call.value.valueArguments.count { !it.isNamed() } == count }
        val arguments = mutableListOf<Argument>()
        for (index in 0 until count) {
            val values = members.map { member ->
                Inst(member.feature, member.value.valueArguments.filterNot { it.isNamed() }[index].getArgumentExpression() ?: return null)
            }
            arguments += Argument(null, expression(values, at) ?: return null, false)
        }
        val named = members.map { member ->
            member.value.valueArguments.filter { it.isNamed() }.associate { argument ->
                normalizers[member.feature].identifier(argument.getArgumentName()!!.asName.asString()) to argument.getArgumentExpression()
            }
        }
        named.flatMap { it.keys }.distinct().forEach { name ->
            val values = members.indices.mapNotNull { m -> named[m][name]?.let { Inst(members[m].feature, it) } }
            if (values.size >= agree(members.size)) expression(values, at)?.let { arguments += Argument(name, it, false) }
        }
        return arguments
    }

    private fun enumEntry(items: List<Inst<KtEnumEntry>>, at: String): TemplateDeclaration? {
        if (items.count { it.value.body != null } >= agree(items.size)) return null.also { findings.add(FindingKind.WARNING, at, "enum entries with bodies are not supported") }
        val arguments = optionalText(items) { entry -> (entry.initializerList?.initializers?.firstOrNull() as? KtSuperTypeCallEntry)?.valueArgumentList }
            ?: return dropped(at, "enum entry arguments differ")
        return TemplateDeclaration("enum-entry", id(items.first(), items.first().value.name!!), at,
            arguments = arguments.value?.removeSurrounding("(", ")")?.takeIf(String::isNotBlank))
    }

    private fun function(items: List<Inst<KtNamedFunction>>, at: String): TemplateDeclaration? {
        val first = items.first()
        val header = header(items, FUNCTION_MODIFIERS)
        val typeParameters = optionalText(items) { it.typeParameterList } ?: return dropped(at, "type parameters differ")
        val receiver = optionalText(items) { it.receiverTypeReference } ?: return dropped(at, "receiver types differ")
        val returns = optionalText(items) { it.typeReference } ?: return dropped(at, "return types differ")
        val parameters = parameters(items.map { Inst(it.feature, it.value.valueParameters) }, constructor = false, at)
        return TemplateDeclaration(
            kind = "function", name = id(first, first.value.name!!), location = at,
            visibility = header.visibility, modifiers = header.modifiers, annotations = header.annotations,
            typeParameters = typeParameters.value, parameters = parameters, receiverType = receiver.value,
            returns = returns.value, body = functionBody(items, returns.value, at),
        )
    }

    private fun functionBody(items: List<Inst<KtNamedFunction>>, returns: String?, at: String): TemplateBody? {
        fun form(function: KtNamedFunction) = when {
            !function.hasBody() -> "none"
            function.hasBlockBody() -> "block"
            else -> "expression"
        }
        val form = majority(items) { form(it.value) }?.value ?: return slot(at, "implemented in different forms")
        val withForm = items.filter { form(it.value) == form }
        return when (form) {
            "none" -> null
            "expression" -> {
                val bodies = withForm.map { Inst(it.feature, it.value.bodyExpression!!) }
                expression(bodies, at)?.let(::ExpressionBody) ?: dispatch(bodies, returns, at) ?: slot(at, "implementations differ")
            }
            else -> block(withForm.map { Inst(it.feature, it.value.bodyBlockExpression!!) }, returns == null || returns in UNIT, at)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun dispatch(bodies: List<Inst<KtExpression>>, returns: String?, at: String): TemplateBody? {
        if ((returns != null && returns !in UNIT) || bodies.any { it.value !is KtWhenExpression }) return null
        val code = whenStatement(bodies as List<Inst<KtWhenExpression>>, at) ?: return null
        return BlockBody(mutableListOf(Stmt("", code, declaredNames(bodies.first()))))
    }

    private fun block(blocks: List<Inst<KtBlockExpression>>, unit: Boolean, at: String): TemplateBody {
        if (blocks.all { it.value.statements.isEmpty() }) return EmptyBody
        val result = statements(blocks.map { Inst(it.feature, it.value.statements) }, at)
        return when {
            result.statements.isEmpty() || (!unit && !result.complete) -> slot(at, "implementations differ")
            else -> BlockBody(result.statements).also {
                if (result.dropped > 0) findings.add(FindingKind.SLOT, at, "${result.dropped} feature-specific statement(s) left out")
            }
        }
    }

    private fun property(items: List<Inst<KtProperty>>, at: String): TemplateDeclaration? {
        val first = items.first()
        val header = header(items, PROPERTY_MODIFIERS)
        val mutable = items.count { it.value.isVar } >= agree(items.size)
        val typeParameters = optionalText(items) { it.typeParameterList } ?: return dropped(at, "type parameters differ")
        val receiver = optionalText(items) { it.receiverTypeReference } ?: return dropped(at, "receiver types differ")
        val type = optionalText(items) { it.typeReference } ?: return dropped(at, "types differ")
        if (items.count { it.value.setter?.hasBody() == true } >= agree(items.size)) {
            return null.also { findings.add(FindingKind.WARNING, at, "properties with custom setters are not supported") }
        }
        fun form(property: KtProperty) = when {
            property.hasDelegate() -> "delegate"
            property.initializer != null -> "initializer"
            property.getter?.hasBody() == true -> if (property.getter!!.hasBlockBody()) "block-getter" else "getter"
            else -> "none"
        }
        val form = majority(items) { form(it.value) }?.value ?: return dropped(at, "declared differently")
        val withForm = items.filter { form(it.value) == form }
        var initializer: Code? = null
        var delegate: Code? = null
        var getter: Code? = null
        when (form) {
            "initializer" -> initializer = expression(withForm.map { Inst(it.feature, it.value.initializer!!) }, at) ?: return dropped(at, "initial values differ")
            "delegate" -> delegate = expression(withForm.map { Inst(it.feature, it.value.delegateExpression!!) }, at) ?: return dropped(at, "delegates differ")
            "getter" -> getter = expression(withForm.map { Inst(it.feature, it.value.getter!!.bodyExpression!!) }, at) ?: return dropped(at, "getters differ")
            "block-getter" -> return null.also { findings.add(FindingKind.WARNING, at, "getters with block bodies are not supported") }
        }
        return TemplateDeclaration(
            kind = "property", name = id(first, first.value.name!!), location = at,
            visibility = header.visibility, modifiers = header.modifiers, annotations = header.annotations,
            typeParameters = typeParameters.value, receiverType = receiver.value, type = type.value, mutable = mutable,
            initializer = initializer, delegate = delegate, getter = getter,
            setterVisibility = if (mutable) mostCommon(items) { item -> item.value.setter?.let(::visibilityOf) } else null,
        )
    }

    private fun typeAlias(items: List<Inst<KtTypeAlias>>, at: String): TemplateDeclaration? {
        val type = optionalText(items) { it.getTypeReference() }?.value ?: return dropped(at, "aliased types differ")
        val typeParameters = optionalText(items) { it.typeParameterList } ?: return dropped(at, "type parameters differ")
        val header = header(items, emptyList())
        return TemplateDeclaration("typealias", id(items.first(), items.first().value.name!!), at,
            visibility = header.visibility, annotations = header.annotations, typeParameters = typeParameters.value, type = type)
    }

    private fun initializer(items: List<Inst<KtAnonymousInitializer>>, at: String): TemplateDeclaration? {
        val blocks = items.mapNotNull { item -> (item.value.body as? KtBlockExpression)?.let { Inst(item.feature, it) } }
        if (blocks.size < agree(items.size)) return null
        val body = block(blocks, unit = true, at)
        return if (body is BlockBody) TemplateDeclaration("init", "", at, body = body) else null
    }

    private fun parameters(groups: List<Inst<List<KtParameter>>>, constructor: Boolean, at: String): MutableList<TemplateParameter> {
        val sequences = groups.map { group -> group.value.map { Inst(group.feature, it) } }
        return Alignment.byKey(sequences) { id(it, it.value.name.orEmpty()) }.mapNotNull { slot ->
            val items = slot.items
            val name = id(items.first(), items.first().value.name.orEmpty())
            val label = "$at($name)"
            if (slot.support < required) return@mapNotNull null.also { findings.add(FindingKind.DROPPED, label, "parameter is present in ${slot.support} references") }
            val type = optionalText(items) { it.typeReference }?.value
                ?: return@mapNotNull null.also { findings.add(FindingKind.DROPPED, label, "parameter types differ") }
            val withDefault = items.filter { it.value.defaultValue != null }
            val default = if (withDefault.size >= agree(items.size)) {
                val defaults = withDefault.map { Inst(it.feature, it.value.defaultValue!!) }
                expression(defaults, label) ?: mostCommonText(defaults)?.also {
                    findings.add(FindingKind.WARNING, label, "default values differ; the most common one is used")
                } ?: null.also { findings.add(FindingKind.DROPPED, label, "default values differ; the parameter has no default") }
            } else {
                null
            }
            val fallback = if (default == null && withDefault.isNotEmpty() && withDefault.size < agree(items.size)) {
                mostCommonText(withDefault.map { Inst(it.feature, it.value.defaultValue!!) })
            } else {
                null
            }
            val property = if (constructor) mostCommon(items) { it.value.valOrVarKeyword?.text } else null
            val modifiers = (if (constructor) CONSTRUCTOR_PARAMETER_MODIFIERS else FUNCTION_PARAMETER_MODIFIERS)
                .filter { token -> items.count { it.value.hasModifier(token) } >= agree(items.size) }.map { it.value }
            TemplateParameter(
                name, type, default, property,
                visibility = if (property != null) mostCommon(items) { visibilityOf(it.value) } else null,
                modifiers = modifiers,
                annotations = presentTexts(items.map { Inst(it.feature, it.value.annotationEntries) }),
                fallbackDefault = fallback,
            )
        }.toMutableList()
    }

    fun statements(groups: List<Inst<List<KtExpression>>>, at: String): StatementsResult {
        val slots = Alignment.sequences(groups.map { group -> group.value.map { Inst(group.feature, it) } }) { statementKey(it) }
        val result = mutableListOf<Stmt>()
        var complete = true
        var dropped = 0
        slots.forEach { slot ->
            if (slot.items.size < groups.size) complete = false
            val statement = if (slot.support >= required) statement(slot.items, at) else null
            if (statement == null) {
                dropped++
                complete = false
            } else {
                result += statement
            }
        }
        return StatementsResult(result, complete, dropped)
    }

    @Suppress("UNCHECKED_CAST")
    private fun statement(items: List<Inst<KtExpression>>, at: String): Stmt? {
        val first = items.first()
        val declares = declaredNames(first)
        val element = first.value
        return when {
            element is KtWhenExpression -> whenStatement(items as List<Inst<KtWhenExpression>>, at)?.let { Stmt("", it, declares) }
            element is KtIfExpression -> ifStatement(items as List<Inst<KtIfExpression>>, at)?.let { Stmt("", it, declares) }
            element is KtProperty -> localProperty(items as List<Inst<KtProperty>>, at, declares)
            element is KtBinaryExpression && element.operationToken in ASSIGNMENTS -> {
                val left = text(Inst(first.feature, element.left ?: return null))
                if (!left.representable) return null
                val right = items.map { item -> Inst(item.feature, (item.value as KtBinaryExpression).right ?: return null) }
                Stmt("${left.display} ${element.operationReference.text} ", expression(right, at) ?: return null, declares)
            }
            else -> expression(items, at)?.takeUnless { hollow(it, items) }?.let { Stmt("", it, declares) }
        }
    }

    private fun hollow(code: Code, items: List<Inst<KtExpression>>): Boolean = Hollow.isHollow(code) && items.any { item ->
        PsiTreeUtil.findChildrenOfType(item.value, KtLambdaExpression::class.java).any { it.bodyExpression?.statements?.isNotEmpty() == true }
    }

    private fun whenStatement(items: List<Inst<KtWhenExpression>>, at: String): WhenCode? {
        val subject = optionalText(items) { it.subjectVariable ?: it.subjectExpression } ?: return null
        val slots = Alignment.byKey(items.map { item -> item.value.entries.map { Inst(item.feature, it) } }) { entry ->
            if (entry.value.isElse) "else" else entry.value.conditions.joinToString(", ") { text(Inst(entry.feature, it)).key }
        }
        val entries = mutableListOf<WhenEntry>()
        var dropped = 0
        slots.forEach { slot ->
            val first = slot.items.first()
            val body = if (slot.support >= required) branch(slot.items.map { Inst(it.feature, it.value.expression) }, at) else null
            val conditions = first.value.conditions.map { text(Inst(first.feature, it)) }
            if (body == null || conditions.any { !it.representable }) {
                if (!first.value.isElse) dropped++
                return@forEach
            }
            entries += WhenEntry(if (first.value.isElse) "else" else conditions.joinToString(", ") { it.display }, body)
        }
        if (entries.isEmpty() && subject.value == null) return null
        if (dropped > 0) findings.add(FindingKind.SLOT, at, "$dropped feature-specific `when` branch(es) left out")
        return WhenCode(subject.value, entries, needsElse = dropped > 0)
    }

    private fun ifStatement(items: List<Inst<KtIfExpression>>, at: String): IfCode? {
        val condition = optionalText(items) { it.condition }?.value ?: return null
        val then = branch(items.map { Inst(it.feature, it.value.then) }, at) ?: return null
        val otherwise = if (items.count { it.value.`else` != null } >= agree(items.size)) {
            branch(items.map { Inst(it.feature, it.value.`else`) }, at) ?: return null
        } else {
            null
        }
        if (then.statements.isEmpty() && otherwise?.statements.isNullOrEmpty()) return null
        return IfCode(condition, then, otherwise)
    }

    private fun branch(items: List<Inst<KtExpression?>>, at: String): LambdaCode? {
        val present = items.mapNotNull { item -> item.value?.let { Inst(item.feature, it) } }
        if (present.size < agree(items.size)) return null
        val result = statements(present.map { item -> Inst(item.feature, (item.value as? KtBlockExpression)?.statements ?: listOf(item.value)) }, at)
        return LambdaCode(null, result.statements, inline = false)
    }

    private fun localProperty(items: List<Inst<KtProperty>>, at: String, declares: Set<String>): Stmt? {
        if (items.any { it.value.initializer == null && !it.value.hasDelegate() }) return majorityText(items, items.size)?.let { Stmt("", it, declares) }
        val keyword = if (items.count { it.value.isVar } >= agree(items.size)) "var" else "val"
        val type = optionalText(items) { it.typeReference } ?: return null
        val delegated = items.count { it.value.hasDelegate() } >= agree(items.size)
        val values = items.filter { it.value.hasDelegate() == delegated }
            .map { Inst(it.feature, (if (delegated) it.value.delegateExpression else it.value.initializer)!!) }
        val value = expression(values, at) ?: return null
        val name = id(items.first(), items.first().value.name!!)
        return Stmt("$keyword $name${type.value?.let { ": $it" }.orEmpty()} ${if (delegated) "by" else "="} ", value, declares)
    }

    @Suppress("UNCHECKED_CAST")
    fun expression(items: List<Inst<KtExpression>>, at: String, atomicLambdas: Boolean = false): Code? {
        if (items.isEmpty()) return null
        val total = items.size
        val usable = items.filter { text(it).representable }
        if (usable.size < agree(total)) return null
        val lambdas = usable.any { PsiTreeUtil.findChildOfType(it.value, KtLambdaExpression::class.java, false) != null }
        if (!lambdas || atomicLambdas) majorityText(usable, total)?.let { return it }
        if (atomicLambdas) return null
        val shapes = usable.map { it to callShape(it) }
        val dominant = shapes.mapNotNull { it.second?.key }.groupingBy { it }.eachCount().maxByOrNull { it.value }
        if (dominant != null && dominant.value >= agree(total)) {
            call(shapes.filter { it.second?.key == dominant.key }.map { it.first to it.second!! }, at)?.let { return it }
        }
        if (usable.all { it.value is KtLambdaExpression }) {
            lambda(usable as List<Inst<KtLambdaExpression>>, at, atomic = false)?.let { return it }
        }
        return majorityText(usable, total)
    }

    private class CallShape(val receiver: KtExpression?, val operator: String, val call: KtCallExpression, val key: String)

    private fun callShape(inst: Inst<KtExpression>): CallShape? {
        val (receiver, operator, call) = when (val element = inst.value) {
            is KtCallExpression -> Triple(null, "", element)
            is KtQualifiedExpression -> Triple(
                element.receiverExpression,
                if (element is KtSafeQualifiedExpression) "?." else ".",
                element.selectorExpression as? KtCallExpression ?: return null,
            )
            else -> return null
        }
        val callee = call.calleeExpression ?: return null
        val typeArguments = call.typeArgumentList?.let { text(Inst(inst.feature, it)).key }.orEmpty()
        val key = listOf(receiver != null, operator, text(Inst(inst.feature, callee)).key, typeArguments, call.lambdaArguments.size).joinToString("|")
        return CallShape(receiver, operator, call, key)
    }

    private fun call(candidates: List<Pair<Inst<KtExpression>, CallShape>>, at: String): Code? {
        fun positionalCount(shape: CallShape) = shape.call.valueArguments.count { it !is KtLambdaArgument && !it.isNamed() }
        val (count, size) = candidates.groupingBy { positionalCount(it.second) }.eachCount().maxBy { it.value }
        if (size < agree(candidates.size)) return null
        val members = candidates.filter { positionalCount(it.second) == count }
        val total = members.size
        val (firstInst, firstShape) = members.first()
        val receiver = firstShape.receiver?.let {
            expression(members.map { (inst, shape) -> Inst(inst.feature, shape.receiver!!) }, at) ?: return null
        }
        val calleeElement = firstShape.call.calleeExpression!!
        val callee = text(Inst(firstInst.feature, calleeElement)).display
        val atomic = calleeElement.text in VALUE_LAMBDA_CALLEES
        val local = CodeText.hasMarker(CodeText.lexable(callee))
        val typeArguments = firstShape.call.typeArgumentList?.let { text(Inst(firstInst.feature, it)).display }.orEmpty()

        val valueArguments = members.map { (_, shape) -> shape.call.valueArguments.filterNot { it is KtLambdaArgument } }
        val positional = valueArguments.map { arguments -> arguments.filterNot { it.isNamed() } }
        if (positional.map { it.size }.distinct().size != 1) return null
        val arguments = mutableListOf<Argument>()
        for (index in positional.first().indices) {
            val values = members.indices.map { m -> Inst(members[m].first.feature, positional[m][index].getArgumentExpression() ?: return null) }
            arguments += Argument(null, expression(values, at, atomic) ?: return null, positional.first()[index].getSpreadElement() != null)
        }
        val named = members.indices.map { m ->
            valueArguments[m].filter { it.isNamed() }.associate { argument ->
                normalizers[members[m].first.feature].identifier(argument.getArgumentName()!!.asName.asString()) to argument.getArgumentExpression()
            }
        }
        named.flatMap { it.keys }.distinct().forEach { name ->
            val values = members.indices.mapNotNull { m -> named[m][name]?.let { Inst(members[m].first.feature, it) } }
            when {
                values.size == total && !local -> arguments += Argument(name, expression(values, at, atomic) ?: return null, false)
                values.map { it.feature }.distinct().size >= required -> expression(values, at, atomic)?.let { arguments += Argument(name, it, false) }
            }
        }
        val trailing = firstShape.call.lambdaArguments.indices.map { index ->
            val lambdas = members.map { (inst, shape) -> Inst(inst.feature, shape.call.lambdaArguments[index].getLambdaExpression() ?: return null) }
            lambda(lambdas, at, atomic) ?: return null
        }
        val parenthesized = members.count { it.second.call.valueArgumentList != null } >= agree(total)
        return CallCode(receiver, firstShape.operator, callee, typeArguments, parenthesized, arguments, trailing)
    }

    private fun lambda(items: List<Inst<KtLambdaExpression>>, at: String, atomic: Boolean): Code? {
        if (atomic) return majorityText(items, items.size)
        val parameters = optionalText(items) { it.functionLiteral.valueParameterList } ?: return null
        val result = statements(items.map { Inst(it.feature, it.value.bodyExpression?.statements.orEmpty()) }, at)
        return LambdaCode(parameters.value, result.statements, inline = '\n' !in items.first().value.text)
    }

    private fun statementKey(inst: Inst<KtExpression>): String = when (val element = inst.value) {
        is KtWhenExpression -> "when:" + (element.subjectVariable ?: element.subjectExpression)?.let { text(Inst(inst.feature, it)).key }
        is KtIfExpression -> "if:" + element.condition?.let { text(Inst(inst.feature, it)).key }
        is KtProperty -> "val:" + id(inst, element.name.orEmpty())
        is KtBinaryExpression -> if (element.operationToken in ASSIGNMENTS) {
            "assign:" + element.left?.let { text(Inst(inst.feature, it)).key } + element.operationReference.text
        } else {
            "text:" + text(inst).key
        }
        else -> callPath(inst)?.let { "call:$it" } ?: ("text:" + text(inst).key)
    }

    private fun callPath(inst: Inst<KtExpression>): String? = when (val element = inst.value) {
        is KtCallExpression -> element.calleeExpression?.let { text(Inst(inst.feature, it)).key }
        is KtQualifiedExpression -> element.selectorExpression?.let { selector ->
            val receiver = Inst(inst.feature, element.receiverExpression)
            val selected = Inst(inst.feature, selector)
            (callPath(receiver) ?: text(receiver).key) + (if (element is KtSafeQualifiedExpression) "?." else ".") +
                (callPath(selected) ?: text(selected).key)
        }
        else -> null
    }

    private class Header(val visibility: String?, val modifiers: MutableList<String>, val annotations: MutableList<String>)

    private fun header(items: List<Inst<KtModifierListOwner>>, allowed: List<KtModifierKeywordToken>) = Header(
        visibility = mostCommon(items) { visibilityOf(it.value) },
        modifiers = allowed.filter { token -> items.count { it.value.hasModifier(token) } >= agree(items.size) }.map { it.value }.toMutableList(),
        annotations = presentTexts(items.map { Inst(it.feature, it.value.annotationEntries) }),
    )

    private fun presentTexts(groups: List<Inst<List<PsiElement>>>): MutableList<String> =
        Alignment.byKey(groups.map { group -> group.value.map { Inst(group.feature, it) } }) { text(it).key }
            .filter { it.support >= required && text(it.items.first()).representable }
            .map { text(it.items.first()).display }
            .toMutableList()

    private class Choice<V>(val value: V)

    private fun <T, V> majority(items: List<Inst<T>>, value: (Inst<T>) -> V): Choice<V>? {
        val (best, count) = items.groupingBy(value).eachCount().maxByOrNull { it.value } ?: return null
        return if (count >= agree(items.size)) Choice(best) else null
    }

    private fun <T, V> mostCommon(items: List<Inst<T>>, value: (Inst<T>) -> V): V = items.groupingBy(value).eachCount().maxBy { it.value }.key

    private fun <T> optionalText(items: List<Inst<T>>, element: (T) -> PsiElement?): Choice<String?>? {
        val normalized = items.map { item -> element(item.value)?.let { text(Inst(item.feature, it)) } }
        val (best, count) = normalized.groupingBy { it?.key }.eachCount().maxBy { it.value }
        if (count < agree(items.size)) return null
        val chosen = normalized.firstOrNull { it?.key == best } ?: return Choice(null)
        return if (chosen.representable) Choice(chosen.display) else null
    }

    private fun mostCommonText(items: List<Inst<PsiElement>>): Code? =
        items.filter { text(it).representable }.groupBy { text(it).key }.maxByOrNull { it.value.size }?.let { TextCode(text(it.value.first()).display) }

    private fun majorityText(items: List<Inst<PsiElement>>, total: Int): Code? {
        val best = items.filter { text(it).representable }.groupBy { text(it).key }.maxByOrNull { it.value.size } ?: return null
        return if (best.value.size >= agree(total)) TextCode(text(best.value.first()).display) else null
    }

    private fun declaredNames(inst: Inst<PsiElement>): Set<String> =
        PsiTreeUtil.findChildrenOfAnyType(inst.value, false, KtNamedDeclaration::class.java)
            .mapNotNull { it.name }.map { CodeText.lexable(id(inst, it)) }.toSet()

    private fun key(inst: Inst<KtDeclaration>): String? = when (val element = inst.value) {
        is KtEnumEntry -> element.name?.let { "entry:" + id(inst, it) }
        is KtObjectDeclaration -> if (element.isCompanion()) "companion" else element.name?.let { "type:" + id(inst, it) }
        is KtClass -> element.name?.let { "type:" + id(inst, it) }
        is KtNamedFunction -> element.name?.let { "fun:" + receiverKey(inst, element.receiverTypeReference) + id(inst, it) }
        is KtProperty -> element.name?.let { "prop:" + receiverKey(inst, element.receiverTypeReference) + id(inst, it) }
        is KtTypeAlias -> element.name?.let { "typealias:" + id(inst, it) }
        is KtAnonymousInitializer -> "init"
        is KtSecondaryConstructor -> "constructor"
        else -> null
    }

    private fun receiverKey(inst: Inst<*>, receiver: KtTypeReference?) = receiver?.let { text(Inst(inst.feature, it)).key + "." }.orEmpty()

    private fun label(inst: Inst<KtDeclaration>): String = when (val element = inst.value) {
        is KtAnonymousInitializer -> "init"
        is KtObjectDeclaration -> if (element.isCompanion()) "companion object" else id(inst, element.name.orEmpty())
        else -> id(inst, element.name ?: "constructor")
    }

    private fun kindOf(declaration: KtDeclaration): String = when (declaration) {
        is KtEnumEntry -> "enum-entry"
        is KtObjectDeclaration -> if (declaration.isCompanion()) "companion" else "object"
        is KtClass -> if (declaration.isInterface()) "interface" else "class"
        is KtNamedFunction -> "function"
        is KtProperty -> "property"
        is KtTypeAlias -> "typealias"
        is KtAnonymousInitializer -> "init"
        else -> "other"
    }

    private fun id(inst: Inst<*>, name: String) = normalizers[inst.feature].identifier(name)

    private fun agree(count: Int) = count / 2 + 1

    private fun dropped(at: String, reason: String): TemplateDeclaration? = null.also { findings.add(FindingKind.DROPPED, at, reason) }

    private fun slot(at: String, reason: String): TemplateBody = SlotBody.also { findings.add(FindingKind.SLOT, at, reason) }

    companion object {
        val UNIT = setOf("Unit", "kotlin.Unit")

        fun join(parent: String, name: String) = if (parent.endsWith(".kt")) "$parent: $name" else "$parent.$name"

        fun visibilityOf(owner: KtModifierListOwner): String? = when {
            owner.hasModifier(KtTokens.PRIVATE_KEYWORD) -> "private"
            owner.hasModifier(KtTokens.PROTECTED_KEYWORD) -> "protected"
            owner.hasModifier(KtTokens.INTERNAL_KEYWORD) -> "internal"
            else -> null
        }

        private val ASSIGNMENTS = TokenSet.create(KtTokens.EQ, KtTokens.PLUSEQ, KtTokens.MINUSEQ, KtTokens.MULTEQ, KtTokens.DIVEQ, KtTokens.PERCEQ)

        private val VALUE_LAMBDA_CALLEES = setOf(
            "reduce", "setState", "update", "updateState", "remember", "rememberSaveable", "derivedStateOf", "lazy",
            "let", "run", "with", "takeIf", "takeUnless", "runCatching", "getOrElse", "getOrPut",
            "map", "mapNotNull", "flatMap", "filter", "filterNot", "fold", "associate", "associateBy", "groupBy",
            "sortedBy", "sortedByDescending", "first", "firstOrNull", "last", "lastOrNull", "any", "all", "none", "count",
            "buildList", "buildMap", "buildString", "combine", "mapLatest", "flatMapLatest", "transform", "produceState",
        )

        private val CONTAINER_MODIFIERS = mapOf(
            "class" to listOf(KtTokens.SEALED_KEYWORD, KtTokens.DATA_KEYWORD, KtTokens.ENUM_KEYWORD, KtTokens.OPEN_KEYWORD, KtTokens.ABSTRACT_KEYWORD,
                KtTokens.INNER_KEYWORD, KtTokens.VALUE_KEYWORD, KtTokens.ANNOTATION_KEYWORD),
            "interface" to listOf(KtTokens.SEALED_KEYWORD, KtTokens.FUN_KEYWORD),
            "object" to listOf(KtTokens.DATA_KEYWORD),
            "companion" to emptyList(),
        )
        private val FUNCTION_MODIFIERS = listOf(KtTokens.OVERRIDE_KEYWORD, KtTokens.OPEN_KEYWORD, KtTokens.ABSTRACT_KEYWORD, KtTokens.SUSPEND_KEYWORD,
            KtTokens.INLINE_KEYWORD, KtTokens.TAILREC_KEYWORD, KtTokens.OPERATOR_KEYWORD, KtTokens.INFIX_KEYWORD)
        private val PROPERTY_MODIFIERS = listOf(KtTokens.OVERRIDE_KEYWORD, KtTokens.OPEN_KEYWORD, KtTokens.ABSTRACT_KEYWORD, KtTokens.CONST_KEYWORD,
            KtTokens.LATEINIT_KEYWORD)
        private val CONSTRUCTOR_PARAMETER_MODIFIERS = listOf(KtTokens.VARARG_KEYWORD, KtTokens.OVERRIDE_KEYWORD, KtTokens.OPEN_KEYWORD)
        private val FUNCTION_PARAMETER_MODIFIERS = listOf(KtTokens.VARARG_KEYWORD, KtTokens.NOINLINE_KEYWORD, KtTokens.CROSSINLINE_KEYWORD)
    }
}
