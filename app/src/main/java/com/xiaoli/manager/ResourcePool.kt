package com.xiaoli.manager

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Global string pool of a compiled resource table or Android binary XML. */
class ResourcePool(private val bytes: ByteArray) {
    private val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    private fun word(i: Int) = data.getShort(i).toInt() and 65535
    private val base = word(2)
    private val header = word(base+2)
    private val count = data.getInt(base+8)
    private val utf8 = data.getInt(base+16) and 256 != 0
    private val encoding = if (utf8) Charsets.UTF_8 else Charsets.UTF_16LE
    private val start = data.getInt(base+20)
    private val end = data.getInt(base+24).let { if (it == 0) data.getInt(base+4) else it }

    init {
        require(word(0) in 2..3 && base >= 8 && word(base) == 1 && header >= 28)
        require(count in 0..500000 && start >= header + count*4 && end in start..bytes.size-base)
    }

    private fun ranges(): Sequence<IntRange> = sequence {
        var budget = 32000000
        for (i in 0 until count) {
            val offset = data.getInt(base+header+4*i)
            require(offset in 0 until end-start)
            var pos = base+start+offset
            fun length(): Int {
                val first = bytes[pos++].toInt() and 255
                return if (first < 128) first else ((first and 127) shl 8) or (bytes[pos++].toInt() and 255)
            }
            val size = if (utf8) {
                length()
                length()
            } else {
                val first = word(pos)
                pos += 2
                if (first < 32768) first*2 else {
                    pos += 2
                    Math.toIntExact((((first and 32767).toLong() shl 16) + word(pos-2))*2)
                }
            }
            require(size <= base+end-pos && size <= budget)
            budget -= size
            yield(pos until pos+size)
        }
    }

    fun search(query: String): List<String> = ranges().map {
        String(bytes,it.first,it.count(),encoding)
    }.filter { it.isNotEmpty() && it.contains(query,true) }.take(100).toList()

    fun replace(old: String, new: String): ByteArray {
        val value = new.toByteArray(encoding)
        require(old.isNotEmpty() && old.length == new.length && old.toByteArray(encoding).size == value.size) {
            "字符长度与编码字节数均须相等"
        }
        val copy = bytes.clone()
        var found = false
        for (range in ranges()) {
            if (range.count() == value.size && String(bytes,range.first,value.size,encoding) == old) {
                value.copyInto(copy,range.first)
                found = true
            }
        }
        require(found) { "未找到完全匹配的字符串" }
        return copy
    }
}
