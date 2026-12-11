package com.example.sunionnfctool.data

// 純函式，不碰 android.nfc，才能在本機單元測試驗證與實際標籤 bytes 一致

// NDEF Text record（RTD_TEXT）payload：status byte（bit7＝UTF-16、低 6 bit＝語言碼長度）＋語言碼＋文字
fun decodeTextPayload(payload: ByteArray): String {
    val textEncoding = if ((payload[0].toInt() and 0x80) == 0) Charsets.UTF_8 else Charsets.UTF_16
    val languageCodeLength = payload[0].toInt() and 0x3F
    return String(payload, languageCodeLength + 1, payload.size - languageCodeLength - 1, textEncoding)
}

// 改寫某筆 Text record 時沿用它原本的語言碼，寫入結果才不受手機語系影響
fun textLanguageOf(payload: ByteArray): String =
    String(payload, 1, payload[0].toInt() and 0x3F, Charsets.US_ASCII)

fun encodeTextPayload(text: String, languageCode: String): ByteArray {
    val languageBytes = languageCode.toByteArray(Charsets.US_ASCII)
    return byteArrayOf(languageBytes.size.toByte()) + languageBytes + text.toByteArray(Charsets.UTF_8)
}

// 標籤內容會拼進下載網址：只收英數、底線、連字號，擋掉 ../、?、# 等改變路徑的字元
private val SAFE_SEGMENT = Regex("[A-Za-z0-9_-]+")

// record[0] = "<model>|:|<ver>|:|…" → "<model>/<model>_<ver>"；格式不符回 null
fun jsonFileNameOf(record0: String): String? {
    val parts = record0.split("|:|")
    if (parts.size < 2 || !SAFE_SEGMENT.matches(parts[0]) || !SAFE_SEGMENT.matches(parts[1])) return null
    return "${parts[0]}/${parts[0]}_${parts[1]}"
}

// Sunion 標籤的最低格式：record[0] 推得出 JSON 路徑、record[1] 是「type|:|version」。不符就不准寫、也不存成備份
fun isSunionRecords(textRecords: List<String>): Boolean =
    textRecords.size >= 2 && jsonFileNameOf(textRecords[0]) != null && textRecords[1].split("|:|").size >= 2
