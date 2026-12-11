package com.example.sunionnfctool.data

// NFC Forum Type 4 Tag（mapping version 2.x）的 APDU 與 Capability Container 解析。
// 純函式、不碰 android.nfc，由 Type4TagTest 驗證；實際收送在 NfcManager.restoreByIsoDep。

/** 選 NDEF Tag Application（AID D2760000850101） */
val SELECT_NDEF_APP = byteArrayOf(0x00, 0xA4.toByte(), 0x04, 0x00, 0x07, 0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01, 0x00)

/** 選 Capability Container 檔（E103） */
val SELECT_CC_FILE = selectFile(byteArrayOf(0xE1.toByte(), 0x03))

/** CC 長度（mapping 2.x 固定 15 bytes） */
const val CC_LENGTH = 15

fun selectFile(fileId: ByteArray) = byteArrayOf(0x00, 0xA4.toByte(), 0x00, 0x0C, 0x02) + fileId

/** READ BINARY：短 APDU，length 1..255 */
fun readBinary(offset: Int, length: Int): ByteArray {
    require(offset in 0..0x7FFF && length in 1..255)
    return byteArrayOf(0x00, 0xB0.toByte(), (offset ushr 8).toByte(), offset.toByte(), length.toByte())
}

/** UPDATE BINARY：短 APDU，data 1..255 bytes */
fun updateBinary(offset: Int, data: ByteArray): ByteArray {
    require(offset in 0..0x7FFF && data.size in 1..255)
    return byteArrayOf(0x00, 0xD6.toByte(), (offset ushr 8).toByte(), offset.toByte(), data.size.toByte()) + data
}

fun u16(bytes: ByteArray, index: Int = 0) =
    ((bytes[index].toInt() and 0xFF) shl 8) or (bytes[index + 1].toInt() and 0xFF)

fun u16Bytes(value: Int) = byteArrayOf((value ushr 8).toByte(), value.toByte())

/**
 * CC 裡用得到的欄位。mle／mlc 已限制在短 APDU 能用的 1..255；maxFileSize 是 NDEF 檔大小（含 2 bytes 的 NLEN）。
 */
data class Type4Cc(val mle: Int, val mlc: Int, val fileId: ByteArray, val maxFileSize: Int, val writable: Boolean)

/** 只接受 mapping version 2.x、NDEF File Control TLV（T=04、L=06）；其他格式回 null（不支援就不寫） */
fun parseType4Cc(cc: ByteArray): Type4Cc? {
    if (cc.size < CC_LENGTH) return null
    if ((cc[2].toInt() and 0xF0) != 0x20) return null
    if (cc[7].toInt() != 0x04 || cc[8].toInt() != 0x06) return null
    val mle = u16(cc, 3)
    val mlc = u16(cc, 5)
    if (mle < 1 || mlc < 1) return null
    return Type4Cc(
        mle = mle.coerceAtMost(255),
        mlc = mlc.coerceAtMost(255),
        fileId = cc.copyOfRange(9, 11),
        maxFileSize = u16(cc, 11),
        writable = cc[14].toInt() == 0x00,
    )
}

/**
 * 標籤的 NDEF 長度欄位（NLEN）是否代表「內容已壞、需要寫回」：
 * 0＝空白；超出檔案能放的長度（例：寫入中斷後變成 0xFEFE）＝壞掉。
 * 其他值是合法長度：Android 偵測不到 NDEF 可能只是那次通訊逾時，內容可能比備份新，**不可寫回**。
 */
fun type4NeedsRestore(nlen: Int, maxFileSize: Int) = nlen == 0 || nlen + 2 > maxFileSize
