package com.xiaoli.manager

import java.io.*
import java.util.zip.*
import java.security.MessageDigest

object Formats {
    fun name(value: String): String {
        require(value.isNotBlank() && value != "." && value != ".." &&
            value.none { it == '/' || it == '\\' || it.isISOControl() }) { "文件名无效" }
        return value
    }

    fun hex(bytes: ByteArray) = bytes.joinToString(" ") {
        (it.toInt() and 255).toString(16).padStart(2, '0').uppercase()
    }

    fun decode(text: String): ByteArray {
        val raw = text.filterNot { it.isWhitespace() }
        require(raw.length % 2 == 0 && raw.all { it in "0123456789abcdefABCDEF" }) { "每字节需两位十六进制数" }
        return ByteArray(raw.length / 2) { raw.substring(it*2, it*2+2).toInt(16).toByte() }
    }

    fun digest(input: InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            md.update(buffer, 0, n)
        }
        return hex(md.digest()).replace(" ", "")
    }

    fun extract(input: InputStream, limit: Long = 1024L*1024*1024,
                target: (List<String>, Boolean) -> OutputStream?) {
        var remaining = limit
        val entries = HashSet<List<String>>()
        ZipInputStream(input.buffered()).use { zip ->
            val buffer = ByteArray(65536)
            while (true) {
                val entry = zip.nextEntry ?: break
                val path = entry.name.removeSuffix("/").split('/')
                require(path.size <= 48 && entries.size < 10000 && entries.add(path)) { "目录过深、条目过多或路径重复" }
                path.forEach { name(it) }
                require(!path.first().contains(':')) { "不支持绝对路径" }
                target(path, entry.isDirectory).use { out ->
                    while (true) {
                        val n = zip.read(buffer)
                        if (n < 0) break
                        remaining -= n
                        require(remaining >= 0 && out != null) { "解压体积超限或目录异常" }
                        out.write(buffer, 0, n)
                    }
                }
            }
        }
        require(entries.isNotEmpty()) { "空压缩包或格式错误" }
    }
}
