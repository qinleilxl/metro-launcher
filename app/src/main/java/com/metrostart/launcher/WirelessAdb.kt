package com.metrostart.launcher

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.ByteArrayInputStream
import java.io.File
import java.math.BigInteger
import java.net.ConnectException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** LibADB needs an encoded private key. Only a Keystore-wrapped copy survives a session. */
internal object WirelessAdb {
    private const val ALIAS = "metro.local.adb.v1"
    private const val LOOPBACK = "127.0.0.1"
    private fun file(context: Context) = AtomicFile(File(context.noBackupFilesDir, ALIAS))
    fun paired(context: Context) = file(context).baseFile.isFile
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun forget(context: Context) {
        file(context).delete()
        store().deleteEntry(ALIAS)
    }

    private class Client(val key: PrivateKey, val cert: Certificate) : AbsAdbConnectionManager() {
        override fun getPrivateKey() = key
        override fun getCertificate() = cert
        override fun getDeviceName() = "MetroLauncher"
        init {
            setApi(Build.VERSION.SDK_INT)
            setTimeout(6, TimeUnit.SECONDS)
            setThrowOnUnauthorised(true)
        }
    }

    private fun certificate(bytes: ByteArray) =
        CertificateFactory.getInstance("X.509").generateCertificate(ByteArrayInputStream(bytes))

    private fun newClient(): Client {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val name = X500Name("CN=MetroLauncher")
        val now = System.currentTimeMillis()
        val cert = JcaX509v3CertificateBuilder(name, BigInteger.valueOf(now), Date(now - 86_400_000L),
            Date(now + 3650L * 86_400_000L), name, pair.public)
            .build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private))
        return Client(pair.private, certificate(cert.encoded))
    }

    fun pair(context: Context, port: Int, code: String, active: () -> Boolean) {
        require(ActivationPolicy.validCode(code) && port in 1..65535)
        val client = newClient()
        check(active() && client.pair(LOOPBACK, port, code) && active())
        val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        val cert = client.cert.encoded
        cipher.updateAAD(cert)
        val bytes = client.key.encoded
        val sealed = try { cipher.doFinal(bytes) } finally { bytes.fill(0) }
        val target = file(context)
        check(active() && cipher.iv.size == 12)
        val output = target.startWrite()
        try {
            val data = java.io.DataOutputStream(output)
            data.writeInt(cert.size)
            data.write(cert)
            data.write(cipher.iv)
            data.write(sealed)
            check(active())
            target.finishWrite(output)
        } catch (e: Throwable) {
            target.failWrite(output)
            throw e
        }
    }

    private fun loadClient(context: Context): Client {
        val data = java.io.DataInputStream(file(context).readFully().inputStream())
        val cert = ByteArray(data.readInt().also { require(it in 1..8192) }).also { data.readFully(it) }
        val iv = ByteArray(12).also { data.readFully(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, store().getKey(ALIAS, null) as SecretKey, GCMParameterSpec(128, iv))
        cipher.updateAAD(cert)
        val bytes = cipher.doFinal(data.readBytes())
        val key = try { KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(bytes)) }
            finally { bytes.fill(0) }
        return Client(key, certificate(cert))
    }

    // No host, package or command can be supplied by an Intent or the activation UI.
    fun activate(context: Context, port: Int, active: () -> Boolean) {
        require(port in 1..65535)
        val client = loadClient(context)
        try {
            check(active() && client.connect(LOOPBACK, port) && active())
            val command = LocalBridge.startCommand(context)
            check(active())
            // A very short-lived shell can send both OKAY and CLSE before LibADB
            // wakes up. The authenticated Binder callback is the actual readiness signal.
            val stream = try { client.openStream("shell:$command") } catch (_: ConnectException) { null }
            try {
                val end = SystemClock.elapsedRealtime() + 7_000L
                while (active() && !LocalBridge.available && SystemClock.elapsedRealtime() < end)
                    Thread.sleep(80)
                check(active() && LocalBridge.available)
            } finally {
                runCatching { stream?.close() }
            }
        } finally {
            runCatching { client.disconnect() }
        }
    }
}
