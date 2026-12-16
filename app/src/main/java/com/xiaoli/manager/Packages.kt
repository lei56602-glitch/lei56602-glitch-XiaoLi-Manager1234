package com.xiaoli.manager

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import java.io.*
import java.security.*
import java.security.cert.X509Certificate
import org.jf.baksmali.Adaptors.ClassDefinition
import org.jf.baksmali.BaksmaliOptions
import org.jf.baksmali.formatter.BaksmaliWriter
import org.jf.dexlib2.Opcodes
import org.jf.dexlib2.dexbacked.DexBackedDexFile

object Packages {
    fun assemble(directory: File, output: File) {
        val options = org.jf.smali.SmaliOptions().apply {
            outputDexFile = output.absolutePath
            jobs = 1
            apiLevel = 28
        }
        require(org.jf.smali.Smali.assemble(options,directory.absolutePath)) { "Smali 语法错误" }
    }
    private const val alias = "xiaoli.local.v1"

    private fun localKey(): KeyStore.PrivateKeyEntry {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(alias)) {
            val spec = KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256,KeyProperties.DIGEST_SHA512)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .build()
            KeyPairGenerator.getInstance("RSA","AndroidKeyStore").apply {
                initialize(spec)
                generateKeyPair()
            }
        }
        return store.getEntry(alias,null) as KeyStore.PrivateKeyEntry
    }

    fun sign(input: File, output: File, entry: KeyStore.PrivateKeyEntry = localKey()) {
        val signer = ApkSigner.SignerConfig.Builder("XIAOLI",entry.privateKey,
            listOf(entry.certificate as X509Certificate)).build()
        ApkSigner.Builder(listOf(signer)).setInputApk(input).setOutputApk(output)
            .setMinSdkVersion(26).setV1SigningEnabled(false).setV2SigningEnabled(true)
            .setV3SigningEnabled(false).setV4SigningEnabled(false)
            .setAlignmentPreserved(false).setLibraryPageAlignmentBytes(16384).build().sign()
        val result = ApkVerifier.Builder(output).setMinCheckedPlatformVersion(26).build().verify()
        check(result.isVerified && result.isVerifiedUsingV2Scheme) { "签名校验失败" }
    }

    fun smali(file: File, filter: String, output: (String, (Writer) -> Unit) -> Unit) {
        require(file.length() <= 32L*1024*1024) { "DEX 超过 32 MiB" }
        val dex = file.inputStream().buffered().use { DexBackedDexFile.fromInputStream(Opcodes.getDefault(),it) }
        val matches = dex.classes.asSequence().filter { it.type.contains(filter,true) }.take(101).toList()
        require(matches.size in 1..100) { "请用类名筛选 1 至 100 个类" }
        matches.forEachIndexed { i, cls ->
            val name = cls.type.removeSuffix(";").substringAfterLast('/').take(80)
            output("$i-$name.smali") { writer ->
                val def = ClassDefinition(BaksmaliOptions(),cls)
                BaksmaliWriter(writer).use { def.writeTo(it) }
                check(!def.hadValidationErrors()) { "类解析失败" }
            }
        }
    }
}
