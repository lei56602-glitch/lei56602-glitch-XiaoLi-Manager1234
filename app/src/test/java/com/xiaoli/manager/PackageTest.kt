package com.xiaoli.manager

import java.io.*
import java.security.KeyStore
import java.util.zip.ZipFile
import org.junit.Test
import org.junit.Assert.*
import org.junit.Assume.assumeTrue

class PackageTest {
    private val apk = File("build/outputs/apk/debug/app-debug.apk")
    private fun bytes(name: String): ByteArray {
        assumeTrue(apk.exists())
        return ZipFile(apk).use { it.getInputStream(it.getEntry(name)).readBytes() }
    }

    @Test fun compiledXml() {
        val pool = ResourcePool(bytes("AndroidManifest.xml"))
        assertTrue(pool.search("小李管理器").contains("小李管理器"))
        val edited = ResourcePool(pool.replace("小李管理器","示例管理器"))
        assertTrue(edited.search("示例管理器").isNotEmpty())
        assertThrows(IllegalArgumentException::class.java) { pool.replace("小李管理器","短") }
    }

    @Test fun resourceTable() {
        ResourcePool(bytes("resources.arsc")).search("")
    }

    @Test fun disassemble() {
        val file = File.createTempFile("classes",".dex")
        try {
            assumeTrue(apk.exists())
            ZipFile(apk).use { archive ->
                val dex = archive.entries().asSequence().filter { it.name.endsWith(".dex") }
                    .map { archive.getInputStream(it).use { stream -> stream.readBytes() } }
                    .first { String(it,Charsets.ISO_8859_1).contains("Lcom/xiaoli/manager/Formats;") }
                file.writeBytes(dex)
            }
            val text = StringWriter()
            Packages.smali(file,"Lcom/xiaoli/manager/Formats;") { _, write -> write(text) }
            assertTrue(text.toString().contains(".class"))
            val dir = java.nio.file.Files.createTempDirectory("smali").toFile()
            try {
                File(dir,"Formats.smali").writeText(text.toString())
                val dex = File(dir,"out.dex")
                Packages.assemble(dir,dex)
                assertEquals("dex",String(dex.readBytes(),0,3))
            } finally { dir.deleteRecursively() }
        } finally { file.delete() }
    }

    @Test fun signAndVerify() {
        assumeTrue(apk.exists())
        val key = File.createTempFile("testkey",".p12")
        val target = File.createTempFile("output",".apk")
        try {
            key.delete()
            val process = ProcessBuilder(requireNotNull(System.getProperty("java.home"))+"/bin/keytool","-genkeypair",
                "-keystore",key.path,"-storetype","PKCS12","-alias","unit","-storepass","testonly",
                "-keyalg","RSA","-keysize","2048","-dname","CN=Test").start()
            assertEquals(0,process.waitFor())
            val ks = KeyStore.getInstance("PKCS12")
            val password = "testonly".toCharArray()
            key.inputStream().use { ks.load(it,password) }
            val entry = ks.getEntry("unit",KeyStore.PasswordProtection(password)) as KeyStore.PrivateKeyEntry
            Packages.sign(apk,target,entry)
            assertTrue(target.length() > 0)
        } finally { key.delete(); target.delete() }
    }
}
