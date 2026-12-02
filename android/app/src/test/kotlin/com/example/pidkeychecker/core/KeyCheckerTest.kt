package com.example.pidkeychecker.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class KeyCheckerTest {

    private fun loadBundledDatabase(): KeyDatabase {
        val candidates = listOf(
            File("src/main/assets/pkeydb.pkdb"),
            File("app/src/main/assets/pkeydb.pkdb"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate pkeydb.pkdb from ${File(".").absolutePath}")
        return file.inputStream().use { KeyDatabase.load(it) }
    }

    @Test
    fun decodesKnownKeysAndRoundTrips() {
        val known = listOf(
            Triple("W269N-WFGWX-YVC9B-4J6C9-T83GX", 3311L, 1L),
            Triple("NPPR9-FWDCX-D2C8J-H872K-2YT43", 3290L, 3L),
            Triple("TX9XD-98N7V-6WMQ6-BX7FG-H8Q99", 3263L, 1L),
            Triple("VK7JG-NPHTM-C97JM-9MPGT-3V66T", 3308L, 0L),
        )
        for ((raw, expectedGroup, expectedSerial) in known) {
            val key = ProductKey.parse(raw)
            val decoded = key.decode()
            assertNotNull(raw, decoded)
            assertEquals(raw, expectedGroup, decoded!!.group)
            assertEquals(raw, expectedSerial, decoded.serial)
            assertTrue(raw, decoded.checksumValid)
            assertEquals(raw, raw, decoded.encode().asString())
        }
    }

    @Test
    fun detectsBadChecksumAndParseErrors() {
        val bad = ProductKey.parse("W269N-WFGWX-YVC9B-4J6C9-T83GY")
        assertFalse(bad.decode()!!.checksumValid)

        assertEquals(
            "W269N-WFGWX-YVC9B-4J6C9-T83GX",
            ProductKey.parse("w269nwfgwxyvc9b4j6c9t83gx").asString(),
        )

        val invalidInputs = listOf(
            "ABC",
            "BBBBB",
            "NNBBB-BBBBB-BBBBB-BBBBB-BBBBB",
        )
        for (input in invalidInputs) {
            var threw = false
            try {
                ProductKey.parse(input)
            } catch (_: KeyParseException) {
                threw = true
            }
            assertTrue("Expected parse error for $input", threw)
        }
    }

    @Test
    fun productIdAndExtendedPidLayout() {
        val decoded = ProductKey.parse("VK7JG-NPHTM-C97JM-9MPGT-3V66T").decode()!!
        assertEquals("00330-80000-00000-AAxxx", decoded.productId())
        assertTrue(decoded.extendedPid("XXXXX").startsWith("XXXXX-03308-000-000000-03-1033-9200.0000-"))
    }

    @Test
    fun extractsFirstKeyFromFreeText() {
        val text = "Key: nppr9-fwdcx-d2c8j-h872k-2yt43 (Windows Enterprise)"
        assertEquals("NPPR9-FWDCX-D2C8J-H872K-2YT43", ProductKey.findFirstKey(text))
    }

    @Test
    fun makSoapResponseParsingMatchesRustTests() {
        val inner = "<ActivationResponse><Responses>" +
            "<Response><PID>a</PID><ActivationRemaining>-1</ActivationRemaining>" +
            "<ErrorInfo><ErrorCode>0x67</ErrorCode></ErrorInfo></Response>" +
            "<Response><PID>b</PID><ActivationRemaining>42</ActivationRemaining></Response>" +
            "</Responses></ActivationResponse>"
        val soap = "<x><ResponseXml>${MakClient.xmlEscape(inner)}</ResponseXml></x>"
        val parsed = MakClient.parseResponse(soap, 2)
        assertTrue(parsed[0].blocked)
        assertNull(parsed[0].remaining)
        assertEquals("0x67", parsed[0].errorCode)
        assertEquals(42L, parsed[1].remaining)
        assertFalse(parsed[1].blocked)
    }

    @Test
    fun publishedGvlksResolveAgainstBundledDatabase() {
        val checker = KeyChecker(loadBundledDatabase())
        assertTrue(checker.database.stats.configurations > 3000)
        assertTrue(checker.database.stats.files >= 120)

        val gvlks = listOf(
            "W269N-WFGWX-YVC9B-4J6C9-T83GX" to "Professional",
            "MH37W-N47XK-V7XM9-C7227-GCQG9" to "ProfessionalN",
            "NRG8B-VKK3Q-CXVCJ-9G2XF-6Q84J" to "ProfessionalWorkstation",
            "9FNHH-K3HBT-3W4TD-6383H-6XYWF" to "ProfessionalWorkstationN",
            "6TP4R-GNPTD-KYYHQ-7B7DP-J447Y" to "ProfessionalEducation",
            "YVWGF-BXNMC-HTQYQ-CPQ99-66QFC" to "ProfessionalEducationN",
            "NW6C2-QMPVW-D7KKK-3GKT6-VCFB2" to "Education",
            "2WH4N-8QGBV-H22JP-CT43Q-MDWWJ" to "EducationN",
            "NPPR9-FWDCX-D2C8J-H872K-2YT43" to "Enterprise",
            "DPH2V-TTNVB-4X9Q3-TJR4H-KHJW4" to "EnterpriseN",
            "YYVX9-NTFWV-6MDM3-9PT4T-4M68B" to "EnterpriseG",
            "44RPN-FTY23-9VTTB-MP9BX-T84FV" to "EnterpriseGN",
        )

        for ((key, expectedEdition) in gvlks) {
            val report = checker.checkOffline(key)
            assertEquals("$key: ${report.message}", KeyStatus.VALID, report.status)
            assertTrue(report.valid)
            val details = report.details!!
            assertEquals(key, expectedEdition, details.editionId)
            assertEquals(key, "Volume:GVLK", details.keyType)
            assertTrue(key, details.product.isNotEmpty())
        }
    }

    @Test
    fun screenshotMakKeyMatchesExactRustOutput() {
        val checker = KeyChecker(loadBundledDatabase())
        val report = checker.checkOffline("T73FT-4TN7M-G92VD-3Q9VM-BBH3B")
        assertEquals(KeyStatus.VALID, report.status)
        val d = report.details!!
        assertEquals("Windows 11 / 10 (latest)", d.product)
        assertEquals("Windows", d.category)
        assertEquals("Professional", d.editionId)
        assertEquals("Volume:MAK", d.keyType)
        assertEquals("Volume", d.channel)
        assertEquals("[TH]X19-98805", d.partNumber)
        assertEquals("00331-20353-71544-AAxxx", d.productId)
        assertEquals("{49cd895b-53b2-4dc4-a5f7-b18aa019ad37}", d.skuId)
        assertEquals(3312L, d.cryptoId)
        assertEquals("cf0", d.cryptoIdHex)
        assertEquals(35371544L, d.serial)
        assertEquals("aebc485eb51c0", d.securityValue)
        assertTrue(report.wantsOnline())
    }

    @Test
    fun legacyPkey2005ReportsUnsupported() {
        val checker = KeyChecker(loadBundledDatabase())
        val report = checker.checkOffline("FJ82H-XT6CR-J8D7P-XQJJ2-GPDD4")
        assertEquals(KeyStatus.UNSUPPORTED, report.status)
        assertFalse(report.valid)
        assertEquals(KeyFormat.PKEY_2005, report.format)
    }
}
