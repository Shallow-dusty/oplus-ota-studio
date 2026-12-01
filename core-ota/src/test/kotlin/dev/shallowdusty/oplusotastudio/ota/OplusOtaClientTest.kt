package dev.shallowdusty.oplusotastudio.ota

import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class OplusOtaClientTest {
    private val key = ByteArray(32) { it.toByte() }

    @Test fun `region matrix and normalization use the region defaults`() {
        val expected = listOf(
            "CN/CN/10010111/zh-CN", "EU/EU/01000100/en-GB", "IN/IN/00011011/en-IN", "SG/SG/01011010/en-SG",
            "GL/SG/10100111/en-US", "RU/SG/00110111/ru-RU", "TR/SG/01010001/tr-TR", "TH/SG/00111001/th-TH",
            "ID/SG/00110011/id-ID", "TW/SG/00011010/zh-TW", "MY/SG/00111000/ms-MY", "VN/SG/00111100/vi-VN",
        )
        assertEquals(expected, OtaRegion.entries.map {
            "${it.name}/${it.pool.name}/${it.defaultCarrierId}/${it.defaultLanguage}"
        })
        assertEquals(listOf(
            "component-ota-cn.allawntech.com:1615879139745", "component-ota-eu.allawnos.com:1615897067573",
            "component-ota-in.allawnos.com:1615896309308", "component-ota-sg.allawnos.com:1615895993238",
        ), OtaPool.entries.map { "${it.host}:${it.negotiationVersion}" })
        val short = OtaQueryRequest(" LE2120_11.H ", region = OtaRegion.EU).normalized()
        assertEquals("LE2120_11.H.01_0001_197001010000", short.otaVersion)
        assertEquals("LE2120EEA", short.model)
        assertEquals("01000100", short.nvCarrier)
        assertEquals(short, short.normalized())
        assertEquals("LE2120IN", OtaQueryRequest("LE2120IN_11.H", region = OtaRegion.IN).normalized().model)
        assertEquals("custom", short.copy(model = " custom ").normalized().model)
    }

    @Test fun `sends encrypted params and decodes version aliases and packets`() = runBlocking<Unit> {
        MockWebServer().apply { start() }.use { server ->
            server.enqueue(MockResponse(body = encrypted("""
                {"versionName":"old","realVersionName":"15.0.1","realOtaVersion":"PJZ110_15.0.1",
                 "colorOSVersion":"15","realAndroidVersion":"15","securityPatchVendor":"2026-10-01",
                 "publishedTime":1700000000000,"description":{"panelUrl":"https://example.com/log"},
                 "components":[{"componentPackets":{"id":1,"type":"full","manualUrl":"https://example.com/a",
                   "url":"https://example.com/b","size":"6600000000","md5":"test","vabInfo":{"key":true}}},
                   {"componentPackets":[{"url":"https://example.com/c"}]}]}
            """.trimIndent())))
            val input = OtaQueryRequest("PJZ110_15.0", region = OtaRegion.IN, mode = UpdateMode.Taste, imei = "123")
            val found = assertInstanceOf(OtaLookupOutcome.Found::class.java, client(server).query(input))
            assertEquals("15.0.1", found.update.versionName)
            assertEquals("PJZ110_15.0.1", found.update.otaVersion)
            assertEquals("15", found.update.osVersion)
            assertEquals("15", found.update.androidVersion)
            assertEquals("2026-10-01", found.update.securityPatch)
            assertEquals(Instant.ofEpochSecond(1700000000L), found.update.publishedTime)
            assertEquals("https://example.com/log", found.update.panelUrl)
            assertEquals(2, found.update.components.size)
            assertEquals(6600000000L, found.update.components.first().size)
            assertEquals("https://example.com/a", found.update.components.first().downloadUrl)

            val sent = checkNotNull(server.takeRequest(3, TimeUnit.SECONDS))
            assertEquals("/update/v6", sent.target)
            assertEquals("POST", sent.method)
            val headers = mapOf(
                "language" to "en-IN", "androidVersion" to "unknown", "colorOSVersion" to "unknown",
                "otaVersion" to "PJZ110_15.0.01_0001_197001010000", "model" to "PJZ110IN",
                "mode" to "taste", "nvCarrier" to "00011011", "version" to "2",
                "deviceId" to OplusCrypto.deviceId("123"), "Content-Type" to "application/json; charset=utf-8",
            )
            headers.forEach { (name, value) -> assertEquals(value, sent.headers[name], name) }
            assertNotNull(sent.headers["protectedKey"])
            val outer = Json.parseToJsonElement(sent.body!!.utf8()).jsonObject
            assertTrue(outer.getValue("params").jsonPrimitive.isString)
            val params = Json.parseToJsonElement(outer.getValue("params").jsonPrimitive.content).jsonObject
            val plain = OplusCrypto.decrypt(
                OplusCrypto.decode(params.getValue("cipher").jsonPrimitive.content),
                key, OplusCrypto.decode(params.getValue("iv").jsonPrimitive.content),
            ).decodeToString()
            val parsed = Json.parseToJsonElement(plain).jsonObject
            assertEquals(headers["deviceId"], parsed.getValue("deviceId").jsonPrimitive.content)
            assertEquals("0", parsed.getValue("isRooted").jsonPrimitive.content)
            assertTrue(parsed.getValue("isLocked").jsonPrimitive.boolean)
            assertTrue(parsed.getValue("opex").jsonObject.getValue("check").jsonPrimitive.boolean)
            assertFalse(parsed.getValue("deviceId").jsonPrimitive.content == "123")
        }
    }

    @Test fun `no update and server or protocol errors stay distinct`() = runBlocking<Unit> {
        MockWebServer().apply { start() }.use { server ->
            val input = OtaQueryRequest("LE2120_11.H")
            val ota = client(server)
            server.enqueue(MockResponse(code = 304))
            server.enqueue(MockResponse(body = """{"responseCode":304}"""))
            server.enqueue(MockResponse(body = """{"responseCode":2004}"""))
            server.enqueue(MockResponse(body = encrypted("""{"components":[]}""")))
            repeat(4) { assertEquals(OtaLookupOutcome.NoUpdate, ota.query(input)) }
            server.enqueue(MockResponse(body = """{"responseCode":401,"errMsg":"denied"}"""))
            assertEquals(OtaLookupOutcome.Error(OtaLookupOutcome.Error.Kind.Server, 401, "denied"), ota.query(input))
            server.enqueue(MockResponse(body = buildJsonObject {
                put("responseCode", 200)
                put("body", """{"cipher":"!not-base64!","iv":"AA=="}""")
            }.toString()))
            server.enqueue(MockResponse(body = "<html>"))
            repeat(2) { assertEquals(OtaLookupOutcome.Error(OtaLookupOutcome.Error.Kind.Protocol), ota.query(input)) }
            assertEquals(OtaLookupOutcome.Error(OtaLookupOutcome.Error.Kind.InvalidRequest), ota.query(input.copy(otaVersion = "")))
        }
    }

    private fun client(server: MockWebServer) = OplusOtaClient(OkHttpClient(), server.url("/")) { key }

    private fun encrypted(plain: String): String {
        val iv = ByteArray(16) { (it * 2).toByte() }
        val encrypted = buildJsonObject {
            put("cipher", OplusCrypto.encode(OplusCrypto.encrypt(plain.encodeToByteArray(), key, iv)))
            put("iv", OplusCrypto.encode(iv))
        }
        return buildJsonObject {
            put("responseCode", 200)
            put("body", encrypted.toString())
        }.toString()
    }
}
