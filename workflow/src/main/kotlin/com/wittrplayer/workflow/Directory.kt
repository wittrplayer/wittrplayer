package com.wittrplayer.workflow

import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * Brings the podcast search of the app to the fake server, without anything in the app for it. The app searches one public directory, by
 * name and over HTTPS. On the emulators of the rig that name leads to this PC, and they trust a certificate that this PC made for it. It
 * is all done from outside with root, lasts until the emulator restarts, and works on no real phone. The key is made on each PC, stays in the
 * output folder and is worth nothing elsewhere.
 */
class Directory(private val folder: File) {
    private val store = folder.resolve("directory.p12")

    /** Makes the certificates once. */
    @Synchronized
    fun tls(): SSLContext {
        if (!store.isFile) make()
        val keys = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it, WORD.toCharArray()) } }
        // Only the server's own key: with both in the store, the one of the authority could be picked
        val own = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("server", keys.getKey("server", WORD.toCharArray()), WORD.toCharArray(), keys.getCertificateChain("server"))
        }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(own, WORD.toCharArray()) }
        return SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) }
    }

    private fun make() {
        folder.mkdirs()
        val making = folder.resolve("making.p12").apply { delete() }
        val tool = File(System.getProperty("java.home"), "bin/keytool" + if (System.getProperty("os.name").startsWith("Windows")) ".exe" else "").path
        fun keytool(vararg args: String) = exec(listOf(tool) + args + listOf("-keystore", making.path, "-storetype", "PKCS12", "-storepass", WORD))
        val request = folder.resolve("server.csr")
        val signed = folder.resolve("server.pem")
        keytool("-genkeypair", "-alias", "authority", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=WittrPlayer workflow tests", "-ext", "bc:c=ca:true", "-validity", "3650")
        keytool("-genkeypair", "-alias", "server", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=$HOST", "-validity", "3000")
        keytool("-certreq", "-alias", "server", "-file", request.path)
        keytool("-gencert", "-alias", "authority", "-infile", request.path, "-outfile", signed.path, "-rfc", "-ext", "san=dns:$HOST", "-ext", "eku=serverAuth", "-validity", "3000")
        val result = keytool("-importcert", "-alias", "server", "-file", signed.path, "-noprompt")
        if (!making.renameTo(store)) throw RigProblem("The certificate of the podcast directory could not be made: $result")
    }

    /** Android finds an authority by the name of its file: a sum over the name in the certificate, as OpenSSL made it long ago. */
    private fun authority(): Pair<String, ByteArray> {
        val keys = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it, WORD.toCharArray()) } }
        val certificate = keys.getCertificate("authority") as X509Certificate
        val sum = MessageDigest.getInstance("MD5").digest(certificate.subjectX500Principal.encoded)
        return "%02x%02x%02x%02x.0".format(sum[3], sum[2], sum[1], sum[0]) to certificate.encoded
    }

    /** Again after every restart of the device. */
    fun reach(device: Device, port: Int) {
        val (name, certificate) = authority()
        val file = folder.resolve(name).apply { if (!isFile) writeBytes(certificate) }
        val script = folder.resolve("reach.sh").apply { writeText(SCRIPT) }
        device.adb("push", file.path, "/data/local/tmp/$name")
        device.adb("push", script.path, "/data/local/tmp/wf-reach.sh")
        val said = device.sh("sh /data/local/tmp/wf-reach.sh $name $port $HOST")
        if ("reached" !in said) throw RigProblem("The device does not get to the podcast directory of the rig: ${said.take(300)}")
    }

    companion object {
        /** Where the app searches, see PodcastSearchRepository. */
        const val HOST = "itunes.apple.com"
        private const val WORD = "workflow"

        // Every process that matters has its own view of the file system: the one all others start from, the two that apps start from, and
        // the one that looks up names
        private val SCRIPT = """
            D=/data/local/tmp/wf-trusted
            H=/data/local/tmp/wf-hosts
            C=/system/etc/security/cacerts
            [ -d /apex/com.android.conscrypt/cacerts ] && C=/apex/com.android.conscrypt/cacerts
            if [ ! -f ${'$'}C/${'$'}1 ]; then
              rm -rf ${'$'}D; mkdir -p ${'$'}D; cp ${'$'}C/* ${'$'}D/; cp /data/local/tmp/${'$'}1 ${'$'}D/
              chmod 755 ${'$'}D; chmod 644 ${'$'}D/*
              printf '127.0.0.1 localhost\n10.0.2.2 %s\n' ${'$'}3 > ${'$'}H; chmod 644 ${'$'}H
              chcon -R u:object_r:system_file:s0 ${'$'}D ${'$'}H
              # Android 8 has no nsenter, and there what is mounted for the first process reaches the others by itself
              if ! command -v nsenter >/dev/null; then
                mount -o bind ${'$'}D ${'$'}C; mount -o bind ${'$'}H /system/etc/hosts
              else for p in 1 ${'$'}(pidof zygote64) ${'$'}(pidof zygote) ${'$'}(pidof netd); do
                nsenter --mount=/proc/${'$'}p/ns/mnt -- mount --bind ${'$'}D ${'$'}C
                [ ${'$'}C = /system/etc/security/cacerts ] || nsenter --mount=/proc/${'$'}p/ns/mnt -- mount --bind ${'$'}D /system/etc/security/cacerts
                nsenter --mount=/proc/${'$'}p/ns/mnt -- mount --bind ${'$'}H /system/etc/hosts
              done; fi
            fi
            iptables -t nat -F OUTPUT
            iptables -t nat -A OUTPUT -p tcp -d 10.0.2.2 --dport 443 -j DNAT --to-destination 10.0.2.2:${'$'}2 && [ -f ${'$'}C/${'$'}1 ] && grep -q ${'$'}3 /system/etc/hosts && echo reached
        """.trimIndent() + "\n"
    }
}
