package com.example.sunionnfctool

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.sunionnfctool.data.api.LoadError
import com.example.sunionnfctool.data.api.ProductLoadException
import com.example.sunionnfctool.data.api.ProductionModel
import com.example.sunionnfctool.data.api.fetchProductionModel
import com.example.sunionnfctool.data.isSunionRecords
import com.example.sunionnfctool.data.jsonFileNameOf
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 標籤 record1 的位置：寫入只換這一筆（以 Text record 計數） */
const val TYPE_RECORD_INDEX = 1

data class UiState(
    val readAt: Long? = null,                // 感應（讀取）當下的時間；null＝還沒讀過標籤
    val records: List<String> = emptyList(), // 畫面列出的 record 內容；看不懂的標籤是序號與技術清單
    val isWritable: Boolean = false,
    val fileName: String = "",               // 例：FI0052/FI0052_0；空字串＝標籤格式不符
    val typeContent: String = "",            // record1，例：3003|:|0
    val product: ProductionModel? = null,
    val loadError: LoadError? = null,
    val searchText: String = "",             // 「Filter Select Name」篩選字，只影響 Name 選項，不影響已選的值
    val selectedName: String = "",
    val selectedVersion: String = "",
    val waitingForTag: Boolean = false,
    val pendingText: String = "",            // 按下 Write Data 當下固定的寫入值
    val writeSuccess: Boolean = false,
    val writeFail: Boolean = false,
    val lastWriteData: String = "",
) {
    val selectedItem get() = product?.productionList?.firstOrNull { it.name == selectedName }
    val writeData get() = "${selectedItem?.type.orEmpty()}|:|$selectedVersion"
    val canWrite
        get() = isWritable && selectedItem?.type?.isNotBlank() == true && selectedVersion.isNotBlank() &&
            !writeSuccess && !waitingForTag
}

sealed interface TagAction {
    data object Read : TagAction
    data object DifferentTag : TagAction
    class Write(val original: ByteArray, val textIndex: Int, val newText: String) : TagAction
}

// 純 Kotlin（不碰 android.nfc），讀寫流程的狀態轉移可用本機單元測試驗證；NFC I/O 由 MainActivity 做
class MainViewModel(
    private val loadProduct: suspend (String) -> ProductionModel = ::fetchProductionModel,
) : ViewModel() {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    // 讀到內容的那張標籤與它的整份 NDEF bytes；寫入只准寫回同一張，因為寫入內容來自這次讀取。
    // 由 Reader Mode 回呼（binder 執行緒，不保證每次同一條）讀寫，所以標 @Volatile
    @Volatile private var readTagId: ByteArray? = null
    @Volatile private var readMessage: ByteArray? = null
    @Volatile private var loadJob: Job? = null

    /** message／textRecords 為空表示看不懂的標籤，只顯示 displayRecords */
    fun onTagRead(
        tagId: ByteArray,
        message: ByteArray?,
        textRecords: List<String>,
        displayRecords: List<String>,
        isWritable: Boolean,
        now: Long = System.currentTimeMillis(),
    ) {
        // 只有一筆 record、record0 推不出路徑、record1 不是「type|:|version」都當成格式不符，不往下解析也不准寫
        val valid = message != null && isSunionRecords(textRecords)
        val fileName = if (valid) jsonFileNameOf(textRecords[0]).orEmpty() else ""
        readTagId = if (valid) tagId else null
        readMessage = if (valid) message else null

        val old = _state.value
        // 同一個 JSON 已載入就沿用，不重複下載
        val keepProduct = valid && fileName == old.fileName && old.product != null
        _state.value = UiState(
            readAt = now,
            records = displayRecords,
            isWritable = isWritable,
            fileName = fileName,
            typeContent = if (valid) textRecords[TYPE_RECORD_INDEX] else "",
            product = if (keepProduct) old.product else null,
            lastWriteData = old.lastWriteData,
        )
        loadJob?.cancel()
        if (valid && !keepProduct) load(fileName)
    }

    /**
     * 回到起始畫面：不顯示 record、不准寫，請使用者重新感應。用於讀取時發生意外例外、或寫回前離開 App。
     * 保留 lastWriteData（重新感應後 Last Write Data 才比得出標籤內容是否等於上次成功寫入的值）
     */
    fun resetToStart() {
        clearTag(keepLastWriteData = true)
    }

    /**
     * 標籤已自動寫回備份（成功或失敗）：回到起始畫面，並清掉 lastWriteData。
     * 標籤內容是備份、不是上次寫入的結果，重新感應時不顯示 Last Write Data（使用者 2026-12-11 決定）
     */
    fun onBackupRestored() {
        clearTag(keepLastWriteData = false)
    }

    private fun clearTag(keepLastWriteData: Boolean) {
        readTagId = null
        readMessage = null
        loadJob?.cancel()
        _state.update { UiState(lastWriteData = if (keepLastWriteData) it.lastWriteData else "") }
    }

    private fun load(fileName: String) {
        loadJob = viewModelScope.launch {
            val (product, error) = try {
                loadProduct(fileName) to null
            } catch (e: ProductLoadException) {
                null to e.error
            }
            _state.update { if (it.fileName == fileName) it.copy(product = product, loadError = error) else it }
        }
    }

    fun onSearchTextChanged(text: String) = _state.update { it.copy(searchText = text) }

    // 改選擇一律取消等待：寫入值在按下 Write Data 時就固定了，否則會寫入舊的選擇
    fun onNameSelected(name: String) = _state.update {
        it.copy(selectedName = name, selectedVersion = "", waitingForTag = false)
    }

    fun onVersionSelected(version: String) = _state.update {
        it.copy(selectedVersion = version, waitingForTag = false)
    }

    fun onWriteClicked() = _state.update {
        // 不清 writeFail：原版「Write Fail」留到下次讀標籤才消失（UI 凍結，維持原畫面行為）
        if (it.canWrite) it.copy(waitingForTag = true, pendingText = it.writeData) else it
    }

    /** 感應到標籤時決定要讀還是寫；不是剛才讀取的那張就不寫 */
    fun actionFor(tagId: ByteArray?): TagAction {
        val s = _state.value
        if (!s.waitingForTag) return TagAction.Read
        val original = readMessage
        if (original == null || !tagId.contentEquals(readTagId)) {
            onWriteFinished(false)
            return TagAction.DifferentTag
        }
        return TagAction.Write(original, TYPE_RECORD_INDEX, s.pendingText)
    }

    fun onWriteFinished(success: Boolean) = _state.update {
        if (success) {
            it.copy(waitingForTag = false, writeSuccess = true, writeFail = false, lastWriteData = it.pendingText)
        } else {
            it.copy(waitingForTag = false, writeFail = true)
        }
    }
}
