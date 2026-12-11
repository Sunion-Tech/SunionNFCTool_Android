package com.example.sunionnfctool.data

import android.content.Context
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.Tag
import android.nfc.tech.IsoDep
import android.nfc.tech.MifareClassic
import android.nfc.tech.MifareUltralight
import android.nfc.tech.Ndef
import timber.log.Timber
import java.util.Locale

class NfcManager(context: Context) {
    private val ndefStorage = NdefMessageStorage(context)

    fun isTagWritable(tag: Tag): Boolean {
        // 嘗試獲取 Ndef 對象
        val ndef = Ndef.get(tag)
        if (ndef != null) {
            return ndef.isWritable // 檢查是否可寫
        }

        // 嘗試檢查 MifareClassic 卡片
        val techList = tag.techList
        if (MifareClassic::class.java.name in techList) {
            val mifareTag = MifareClassic.get(tag)
            try {
                mifareTag.connect()
                val isWritable = !mifareTag.isConnected
                mifareTag.close()
                return isWritable
            } catch (e: Exception) {
                mifareTag.close()
                return false
            }
        }

        // 嘗試檢查 MifareUltralight 卡片
        if (MifareUltralight::class.java.name in techList) {
            val mifareUltralightTag = MifareUltralight.get(tag)
            try {
                mifareUltralightTag.connect()
                val isWritable = mifareUltralightTag.isConnected // MifareUltralight 沒有直接的 isWritable 屬性
                mifareUltralightTag.close()
                return isWritable
            } catch (e: Exception) {
                mifareUltralightTag.close()
                return false
            }
        }

        // 默認情況下返回不可寫
        return false
    }

    /**
     * message：畫面與寫入要用的內容；backup：標籤看起來壞了（空白，或 Type 4 但系統偵測不到 NDEF）且有這張標籤的備份，
     * 交給 restoreBackup 判斷是否寫回
     */
    data class ReadResult(
        val message: NdefMessage?,
        val textRecords: List<String>,
        val backup: NdefMessage? = null
    )

    // 讀取只用感應當下系統讀到的 cachedNdefMessage，不 connect、不寫入（寫回備份另由 restoreBackup 做）
    fun readFromTag(tag: Tag): ReadResult {
        val ndef = Ndef.get(tag)
        if (ndef == null) {
            // 系統偵測不到 NDEF：可能 Type 4 的長度欄位寫壞了（例：0xFEFE），也可能只是那次偵測逾時。
            // 有同 UID 的備份就交給 restoreBackup：它會先讀長度欄位，確定壞掉才寫
            Timber.d("This tag does not support NDEF")
            val backup = sunionBackupOf(tag)?.takeIf { IsoDep.get(tag) != null }
            return ReadResult(null, emptyList(), backup)
        }

        val ndefMessage = ndef.cachedNdefMessage
        if (ndefMessage == null) {
            // 空白標籤（多半是上次寫入中斷）：回傳「這張」標籤的備份，由呼叫端自動寫回
            Timber.d("NDEF Message is null")
            return ReadResult(null, emptyList(), sunionBackupOf(tag))
        }
        val textRecords = parseTextRecords(ndefMessage)
        // 只備份符合 Sunion 格式的內容，避免格式不符的內容覆蓋掉好的備份
        if (isSunionRecords(textRecords)) ndefStorage.saveNdefMessage(backupKey(tag), ndefMessage)
        return ReadResult(ndefMessage, textRecords)
    }

    // 備份依標籤 ID 分開存，避免把別張標籤的內容寫進來
    private fun backupKey(tag: Tag) = "tag_" + tag.id.joinToString("") { "%02X".format(it) }

    private fun sunionBackupOf(tag: Tag) =
        ndefStorage.loadNdefMessage(backupKey(tag))?.takeIf { isSunionRecords(parseTextRecords(it)) }

    private fun isTextRecord(record: NdefRecord) =
        record.tnf == NdefRecord.TNF_WELL_KNOWN && record.type.contentEquals(NdefRecord.RTD_TEXT)

    // 解析 NDEF Message 並取得 Text Records；有任何一筆 payload 壞掉就整份當成看不懂，交給未知標籤流程，不閃退
    private fun parseTextRecords(ndefMessage: NdefMessage?): List<String> {
        val records = ndefMessage?.records ?: return emptyList()
        return runCatching { records.filter(::isTextRecord).map { decodeTextPayload(it.payload) } }
            .onFailure { Timber.e("Broken text record: ${it.message}") }
            .getOrDefault(emptyList())
    }

