package com.danylom73.adapter.kotlin

import org.jetbrains.kotlin.lexer.KotlinLexer
import org.jetbrains.kotlin.lexer.KtTokens

fun indentKotlin(code: String): String {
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
        val result = if (rawStrings.any { offset in it } || line.isEmpty()) line else "    $line"
        offset += line.length + 1
        result
    }
}
