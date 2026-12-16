package com.xiaoli.manager

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.*
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

data class Entry(val name: String, val directory: Boolean)

interface Reader {
    fun list(path: List<String>): List<Entry>
    fun download(path: List<String>, out: OutputStream)
}

class WebDav(address: String, user: String, password: String,
             transport: OkHttpClient = OkHttpClient()) : Reader {
    private val base = address.trim().trimEnd('/').toHttpUrl()
    private val auth = if (user.isBlank()) null else Credentials.basic(user,password,Charsets.UTF_8)
    private val client = transport.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(5,TimeUnit.MINUTES).build()
    init {
        require(base.isHttps && base.username.isEmpty() && base.password.isEmpty() &&
            base.query == null && base.fragment == null) { "请填写 HTTPS WebDAV 目录地址，账号另填" }
    }

    fun url(path: List<String>, folder: Boolean): HttpUrl {
        val builder = base.newBuilder()
        path.forEach { builder.addPathSegment(Formats.name(it)) }
        if (folder) builder.addPathSegment("")
        return builder.build()
    }

    private fun request(url: HttpUrl) = Request.Builder().url(url).apply {
        auth?.let { header("Authorization",it) }
    }

    private fun <T> send(builder: Request.Builder, handle: (Response) -> T): T =
        client.newCall(builder.build()).execute().use {
            check(it.isSuccessful) { "WebDAV HTTP ${it.code}，请检查地址、权限或同名文件" }
            handle(it)
        }

    override fun list(path: List<String>): List<Entry> {
        val current = url(path,true)
        val xml = """<propfind xmlns="DAV:"><prop><resourcetype/></prop></propfind>"""
        return send(request(current).header("Depth","1").header("Content-Type","application/xml")
            .method("PROPFIND",xml.toRequestBody())) { response ->
            check(response.code == 207) { "此地址未返回 WebDAV 目录" }
            val body = requireNotNull(response.body)
            require(!body.source().request(2097153)) { "目录响应超过 2 MiB" }
            parse(current,body.bytes().toString(Charsets.UTF_8))
        }
    }

    internal fun parse(current: HttpUrl, xml: String): List<Entry> {
        require(!xml.contains("<!DOCTYPE",true) && !xml.contains("<!ENTITY",true))
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isExpandEntityReferences = false
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val rows = doc.getElementsByTagNameNS("DAV:","response")
        val parent = current.pathSegments.dropLast(1)
        val result = mutableListOf<Entry>()
        for (i in 0 until rows.length) {
            val row = rows.item(i) as Element
            val href = row.getElementsByTagNameNS("DAV:","href").item(0)?.textContent ?: continue
            val target = current.resolve(href) ?: continue
            val segments = target.pathSegments.dropLastWhile { it.isEmpty() }
            if (target.host != base.host || target.port != base.port || !target.isHttps ||
                segments.size != parent.size+1 || segments.dropLast(1) != parent) continue
            val name = runCatching { Formats.name(segments.last()) }.getOrNull() ?: continue
            result.add(Entry(name,row.getElementsByTagNameNS("DAV:","collection").length > 0))
        }
        return result.distinctBy { it.name }
    }

    override fun download(path: List<String>, out: OutputStream) {
        send(request(url(path,false)).get()) {
            check(it.code == 200)
            requireNotNull(it.body).byteStream().copyTo(out)
        }
    }

    fun upload(path: List<String>, source: () -> InputStream) {
        val body = object : RequestBody() {
            override fun contentType(): MediaType? = null
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                source().use { it.copyTo(sink.outputStream()) }
            }
        }
        send(request(url(path,false)).header("If-None-Match","*").put(body)) { check(it.code != 207) }
    }

    fun mkdir(path: List<String>) {
        send(request(url(path,true)).method("MKCOL",null)) { check(it.code == 201) }
    }

    fun rename(path: List<String>, name: String, dir: Boolean) {
        send(request(url(path,dir)).header("Overwrite","F")
            .header("Destination",url(path.dropLast(1)+name,dir).toString()).method("MOVE",null)) {
            check(it.code != 207)
        }
    }

    fun deleteFile(path: List<String>) {
        send(request(url(path,false)).header("Depth","0").delete()) { check(it.code != 207) }
    }
}
