package com.example.sunionnfctool.data

import com.example.sunionnfctool.data.api.ProductionModel
import com.google.gson.Gson
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// 測試資料取自 2026-12-10 Pixel 4a（語系 zh）感應 FI0052 標籤的 logcat，payload 為標籤上的原始 bytes
class NdefTextTest {

    private val record0Text =
        "FI0052|:|0|:|3001,3003,3004,3101,3102,3103,3105,3201,3202,3203,3301,3403," +
            "4000,4100,4200,4300,4400,5001,5002,5005,5101,5102"
    private val record0Payload = hex(
        "027A68464930303532" +
            "7C3A7C307C3A7C333030312C333030332C333030342C333130312C333130322C333130332C333130352C" +
            "333230312C333230322C333230332C333330312C333430332C343030302C343130302C343230302C" +
            "343330302C343430302C353030312C353030322C353030352C353130312C35313032"
    )
    private val record1Text = "3003|:|0"
    private val record1Payload = hex("027A68333030337C3A7C30")

    @Test
    fun `解碼實際標籤 payload`() {
        assertEquals(record0Text, decodeTextPayload(record0Payload))
        assertEquals(record1Text, decodeTextPayload(record1Payload))
    }

    @Test
    fun `寫入的 payload 與實際標籤 bytes 完全一致`() {
        // 寫入時 record[0] 原 bytes 不動；record[1] 沿用原語言碼換成新的 type|:|version
        assertArrayEquals(record0Payload, encodeTextPayload(record0Text, "zh"))
        assertArrayEquals(record1Payload, encodeTextPayload(record1Text, textLanguageOf(record1Payload)))
    }

    @Test
    fun `語言碼跟著裝置語系，文字內容不變`() {
        val en = encodeTextPayload(record1Text, "en")
        assertEquals(2, en[0].toInt())
        assertEquals(record1Text, decodeTextPayload(en))
    }

    @Test
    fun `UTF-16 編碼的 payload 也能解碼`() {
        val payload = byteArrayOf(0x82.toByte()) + "zh".toByteArray(Charsets.US_ASCII) +
            record1Text.toByteArray(Charsets.UTF_16)
        assertEquals(record1Text, decodeTextPayload(payload))
    }

    @Test
    fun `由 record0 推得 JSON 路徑`() {
        assertEquals("FI0052/FI0052_0", jsonFileNameOf(record0Text))
        assertNull(jsonFileNameOf("FI0052"))
        assertNull(jsonFileNameOf("|:|0"))
        assertNull(jsonFileNameOf("FI0052|:|"))
        // 標籤內容會拼進下載網址：不准改變路徑
        assertNull(jsonFileNameOf("..|:|0"))
        assertNull(jsonFileNameOf("FI0052|:|../x"))
        assertNull(jsonFileNameOf("FI0052?a=1|:|0"))
    }

    @Test
    fun `Sunion 格式判斷`() {
        assertTrue(isSunionRecords(listOf(record0Text, record1Text)))
        assertFalse(isSunionRecords(listOf(record0Text)))
        assertFalse(isSunionRecords(listOf(record0Text, "3003")))
        assertFalse(isSunionRecords(listOf("hello", record1Text)))
    }

    @Test
    fun `取出原本的語言碼`() {
        assertEquals("zh", textLanguageOf(record1Payload))
        assertEquals("en", textLanguageOf(encodeTextPayload(record1Text, "en")))
    }

    @Test
    fun `標籤推得的 JSON 檔與正式環境實檔對得上`() {
        val fileName = jsonFileNameOf(record0Text)?.substringAfter("/") + ".json"
        val json = javaClass.classLoader?.getResource(fileName)?.readText()
            ?: error("缺少測試資源 $fileName")
        val model = Gson().fromJson(json, ProductionModel::class.java)
        assertEquals("FI0052", model.model)
        // log：originType:3003 originVersion:0 → name:0B1-GL6335-WG040N
        val (type, version) = record1Text.split("|:|")
        val item = model.productionList.orEmpty().first { it.type == type && version in it.version }
        assertEquals("0B1-GL6335-WG040N", item.name)
    }

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
