package com.example.translator.model

object Transcripts {
    fun accumulate(current: String, incoming: String): String {
        if (incoming.isEmpty()) return current
        if (current.isEmpty()) return incoming
        if (incoming.startsWith(current)) return incoming
        if (current.startsWith(incoming) && incoming.length < current.length) return current
        if (current.endsWith(incoming)) return current
        return current + incoming
    }

    fun primaryFontSp(length: Int): Float = scale(length, max = 22f, min = 13f)

    fun secondaryFontSp(length: Int): Float = scale(length, max = 15f, min = 11f)

    private fun scale(length: Int, max: Float, min: Float): Float = when {
        length < 80 -> max
        length < 140 -> max - 2f
        length < 220 -> max - 4f
        length < 360 -> min + 1f
        else -> min
    }
}
