package com.example.sunionnfctool

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.sunionnfctool.data.NdefMessageParser
import com.example.sunionnfctool.data.NfcManager
import com.example.sunionnfctool.data.NfcManager.WriteResult
import com.example.sunionnfctool.data.ParsedNdefRecordCompose
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import com.example.sunionnfctool.data.api.LoadError
import com.example.sunionnfctool.data.isSunionRecords
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import timber.log.Timber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val READER_FLAGS = NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_NFC_B or
    NfcAdapter.FLAG_READER_NFC_F or NfcAdapter.FLAG_READER_NFC_V or NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS

// 系統確認標籤還在的間隔（預設 125ms）；拉長以減少寫入前後的額外通訊，代價是拿開後要稍久才能感應下一張
private const val PRESENCE_CHECK_DELAY_MS = 500

class MainActivity : ComponentActivity() {
    private var nfcAdapter: NfcAdapter? = null
    private lateinit var nfcManager: NfcManager
    private val viewModel: MainViewModel by viewModels()
    // 建立失敗（少數裝置音訊服務異常）就不發聲，不影響讀寫
    private var tone: ToneGenerator? = null
    private var vibrator: Vibrator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        nfcManager = NfcManager(this)
        // 媒體音量：手機在靜音／震動模式時通知與鈴聲音量是靜音的，提示音會聽不到
        tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, ToneGenerator.MAX_VOLUME) }.getOrNull()
        vibrator = getSystemService(Vibrator::class.java)?.takeIf { it.hasVibrator() }
        // 先在主執行緒建立 ViewModel：by viewModels() 的 lazy 沒有同步，Reader Mode 回呼（binder 執行緒）
        // 若和畫面同時第一次取用，可能各拿到一個實例
        viewModel
        if (nfcAdapter == null) {
            // 顯示沒有 NFC 功能的對話框
            showNoNfcDialog()
            return
        }

        // UI 凍結：畫面與配色維持操作手冊上的樣子（不包 MaterialTheme），改版見 feature/m3-ui-refresh 分支
        setContent {
            val state by viewModel.state.collectAsState()
            NfcTagScreen(
                state = state,
                onSearchTextChange = viewModel::onSearchTextChanged,
                onNameSelect = viewModel::onNameSelected,
                onVersionSelect = viewModel::onVersionSelected,
                onWriteClick = viewModel::onWriteClicked,
            )
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        tone?.release()
        tone = null
    }

    // NFC 在 App 開著時從快速設定打開：系統在 NFC 關閉時會忽略 enableReaderMode，打開後要重新註冊，否則感應沒反應
    private val nfcStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getIntExtra(NfcAdapter.EXTRA_ADAPTER_STATE, NfcAdapter.STATE_OFF) == NfcAdapter.STATE_ON) {
                enableReaderMode()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (nfcAdapter?.isEnabled == false) {
            openNfcSettings()
        }
        ContextCompat.registerReceiver(
            this, nfcStateReceiver, IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED
        )
        enableReaderMode()
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(nfcStateReceiver)
        nfcAdapter?.disableReaderMode(this)
    }

    // Reader Mode 取代 foreground dispatch：關掉系統「一偵測到標籤就嗶」的聲音（那時寫入才剛開始），
    // 改由 App 在讀／寫完成後才發聲＋震動，讓作業員知道何時可以拿開
    private fun enableReaderMode() {
        nfcAdapter?.enableReaderMode(
            this,
            { tag -> onTagDiscovered(tag) },
            READER_FLAGS,
            Bundle().apply { putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, PRESENCE_CHECK_DELAY_MS) }
        )
    }

    // Reader Mode 回呼在 binder 執行緒：讀取（不寫標籤）在這裡做，不卡畫面；寫入交給 writeOnMainThread 立刻回主執行緒做。
    // 這裡丟出的例外會被 binder 靜默吞掉（不閃退也看不到），所以整段接住：寫入一定回報結果、一定發聲
    private fun onTagDiscovered(tag: Tag) {
        val discoveredAt = SystemClock.elapsedRealtime()
        val action = viewModel.actionFor(tag.id)
        try {
            when (action) {
                TagAction.DifferentTag -> {
                    Timber.e("Different NFC tag, write skipped.")
                    notifyUser(Feedback.ERROR, R.string.nfc_different_tag, Toast.LENGTH_LONG)
                }
                is TagAction.Write -> writeOnMainThread(discoveredAt, onAbort = { viewModel.onWriteFinished(false) }) {
                    // 等待中改了 Name／Version（已取消等待，或改完又按 Write Data 換成新值）：
                    // action.newText 是偵測當下固定的舊值，寫下去會和畫面／Last Write Data 對不上，不寫
                    val s = viewModel.state.value
                    if (!s.waitingForTag || s.pendingText != action.newText) {
                        Timber.w("Selection changed while waiting, write skipped")
                        return@writeOnMainThread
                    }
                    val result = nfcManager.writeToTag(tag, action.original, action.textIndex, action.newText)
                    Timber.d("Write ${action.newText} result:$result")
                    // UNVERIFIED（寫入每一步都成功、只有讀回時標籤不回應）也當成功顯示：使用者 2026-12-11 決定，
                    // 實測這類情況重新感應內容都是新值（見 docs/implementation.md §5.3）
                    val success = result == WriteResult.VERIFIED || result == WriteResult.UNVERIFIED
                    viewModel.onWriteFinished(success)
                    notifyUser(if (success) Feedback.WRITTEN else Feedback.ERROR)
                }
                TagAction.Read -> readTag(tag, discoveredAt)
            }
        } catch (e: Exception) {
            Timber.e("NFC callback failed: ${e.javaClass.simpleName}: ${e.message}")
            // 寫入：回報失敗；讀取：清回起始畫面，避免畫面停在上一張標籤的內容
            if (action is TagAction.Write) viewModel.onWriteFinished(false) else viewModel.resetToStart()
            notifyUser(Feedback.ERROR)
        }
    }

    /**
     * 所有寫標籤的動作（Write Data、空白標籤寫回備份）都走這裡：**偵測到就立刻**回主執行緒、確認 App 仍在前景才寫
     * （使用者決定：離開 App 就不寫）。寫入在主執行緒進行時 onPause 排不進來，按 Home 不會在寫到一半時停用 Reader Mode、
     * 切斷 RF（原版就是在主執行緒寫，刻意的設計）。
     * 不要在寫入前加等待：FI0052 標籤會在感應後任意時間點暫時不回應（docs/implementation.md §8），越早寫完越好；
     * 2026-12-11 試過偵測後等 500ms 再寫，寫入前標籤就已被判定離開。
     */
    private fun writeOnMainThread(discoveredAt: Long, onAbort: () -> Unit, write: () -> Unit) {
        runOnUiThread {
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                Timber.w("App left before writing, write skipped")
                onAbort()
                return@runOnUiThread
            }
            Timber.d("Writing ${SystemClock.elapsedRealtime() - discoveredAt}ms after tag discovered")
            try {
                write()
            } catch (e: Exception) {
                // 主執行緒的例外會閃退；寫入本身已在 NfcManager 接住，這裡只防萬一
                Timber.e("Write failed: ${e.javaClass.simpleName}: ${e.message}")
                onAbort()
                notifyUser(Feedback.ERROR)
            }
        }
    }

    /** 作業員靠聲音／震動判斷能不能拿開與結果，四種要分得出來；靜音模式也有震動 */
    private enum class Feedback { READ, WRITTEN, TAP_AGAIN, ERROR }

    private fun notifyUser(feedback: Feedback, toast: Int? = null, duration: Int = Toast.LENGTH_SHORT) = runOnUiThread {
        when (feedback) {
            // 讀到有效的 Sunion 標籤：短嗶＋震一下
            Feedback.READ -> {
                tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
                vibrator?.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE))
            }
            // 寫入成功：雙嗶＋一次長震
            Feedback.WRITTEN -> {
                tone?.startTone(ToneGenerator.TONE_PROP_ACK, 300)
                vibrator?.vibrate(VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE))
            }
            // 空白標籤已寫回備份，還沒完成、要再感應確認：提示音＋震兩下。
            // 不可和 WRITTEN 相同：寫入失敗後直接再感應會走到寫回，作業員會誤以為新值已寫入
            Feedback.TAP_AGAIN -> {
                tone?.startTone(ToneGenerator.TONE_PROP_PROMPT, 300)
                vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 80, 120, 80), -1))
            }
            // 寫入／寫回失敗、別張標籤、格式不符：錯誤音＋震三下
            Feedback.ERROR -> {
                tone?.startTone(ToneGenerator.TONE_SUP_ERROR, 400)
                vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 120, 80, 120, 80, 120), -1))
            }
        }
        toast?.let { Toast.makeText(this, it, duration).show() }
    }

    private fun readTag(tag: Tag, discoveredAt: Long) {
        val result = nfcManager.readFromTag(tag)
        val backup = result.backup
        if (backup != null) {
            // 空白標籤（多半是上次寫壞）：自動把這張標籤的備份寫回，不顯示 record，請使用者重新感應確認
            writeOnMainThread(discoveredAt, onAbort = { viewModel.resetToStart() }) {
                val result = nfcManager.restoreBackup(tag, backup)
                Timber.d("Restore backup result:$result")
                when (result) {
                    // 空白標籤寫回一定讀不回來（UNVERIFIED），兩者都請使用者重新感應確認
                    // 寫回後標籤內容是備份、不是上次寫入的結果：清掉 lastWriteData，重新感應時不顯示 Last Write Data
                    WriteResult.VERIFIED, WriteResult.UNVERIFIED -> {
                        viewModel.onBackupRestored()
                        notifyUser(Feedback.TAP_AGAIN, R.string.nfc_backup_restored, Toast.LENGTH_LONG)
                    }
                    WriteResult.FAILED -> {
                        viewModel.onBackupRestored()
                        notifyUser(Feedback.ERROR, R.string.nfc_backup_restore_failed, Toast.LENGTH_LONG)
                    }
                    // 長度欄位正常、沒寫（多半是系統那次偵測逾時）：照看不懂的標籤顯示，請使用者重新感應
                    WriteResult.SKIPPED -> {
                        viewModel.onTagRead(tag.id, null, emptyList(), listOf(nfcManager.dumpTagData(tag)), nfcManager.isTagWritable(tag))
                        notifyUser(Feedback.ERROR, R.string.read_success)
                    }
                }
            }
            return
        }
        val message = result.message
        val isWritable = nfcManager.isTagWritable(tag)
        if (message == null || result.textRecords.isEmpty()) {
            viewModel.onTagRead(tag.id, null, emptyList(), listOf(nfcManager.dumpTagData(tag)), isWritable)
        } else {
            // 顯示用解析器碰到 SmartPoster／不認得的 URI 前綴會丟例外，退回只列 Text record，不閃退
            val displayRecords = runCatching {
                NdefMessageParser.parse(message).map { record ->
                    when (record) {
                        is ParsedNdefRecordCompose.Text -> record.content
                    }
                }
            }.getOrElse { result.textRecords }
            viewModel.onTagRead(tag.id, message.toByteArray(), result.textRecords, displayRecords, isWritable)
        }
        Timber.d("textRecords:${result.textRecords}")
        if (message != null && isSunionRecords(result.textRecords)) {
            notifyUser(Feedback.READ, R.string.read_success)
        } else {
            // 讀得到但不是 Sunion 格式，或沒有備份可寫回的空白標籤（畫面顯示 Data format error.）
            notifyUser(Feedback.ERROR, R.string.read_success)
        }
    }

    private fun showNoNfcDialog() {
        MaterialAlertDialogBuilder(this)
            .setMessage(R.string.no_nfc)
            .setNeutralButton(R.string.close_app) { _, _ ->
                finish()
            }
            .setCancelable(false)
            .show()
    }

    private fun openNfcSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_NFC)
        } else {
            Intent(Settings.ACTION_WIRELESS_SETTINGS)
        }
        startActivity(intent)
    }
}

