package com.forgebuild.everbrowse.core

/** Minimal JSON for app state files: Map, List, String, Long, Double, Boolean, null. */
object Json {
    fun write(value: Any?): String = StringBuilder().also { append(it, value) }.toString()

    private fun append(out: StringBuilder, v: Any?) {
        when (v) {
            null -> out.append("null")
            is Boolean, is Int, is Long, is Double, is Float -> out.append(v.toString())
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, item) in v) {
                    if (!first) out.append(',')
                    first = false
                    string(out, k.toString()); out.append(':'); append(out, item)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                v.forEachIndexed { i, item -> if (i > 0) out.append(','); append(out, item) }
                out.append(']')
            }
            else -> string(out, v.toString())
        }
    }

    private fun string(out: StringBuilder, s: String) {
        out.append('"')
        for (c in s) when {
            c == '"' -> out.append("\\\"")
            c == '\\' -> out.append("\\\\")
            c == '\n' -> out.append("\\n")
            c == '\r' -> out.append("\\r")
            c == '\t' -> out.append("\\t")
            c < ' ' || c.isSurrogate() -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> out.append(c)
        }
        out.append('"')
    }

    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value(0)
        p.skip()
        require(p.i == text.length) { "trailing data in JSON" }
        return v
    }

    @Suppress("UNCHECKED_CAST")
    fun obj(text: String): Map<String, Any?> = parse(text) as Map<String, Any?>

    private class Parser(val s: String) {
        var i = 0
        fun skip() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun expect(c: Char) { skip(); require(i < s.length && s[i] == c) { "expected $c at $i" }; i++ }
        private fun peek(): Char { skip(); require(i < s.length) { "unexpected end of JSON" }; return s[i] }

        fun value(depth: Int): Any? {
            require(depth < 64) { "JSON too deep" }
            return when (peek()) {
                '{' -> {
                    i++
                    val m = LinkedHashMap<String, Any?>()
                    if (peek() == '}') { i++; return m }
                    while (true) {
                        require(peek() == '"') { "expected key at $i" }
                        val k = str()
                        expect(':')
                        m[k] = value(depth + 1)
                        if (peek() == ',') { i++; continue }
                        expect('}'); return m
                    }
                    @Suppress("UNREACHABLE_CODE") m
                }
                '[' -> {
                    i++
                    val l = ArrayList<Any?>()
                    if (peek() == ']') { i++; return l }
                    while (true) {
                        l.add(value(depth + 1))
                        if (peek() == ',') { i++; continue }
                        expect(']'); return l
                    }
                    @Suppress("UNREACHABLE_CODE") l
                }
                '"' -> str()
                else -> {
                    val start = i
                    while (i < s.length && s[i] !in ",]} \n\r\t") i++
                    when (val t = s.substring(start, i)) {
                        "true" -> true
                        "false" -> false
                        "null" -> null
                        else -> t.toLongOrNull() ?: t.toDouble()
                    }
                }
            }
        }

        private fun str(): String {
            expect('"')
            val b = StringBuilder()
            while (true) {
                require(i < s.length) { "unterminated string" }
                val c = s[i++]
                if (c == '"') return b.toString()
                if (c != '\\') { b.append(c); continue }
                require(i < s.length) { "bad escape" }
                when (val e = s[i++]) {
                    'n' -> b.append('\n')
                    'r' -> b.append('\r')
                    't' -> b.append('\t')
                    'b' -> b.append('\b')
                    'f' -> b.append('\u000c')
                    'u' -> { require(i + 4 <= s.length); b.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                    else -> b.append(e)
                }
            }
        }
    }
}

fun Map<String, Any?>.str(k: String, d: String = ""): String = this[k] as? String ?: d
fun Map<String, Any?>.strOrNull(k: String): String? = this[k] as? String
fun Map<String, Any?>.long(k: String, d: Long = 0L): Long = (this[k] as? Number)?.toLong() ?: d
fun Map<String, Any?>.bool(k: String, d: Boolean = false): Boolean = this[k] as? Boolean ?: d
@Suppress("UNCHECKED_CAST")
fun Map<String, Any?>.objects(k: String): List<Map<String, Any?>> =
    (this[k] as? List<Any?>)?.filterIsInstance<Map<*, *>>()?.map { it as Map<String, Any?> } ?: emptyList()
