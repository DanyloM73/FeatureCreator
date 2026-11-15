package com.danylom73.adapter.analysis.extraction

import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.tree.IElementType
import org.jetbrains.kotlin.lexer.KotlinLexer
import org.jetbrains.kotlin.lexer.KtTokens

internal class NormalizedText(val display: String, val key: String, val representable: Boolean)

internal object CodeText {
    private val PLACEHOLDER = Regex("\\{\\{\\s*([A-Za-z][A-Za-z0-9]*)(?:\\.([A-Za-z][A-Za-z0-9]*))?\\s*}}")
    private val TRAILING_COMMA = Regex(",\\s*([)\\]>])")
    private const val MARKER = "Fcx"
    private val MARKERS = mapOf(
        "pascal" to "${MARKER}StemPascal",
        "camel" to "${MARKER.lowercase()}StemCamel",
        "snake" to "${MARKER.lowercase()}_stem_snake",
        "kebab" to "${MARKER.lowercase()}-stem-kebab",
        "upperSnake" to "${MARKER.uppercase()}_STEM_UPPER",
        "lower" to "${MARKER.lowercase()}stemlower",
    )

    fun normalize(element: PsiElement, normalizer: FeatureNormalizer): NormalizedText {
        val text = element.text
        val display = StringBuilder()
        val key = StringBuilder()
        var representable = true
        tokens(text).forEach { (type, token) ->
            when {
                type == KtTokens.WHITE_SPACE -> {
                    display.append(token)
                    if (key.isNotEmpty() && key.last() != ' ') key.append(' ')
                }
                type in KtTokens.COMMENTS -> Unit
                else -> {
                    val value = when (type) {
                        KtTokens.IDENTIFIER -> normalizer.identifier(token)
                        KtTokens.REGULAR_STRING_PART -> normalizer.string(token).also { if (hasStrayBraces(it)) representable = false }
                        else -> token
                    }
                    if ((type == KtTokens.LBRACE && display.endsWith("{")) || (type == KtTokens.RBRACE && display.endsWith("}"))) {
                        display.append(' ')
                        key.append(' ')
                    }
                    display.append(value)
                    key.append(value)
                }
            }
        }
        val column = element.containingFile?.text?.let { file ->
            val start = element.textRange.startOffset
            start - (file.lastIndexOf('\n', start - 1) + 1)
        } ?: 0
        val cleaned = dedent(display.toString(), column)
        if (hasStrayBraces(cleaned)) representable = false
        return NormalizedText(cleaned, TRAILING_COMMA.replace(key.toString().trim(), "$1"), representable)
    }

    fun lexable(text: String): String = PLACEHOLDER.replace(text) { match ->
        MARKERS[match.groupValues[2]] ?: "${MARKER.lowercase()}${match.groupValues[1].lowercase()}"
    }

    fun readable(text: String): String = MARKERS.entries.fold(text) { result, (transform, marker) ->
        result.replace(marker, "{{ featureName.$transform }}")
    }

    fun segments(name: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var depth = 0
        var index = 0
        while (index < name.length) {
            when {
                name.startsWith("{{", index) -> { depth++; current.append("{{"); index += 2 }
                name.startsWith("}}", index) -> { depth--; current.append("}}"); index += 2 }
                name[index] == '.' && depth == 0 -> { result += current.toString(); current.clear(); index++ }
                else -> { current.append(name[index]); index++ }
            }
        }
        return result + current.toString()
    }

    fun hasMarker(identifier: String): Boolean = identifier.contains(MARKER, ignoreCase = true)

    fun identifiers(text: String): List<String> =
        tokens(lexable(text)).filter { it.first == KtTokens.IDENTIFIER }.map { it.second.removeSurrounding("`") }

    data class Reference(val name: String, val selector: Boolean, val receiver: String?, val qualified: String)

    fun references(text: String): List<Reference> {
        val (tokens, spaced) = significant(text)
        return tokens.indices.mapNotNull { index ->
            val (type, token) = tokens[index]
            if (type != KtTokens.IDENTIFIER || role(tokens, spaced, index) != Role.REFERENCE) return@mapNotNull null
            val previous = tokens.getOrNull(index - 1)?.first
            val selector = previous in SELECTORS && index >= 2
            val root = if (selector) receiverRoot(tokens, index - 2) else null
            val qualified = root?.let { tokens.subList(it, index + 1).joinToString("") { token -> token.second } } ?: token
            Reference(token.removeSurrounding("`"), selector, root?.let { tokens[it].second.removeSurrounding("`") }, qualified)
        }
    }