@Composable
fun NfcTagScreen(
    state: UiState,
    onSearchTextChange: (String) -> Unit,
    onNameSelect: (String) -> Unit,
    onVersionSelect: (String) -> Unit,
    onWriteClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()       // 加上 padding 避免 UI 被狀態列擋住
            .navigationBarsPadding()   // 避免 UI 被導航列擋住
            .padding(16.dp)
    ) {
        Text(text = stringResource(R.string.screen_title), style = MaterialTheme.typography.headlineLarge)
        Spacer(modifier = Modifier.height(16.dp))

        val readAt = state.readAt
        if (readAt == null) {
            Text(text = stringResource(R.string.start_hint), style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.weight(1f))
        } else {
            LazyColumn(modifier = Modifier.weight(1f)) {
                item { TagSummary(state, readAt) }
                item { ProductSection(state, onSearchTextChange, onNameSelect, onVersionSelect, onWriteClick) }
            }
        }
        Box(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.launcher_version, BuildConfig.VERSION_NAME.substringBeforeLast(".")),
                color = colorResource(id = R.color.black),
                fontSize = 10.sp,
                modifier = Modifier.align(Alignment.BottomEnd)
            )
        }
    }
}

@Composable
private fun TagSummary(state: UiState, readAt: Long) {
    val body = MaterialTheme.typography.bodyLarge
    val time = remember(readAt) {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(readAt))
    }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(text = stringResource(R.string.read_time, time), style = body)
        Text(text = stringResource(R.string.nfc_writable, stringResource(if (state.isWritable) R.string.yes else R.string.no)), style = body)
        if (state.records.isEmpty()) {
            Text(text = stringResource(R.string.no_records), style = body)
        } else {
            state.records.forEachIndexed { index, record ->
                Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                    Text(text = stringResource(R.string.record_label, index), style = body)
                    // 原版畫面直接印 record 物件，顯示成「Text(content=…)」；操作手冊依此截圖，維持原樣
                    Text(text = ParsedNdefRecordCompose.Text(record).toString(), style = body)
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
            }
        }
    }
}

