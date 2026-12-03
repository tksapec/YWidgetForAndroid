package com.tksapec.ywidget.network

internal class JsonComplexityException : RuntimeException("JSON response exceeds parser complexity limits")

internal fun checkJsonComplexity(body: String, maxDepth: Int, maxElements: Int) {
    var depth = 0
    var elements = 0
    var inString = false
    var escaped = false
    for (character in body) {
        if (inString) {
            if (escaped) escaped = false
            else when (character) {
                '\\' -> escaped = true
                '"' -> inString = false
            }
            continue
        }
        when (character) {
            '"' -> inString = true
            '{', '[' -> {
                depth++
                if (depth > maxDepth) throw JsonComplexityException()
                if (++elements > maxElements) throw JsonComplexityException()
            }
            '}', ']' -> {
                depth--
                if (depth < 0) throw JsonComplexityException()
            }
            ',' -> if (++elements > maxElements) throw JsonComplexityException()
        }
    }
    if (inString || depth != 0) throw JsonComplexityException()
}