    /**
     * 把 original（讀取時的整份 NDEF bytes）的第 textIndex 筆 Text record 換成 newText 後寫回。
     * 其他 record 原封不動、被換的那筆沿用原本的語言碼：寫入結果不受手機語系影響，也不會動到 record0。
     */
    fun writeToTag(tag: Tag, original: ByteArray, textIndex: Int, newText: String): WriteResult {
        val ndef = Ndef.get(tag) ?: return WriteResult.FAILED.also { Timber.e("This tag does not support NDEF") }

        val ndefMessage = runCatching { replaceTextRecord(NdefMessage(original), textIndex, newText) }.getOrNull()
        if (ndefMessage == null) {
            Timber.e("Invalid record index or original message")
            return WriteResult.FAILED
        }
        return writeMessage(tag, ndef, ndefMessage)
    }

    enum class WriteResult {
        /** 寫入並讀回比對相符 */
        VERIFIED,
        /**
         * 寫入每一步都沒有錯誤，但讀回不到內容（讀回時標籤不回應／逾時、或空白標籤寫完 AOSP 不重新偵測長度）。
         * 實測都已寫進去：Write Data 當成功顯示（使用者 2026-12-11 決定）；不更新備份，下次讀取才存
         */
        UNVERIFIED,
        /** 寫入過程出錯（標籤可能沒寫、寫一半或變空白），或讀回內容不同 */
        FAILED,
        /** 寫回前檢查標籤的 NDEF 長度欄位是合法值，判定沒壞（多半是系統那次偵測逾時），沒有寫入 */
        SKIPPED,
    }

    /**
     * 標籤壞了就自動把這張標籤的備份整份寫回（使用者 2026-12-10、12-11 決定）。只在 readFromTag 回傳 backup 時呼叫：
     * 同一 UID 的備份、且是 Sunion 格式。兩種情況：
     * - 系統認得 NDEF、但內容是空的（NDEF 長度為 0）：用 Ndef API 寫回。寫完讀回一定是 null，成功時是 UNVERIFIED。
     * - 系統偵測不到 NDEF、但是 Type 4（IsoDep）：用 APDU 直接讀長度欄位，確定壞掉（0 或超出檔案）才寫回，否則 SKIPPED。
     * 呼叫端提示使用者重新感應確認。
     */
    fun restoreBackup(tag: Tag, backup: NdefMessage): WriteResult {
        val ndef = Ndef.get(tag) ?: return restoreByIsoDep(tag, backup)
        if (!ndef.isWritable) return WriteResult.FAILED.also { Timber.e("Blank tag is read-only, restore skipped") }
        Timber.w("Blank tag, restoring backup")
        return writeMessage(tag, ndef, backup)
    }

