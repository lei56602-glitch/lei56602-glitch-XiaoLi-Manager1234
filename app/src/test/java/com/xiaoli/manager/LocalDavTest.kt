package com.xiaoli.manager

import okhttp3.mockwebserver.*
import okhttp3.Credentials
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.io.*
import java.security.KeyStore
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.*

class LocalDavTest {
    @Test fun tlsRoundTrip() {
        val tmp = java.nio.file.Files.createTempDirectory("dav-local").toFile()
        val server = MockWebServer()
        try {
            val cert = File(tmp,"test.p12")
            val process = ProcessBuilder(requireNotNull(System.getProperty("java.home"))+"/bin/keytool",
                "-genkeypair","-alias","localhost","-keystore",cert.path,"-storetype","PKCS12",
                "-storepass","testing","-keyalg","RSA","-dname","CN=localhost","-ext","SAN=IP:127.0.0.1").start()
            assertEquals(0,process.waitFor())
            val password = "testing".toCharArray()
            val ks = KeyStore.getInstance("PKCS12")
            cert.inputStream().use { ks.load(it,password) }
            val keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks,password) }
            val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(ks) }
            val tls = SSLContext.getInstance("TLS").apply { init(keys.keyManagers,trust.trustManagers,null) }
            server.useHttps(tls.socketFactory,false)
            val saved = AtomicReference<ByteArray>()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val response = MockResponse()
                    if (request.getHeader("Authorization") != Credentials.basic("user","pass"))
                        return response.setResponseCode(401)
                    if (request.requestUrl?.pathSegments != listOf("dav","照片 1.jpg"))
                        return response.setResponseCode(404)
                    if (request.method == "PUT") {
                        val data = request.body.readByteArray()
                        return response.setResponseCode(if (saved.compareAndSet(null,data)) 201 else 412)
                    }
                    return response.setBody(okio.Buffer().write(saved.get()))
                }
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"),0)
            val http = OkHttpClient.Builder().sslSocketFactory(tls.socketFactory,trust.trustManagers.first() as X509TrustManager).build()
            val dav = WebDav("https://127.0.0.1:${server.port}/dav/","user","pass",http)
            val path = listOf("照片 1.jpg")
            val data = ByteArray(80000) { it.toByte() }
            dav.upload(path) { data.inputStream() }
            assertThrows(IllegalStateException::class.java) { dav.upload(path) { "overwrite".byteInputStream() } }
            val output = ByteArrayOutputStream()
            dav.download(path,output)
            assertArrayEquals(data,output.toByteArray())
        } finally {
            server.shutdown()
            tmp.deleteRecursively()
        }
    }
}
