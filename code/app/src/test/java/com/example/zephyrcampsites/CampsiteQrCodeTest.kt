// Checks the payload format emitted by campsite promotional codes.
package com.example.zephyrcampsites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CampsiteQrCodeTest {
    @Test
    fun validCampsiteIdsAreParsed() {
        assertEquals(42, scannedCampsiteId("campsite://42"))
        assertEquals(Int.MAX_VALUE, scannedCampsiteId("campsite://2147483647"))
    }

    @Test
    fun malformedAndUnsupportedCodesAreRejected() {
        listOf("", "campsite", "campsite://", "campsite://pine", "campsite://0",
            "campsite://-2", "campsite://2147483648", "campsite://1/2", "account://42",
            "lottery://42", "https://example.org/42").forEach { assertNull(it, scannedCampsiteId(it)) }
    }

    @Test
    fun exportReportsProviderFailuresAndAlwaysClosesTheDocument() {
        var closed = false
        val stream = object : java.io.ByteArrayOutputStream() {
            override fun close() {
                closed = true
                super.close()
            }
        }
        assertEquals(true, writeQrExport({ stream }) {
            it.write(42)
            true
        })
        assertEquals(listOf(42.toByte()), stream.toByteArray().toList())
        assertEquals(true, closed)
        closed = false
        assertEquals(false, writeQrExport({ stream }) { throw java.io.IOException("Disk full") })
        assertEquals(true, closed)
        assertEquals(false, writeQrExport({ stream }) { false })
        assertEquals(false, writeQrExport({ null }) { error("No destination") })
        assertEquals(false, writeQrExport({ throw SecurityException("Permission expired") }) { true })
    }
}