    fun bindings(text: String): Set<String> {
        val (tokens, spaced) = significant(text)
        return tokens.indices
            .filter { tokens[it].first == KtTokens.IDENTIFIER && role(tokens, spaced, it) == Role.BINDING }
            .map { tokens[it].second.removeSurrounding("`") }
            .toSet()
    }

    private enum class Role { REFERENCE, BINDING, OTHER }

    private fun significant(text: String): Pair<List<Pair<IElementType, String>>, List<Boolean>> {
        val all = tokens(lexable(text))
        fun blank(type: IElementType?) = type == KtTokens.WHITE_SPACE || type in KtTokens.COMMENTS
        val kept = all.indices.filterNot { blank(all[it].first) }
        return kept.map { all[it] } to kept.map { blank(all.getOrNull(it + 1)?.first) }
    }

    private fun role(tokens: List<Pair<IElementType, String>>, spaced: List<Boolean>, index: Int): Role {
        val previous = tokens.getOrNull(index - 1)?.first
        val next = tokens.getOrNull(index + 1)?.first
        return when {
            previous == KtTokens.AT -> Role.REFERENCE
            next == KtTokens.ARROW && previous == KtTokens.COLON -> Role.REFERENCE
            previous in DECLARING || next == KtTokens.ARROW -> Role.BINDING
            next == KtTokens.COLON && previous in PARAMETER_STARTS -> Role.BINDING
            next == KtTokens.AT && !spaced[index] -> Role.OTHER
            next == KtTokens.EQ && previous in ARGUMENT_STARTS -> Role.OTHER
            else -> Role.REFERENCE
        }
    }

    private fun receiverRoot(tokens: List<Pair<IElementType, String>>, start: Int): Int? {
        var index = start
        while (index >= 0) {
            val type = tokens[index].first
            if (type == KtTokens.RPAR || type == KtTokens.RBRACKET) {
                val open = if (type == KtTokens.RPAR) KtTokens.LPAR else KtTokens.LBRACKET
                var depth = 0
                while (index >= 0) {
                    if (tokens[index].first == type) depth++
                    if (tokens[index].first == open && --depth == 0) break
                    index--
                }
                index--
                continue
            }
            if (type != KtTokens.IDENTIFIER && type != KtTokens.THIS_KEYWORD) return null
            if (index >= 2 && tokens[index - 1].first in SELECTORS) {
                index -= 2
                continue
            }
            return index
        }
        return null
    }

    fun tokens(text: String): List<Pair<IElementType, String>> {
        val lexer = KotlinLexer()
        lexer.start(text)
        val result = mutableListOf<Pair<IElementType, String>>()
        while (lexer.tokenType != null) {
            result += lexer.tokenType!! to lexer.tokenText
            lexer.advance()
        }
        return result
    }

    private fun hasStrayBraces(text: String): Boolean = PLACEHOLDER.replace(text, "").let { "{{" in it || "}}" in it }

    private fun dedent(text: String, column: Int): String {
        val lines = text.split('\n').map(String::trimEnd)
        val shifted = listOf(lines.first()) + lines.drop(1).map { line ->
            val indent = line.takeWhile { it == ' ' || it == '\t' }.length
            line.substring(minOf(indent, column))
        }
        return shifted.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private val SELECTORS = setOf(KtTokens.DOT, KtTokens.SAFE_ACCESS, KtTokens.COLONCOLON)
    private val DECLARING = setOf(KtTokens.VAL_KEYWORD, KtTokens.VAR_KEYWORD, KtTokens.FUN_KEYWORD, KtTokens.CLASS_KEYWORD, KtTokens.OBJECT_KEYWORD)
    private val PARAMETER_STARTS = setOf(KtTokens.LPAR, KtTokens.COMMA, KtTokens.LBRACE)
    private val ARGUMENT_STARTS = setOf(KtTokens.LPAR, KtTokens.COMMA)
}