@Composable
private fun ProductSection(
    state: UiState,
    onSearchTextChange: (String) -> Unit,
    onNameSelect: (String) -> Unit,
    onVersionSelect: (String) -> Unit,
    onWriteClick: () -> Unit,
) {
    val body = MaterialTheme.typography.bodyLarge
    val errorColor = colorResource(R.color.error)
    val product = state.product
    when {
        state.fileName.isBlank() ->
            Text(text = stringResource(R.string.data_format_error), color = errorColor, fontSize = 24.sp, style = body)
        product == null -> {
            val error = state.loadError
            Text(
                text = error?.let { loadErrorText(it, state.fileName) } ?: stringResource(R.string.loading),
                color = if (error == null) colorResource(R.color.black) else errorColor,
                fontSize = 24.sp,
                style = body
            )
        }
        else -> Column(modifier = Modifier.fillMaxWidth()) {
            val successColor = colorResource(R.color.success)
            val item = state.selectedItem
            // 原版行為：標籤內容等於上次寫入值綠色、不等紅色。自動寫回備份後 lastWriteData 已清空，不會顯示
            if (state.lastWriteData.isNotBlank() && state.selectedName.isBlank() && state.selectedVersion.isBlank()) {
                Text(
                    text = stringResource(R.string.last_write_data, state.lastWriteData),
                    color = if (state.typeContent == state.lastWriteData) successColor else errorColor,
                    style = body
                )
            }
            Text(text = stringResource(R.string.file_name, state.fileName), style = body)
            Text(text = stringResource(R.string.name_value, state.selectedName), style = body)
            Text(text = stringResource(R.string.detail_value, item?.detailText.orEmpty()), style = body)
            Text(text = stringResource(R.string.type_value, item?.type.orEmpty()), style = body)
            Text(text = stringResource(R.string.version_value, state.selectedVersion), style = body)
            Text(text = stringResource(R.string.write_data_value, state.writeData), style = body)
            TextField(
                value = state.searchText,
                onValueChange = onSearchTextChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(text = stringResource(R.string.filter_select_name)) }
            )

            val nameOptions = product.productionList.orEmpty().map { it.name }
                .filter { it.contains(state.searchText, ignoreCase = true) }
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DropdownMenuBox(
                        label = stringResource(R.string.select_name),
                        placeholder = stringResource(R.string.name_placeholder),
                        options = nameOptions,
                        selectedOption = state.selectedName,
                        onOptionSelected = onNameSelect,
                    )
                    Spacer(modifier = Modifier.width(30.dp))
                    DropdownMenuBox(
                        label = stringResource(R.string.select_version),
                        placeholder = stringResource(R.string.version_placeholder),
                        options = item?.version.orEmpty(),
                        selectedOption = state.selectedVersion,
                        onOptionSelected = onVersionSelect,
                    )
                }
                Button(
                    onClick = onWriteClick,
                    colors = ButtonDefaults.buttonColors(containerColor = colorResource(id = R.color.primary)),
                    enabled = state.canWrite,
                    modifier = Modifier.wrapContentWidth().padding(vertical = 16.dp)
                ) {
                    Text(
                        text = stringResource(if (state.waitingForTag) R.string.wait_nfc_tag else R.string.write_data),
                        style = body
                    )
                }
                if (state.writeSuccess) {
                    Text(text = stringResource(R.string.write_success), color = successColor, fontSize = 24.sp)
                }
                if (state.writeFail) {
                    Text(text = stringResource(R.string.write_fail), color = errorColor, fontSize = 24.sp)
                }
            }
        }
    }
}

