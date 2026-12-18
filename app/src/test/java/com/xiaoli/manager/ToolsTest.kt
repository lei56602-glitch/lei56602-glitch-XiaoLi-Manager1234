package com.xiaoli.manager

import org.junit.Assert.*
import org.junit.Test
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.*
import java.nio.file.Files

class ToolsTest {
    @Test fun classifier() {
        val classifier = Organizer()
        assertEquals("图片",classifier.predict("travel.JPG"))
        assertEquals("文档",classifier.predict("合同2026.pdf"))
        assertEquals("音频",classifier.predict("音乐录音"))
        assertEquals("应用",classifier.predict("demo.apk"))
        assertEquals("其他",classifier.predict("未知.zzz"))
    }

    @Test fun restoreAndFallback() {
        val root = Files.createTempDirectory("history").toFile()
        try {
            val sub = File(root,"照片")
            val leaf = File(sub,"假期")
            assertTrue(leaf.mkdirs())
            assertEquals(listOf(root,sub,leaf),History.ancestors(root,leaf))
            assertTrue(leaf.delete())
            assertEquals(listOf(root,sub),History.ancestors(root,leaf))
            assertEquals(listOf(root),History.ancestors(root,requireNotNull(root.parentFile)))
            assertEquals(listOf(root),History.ancestors(root,File(root,"../")))
        } finally { root.deleteRecursively() }
    }

    @Test fun systemScope() {
        for (parts in listOf(listOf("data"),listOf("system",".."),listOf("system","a/b"))) {
            assertThrows(IllegalArgumentException::class.java) { SystemPaths.resolve(parts) }
        }
        assertEquals(listOf("system","vendor","product"),SystemReader(null).list(emptyList()).map { it.name })
    }

    @Test fun restrictedPaths() {
        val shared = File("/storage/emulated/0")
        assertEquals("Android/data",RestrictedPaths.rootFor(File(shared,"Android/data"),shared))
        assertEquals("Android/obb",RestrictedPaths.rootFor(File(shared,"Android/obb"),shared))
        assertNull(RestrictedPaths.rootFor(File(shared,"Android/media"),shared))
        assertEquals("Android/data" to listOf("com.example","files"),RestrictedPaths.parse(listOf("Android","data","com.example","files")))
        assertEquals("Android/obb" to emptyList<String>(),RestrictedPaths.parse(listOf("Android","obb")))
        assertNull(RestrictedPaths.parse(listOf("Android","media")))
        assertThrows(IllegalArgumentException::class.java) { RestrictedPaths.parse(listOf("Android","data","..")) }
        assertThrows(IllegalArgumentException::class.java) { RestrictedPaths.parse(listOf("Android","obb","a/b")) }
        assertThrows(IllegalArgumentException::class.java) { SystemReader(null).list(listOf("Android/obb")) }
    }

    private val base = "https://example.org/dav/"
    private fun client(handler: (Request) -> Pair<Int,String>): WebDav {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            assertEquals("example.org",req.url.host)
            val (status,text) = handler(req)
            Response.Builder().request(req).code(status).message("test")
                .protocol(Protocol.HTTP_1_1).body(text.toResponseBody()).build()
        }.build()
        return WebDav(base,"","",http)
    }

    @Test fun listing() {
        val dav = client { r ->
            assertEquals("PROPFIND",r.method)
            assertEquals("1",r.header("Depth"))
            assertEquals(base,r.url.toString())
            207 to """<D:multistatus xmlns:D="DAV:">
               <D:response><D:href>/dav/</D:href></D:response>
               <D:response><D:href>/dav/照片/</D:href><D:collection/></D:response>
               <D:response><D:href>/dav/a%20b.txt</D:href></D:response>
               <D:response><D:href>/dav/a%2Fb</D:href></D:response>
               <D:response><D:href>https://other.example/dav/a</D:href></D:response>
               <D:response><D:href>/dav/sub/file</D:href></D:response>
            </D:multistatus>"""
        }
        assertEquals(listOf(Entry("照片",true),Entry("a b.txt",false)),dav.list(emptyList()))
    }

    @Test fun transferAndMutations() {
        val calls = mutableListOf<String>()
        val dav = client { req ->
            calls.add(req.method)
            when (req.method) {
                "PUT" -> {
                    assertEquals("*",req.header("If-None-Match"))
                    val buf = Buffer()
                    req.body!!.writeTo(buf)
                    assertEquals("你好",buf.readUtf8())
                    201 to ""
                }
                "GET" -> 200 to "你好"
                "MOVE" -> {
                    assertEquals("F",req.header("Overwrite"))
                    assertEquals(base+"b%20c",req.header("Destination"))
                    201 to ""
                }
                else -> 201 to ""
            }
        }
        val path = listOf("a")
        dav.mkdir(listOf("folder"))
        dav.upload(path) { "你好".byteInputStream() }
        val out = ByteArrayOutputStream()
        dav.download(path,out)
        assertEquals("你好",out.toString("UTF-8"))
        dav.rename(path,"b c",false)
        dav.deleteFile(listOf("b c"))
        assertEquals(listOf("MKCOL","PUT","GET","MOVE","DELETE"),calls)
    }

    @Test fun rejectInvalidConnectionsAndDocuments() {
        assertThrows(IllegalArgumentException::class.java) { WebDav("http://example.org","","") }
        assertThrows(IllegalArgumentException::class.java) { WebDav("https://user@example.org","","") }
        val dav = client { 207 to "<!DOCTYPE x><x/>" }
        assertThrows(IllegalArgumentException::class.java) { dav.list(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { dav.url(listOf(".."),true) }
        assertThrows(IllegalStateException::class.java) { client { 412 to "" }.upload(listOf("a")) { "test".byteInputStream() } }
    }
}