    /**
     * Type 4 標籤的長度欄位寫壞（例：寫入中斷後變成 0xFEFE，超出 8192 bytes 的檔案大小）時，AOSP 拒絕偵測 NDEF，
     * Ndef API 用不了，改用 APDU 直接寫回：
     * 選 NDEF App → 讀 CC（檔案 ID、大小、可寫、單次最大讀寫量）→ 選 NDEF 檔 → 讀長度欄位，**合法就不寫**（SKIPPED）→
     * 長度設 0 → 寫資料 → 補長度 → 讀回比對。先把長度設 0：之後被打斷時標籤是「空白」，下次感應走一般寫回。
     */
    private fun restoreByIsoDep(tag: Tag, backup: NdefMessage): WriteResult {
        val isoDep = IsoDep.get(tag) ?: return WriteResult.FAILED
        if (!validateNdefMessage(backup)) return WriteResult.FAILED
        val data = backup.toByteArray()
        try {
            isoDep.connect()
            fun send(apdu: ByteArray): ByteArray {
                val response = isoDep.transceive(apdu)
                check(response.size >= 2 && response[response.size - 2] == 0x90.toByte() && response.last() == 0x00.toByte()) {
                    "APDU ${apdu.copyOf(4).toHex()} SW=${response.takeLast(2).toByteArray().toHex()}"
                }
                return response.copyOf(response.size - 2)
            }
            // 只讀一次：這顆標籤可通訊的時間很短，多讀一輪只會讓寫回更容易被打斷（使用者 2026-12-11 決定）。
            // 是否寫回只看長度欄位是否確定壞掉（type4NeedsRestore）
            send(SELECT_NDEF_APP)
            send(SELECT_CC_FILE)
            val cc = parseType4Cc(send(readBinary(0, CC_LENGTH)))
                ?: return WriteResult.FAILED.also { Timber.e("Unsupported Type 4 CC, restore skipped") }
            if (!cc.writable) return WriteResult.FAILED.also { Timber.e("Type 4 NDEF file is read-only, restore skipped") }
            if (data.size + 2 > cc.maxFileSize || data.size + 2 > 0x7FFF) {
                return WriteResult.FAILED.also { Timber.e("Backup (${data.size} bytes) does not fit NDEF file ${cc.maxFileSize}") }
            }
            send(selectFile(cc.fileId))
            val nlen = u16(send(readBinary(0, 2)))
            if (!type4NeedsRestore(nlen, cc.maxFileSize)) {
                Timber.w("Type 4 NLEN=$nlen is valid, NDEF detection probably timed out; restore skipped")
                return WriteResult.SKIPPED
            }
            Timber.w("Repairing Type 4 NDEF by IsoDep (NLEN=$nlen, file ${cc.maxFileSize} bytes, ${data.size} bytes)")
            send(updateBinary(0, u16Bytes(0)))
            var offset = 0
            while (offset < data.size) {
                val length = minOf(cc.mlc, data.size - offset)
                send(updateBinary(2 + offset, data.copyOfRange(offset, offset + length)))
                offset += length
            }
            send(updateBinary(0, u16Bytes(data.size)))
            // 讀回比對：讀回通訊失敗只代表沒能確認（同 writeMessage）；讀得到但內容不同才算失敗
            val (readLength, readBack) = try {
                val length = u16(send(readBinary(0, 2)))
                var read = ByteArray(0)
                while (read.size < data.size) {
                    val chunk = send(readBinary(2 + read.size, minOf(cc.mle, data.size - read.size)))
                    // 只回 90 00 沒資料（違反規格）時不要在主執行緒上無限重試
                    check(chunk.isNotEmpty()) { "Empty READ BINARY response" }
                    read += chunk
                }
                length to read
            } catch (e: Exception) {
                Timber.w("Read-back failed: ${e.javaClass.simpleName}: ${e.message}")
                return WriteResult.UNVERIFIED
            }
            if (readLength != data.size || !readBack.contentEquals(data)) {
                return WriteResult.FAILED.also { Timber.e("Read-back mismatch (NLEN=$readLength)") }
            }
            ndefStorage.saveNdefMessage(backupKey(tag), backup)
            return WriteResult.VERIFIED
        } catch (e: Exception) {
            Timber.e("Error repairing Type 4 tag: ${e.javaClass.simpleName}: ${e.message}")
            return WriteResult.FAILED
        } finally {
            try {
                isoDep.close()
            } catch (closeError: Exception) {
                Timber.e("Failed to close tag: ${closeError.message}")
            }
        }
    }

    private fun ByteArray.toHex() = joinToString(" ") { "%02X".format(it) }

    private fun writeMessage(tag: Tag, ndef: Ndef, ndefMessage: NdefMessage): WriteResult {
        if (!validateNdefMessage(ndefMessage)) {
            Timber.e("Invalid NDEF message format")
            return WriteResult.FAILED
        }

        val wasBlank = ndef.cachedNdefMessage == null
        try {
            ndef.connect()
            // 標籤類型與容量：寫入失敗時用來分辨是接觸不良還是標籤本身的限制
            Timber.d("Start writeNdefMessage (${ndefMessage.byteArrayLength}/${ndef.maxSize} bytes, ${ndef.type}) $ndefMessage")
            ndef.writeNdefMessage(ndefMessage)
            // 讀回比對：讀回例外或 null 都只代表「沒能確認」，不代表沒寫進去。
            // FI0052 實測（2026-12-11 NFC snoop log）：寫入三步都回 9000、讀回時標籤不回應 → 逾時 → null，下次感應內容其實是新值。
            // 空白標籤（NLEN=0）寫完，AOSP 不重新偵測長度，讀回也一定是 null。
            // （NFC service 寫入中崩潰時 framework 會吞掉寫入的例外，讀回則丟 RuntimeException，同樣判 UNVERIFIED；
            //  這是 UNVERIFIED 當成功唯一的誤報風險，重新感應時 Last Write Data 顯示紅色即代表內容不同）
            val written = runCatching { ndef.ndefMessage }
                .onFailure { Timber.w("Read-back failed: ${it.javaClass.simpleName}: ${it.message}") }
                .getOrNull()
            if (written == null) {
                Timber.w("Read-back unavailable, wasBlank=$wasBlank")
                return WriteResult.UNVERIFIED
            }
            if (!written.toByteArray().contentEquals(ndefMessage.toByteArray())) {
                Timber.e("Read-back mismatch: $written")
                return WriteResult.FAILED
            }
            ndefStorage.saveNdefMessage(backupKey(tag), ndefMessage)
            return WriteResult.VERIFIED
        } catch (e: Exception) {
            // 不在這裡寫回備份：失敗多半是斷線，馬上再寫一次只會多一次寫成半套的機會。
            // 備份留著，使用者貼穩後重新感應即可（空白標籤會自動寫回備份，見 restoreBackup）
            // 例外類別比訊息有用：通訊層 I/O 失敗的 IOException 不帶訊息（只會印出 null），
            // TagLostException＝標籤離開、FormatException＝內容格式、IOException＝寫到一半通訊中斷
            Timber.e("Error writing to tag: ${e.javaClass.simpleName}: ${e.message}")
            return WriteResult.FAILED
        } finally {
            try {
                ndef.close()
            } catch (closeError: Exception) {
                Timber.e("Failed to close tag: ${closeError.message}")
            }
        }
    }

