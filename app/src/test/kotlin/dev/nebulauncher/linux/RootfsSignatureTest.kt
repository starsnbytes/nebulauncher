package dev.nebulauncher.linux

import org.bouncycastle.bcpg.HashAlgorithmTags
import org.bouncycastle.bcpg.PublicKeyAlgorithmTags
import org.bouncycastle.openpgp.PGPPublicKeyRingCollection
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPSignatureGenerator
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import org.bouncycastle.openpgp.operator.bc.BcPGPContentSignerBuilder
import org.bouncycastle.openpgp.operator.jcajce.JcaPGPKeyPair
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.security.KeyPairGenerator
import java.util.Date

class RootfsSignatureTest {
    private fun keyPair() = JcaPGPKeyPair(PublicKeyAlgorithmTags.RSA_SIGN, KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair(), Date())

    private val key = keyPair()
    private val fingerprint = key.publicKey.fingerprint.joinToString("") { "%02X".format(it) }
    private val contents = "an Arch Linux ARM archive".toByteArray()

    private fun signature(
        by: JcaPGPKeyPair = key,
        hash: Int = HashAlgorithmTags.SHA512,
        type: Int = PGPSignature.BINARY_DOCUMENT,
    ): ByteArray {
        val generator = PGPSignatureGenerator(BcPGPContentSignerBuilder(by.publicKey.algorithm, hash), by.publicKey)
        generator.init(type, by.privateKey)
        generator.update(contents)
        return generator.generate().encoded
    }

    private fun verify(
        archive: ByteArray = contents,
        sig: ByteArray = signature(),
        pinned: String = fingerprint,
    ) {
        val file = File.createTempFile("rootfs", ".tar.gz")
        try {
            file.writeBytes(archive)
            RootfsSignature.verify(file, sig, key.publicKey.encoded.inputStream(), pinned)
        } finally {
            file.delete()
        }
    }

    @Test fun acceptsTheArchiveThePinnedKeySigned() = verify()

    @Test fun rejectsAChangedArchive() {
        assertThrows(IllegalStateException::class.java) { verify(archive = contents + 0) }
    }

    @Test fun rejectsAKeyThatIsntPinned() {
        assertThrows(IllegalStateException::class.java) { verify(pinned = "0".repeat(40)) }
    }

    @Test fun rejectsASignatureByAnotherKey() {
        assertThrows(IllegalStateException::class.java) { verify(sig = signature(by = keyPair())) }
    }

    @Test fun rejectsAWeakHash() {
        assertThrows(IllegalStateException::class.java) { verify(sig = signature(hash = HashAlgorithmTags.SHA1)) }
    }

    @Test fun rejectsATextSignature() {
        assertThrows(IllegalStateException::class.java) { verify(sig = signature(type = PGPSignature.CANONICAL_TEXT_DOCUMENT)) }
    }

    @Test fun rejectsATruncatedOrMissingSignature() {
        assertThrows(Exception::class.java) { verify(sig = signature().copyOf(20)) }
        assertThrows(Exception::class.java) { verify(sig = byteArrayOf()) }
    }

    @Test fun theBundledKeyIsArchLinuxArmsBuildKey() {
        val rings = File("src/main/assets/security/archlinuxarm.asc").inputStream().use { PGPPublicKeyRingCollection(PGPUtil.getDecoderStream(it), BcKeyFingerprintCalculator()) }
        assertEquals(listOf(RootfsSignature.FINGERPRINT), rings.keyRings.asSequence().map { r -> r.publicKey.fingerprint.joinToString("") { "%02X".format(it) } }.toList())
    }
}
