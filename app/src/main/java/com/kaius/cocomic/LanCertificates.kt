package com.kaius.cocomic

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.net.Inet4Address
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.Date
import java.util.UUID
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

internal class LanCertificates private constructor(
    val ca: X509Certificate,
    val server: X509Certificate,
    val serverKey: PrivateKey,
) {
    val caName: String get() = ca.subjectX500Principal.name.removePrefix("CN=")
    val caFingerprint: String get() = MessageDigest.getInstance("SHA-256").digest(ca.encoded)
        .joinToString("") { "%02X".format(it) }.chunked(4).joinToString(" ")

    // The Android client trusts only its own LAN CA for this room, with normal IP verification.
    fun clientTrust(): Pair<SSLContext, X509TrustManager> {
        val trustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("cocomic", ca)
        }
        val manager = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(trustStore)
        }.trustManagers.filterIsInstance<X509TrustManager>().single()
        return SSLContext.getInstance("TLS").apply { init(null, arrayOf(manager), null) } to manager
    }

    fun appleProfile(): ByteArray {
        val certificateId = UUID.nameUUIDFromBytes(ca.encoded)
        val profileId = UUID.nameUUIDFromBytes("CocoMic/$certificateId".toByteArray())
        val certificate = Base64.getEncoder().encodeToString(ca.encoded)
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
            <plist version="1.0"><dict>
              <key>PayloadType</key><string>Configuration</string>
              <key>PayloadVersion</key><integer>1</integer>
              <key>PayloadIdentifier</key><string>com.kaius.cocomic.lan.$profileId</string>
              <key>PayloadUUID</key><string>$profileId</string>
              <key>PayloadDisplayName</key><string>$caName</string>
              <key>PayloadContent</key><array><dict>
                <key>PayloadType</key><string>com.apple.security.root</string>
                <key>PayloadVersion</key><integer>1</integer>
                <key>PayloadIdentifier</key><string>com.kaius.cocomic.lan.$certificateId.root</string>
                <key>PayloadUUID</key><string>$certificateId</string>
                <key>PayloadDisplayName</key><string>$caName</string>
                <key>PayloadCertificateFileName</key><string>CocoMic-LAN.cer</string>
                <key>PayloadContent</key><data>$certificate</data>
              </dict></array>
            </dict></plist>
        """.trimIndent().toByteArray(Charsets.UTF_8)
    }

    companion object {
        private const val ALIAS = "cocomic-lan-root-v1"
        private const val DAY = 86_400_000L
        private val extensions = JcaX509ExtensionUtils()

        @Synchronized
        fun issue(address: Inet4Address): LanCertificates {
            val now = System.currentTimeMillis()
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!keyStore.containsAlias(ALIAS)) {
                val name = "CN=CocoMic LAN ${UUID.randomUUID().toString().take(8)}"
                val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                    .setKeySize(2048)
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                    .setCertificateSubject(X500Principal(name))
                    .setCertificateSerialNumber(serial())
                    .setCertificateNotBefore(Date(now - DAY))
                    .setCertificateNotAfter(Date(now + 3_650 * DAY))
                    .build()
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply {
                    initialize(spec)
                }.generateKeyPair()
            }
            val entry = keyStore.getEntry(ALIAS, null) as KeyStore.PrivateKeyEntry
            val original = entry.certificate as X509Certificate
            val name = X500Name.getInstance(original.subjectX500Principal.encoded)
            val ca = JcaX509v3CertificateBuilder(name, original.serialNumber, original.notBefore,
                original.notAfter, name, original.publicKey)
                .addExtension(Extension.basicConstraints, true, BasicConstraints(0))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign))
                .addExtension(Extension.subjectKeyIdentifier, false, extensions.createSubjectKeyIdentifier(original.publicKey))
                .signedBy(entry.privateKey)

            val pair = KeyPairGenerator.getInstance("EC").apply {
                initialize(ECGenParameterSpec("secp256r1"))
            }.generateKeyPair()
            val ip = requireNotNull(address.hostAddress)
            val leaf = JcaX509v3CertificateBuilder(name, serial(), Date(now - DAY), Date(now + 30 * DAY),
                X500Name("CN=$ip"), pair.public)
                .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
                .addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
                .addExtension(Extension.subjectAlternativeName, false, GeneralNames(GeneralName(GeneralName.iPAddress, ip)))
                .addExtension(Extension.authorityKeyIdentifier, false, extensions.createAuthorityKeyIdentifier(ca))
                .signedBy(entry.privateKey)
            return LanCertificates(ca, leaf, pair.private)
        }

        private fun serial(): BigInteger = BigInteger(128, SecureRandom()).setBit(127)

        private fun X509v3CertificateBuilder.signedBy(key: PrivateKey): X509Certificate {
            val bytes = build(JcaContentSignerBuilder("SHA256withRSA").build(key)).encoded
            return CertificateFactory.getInstance("X.509").generateCertificate(bytes.inputStream()) as X509Certificate
        }
    }
}
