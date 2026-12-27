package veha.core

import com.goterl.lazysodium.LazySodium

class CryptoException(what: String) : Exception(what)

class KeyPairBytes(val publicKey: ByteArray, val secretKey: ByteArray)

/** Thin wrapper over libsodium. It composes nothing; every method is one library primitive. */
class Crypto(private val sodium: LazySodium) {

    fun randomBytes(size: Int): ByteArray = sodium.randomBytesBuf(size)

    fun newSigningPair(): KeyPairBytes {
        val pk = ByteArray(SIGN_PK)
        val sk = ByteArray(SIGN_SK)
        check(sodium.cryptoSignKeypair(pk, sk), "sign keypair")
        return KeyPairBytes(pk, sk)
    }

    fun signingPairFromSeed(seed: ByteArray): KeyPairBytes {
        require(seed.size == 32)
        val pk = ByteArray(SIGN_PK)
        val sk = ByteArray(SIGN_SK)
        check(sodium.cryptoSignSeedKeypair(pk, sk, seed), "sign seed keypair")
        return KeyPairBytes(pk, sk)
    }

    fun newBoxPair(): KeyPairBytes {
        val pk = ByteArray(BOX_PK)
        val sk = ByteArray(BOX_SK)
        check(sodium.cryptoBoxKeypair(pk, sk), "box keypair")
        return KeyPairBytes(pk, sk)
    }

    fun sign(message: ByteArray, secretKey: ByteArray): ByteArray {
        val sig = ByteArray(SIG)
        check(sodium.cryptoSignDetached(sig, message, message.size.toLong(), secretKey), "sign")
        return sig
    }

    fun verify(signature: ByteArray, message: ByteArray, publicKey: ByteArray): Boolean =
        signature.size == SIG && publicKey.size == SIGN_PK &&
            sodium.cryptoSignVerifyDetached(signature, message, message.size, publicKey)

    fun seal(plain: ByteArray, recipientPk: ByteArray): ByteArray {
        val out = ByteArray(plain.size + SEAL_OVERHEAD)
        check(sodium.cryptoBoxSeal(out, plain, plain.size.toLong(), recipientPk), "seal")
        return out
    }

    fun openSealed(cipher: ByteArray, pk: ByteArray, sk: ByteArray): ByteArray? {
        if (cipher.size < SEAL_OVERHEAD) return null
        val out = ByteArray(cipher.size - SEAL_OVERHEAD)
        return if (sodium.cryptoBoxSealOpen(out, cipher, cipher.size.toLong(), pk, sk)) out else null
    }

    /** X25519 shared secret hashed by libsodium. Both contacts compute the same value. */
    fun sharedKey(theirPk: ByteArray, mySk: ByteArray): ByteArray {
        val out = ByteArray(32)
        check(sodium.cryptoBoxBeforeNm(out, theirPk, mySk), "shared key")
        return out
    }

    /** BLAKE2b, keyed when [key] is given. */
    fun hash(size: Int, message: ByteArray, key: ByteArray? = null): ByteArray {
        val out = ByteArray(size)
        val ok = if (key == null) {
            sodium.cryptoGenericHash(out, size, message, message.size.toLong())
        } else {
            sodium.cryptoGenericHash(out, size, message, message.size.toLong(), key, key.size)
        }
        check(ok, "hash")
        return out
    }

    private fun check(ok: Boolean, what: String) {
        if (!ok) throw CryptoException("libsodium failed: $what")
    }

    companion object {
        const val SIGN_PK = 32
        const val SIGN_SK = 64
        const val BOX_PK = 32
        const val BOX_SK = 32
        const val SIG = 64
        const val SEAL_OVERHEAD = 48
    }
}
