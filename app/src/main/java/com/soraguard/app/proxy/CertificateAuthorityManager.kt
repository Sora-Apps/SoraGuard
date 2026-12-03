package com.soraguard.app.proxy

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.security.KeyChain
import android.util.LruCache
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.math.BigInteger
import java.net.Socket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.Date
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager

/**
 * Generates and manages a unique, per-device local Root CA certificate using BouncyCastle
 * and issues short-lived (<390 days) leaf TLS certificates with SAN extensions on the fly.
 */
class CertificateAuthorityManager(private val context: Context) {

    private val random = SecureRandom()
    private val certDir = File(context.filesDir, "certs")
    private val privateCaDir = File(context.noBackupFilesDir, "ca_private")
    private val legacyCaKeyStoreFile = File(certDir, "soraguard_root_ca.p12")
    private val caKeyStoreFile = File(privateCaDir, "soraguard_root_ca.p12")
    private val caPublicCertFile = File(certDir, "SoraGuard_Root_CA.crt")

    private val leafContextCache = LruCache<String, SSLContext>(160)
    private val hostSignLocks = ConcurrentHashMap<String, Any>()

    @Volatile
    private var caPrivateKey: PrivateKey? = null

    @Volatile
    private var caCertificate: X509Certificate? = null

    @Volatile
    private var sharedLeafKeyPair: KeyPair? = null

    val isCaGenerated: Boolean
        get() = (caKeyStoreFile.exists() || legacyCaKeyStoreFile.exists()) && caPublicCertFile.exists()

    val publicCertFile: File
        get() = caPublicCertFile

    private fun migrateLegacyKeyStoreIfNeeded() {
        if (!privateCaDir.exists()) privateCaDir.mkdirs()
        if (!caKeyStoreFile.exists() && legacyCaKeyStoreFile.exists()) {
            runCatching {
                legacyCaKeyStoreFile.copyTo(caKeyStoreFile, overwrite = false)
                if (caKeyStoreFile.exists() && caKeyStoreFile.length() == legacyCaKeyStoreFile.length()) {
                    legacyCaKeyStoreFile.delete()
                }
            }
        } else if (caKeyStoreFile.exists() && legacyCaKeyStoreFile.exists()) {
            // Clean up leftover legacy copy outside noBackupFilesDir
            runCatching { legacyCaKeyStoreFile.delete() }
        }
    }

    @Synchronized
    fun ensureRootCa(): X509Certificate {
        caCertificate?.let { return it }
        if (!certDir.exists()) certDir.mkdirs()
        migrateLegacyKeyStoreIfNeeded()

        val sourceKeyStoreFile = when {
            caKeyStoreFile.exists() -> caKeyStoreFile
            legacyCaKeyStoreFile.exists() -> legacyCaKeyStoreFile
            else -> null
        }

        if (sourceKeyStoreFile != null) {
            val loaded = runCatching {
                val ks = KeyStore.getInstance("PKCS12")
                FileInputStream(sourceKeyStoreFile).use { ks.load(it, CA_STORE_PASS) }
                val key = ks.getKey(CA_ALIAS, CA_STORE_PASS) as PrivateKey
                val cert = ks.getCertificate(CA_ALIAS) as X509Certificate
                caPrivateKey = key
                caCertificate = cert
                if (!caPublicCertFile.exists()) {
                    writePemCertificate(cert, caPublicCertFile)
                }
                cert
            }.getOrNull()
            if (loaded != null) return loaded
        }

        // Generate fresh unique 2048-bit RSA Root CA for this device using native Android JCA/Conscrypt
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, random)
        val kp = kpg.generateKeyPair()

        val now = System.currentTimeMillis()
        val notBefore = Date(now - 86_400_000L) // -1 day for clock skew
        val notAfter = Date(now + 10L * 365L * 86_400_000L) // 10 years
        val serial = nextPositiveSerial()
        val subject = X500Name("CN=SoraGuard Local Root CA, O=SoraGuard Privacy, C=DE")

