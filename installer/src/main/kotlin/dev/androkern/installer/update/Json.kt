package dev.androkern.installer.update

class JsonException(message: String) : Exception(message)

/**
 * Minimal strict JSON reader. org.json is only a stub in host unit tests and a hand-rolled parser keeps the update
 * core testable without dependencies. Result types: Map<String, Any?>, List<Any?>, String, Long or Double, Boolean, null.
 * Input is untrusted (network): depth and size are bounded.
 */
object Json {
    private const val MAX_DEPTH = 24
    private const val MAX_CHARS = 4_000_000

    fun parse(text: String): Any? {
        if (text.length > MAX_CHARS) throw JsonException("document too large")
        val p = Parser(text)
        p.ws()
        val v = p.value(0)
        p.ws()
        if (!p.end()) throw JsonException("trailing data at ${p.pos}")
        return v
    }

    private class Parser(val s: String) {
        var pos = 0
        fun end() = pos >= s.length
        fun ws() { while (pos < s.length && s[pos] in " \t\r\n") pos++ }
        private fun fail(m: String): Nothing = throw JsonException("$m at $pos")

        fun value(depth: Int): Any? {
            if (depth > MAX_DEPTH) fail("too deep")
            if (end()) fail("unexpected end")
            return when (val c = s[pos]) {
                '{' -> obj(depth)
                '[' -> arr(depth)
                '"' -> str()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> if (c == '-' || c in '0'..'9') num() else fail("unexpected '$c'")
            }
        }

        private fun lit(w: String, v: Any?): Any? { if (!s.startsWith(w, pos)) fail("bad literal"); pos += w.length; return v }

        private fun obj(depth: Int): Map<String, Any?> {
            pos++; val m = LinkedHashMap<String, Any?>(); ws()
            if (!end() && s[pos] == '}') { pos++; return m }
            while (true) {
                ws(); if (end() || s[pos] != '"') fail("expected key")
                val k = str(); ws()
                if (end() || s[pos] != ':') fail("expected ':'")
                pos++; ws()
                m[k] = value(depth + 1); ws()
                if (end()) fail("unterminated object")
                when (s[pos++]) { ',' -> continue; '}' -> return m; else -> fail("expected ',' or '}'") }
            }
        }

        private fun arr(depth: Int): List<Any?> {
            pos++; val l = ArrayList<Any?>(); ws()
            if (!end() && s[pos] == ']') { pos++; return l }
            while (true) {
                ws(); l += value(depth + 1); ws()
                if (end()) fail("unterminated array")
                when (s[pos++]) { ',' -> continue; ']' -> return l; else -> fail("expected ',' or ']'") }
            }
        }

        private fun str(): String {
            pos++; val sb = StringBuilder()
            while (true) {
                if (end()) fail("unterminated string")
                val c = s[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c < ' ' -> fail("control character in string")
                    c == '\\' -> {
                        if (end()) fail("bad escape")
                        when (val e = s[pos++]) {
                            '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000c'); 'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) fail("bad \\u escape")
                                val h = s.substring(pos, pos + 4).toIntOrNull(16) ?: fail("bad \\u escape")
                                sb.append(h.toChar()); pos += 4
                            }
                            else -> fail("bad escape '$e'")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun num(): Any {
            val st = pos
            if (s[pos] == '-') pos++
            while (!end() && (s[pos] in '0'..'9' || s[pos] in ".eE+-")) pos++
            val t = s.substring(st, pos)
            return t.toLongOrNull() ?: t.toDoubleOrNull() ?: fail("bad number")
        }
    }
}

/** Typed accessors that fail with a [JsonException] naming the field, so a corrupt document gives a readable reason. */
@Suppress("UNCHECKED_CAST")
internal fun Any?.asObj(what: String): Map<String, Any?> = this as? Map<String, Any?> ?: throw JsonException("$what is not an object")
internal fun Any?.asList(what: String): List<Any?> = this as? List<Any?> ?: throw JsonException("$what is not an array")
internal fun Map<String, Any?>.str(k: String): String = this[k] as? String ?: throw JsonException("$k missing or not a string")
internal fun Map<String, Any?>.strOrNull(k: String): String? = when (val v = this[k]) { null -> null; is String -> v; else -> throw JsonException("$k is not a string") }
internal fun Map<String, Any?>.long(k: String): Long = this[k] as? Long ?: throw JsonException("$k missing or not an integer")
internal fun Map<String, Any?>.longOrNull(k: String): Long? = when (val v = this[k]) { null -> null; is Long -> v; else -> throw JsonException("$k is not an integer") }
internal fun Map<String, Any?>.bool(k: String, default: Boolean = false): Boolean = when (val v = this[k]) { null -> default; is Boolean -> v; else -> throw JsonException("$k is not a boolean") }
