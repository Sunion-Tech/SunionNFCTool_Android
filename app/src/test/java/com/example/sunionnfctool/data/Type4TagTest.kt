package com.example.sunionnfctool.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Type4TagTest {
    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    // 2026-12-11 NFC snoop log 中 FI0052 標籤回的 CC（READ BINARY E103 前 15 bytes）
    private val fi0052Cc = hex("00 0f 20 00 f6 00 f6 04 06 00 01 20 00 00 00")

    @Test
    fun `解析實機 CC`() {
        val cc = parseType4Cc(fi0052Cc)
        checkNotNull(cc)
        assertEquals(0xF6, cc.mle)
        assertEquals(0xF6, cc.mlc)
        assertArrayEquals(hex("00 01"), cc.fileId)
        assertEquals(8192, cc.maxFileSize)
        assertTrue(cc.writable)
    }

    @Test
    fun `唯讀、非 mapping 2、非 NDEF TLV 或長度不足的 CC`() {
        val readOnly = fi0052Cc.copyOf().also { it[14] = 0xFF.toByte() }
        assertFalse(checkNotNull(parseType4Cc(readOnly)).writable)
        assertNull(parseType4Cc(fi0052Cc.copyOf().also { it[2] = 0x30 }))
        assertNull(parseType4Cc(fi0052Cc.copyOf().also { it[7] = 0x05 }))
        assertNull(parseType4Cc(fi0052Cc.copyOf(14)))
    }

    @Test
    fun `NLEN 為 0 或超出檔案大小才需要寫回`() {
        assertTrue(type4NeedsRestore(0, 8192))
        assertTrue(type4NeedsRestore(0xFEFE, 8192)) // 實機寫壞後的值
        assertTrue(type4NeedsRestore(8191, 8192))
        assertFalse(type4NeedsRestore(8190, 8192))
        assertFalse(type4NeedsRestore(144, 8192)) // 正常 FI0052 內容：偵測逾時時不可蓋掉
    }

    @Test
    fun `APDU 與實機記錄一致`() {
        assertArrayEquals(hex("00 a4 04 00 07 d2 76 00 00 85 01 01 00"), SELECT_NDEF_APP)
        assertArrayEquals(hex("00 a4 00 0c 02 e1 03"), SELECT_CC_FILE)
        assertArrayEquals(hex("00 a4 00 0c 02 00 01"), selectFile(hex("00 01")))
        assertArrayEquals(hex("00 b0 00 00 0f"), readBinary(0, CC_LENGTH))
        assertArrayEquals(hex("00 b0 00 02 90"), readBinary(2, 0x90))
        assertArrayEquals(hex("00 d6 00 00 02 00 00"), updateBinary(0, u16Bytes(0)))
        assertArrayEquals(hex("00 d6 00 00 02 00 90"), updateBinary(0, u16Bytes(0x90)))
        assertEquals(0xFEFE, u16(hex("fe fe")))
    }
}
