package com.xiaoli.manager

import org.junit.Test
import org.junit.Assert.*
import java.io.*
import java.util.zip.*

class FormatsTest {
    private fun zip(vararg names: String): InputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { z ->
            for (n in names) {
                z.putNextEntry(ZipEntry(n))
                if (!n.endsWith('/')) z.write("内容".toByteArray())
                z.closeEntry()
            }
        }
        return bytes.toByteArray().inputStream()
    }

    @Test fun roundTrip() {
        val all = ByteArray(256) { it.toByte() }
        assertArrayEquals(all,Formats.decode(Formats.hex(all)))
    }

    @Test fun invalidHex() {
        for (s in listOf("1","-1","0g")) assertThrows(IllegalArgumentException::class.java) { Formats.decode(s) }
    }

    @Test fun checksum() {
        assertEquals("BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD",
            Formats.digest("abc".byteInputStream()))
    }

    @Test fun unpack() {
        val result = ByteArrayOutputStream()
        Formats.extract(zip("目录/","目录/文件")) { path,dir ->
            if (dir) null else { assertEquals(listOf("目录","文件"),path); result }
        }
        assertEquals("内容", result.toString("UTF-8"))
    }

    @Test fun traversal() {
        for (path in listOf("../a","/a","a/../b","a\\b","a//b","C:/b","./x")) {
            assertThrows(IllegalArgumentException::class.java) {
                Formats.extract(zip(path)) { _,_ -> error("不应创建目标") }
            }
        }
    }

    @Test fun cumulativeLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            Formats.extract(zip("a","b"),10) { _,_ -> ByteArrayOutputStream() }
        }
    }

    @Test fun invalidArchive() {
        assertThrows(IllegalArgumentException::class.java) {
            Formats.extract("abc".byteInputStream()) { _,_ -> null }
        }
    }
}
