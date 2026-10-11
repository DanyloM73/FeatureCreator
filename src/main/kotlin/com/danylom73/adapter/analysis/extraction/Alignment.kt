package com.danylom73.adapter.analysis.extraction

internal class Inst<out T>(val feature: Int, val value: T)

internal class Aligned<T>(val key: String, val items: MutableList<Inst<T>> = mutableListOf()) {
    val support: Int get() = items.map { it.feature }.distinct().size
}

internal object Alignment {
    fun <T> byKey(sequences: List<List<Inst<T>>>, key: (Inst<T>) -> String): List<Aligned<T>> {
        val slots = mutableListOf<Aligned<T>>()
        val index = mutableMapOf<String, Aligned<T>>()
        sequences.forEach { sequence ->
            val seen = mutableMapOf<String, Int>()
            var previous: Aligned<T>? = null
            sequence.forEach { item ->
                val base = key(item)
                val occurrence = seen.merge(base, 1, Int::plus)!!
                val slotKey = if (occurrence == 1) base else "$base#$occurrence"
                val slot = index.getOrPut(slotKey) {
                    Aligned<T>(slotKey).also { created -> slots.add(previous?.let { slots.indexOf(it) + 1 } ?: 0, created) }
                }
                slot.items += item
                previous = slot
            }
        }
        return slots
    }

    fun <T> sequences(sequences: List<List<Inst<T>>>, key: (Inst<T>) -> String): List<Aligned<T>> {
        var consensus = listOf<Aligned<T>>()
        sequences.forEach { sequence ->
            val keys = sequence.map(key)
            val matches = lcs(consensus.map { it.key }, keys)
            val merged = mutableListOf<Aligned<T>>()
            var c = 0
            var s = 0
            (matches + (consensus.size to keys.size)).forEach { (matchC, matchS) ->
                while (c < matchC) merged += consensus[c++]
                while (s < matchS) merged += Aligned(keys[s], mutableListOf(sequence[s++]))
                if (matchC < consensus.size) {
                    consensus[matchC].items += sequence[matchS]
                    merged += consensus[matchC]
                    c++
                    s++
                }
            }
            consensus = merged
        }
        val result = mutableListOf<Aligned<T>>()
        consensus.forEach { slot ->
            val features = slot.items.map { it.feature }.toSet()
            val target = result.firstOrNull { other -> other.key == slot.key && other.items.none { it.feature in features } }
            if (target != null) target.items += slot.items else result += slot
        }
        return result
    }

    private fun lcs(a: List<String>, b: List<String>): List<Pair<Int, Int>> {
        val lengths = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            lengths[i][j] = if (a[i] == b[j]) lengths[i + 1][j + 1] + 1 else maxOf(lengths[i + 1][j], lengths[i][j + 1])
        }
        val result = mutableListOf<Pair<Int, Int>>()
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) {
            when {
                a[i] == b[j] -> { result += i to j; i++; j++ }
                lengths[i + 1][j] >= lengths[i][j + 1] -> i++
                else -> j++
            }
        }
        return result
    }
}
