package com.example.sunionnfctool

import com.example.sunionnfctool.data.api.LoadError
import com.example.sunionnfctool.data.api.ProductLoadException
import com.example.sunionnfctool.data.api.ProductionModel
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

// 讀寫流程的狀態轉移；資料取自 2026-12-10 實機 FI0052 標籤（UID 0284006A0F872C）
@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModelTest {
    private val tagId = byteArrayOf(0x02, 0x84.toByte(), 0x00, 0x6A, 0x0F, 0x87.toByte(), 0x2C)
    private val otherTagId = byteArrayOf(0x04, 0x11, 0x22)
    private val message = byteArrayOf(1, 2, 3) // 只當成不透明的 bytes 傳給 NfcManager
    private val record0 = "FI0052|:|0|:|3001,3003,3004"
    private val record1 = "3003|:|0"
    private val product: ProductionModel = Gson().fromJson(
        checkNotNull(javaClass.classLoader?.getResource("FI0052_0.json")).readText(), ProductionModel::class.java
    )
    private var loads = 0

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(load: suspend (String) -> ProductionModel = { loads++; product }) = MainViewModel(load)

    private fun MainViewModel.read(records: List<String> = listOf(record0, record1), id: ByteArray = tagId) =
        onTagRead(id, message, records, records, isWritable = true, now = 1L)

    private fun MainViewModel.selectFirst() {
        val item = checkNotNull(state.value.product?.productionList).first()
        onNameSelected(item.name)
        onVersionSelected(item.version.first())
    }

    @Test
    fun `一筆 record 視為格式不符、不載入也不能寫`() {
        val vm = viewModel()
        vm.read(listOf(record0))
        assertEquals("", vm.state.value.fileName)
        assertEquals(0, loads)
        assertFalse(vm.state.value.canWrite)
    }

    @Test
    fun `record1 沒有分隔符號視為格式不符`() {
        val vm = viewModel()
        vm.read(listOf(record0, "3003"))
        assertEquals("", vm.state.value.fileName)
        assertEquals(0, loads)
    }

    @Test
    fun `看不懂的標籤只顯示資訊`() {
        val vm = viewModel()
        vm.onTagRead(tagId, null, emptyList(), listOf("Serial number: 02:84"), isWritable = false)
        assertEquals(listOf("Serial number: 02:84"), vm.state.value.records)
        assertEquals("", vm.state.value.fileName)
    }

    @Test
    fun `正常讀取會載入 JSON 並帶出感應時間`() {
        val vm = viewModel()
        vm.read()
        val s = vm.state.value
        assertEquals("FI0052/FI0052_0", s.fileName)
        assertEquals(record1, s.typeContent)
        assertEquals(1L, s.readAt)
        assertSame(product, s.product)
    }

    @Test
    fun `同一個 JSON 再讀一次不重複下載`() {
        val vm = viewModel()
        vm.read()
        vm.read()
        assertEquals(1, loads)
    }

    @Test
    fun `載入失敗顯示錯誤`() {
        val vm = viewModel { throw ProductLoadException(LoadError.Http(404)) }
        vm.read()
        assertNull(vm.state.value.product)
        assertEquals(LoadError.Http(404), vm.state.value.loadError)
    }

    @Test
    fun `寫入同一張只換 record1 並記下寫入值`() {
        val vm = viewModel()
        vm.read()
        vm.selectFirst()
        assertTrue(vm.state.value.canWrite)
        val expected = vm.state.value.writeData
        vm.onWriteClicked()
        assertTrue(vm.state.value.waitingForTag)

        val action = vm.actionFor(tagId.copyOf()) as TagAction.Write
        assertArrayEquals(message, action.original)
        assertEquals(TYPE_RECORD_INDEX, action.textIndex)
        assertEquals(expected, action.newText)

        vm.onWriteFinished(true)
        val s = vm.state.value
        assertTrue(s.writeSuccess)
        assertFalse(s.waitingForTag)
        assertEquals(expected, s.lastWriteData)
        assertFalse(s.canWrite) // 成功後要重新感應才能再寫
    }

    @Test
    fun `換成別張標籤不寫入`() {
        val vm = viewModel()
        vm.read()
        vm.selectFirst()
        vm.onWriteClicked()
        assertEquals(TagAction.DifferentTag, vm.actionFor(otherTagId))
        assertTrue(vm.state.value.writeFail)
        assertFalse(vm.state.value.waitingForTag)
    }

    @Test
    fun `等待感應時改選擇就取消寫入`() {
        val vm = viewModel()
        vm.read()
        vm.selectFirst()
        vm.onWriteClicked()
        vm.onVersionSelected("0")
        assertFalse(vm.state.value.waitingForTag)
        assertEquals(TagAction.Read, vm.actionFor(tagId))

        vm.onWriteClicked()
        vm.onNameSelected("0B1-G0G335-WG040")
        assertFalse(vm.state.value.waitingForTag)
        assertEquals("", vm.state.value.selectedVersion)
    }

    @Test
    fun `篩選字不影響已選的值也不取消寫入`() {
        val vm = viewModel()
        vm.read()
        vm.selectFirst()
        vm.onWriteClicked()
        vm.onSearchTextChanged("WG040")
        val s = vm.state.value
        assertTrue(s.waitingForTag)
        assertEquals("WG040", s.searchText)
        assertTrue(s.selectedName.isNotBlank())
    }

    @Test
    fun `重新讀取清掉選擇但保留上次寫入值`() {
        val vm = viewModel()
        vm.read()
        vm.selectFirst()
        vm.onWriteClicked()
        vm.actionFor(tagId)
        vm.onWriteFinished(true)
        val written = vm.state.value.lastWriteData
        vm.read()
        val s = vm.state.value
        assertEquals("", s.selectedName)
        assertFalse(s.writeSuccess)
        assertEquals(written, s.lastWriteData)
    }

    @Test
    fun `備份寫回後清掉上次寫入值、重新感應不顯示 Last Write Data`() {
        val vm = viewModel()
        vm.read()
        vm.selectFirst()
        vm.onWriteClicked()
        vm.actionFor(tagId)
        vm.onWriteFinished(true)
        vm.onBackupRestored()
        assertEquals("", vm.state.value.lastWriteData)
        assertNull(vm.state.value.readAt)
        vm.read()
        assertEquals("", vm.state.value.lastWriteData)
    }

    @Test
    fun `回到起始畫面、不能寫、保留上次寫入值`() {
        val vm = viewModel()
        vm.read()
        vm.selectFirst()
        vm.onWriteClicked()
        vm.actionFor(tagId)
        vm.onWriteFinished(true)
        val written = vm.state.value.lastWriteData
        vm.resetToStart()
        val s = vm.state.value
        assertNull(s.readAt)
        assertTrue(s.records.isEmpty())
        assertFalse(s.canWrite)
        assertEquals(written, s.lastWriteData)
        // 之前讀到的內容已清掉：按 Write Data 不會進入等待，下一次感應一定是讀取
        vm.onWriteClicked()
        assertFalse(vm.state.value.waitingForTag)
        assertEquals(TagAction.Read, vm.actionFor(tagId))
    }
}
