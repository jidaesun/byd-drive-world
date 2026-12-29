package kr.mydolphin.app.adb

import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.util.Base64
import javax.crypto.Cipher

/** 차량 ADB에 접속할 때 쓰는 RSA-2048 키. 앱 전용 저장소에만 둔다. */
class AdbKey(private val privateKey: RSAPrivateKey) {

    /** ADB 토큰은 이미 해시된 20바이트로 취급하므로 SHA-1 DigestInfo만 붙여 서명한다. */
    fun sign(token: ByteArray): ByteArray = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
        init(Cipher.ENCRYPT_MODE, privateKey)
        doFinal(SHA1_DIGEST_INFO + token)
    }

    /** ADB 고유 형식(워드 수, n0inv, modulus, R^2, 지수)을 base64로 만든 공개키. */
    fun publicKeyPayload(name: String): ByteArray {
        val n = privateKey.modulus
        val word = BigInteger.ONE.shiftLeft(32)
        val n0inv = word - n.mod(word).modInverse(word)
        val rr = BigInteger.ONE.shiftLeft(KEY_BYTES * 8).modPow(BigInteger.valueOf(2), n)
        val buf = ByteBuffer.allocate(4 + 4 + KEY_BYTES * 2 + 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(KEY_BYTES / 4).putInt(n0inv.toInt())
        buf.put(littleEndian(n)).put(littleEndian(rr))
        buf.putInt(PUBLIC_EXPONENT.toInt())
        return (Base64.getEncoder().encodeToString(buf.array()) + " " + name + "\u0000").toByteArray()
    }

    private fun littleEndian(v: BigInteger): ByteArray {
        val out = ByteArray(KEY_BYTES)
        val be = v.toByteArray()
        for (i in 0 until minOf(KEY_BYTES, be.size)) out[i] = be[be.size - 1 - i]
        return out
    }

    companion object {
        private const val KEY_BYTES = 256
        // 안드로이드의 개인키 객체는 공개 지수를 알려주지 않는 경우가 있어, 만들 때 정한 값을 쓴다.
        private val PUBLIC_EXPONENT = RSAKeyGenParameterSpec.F4
        private val SHA1_DIGEST_INFO = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
        )

        fun loadOrCreate(file: File): AdbKey {
            if (!file.exists()) {
                val pair = KeyPairGenerator.getInstance("RSA").apply {
                    initialize(RSAKeyGenParameterSpec(KEY_BYTES * 8, PUBLIC_EXPONENT))
                }.generateKeyPair()
                val tmp = File(file.path + ".tmp")
                tmp.writeBytes(pair.private.encoded)
                check(tmp.renameTo(file)) { "ADB 키 저장 실패" }
            }
            val spec = PKCS8EncodedKeySpec(file.readBytes())
            return AdbKey(KeyFactory.getInstance("RSA").generatePrivate(spec) as RSAPrivateKey)
        }
    }
}
