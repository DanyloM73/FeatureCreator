package com.danylom73.adapter.analysis.extraction

import com.danylom73.domain.model.BASE_PACKAGE_VARIABLE
import com.danylom73.domain.model.FEATURE_NAME_VARIABLE
import com.danylom73.domain.service.FeatureNameForms

internal enum class NameForm(val transform: String) {
    PASCAL("pascal"), CAMEL("camel"), SNAKE("snake"), KEBAB("kebab"), UPPER_SNAKE("upperSnake"), LOWER("lower");

    val placeholder: String get() = "{{ $FEATURE_NAME_VARIABLE.$transform }}"
}

internal const val BASE_PACKAGE_PLACEHOLDER = "{{ $BASE_PACKAGE_VARIABLE }}"

internal enum class NameContext { IDENTIFIER, STRING, SEGMENT }

internal class Stem(val words: List<String>) {
    val forms: Map<NameForm, String> = FeatureNameForms.fromWords(words).let { forms -> NameForm.entries.associateWith { forms.getValue(it.transform) } }
    val pascal: String = forms.getValue(NameForm.PASCAL)
    val singleWord: Boolean = words.size == 1

    override fun equals(other: Any?) = other is Stem && other.words == words
    override fun hashCode() = words.hashCode()
}

internal class FormPreferences(private val values: Map<NameContext, NameForm>) {
    fun of(context: NameContext): NameForm = values.getValue(context)
}

internal object StemLearner {
    fun learn(names: List<Set<String>>, folders: List<String>, required: Int): List<List<Stem>> {
        val suffixSupport = mutableMapOf<List<String>, MutableSet<Int>>()
        names.forEachIndexed { feature, featureNames ->
            featureNames.map(FeatureNameForms::words).filter { it.size >= 2 }.forEach { words ->
                for (start in 1 until words.size) suffixSupport.getOrPut(words.subList(start, words.size)) { mutableSetOf() } += feature
            }
        }
        val roles = suffixSupport.filterValues { it.size >= maxOf(2, required) }.keys
        return names.mapIndexed { feature, featureNames ->
            val counts = featureNames.mapNotNull { name ->
                val words = FeatureNameForms.words(name)
                (1 until words.size).firstOrNull { words.subList(it, words.size) in roles }?.let { words.subList(0, it) }
            }.filter { it.joinToString("").length >= 2 }.groupingBy { it }.eachCount()
            val chosen = counts.filterValues { it >= 2 }.keys.ifEmpty {
                listOfNotNull(counts.maxByOrNull { it.value }?.key).ifEmpty { listOf(folderWords(folders[feature])) }
            }
            chosen.map(::Stem).sortedByDescending { it.pascal.length }
        }
    }

    fun folderWords(folder: String): List<String> =
        folder.split('_', '-', '.').filter(String::isNotEmpty).flatMap { FeatureNameForms.words(it.replaceFirstChar(Char::uppercaseChar)) }
}

internal class FeatureNormalizer(
    val stems: List<Stem>,
    private val folderName: String,
    private val folderPlaceholder: String,
    private val preferences: FormPreferences,
    private val rootPackage: String?,
    private val folderInPackage: Boolean,
) {
    fun identifier(text: String): String {
        if (text.length > 2 && text.startsWith('`') && text.endsWith('`')) return "`${replaceStems(text.substring(1, text.length - 1), NameContext.STRING)}`"
        return replaceStems(text, NameContext.IDENTIFIER)
    }

    fun string(text: String): String = replaceStems(text, NameContext.STRING)

    fun directory(segment: String): String = if (segment == folderName) folderPlaceholder else replaceStems(segment, NameContext.SEGMENT)

    fun path(relativePath: String): String {
        val segments = relativePath.split('/')
        val file = segments.last()
        val base = file.substringBeforeLast('.')
        return (segments.dropLast(1).map(::directory) + (identifier(base) + "." + file.substringAfterLast('.'))).joinToString("/")
    }

    fun packageName(name: String): String {
        val root = rootPackage
        if (root != null && (name == root || name.startsWith("$root."))) {
            val base = BASE_PACKAGE_PLACEHOLDER + if (folderInPackage) ".$folderPlaceholder" else ""
            val rest = name.removePrefix(root).split('.').filter(String::isNotEmpty).map(::directory)
            return (listOf(base) + rest).joinToString(".")
        }
        return name.split('.').joinToString(".", transform = ::directory)
    }

    fun qualifiedName(name: String): String {
        val segments = name.split('.')
        val split = segments.indexOfFirst { it.firstOrNull()?.isUpperCase() == true || it == "*" }.let { if (it < 0) segments.lastIndex else it }
        val packagePart = segments.take(split).joinToString(".")
        val declarationPart = segments.drop(split).joinToString(".") { if (it == "*") it else identifier(it) }
        return listOf(packageName(packagePart).takeIf { packagePart.isNotEmpty() }, declarationPart).filterNotNull().joinToString(".")
    }

    private fun replaceStems(text: String, context: NameContext): String {
        val out = StringBuilder()
        var index = 0
        outer@ while (index < text.length) {
            for (stem in stems) {
                for ((form, spelling) in stem.forms.entries.distinctBy { it.value }) {
                    if (form == NameForm.KEBAB && context == NameContext.IDENTIFIER) continue
                    val end = index + spelling.length
                    if (!text.startsWith(spelling, index) || !boundary(text, index, end, form)) continue
                    out.append(resolve(stem, form, text, index, end, context).placeholder)
                    index = end
                    continue@outer
                }
            }
            out.append(text[index])
            index++
        }
        return out.toString()
    }

    private fun boundary(text: String, start: Int, end: Int, form: NameForm): Boolean {
        val before = text.getOrNull(start - 1)
        val after = text.getOrNull(end)
        return when (form) {
            NameForm.PASCAL -> (before == null || !before.isLetter() || before.isLowerCase()) && (after == null || !after.isLowerCase())
            NameForm.UPPER_SNAKE -> (before == null || !before.isLetterOrDigit()) && (after == null || !after.isLetterOrDigit())
            else -> (before == null || !before.isLetterOrDigit()) && (after == null || !after.isLowerCase())
        }
    }

    private fun resolve(stem: Stem, matched: NameForm, text: String, start: Int, end: Int, context: NameContext): NameForm {
        if (matched == NameForm.PASCAL || matched == NameForm.UPPER_SNAKE || !stem.singleWord) return matched
        val before = text.getOrNull(start - 1)
        val after = text.getOrNull(end)
        return when {
            after?.isUpperCase() == true -> NameForm.CAMEL
            after == '_' || (before == '_' && start > 1) -> NameForm.SNAKE
            after == '-' || before == '-' -> NameForm.KEBAB
            else -> preferences.of(context)
        }
    }

    companion object {
        fun folderForm(folder: String, stems: List<Stem>): NameForm? = when {
            '_' in folder -> NameForm.SNAKE
            '-' in folder -> NameForm.KEBAB
            folder.first().isUpperCase() -> NameForm.PASCAL
            folder.any(Char::isUpperCase) -> NameForm.CAMEL
            stems.any { !it.singleWord && it.forms[NameForm.LOWER] == folder } -> NameForm.LOWER
            else -> null
        }
    }
}
