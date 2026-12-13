package com.livebridge.core

/**
 * 宽松 JSON 解析：只取顶层对象的键值，容忍转义、截断、额外空白。
 *
 * - 字符串值解码后存原文（去引号、反转义）；
 * - 数字 / 布尔 / null / 嵌套对象数组存原始文本。
 *
 * vivo 尾部 JSON 和 MP4 的 uuid JSON 都用它（任务书 §5「JSON 宽松解析」）。
 */
internal object JsonLite {

    fun parseObject(text: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var i = skipWs(text, 0)
        if (i >= text.length || text[i] != '{') return out
        i++
        while (i < text.length) {
            i = skipWs(text, i)
            if (i >= text.length) break
            val c = text[i]
            if (c == '}') break
            if (c == ',') {
                i++
                continue
            }
            if (c != '"') {
                i++
                continue
            }
            val key = readString(text, i) ?: break
            i = skipWs(text, key.next)
            if (i >= text.length || text[i] != ':') break
            i = skipWs(text, i + 1)
            if (i >= text.length) break
            val value = readValue(text, i) ?: break
            out[key.value] = value.value
            i = value.next
        }
        return out
    }

    private class Read(val value: String, val next: Int)

    private fun readString(s: String, start: Int): Read? {
        if (start >= s.length || s[start] != '"') return null
        val sb = StringBuilder()
        var i = start + 1
        while (i < s.length) {
            val c = s[i]
            if (c == '\\') {
                if (i + 1 >= s.length) {
                    sb.append(c)
                    i++
                    continue
                }
                val e = s[i + 1]
                when (e) {
                    '"' -> { sb.append('"'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '/' -> { sb.append('/'); i += 2 }
                    'b' -> { sb.append('\b'); i += 2 }
                    'f' -> { sb.append('\u000C'); i += 2 }
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    'u' -> {
                        val code = if (i + 6 <= s.length) s.substring(i + 2, i + 6).toIntOrNull(16) else null
                        if (code != null) {
                            sb.append(code.toChar())
                            i += 6
                        } else {
                            sb.append(e)
                            i += 2
                        }
                    }
                    else -> { sb.append(e); i += 2 }
                }
                continue
            }
            if (c == '"') return Read(sb.toString(), i + 1)
            sb.append(c)
            i++
        }
        // 截断的字符串：取到末尾
        return Read(sb.toString(), s.length)
    }

    private fun readValue(s: String, start: Int): Read? {
        if (start >= s.length) return null
        val c = s[start]
        if (c == '"') return readString(s, start)
        if (c == '{' || c == '[') {
            var depth = 0
            var inStr = false
            var esc = false
            var i = start
            while (i < s.length) {
                val ch = s[i]
                if (inStr) {
                    if (esc) esc = false
                    else if (ch == '\\') esc = true
                    else if (ch == '"') inStr = false
                } else {
                    if (ch == '"') inStr = true
                    else if (ch == '{' || ch == '[') depth++
                    else if (ch == '}' || ch == ']') {
                        depth--
                        if (depth == 0) return Read(s.substring(start, i + 1), i + 1)
                    }
                }
                i++
            }
            return Read(s.substring(start), s.length)
        }
        var i = start
        while (i < s.length && s[i] != ',' && s[i] != '}' && !s[i].isWhitespace()) i++
        return Read(s.substring(start, i), i)
    }

    private fun skipWs(s: String, from: Int): Int {
        var i = from
        while (i < s.length && s[i].isWhitespace()) i++
        return i
    }

    fun stringOf(v: String?): String? = v?.takeIf { it.isNotEmpty() }

    fun longOf(v: String?): Long? = v?.trim()?.toLongOrNull()

    fun intOf(v: String?): Int? = v?.trim()?.toIntOrNull()

    fun floatOf(v: String?): Float? = v?.trim()?.toFloatOrNull()
}
