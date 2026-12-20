package com.stockpick.domain.update.codec

import com.stockpick.core.common.AppError
import com.stockpick.core.common.Outcome
import com.stockpick.domain.update.model.UpdateManifest

/**
 * 升级清单解析：只认顶层对象的几个字段，不引入 JSON 依赖。
 *
 * 清单由使用者自己托管，字段少而固定；用一个能看懂的小扫描器比拉一个
 * 序列化库更划算，也让「字段写错、类型不对」能在纯 JVM 单测里直接覆盖。
 * 数组、嵌套对象会被跳过，不参与解析。
 */
@Suppress("TooManyFunctions") // 顶层扫描拆成多个单字符/单字段小函数，合并反而更难读
object UpdateManifestParser {
    private const val TOP_DEPTH = 1
    private const val MIN_SIZE_BYTES = 0L
    private const val SHA256_HEX_LENGTH = 64

    private val SHA256_HEX = Regex("[0-9a-f]{$SHA256_HEX_LENGTH}")

    fun parse(text: String): Outcome<UpdateManifest> {
        val raw = text.trim()
        if (!raw.startsWith("{")) return invalid("清单不是 JSON 对象")
        val fields = readTopLevel(raw)
        val code = fields["versionCode"]?.toIntOrNull() ?: return invalid("清单缺少合法的 versionCode")
        if (code <= 0) return invalid("versionCode 需为正整数")
        val url = (fields["apkUrl"] ?: fields["url"])?.takeIf { it.isNotBlank() }
            ?: return invalid("清单缺少 apkUrl")
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return invalid("apkUrl 只支持 http/https")
        }
        val sha = fields["sha256"]?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        if (sha != null && !SHA256_HEX.matches(sha)) return invalid("sha256 需为 64 位十六进制")
        val size = fields["sizeBytes"]?.toLongOrNull()?.takeIf { it > MIN_SIZE_BYTES }
        val name = fields["versionName"]?.takeIf { it.isNotBlank() } ?: "v$code"
        return Outcome.Success(
            UpdateManifest(
                versionCode = code,
                versionName = name,
                apkUrl = url,
                sizeBytes = size,
                sha256 = sha,
                notes = fields["notes"].orEmpty(),
                minSdk = fields["minSdk"]?.toIntOrNull(),
            ),
        )
    }

    private fun invalid(reason: String): Outcome<UpdateManifest> =
        Outcome.Failure(AppError.InvalidConfig("manifest", reason))

    /** 扫一遍文本，只收顶层键值；嵌套结构整段跳过。 */
    private fun readTopLevel(text: String): Map<String, String> {
        val found = mutableMapOf<String, String>()
        var depth = 0
        var index = 0
        while (index < text.length) {
            val ch = text[index]
            index = when {
                ch == '{' || ch == '[' -> { depth++; index + 1 }
                ch == '}' || ch == ']' -> { depth--; index + 1 }
                ch == '"' && depth == TOP_DEPTH -> readPair(text, index, found)
                else -> index + 1
            }
        }
        return found
    }

    /** 读 `"key": value` 一对，返回下一处待扫位置；不是键值对时只跳过这个字符串。 */
    private fun readPair(text: String, quoteAt: Int, into: MutableMap<String, String>): Int {
        val keyEnd = endOfString(text, quoteAt + 1)
        val key = unescape(text.substring(quoteAt + 1, keyEnd))
        var cursor = skipSpaces(text, keyEnd + 1)
        if (cursor >= text.length || text[cursor] != ':') return keyEnd + 1
        cursor = skipSpaces(text, cursor + 1)
        val (value, next) = readValue(text, cursor)
        if (value != null) into[key] = value
        return next
    }

    /** 读一个值：字符串去引号、数字/布尔按原文返回，对象与数组返回 null 并跳过。 */
    private fun readValue(text: String, at: Int): Pair<String?, Int> {
        if (at >= text.length) return null to at
        val ch = text[at]
        return when {
            ch == '"' -> {
                val end = endOfString(text, at + 1)
                unescape(text.substring(at + 1, end)) to end + 1
            }
            ch == '{' || ch == '[' -> null to skipNested(text, at)
            else -> {
                val end = scanToken(text, at)
                text.substring(at, end).trim().takeIf { it != "null" } to end
            }
        }
    }

    private fun skipNested(text: String, at: Int): Int {
        var depth = 0
        var cursor = at
        while (cursor < text.length) {
            when (text[cursor]) {
                '{', '[' -> depth++
                '}', ']' -> {
                    depth--
                    if (depth == 0) return cursor + 1
                }
                '"' -> {
                    cursor = endOfString(text, cursor + 1)
                }
            }
            cursor++
        }
        return cursor
    }

    private fun endOfString(text: String, from: Int): Int {
        var cursor = from
        while (cursor < text.length) {
            when (text[cursor]) {
                '\\' -> cursor += 2
                '"' -> return cursor
                else -> cursor++
            }
        }
        return text.length
    }

    private fun scanToken(text: String, at: Int): Int {
        var cursor = at
        while (cursor < text.length) {
            val ch = text[cursor]
            if (ch == ',' || ch == '}' || ch == ']' || ch.isWhitespace()) return cursor
            cursor++
        }
        return cursor
    }

    private fun skipSpaces(text: String, from: Int): Int {
        var cursor = from
        while (cursor < text.length && text[cursor].isWhitespace()) cursor++
        return cursor
    }

    private fun unescape(raw: String): String {
        if (!raw.contains('\\')) return raw
        val out = StringBuilder(raw.length)
        var cursor = 0
        while (cursor < raw.length) {
            val ch = raw[cursor]
            val next = raw.getOrNull(cursor + 1)
            if (ch != '\\' || next == null) {
                out.append(ch)
                cursor++
                continue
            }
            when (next) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r' -> out.append('\r')
                'u' -> {
                    out.append(readUnicode(raw, cursor))
                    cursor += UNICODE_ESCAPE_LENGTH
                    continue
                }
                else -> out.append(next)
            }
            cursor += ESCAPE_PAIR_LENGTH
        }
        return out.toString()
    }

    /** `\uXXXX` 还原；位数不够时按原样输出，保证不丢内容。 */
    private fun readUnicode(raw: String, slashAt: Int): String {
        val hexAt = slashAt + ESCAPE_PAIR_LENGTH
        val hex = raw.substring(hexAt, (hexAt + HEX_QUAD).coerceAtMost(raw.length))
        val code = hex.toIntOrNull(HEX_RADIX) ?: return "\\u$hex"
        return code.toChar().toString()
    }

    private const val ESCAPE_PAIR_LENGTH = 2
    private const val UNICODE_ESCAPE_LENGTH = 6
    private const val HEX_QUAD = 4
    private const val HEX_RADIX = 16
}