        val certBuilder = JcaX509v3CertificateBuilder(
            subject,
            serial,
            notBefore,
            notAfter,
            subject,
            kp.public
        )
        certBuilder.addExtension(Extension.basicConstraints, true, BasicConstraints(true))
        certBuilder.addExtension(
            Extension.keyUsage,
            true,
            KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign or KeyUsage.digitalSignature)
        )

        val signer = JcaContentSignerBuilder("SHA256withRSA")
            .build(kp.private)

        val cert = JcaX509CertificateConverter()
            .getCertificate(certBuilder.build(signer))

        val ks = KeyStore.getInstance("PKCS12")
        ks.load(null, null)
        ks.setKeyEntry(CA_ALIAS, kp.private, CA_STORE_PASS, arrayOf(cert))
        FileOutputStream(caKeyStoreFile).use { ks.store(it, CA_STORE_PASS) }
        writePemCertificate(cert, caPublicCertFile)

        caPrivateKey = kp.private
        caCertificate = cert
        return cert
    }

    fun regenerateRootCa(): X509Certificate {
        val cert = synchronized(this) {
            caPrivateKey = null
            caCertificate = null
            caKeyStoreFile.delete()
            legacyCaKeyStoreFile.delete()
            caPublicCertFile.delete()
            ensureRootCa()
        }
        // Evict leaf contexts outside the CA monitor to prevent AB-BA lock-ordering deadlocks
        leafContextCache.evictAll()
        return cert
    }

    fun getCaFingerprintShort(): String {
        if (!isCaGenerated) return com.soraguard.app.util.tr(context, "Noch nicht erzeugt", "Not generated yet")
        return runCatching {
            val cert = ensureRootCa()
            com.soraguard.app.util.OemCompatibilityHelper.formatSha256Short(cert.encoded)
        }.getOrDefault(com.soraguard.app.util.tr(context, "Fehler", "Error"))
    }

    /**
     * Checks Android's user CA store (`user:` aliases) for SoraGuard's local Root CA.
     * Avoids scanning ~150+ immutable `system:` root certificates on every proxy check.
     */
    fun isCaInstalledInSystem(): Boolean {
        if (!isCaGenerated) return false
        return runCatching {
            val localCert = ensureRootCa()
            val localEncoded = localCert.encoded
            val ks = KeyStore.getInstance("AndroidCAStore")
            ks.load(null, null)
            val aliases = ks.aliases()
            while (aliases.hasMoreElements()) {
                val alias = aliases.nextElement()
                if (!alias.startsWith("user:")) continue
                val cert = ks.getCertificate(alias) as? X509Certificate ?: continue
                if (cert.encoded.contentEquals(localEncoded)) return true
            }
            false
        }.getOrDefault(false)
    }

    fun saveCaToDownloads(): Result<String> = runCatching {
        val cert = ensureRootCa()
        val pemBytes = buildPemString(cert).toByteArray(Charsets.UTF_8)
        val fileName = "SoraGuard_Root_CA.crt"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            // Remove existing entry with the same name created by this app to avoid (1), (2) duplicates
            runCatching {
                resolver.delete(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${MediaStore.Downloads.DISPLAY_NAME} = ?",
                    arrayOf(fileName)
                )
            }
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/x-x509-ca-cert")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error(com.soraguard.app.util.tr(context, "Download-Ordner nicht erreichbar", "Downloads folder is unavailable"))
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(pemBytes)
                    out.flush()
                } ?: error(com.soraguard.app.util.tr(context, "Konnte Zertifikat nicht schreiben", "Could not write certificate file"))
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
            "Downloads/$fileName"
        } else {
            error(
                com.soraguard.app.util.tr(
                    context,
                    "HTTPS-CA-Export benötigt Android 10 oder neuer.",
                    "HTTPS CA export requires Android 10 or newer."
                )
            )
        }
    }

    fun createInstallCertificateIntent(): Intent {
        val cert = ensureRootCa()
        val intent = KeyChain.createInstallIntent()
        intent.putExtra(KeyChain.EXTRA_NAME, "SoraGuard Root CA")
        intent.putExtra(KeyChain.EXTRA_CERTIFICATE, cert.encoded)
        return intent
    }

    @Synchronized
    private fun snapshotRootCaPair(): Pair<X509Certificate, PrivateKey> {
        val cert = ensureRootCa()
        val key = caPrivateKey ?: error("Root CA private key unavailable")
        return cert to key
    }

    fun getOrCreateSslContextForHost(host: String): SSLContext {
        val cleanHost = host.lowercase().trim().removePrefix("[").removeSuffix("]")
        require(cleanHost.isNotEmpty() && cleanHost.length <= 253 && cleanHost.none { it <= ' ' || it == ',' || it == '=' }) {
            "Invalid TLS host"
        }
        leafContextCache.get(cleanHost)?.let { return it }

        // Snapshot Root CA & leaf key pair BEFORE acquiring per-host lock (prevents AB-BA deadlock)
        val (rootCert, rootKey) = snapshotRootCaPair()
        val leafPair = getOrCreateLeafKeyPair()

        // Per-host lock stripe so different TLS hosts sign concurrently without serializing on a global lock
        if (hostSignLocks.size > 256) hostSignLocks.clear()
        val hostLock = hostSignLocks.computeIfAbsent(cleanHost) { Any() }

        synchronized(hostLock) {
            leafContextCache.get(cleanHost)?.let { return it }

            val now = System.currentTimeMillis()
            val notBefore = Date(now - 86_400_000L)
            // Android/Chrome require leaf certs valid for <= 398 days
            val notAfter = Date(now + 365L * 86_400_000L)
            val serial = nextPositiveSerial()

            val issuer = X500Name.getInstance(rootCert.subjectX500Principal.encoded)
            val subject = X500NameBuilder(BCStyle.INSTANCE)
                .addRDN(BCStyle.CN, cleanHost)
                .build()
            val builder = JcaX509v3CertificateBuilder(
                issuer,
                serial,
                notBefore,
                notAfter,
                subject,
                leafPair.public
            )
            builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
            builder.addExtension(
                Extension.keyUsage,
                true,
                KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment)
            )
            builder.addExtension(
                Extension.extendedKeyUsage,
                false,
                ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth)
            )
            val sanType = if (com.soraguard.app.dns.UpstreamDnsResolver.isIpLiteral(cleanHost)) {
                GeneralName.iPAddress
            } else {
                GeneralName.dNSName
            }
            builder.addExtension(
                Extension.subjectAlternativeName,
                false,
                GeneralNames(GeneralName(sanType, cleanHost))
            )

            val signer = JcaContentSignerBuilder("SHA256withRSA")
                .build(rootKey)
            val leafCert = JcaX509CertificateConverter()
                .getCertificate(builder.build(signer))

            // Direct in-memory X509ExtendedKeyManager (skips expensive PKCS12 PBE wrapping on every host)
            val chain = arrayOf(leafCert, rootCert)
            val keyManager = InMemoryLeafKeyManager(leafPair.private, chain)

            val sslCtx = SSLContext.getInstance("TLS")
            sslCtx.init(arrayOf(keyManager), null, random)
            leafContextCache.put(cleanHost, sslCtx)
            return sslCtx
        }
    }

    private class InMemoryLeafKeyManager(
        private val privateKey: PrivateKey,
        private val chain: Array<X509Certificate>
    ) : X509ExtendedKeyManager() {
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = emptyArray()
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String? = null
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String> = arrayOf(LEAF_ALIAS)
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String = LEAF_ALIAS
        override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?): String = LEAF_ALIAS
        override fun getCertificateChain(alias: String?): Array<X509Certificate> = chain
        override fun getPrivateKey(alias: String?): PrivateKey = privateKey
    }

    private fun nextPositiveSerial(): BigInteger {
        val candidate = BigInteger(128, random).abs()
        return if (candidate == BigInteger.ZERO) BigInteger.ONE else candidate
    }

    @Synchronized
    private fun getOrCreateLeafKeyPair(): KeyPair {
        sharedLeafKeyPair?.let { return it }
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, random)
        return kpg.generateKeyPair().also { sharedLeafKeyPair = it }
    }

    private fun buildPemString(cert: X509Certificate): String {
        val encoded = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(cert.encoded)
        return "-----BEGIN CERTIFICATE-----\n$encoded\n-----END CERTIFICATE-----\n"
    }

    private fun writePemCertificate(cert: X509Certificate, outFile: File) {
        outFile.writeText(buildPemString(cert), Charsets.UTF_8)
    }

    companion object {
        private const val CA_ALIAS = "soraguard_ca"
        private const val LEAF_ALIAS = "leaf"
        private val CA_STORE_PASS = "soraguard-local-ca".toCharArray()
    }
}