@Composable
private fun loadErrorText(error: LoadError, fileName: String) = when (error) {
    LoadError.JsonFormat -> stringResource(R.string.json_format_error)
    is LoadError.Http -> stringResource(R.string.http_error, fileName, error.code)
    is LoadError.Network -> stringResource(R.string.network_error, error.message.orEmpty())
}

@Composable
private fun DropdownMenuBox(
    label: String,
    placeholder: String,
    options: List<String>,
    selectedOption: String,
    onOptionSelected: (String) -> Unit,
) {
    val expanded = remember { mutableStateOf(false) }
    Box {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            OutlinedButton(
                onClick = { expanded.value = true },
                modifier = Modifier
                    .widthIn(max = 180.dp) // 限制最大寬度避免撐開 layout
                    .wrapContentWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = colorResource(id = R.color.secondary_variant))
            ) {
                Text(
                    text = selectedOption.ifEmpty { placeholder },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        DropdownMenu(expanded = expanded.value, onDismissRequest = { expanded.value = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option, style = MaterialTheme.typography.bodyLarge) },
                    onClick = {
                        onOptionSelected(option)
                        expanded.value = false
                    }
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun PreviewNfcTagScreen() {
    NfcTagScreen(
        state = UiState(
            readAt = 0L,
            records = listOf("FI0052|:|0|:|3001,3003", "3003|:|0"),
            isWritable = true,
            fileName = "FI0052/FI0052_0",
            typeContent = "3003|:|0",
        ),
        onSearchTextChange = {},
        onNameSelect = {},
        onVersionSelect = {},
        onWriteClick = {},
    )
}
