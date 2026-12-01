package dev.shallowdusty.oplusotastudio.ota

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class OplusCryptoTest {
    @Test fun `AES CTR matches the NIST AES-256 test vector`() {
        val key = "603deb1015ca71be2b73aef0857d77811f352c073b6108d72d9810a30914dff4".hexToByteArray()
        val iv = "f0f1f2f3f4f5f6f7f8f9fafbfcfdfeff".hexToByteArray()
        val plain = "6bc1bee22e409f96e93d7e117393172a".hexToByteArray()
        val cipher = OplusCrypto.encrypt(plain, key, iv)
        assertEquals("601ec313775789a5b7a7f504bbf3d228", cipher.toHexString())
        assertArrayEquals(plain, OplusCrypto.decrypt(cipher, key, iv))
    }

    @Test fun `protected key has RSA ciphertext and pool metadata`() {
        for (region in OtaRegion.entries.distinctBy { it.pool }) {
            val header = OplusCrypto.protectedKey(ByteArray(32), region, 1700000000000L)
            val scene = Json.parseToJsonElement(header).jsonObject.getValue("SCENE_1").jsonObject
            assertEquals(256, OplusCrypto.decode(scene.getValue("protectedKey").jsonPrimitive.content).size)
            assertEquals("1700086400000000000", scene.getValue("version").jsonPrimitive.content)
            assertEquals(region.negotiationVersion, scene.getValue("negotiationVersion").jsonPrimitive.content)
        }
    }

    @Test fun `IMEI hashes locally and default IDs are random 64 hex`() {
        assertEquals("BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD", OplusCrypto.deviceId(" abc "))
        val first = OplusCrypto.deviceId()
        val second = OplusCrypto.deviceId()
        assertTrue(first.matches(Regex("[0-9A-F]{64}")))
        assertTrue(second.matches(Regex("[0-9A-F]{64}")))
        assertNotEquals(first, second)
    }
}