    private fun validateNdefMessage(message: NdefMessage): Boolean {
        return try {
            message.records.forEach { record ->
                require(record.tnf != NdefRecord.TNF_EMPTY)
            }
            true
        } catch (e: Exception) {
            false
        }
    }

    // 找不到第 textIndex 筆 Text record 時回 null
    private fun replaceTextRecord(message: NdefMessage, textIndex: Int, newText: String): NdefMessage? {
        var seen = -1
        var replaced = false
        val records = message.records.map { record ->
            if (isTextRecord(record) && ++seen == textIndex) {
                replaced = true
                val payload = encodeTextPayload(newText, textLanguageOf(record.payload))
                NdefRecord(NdefRecord.TNF_WELL_KNOWN, NdefRecord.RTD_TEXT, record.id, payload)
            } else {
                record
            }
        }
        return if (replaced) NdefMessage(records.toTypedArray()) else null
    }

    // 看不懂的標籤：列出序號與支援技術，給畫面顯示
    fun dumpTagData(tag: Tag): String {
        val sb = StringBuilder()
        val id = tag.id
        sb.append("Serial number: ").append(toReversedHex(id)).append('\n')
        val prefix = "android.nfc.tech."
        sb.append("Technologies: ")
        for (tech in tag.techList) {
            sb.append(tech.substring(prefix.length))
            sb.append(", ")
        }
        sb.delete(sb.length - 2, sb.length)
        for (tech in tag.techList) {
            if (tech == MifareClassic::class.java.name) {
                sb.append('\n')
                var type = "Unknown"
                try {
                    val mifareTag = MifareClassic.get(tag)

                    when (mifareTag.type) {
                        MifareClassic.TYPE_CLASSIC -> type = "Classic"
                        MifareClassic.TYPE_PLUS -> type = "Plus"
                        MifareClassic.TYPE_PRO -> type = "Pro"
                    }
                    sb.appendLine("Mifare Classic type: $type")
                    sb.appendLine("Mifare size: ${mifareTag.size} bytes / sectors: ${mifareTag.sectorCount} / blocks: ${mifareTag.blockCount}")
                } catch (e: Exception) {
                    sb.appendLine("Mifare classic error: ${e.message}")
                }
            }
            if (tech == MifareUltralight::class.java.name) {
                sb.append('\n')
                val mifareUlTag = MifareUltralight.get(tag)
                var type = "Unknown"
                when (mifareUlTag.type) {
                    MifareUltralight.TYPE_ULTRALIGHT -> type = "Ultralight"
                    MifareUltralight.TYPE_ULTRALIGHT_C -> type = "Ultralight C"
                }
                sb.append("Mifare Ultralight type: ")
                sb.append(type)
            }
        }
        return sb.toString()
    }

    private fun toReversedHex(bytes: ByteArray): String {
        val sb = StringBuilder()
        for (i in bytes.indices) {
            if (i > 0) {
                sb.append(":")
            }
            val b = bytes[i].toInt() and 0xFF
            if (b < 0x10) sb.append('0')
            sb.append(Integer.toHexString(b).uppercase(Locale.getDefault()))
        }
        return sb.toString()
    }
}
