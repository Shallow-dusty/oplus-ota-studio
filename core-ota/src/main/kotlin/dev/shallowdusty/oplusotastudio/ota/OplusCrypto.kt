package dev.shallowdusty.oplusotastudio.ota

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object OplusCrypto {
    private val random = SecureRandom()

    internal fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)
    internal fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)
    internal fun decode(value: String): ByteArray = Base64.getDecoder().decode(value)

    fun deviceId(imei: String = ""): String {
        val bytes = if (imei.isBlank()) randomBytes(32) else
            MessageDigest.getInstance("SHA-256").digest(imei.trim().encodeToByteArray())
        return bytes.toHexString(HexFormat.UpperCase)
    }

    fun encrypt(plain: ByteArray, key: ByteArray, iv: ByteArray) = aes(Cipher.ENCRYPT_MODE, plain, key, iv)
    fun decrypt(cipher: ByteArray, key: ByteArray, iv: ByteArray) = aes(Cipher.DECRYPT_MODE, cipher, key, iv)

    private fun aes(mode: Int, bytes: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        require(key.size == 32 && iv.size == 16)
        return Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        }.doFinal(bytes)
    }

    fun protectedKey(key: ByteArray, region: OtaRegion, nowMillis: Long): String {
        require(key.size == 32)
        val publicKey = KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(decode(region.publicKey)))
        val rsa = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding")
        rsa.init(Cipher.ENCRYPT_MODE, publicKey, OAEPParameterSpec(
            "SHA-1", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT,
        ))
        val scene = buildJsonObject {
            put("protectedKey", encode(rsa.doFinal(encode(key).encodeToByteArray())))
            put("version", ((nowMillis + 86_400_000L) * 1_000_000L).toString())
            put("negotiationVersion", region.negotiationVersion)
        }
        return buildJsonObject { put("SCENE_1", scene) }.toString()
    }
}
