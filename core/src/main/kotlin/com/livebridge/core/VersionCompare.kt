package com.livebridge.core

import java.math.BigInteger

/**
 * 版本号比较。支持 `2.0.1` 这类多段版本号和 `v2.0` 前缀；
 * 按段做数字比较，缺少的段补 0（2.0 == 2.0.0 < 2.0.1 < 2.1）。
 *
 * 返回正数表示 a 比 b 新，0 表示相同，负数表示 a 比 b 旧。
 */
object VersionCompare {
    private val NUMBER = Regex("""\d+(?:\.\d+)*""")
    private val ZERO = BigInteger.ZERO

    fun normalized(version: String): String? = NUMBER.find(version)?.value

    fun compare(a: String, b: String): Int {
        val na = normalized(a)
        val nb = normalized(b)
        if (na == null || nb == null) {
            return a.trim().removePrefix("v").compareTo(b.trim().removePrefix("v"), ignoreCase = true)
        }
        val pa = parts(na)
        val pb = parts(nb)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val diff = pa.getOrElse(i) { ZERO }.compareTo(pb.getOrElse(i) { ZERO })
            if (diff != 0) return diff
        }
        return 0
    }

    private fun parts(version: String): List<BigInteger> =
        version.split('.').map { part ->
            part.trimStart('0').ifEmpty { "0" }.toBigInteger()
        }
}
