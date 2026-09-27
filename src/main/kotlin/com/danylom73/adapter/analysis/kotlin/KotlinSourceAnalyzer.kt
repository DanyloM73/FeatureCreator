package com.danylom73.adapter.analysis.kotlin

import com.danylom73.domain.model.SourceDeclaration
import com.danylom73.domain.model.SourceFileStructure
import com.danylom73.domain.port.SourceAnalyzer
import org.jetbrains.kotlin.K1Deprecation
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.com.intellij.psi.PsiErrorElement
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDeclaration
import org.jetbrains.kotlin.psi.KtEnumEntry
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtObjectDeclaration
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.KtSecondaryConstructor
import org.jetbrains.kotlin.psi.KtTypeAlias

@OptIn(CompilerConfiguration.Internals::class, K1Deprecation::class)
class KotlinSourceAnalyzer : SourceAnalyzer {
    private val disposable = Disposer.newDisposable()
    private val environment = KotlinCoreEnvironment.createForProduction(
        disposable,
        CompilerConfiguration(),
        EnvironmentConfigFiles.JVM_CONFIG_FILES,
    )
    private val psiFactory = KtPsiFactory(environment.project)

    internal fun parse(fileName: String, source: String) = psiFactory.createFile(fileName, source)

    override fun analyze(fileName: String, source: String): SourceFileStructure {
        val file = psiFactory.createFile(fileName, source)
        return SourceFileStructure(
            packageName = file.packageFqName.asString().ifEmpty { null },
            imports = file.importDirectives.map { it.text.removePrefix("import ").trim() },
            declarations = file.declarations.mapNotNull(::readDeclaration),
            syntaxErrors = PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java)
                .map { it.errorDescription },
        )
    }

    override fun close() {
        Disposer.dispose(disposable)
    }

    private fun readDeclaration(declaration: KtDeclaration): SourceDeclaration? {
        val annotations = declaration.annotationEntries.map { it.text }
        val modifiers = MODIFIERS.mapNotNull { (name, token) ->
            name.takeIf { declaration.hasModifier(token) }
        }

        return when (declaration) {
            is KtEnumEntry -> SourceDeclaration(
                kind = "enum entry",
                name = declaration.name ?: "<unnamed>",
                annotations = annotations,
                modifiers = modifiers,
                members = declaration.declarations.mapNotNull(::readDeclaration),
            )
            is KtClass -> SourceDeclaration(
                kind = if (declaration.isInterface()) "interface" else "class",
                name = declaration.name ?: "<unnamed>",
                annotations = annotations,
                modifiers = modifiers,
                constructorAnnotations = declaration.primaryConstructor?.annotationEntries?.map { it.text }.orEmpty(),
                typeParameters = declaration.typeParameterList?.text,
                parameters = declaration.primaryConstructorParameters.map { it.text },
                supertypes = declaration.superTypeListEntries.map { it.text },
                members = declaration.declarations.mapNotNull(::readDeclaration),
            )
            is KtObjectDeclaration -> SourceDeclaration(
                kind = if (declaration.isCompanion()) "companion object" else "object",
                name = declaration.name ?: "<unnamed>",
                annotations = annotations,
                modifiers = modifiers,
                supertypes = declaration.superTypeListEntries.map { it.text },
                members = declaration.declarations.mapNotNull(::readDeclaration),
            )
            is KtNamedFunction -> SourceDeclaration(
                kind = "function",
                name = declaration.name ?: "<unnamed>",
                annotations = annotations,
                modifiers = modifiers,
                typeParameters = declaration.typeParameterList?.text,
                receiverType = declaration.receiverTypeReference?.text,
                parameters = declaration.valueParameters.map { it.text },
                type = declaration.getTypeReference()?.text,
            )
            is KtProperty -> SourceDeclaration(
                kind = if (declaration.isVar) "var" else "val",
                name = declaration.name ?: "<unnamed>",
                annotations = annotations,
                modifiers = modifiers,
                type = declaration.typeReference?.text,
            )
            is KtTypeAlias -> SourceDeclaration(
                kind = "typealias",
                name = declaration.name ?: "<unnamed>",
                annotations = annotations,
                modifiers = modifiers,
                type = declaration.getTypeReference()?.text,
            )
            is KtSecondaryConstructor -> SourceDeclaration(
                kind = "constructor",
                name = "constructor",
                annotations = annotations,
                modifiers = modifiers,
                parameters = declaration.valueParameters.map { it.text },
            )
            is KtClassOrObject -> SourceDeclaration(
                kind = "class or object",
                name = declaration.name ?: "<unnamed>",
                annotations = annotations,
                modifiers = modifiers,
                supertypes = declaration.superTypeListEntries.map { it.text },
                members = declaration.declarations.mapNotNull(::readDeclaration),
            )
            else -> null
        }
    }

    private companion object {
        val MODIFIERS = listOf(
            "private" to KtTokens.PRIVATE_KEYWORD,
            "protected" to KtTokens.PROTECTED_KEYWORD,
            "internal" to KtTokens.INTERNAL_KEYWORD,
            "public" to KtTokens.PUBLIC_KEYWORD,
            "open" to KtTokens.OPEN_KEYWORD,
            "abstract" to KtTokens.ABSTRACT_KEYWORD,
            "sealed" to KtTokens.SEALED_KEYWORD,
            "data" to KtTokens.DATA_KEYWORD,
            "enum" to KtTokens.ENUM_KEYWORD,
            "annotation" to KtTokens.ANNOTATION_KEYWORD,
            "override" to KtTokens.OVERRIDE_KEYWORD,
            "suspend" to KtTokens.SUSPEND_KEYWORD,
            "inline" to KtTokens.INLINE_KEYWORD,
            "const" to KtTokens.CONST_KEYWORD,
            "lateinit" to KtTokens.LATEINIT_KEYWORD,
        )
    }
}
