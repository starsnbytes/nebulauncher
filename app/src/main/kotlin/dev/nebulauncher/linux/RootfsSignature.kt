package dev.nebulauncher.linux

import org.bouncycastle.bcpg.HashAlgorithmTags
import org.bouncycastle.openpgp.PGPObjectFactory
import org.bouncycastle.openpgp.PGPPublicKeyRingCollection
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPSignatureList
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator
import org.bouncycastle.openpgp.operator.bc.BcPGPContentVerifierBuilderProvider
import java.io.File
import java.io.InputStream

internal object RootfsSignature {
    const val FINGERPRINT = "68B3537F39A313B3E574D06777193F152BDBE6A6"

    private val STRONG_HASHES = setOf(HashAlgorithmTags.SHA256, HashAlgorithmTags.SHA384, HashAlgorithmTags.SHA512)

    fun verify(
        archive: File,
        signature: ByteArray,
        publicKey: InputStream,
        fingerprint: String = FINGERPRINT,
    ) {
        val calculator = BcKeyFingerprintCalculator()
        val rings = PGPPublicKeyRingCollection(PGPUtil.getDecoderStream(publicKey), calculator)
        val key =
            rings.keyRings.asSequence().flatMap { it.publicKeys.asSequence() }.singleOrNull { it.fingerprint.hex() == fingerprint }
                ?: error("the pinned signing key is missing")
        val objects = PGPObjectFactory(PGPUtil.getDecoderStream(signature.inputStream()), calculator)
        val signatures = objects.nextObject() as? PGPSignatureList ?: error("not a signature")
        check(signatures.size() == 1 && objects.nextObject() == null) { "not a single signature" }
        val signed = signatures[0]
        check(signed.keyID == key.keyID && signed.signatureType == PGPSignature.BINARY_DOCUMENT) { "signed by another key" }
        check(signed.hashAlgorithm in STRONG_HASHES) { "signed with a weak hash" }
        signed.init(BcPGPContentVerifierBuilderProvider(), key)
        archive.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                signed.update(buffer, 0, n)
            }
        }
        check(signed.verify()) { "the signature doesn't match the archive" }
    }

    private fun ByteArray.hex() = joinToString("") { "%02X".format(it) }
}
