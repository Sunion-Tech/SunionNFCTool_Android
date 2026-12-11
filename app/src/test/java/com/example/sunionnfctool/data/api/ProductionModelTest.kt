package com.example.sunionnfctool.data.api

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductionModelTest {

    private fun detailOf(itemJson: String): String {
        val json = """{"model":"FI0047","productionList":[$itemJson]}"""
        val model = Gson().fromJson(json, ProductionModel::class.java)
        return model.productionList.orEmpty().first().detailText
    }

    @Test
    fun `detail 為字串（舊格式）`() {
        assertEquals("說明", detailOf("""{"name":"A","detail":"說明","type":"7A","version":["100"]}"""))
    }

    @Test
    fun `detail 為陣列（新格式）顯示成中括號頓號分隔`() {
        assertEquals("[字串1、字串2]", detailOf("""{"name":"A","detail":["字串1","字串2"],"type":"7A","version":["100"]}"""))
    }

    @Test
    fun `detail 為空陣列`() {
        assertEquals("", detailOf("""{"name":"A","detail":[],"type":"7A","version":["100"]}"""))
    }

    @Test
    fun `detail 缺欄位或 null`() {
        assertEquals("", detailOf("""{"name":"A","type":"7A","version":["100"]}"""))
        assertEquals("", detailOf("""{"name":"A","detail":null,"type":"7A","version":["100"]}"""))
    }

    // 正式環境實檔（新格式）：同一份 JSON 內字串與陣列混用
    // 正式環境實檔（endpoint 下的 FI0052/ 資料夾；endpoint 實值見 ../Config，不入版控）
    // FI0052_0.json（新，detail 字串與陣列混用）每個型號畫面上應顯示的 Name → Detail；JSON 改動時要同步更新
    private val fi0052NewExpected = linkedMapOf(
        "0B1-GL6335-WG040N" to "X70359-2",
        "0B1-GC1335-WG040N2" to "X70814-2",
        "0B1-G0F335-WG040" to "X72803-3",
        "0B1-G0G335-WG040" to "[X72808-1、X72808-1-2]",
        "0B1-GCU335-WG040" to "X72810",
        "0B1-G0T335-WG040" to "X72813",
        "0B1-GCK335-WG040N" to "X70911-2",
        "0B1-GC1335AJ-WG040N1" to "X70912-3",
        "0B1-GCU335AJ-WG040" to "X72811",
        "0B1-GC1335AR-WG040" to "X70910",
        "0B1-GL7335-WG040" to "X71359",
        "0B1-G0537900-WG040N1" to "X70505-5",
        "0B1-G0Z335-WG040" to "X70561-2",
        "0B1-G0Z335BK-WG040" to "X70902-1",
        "0B1-G0E335-WG040" to "X70906-2",
        "0B1-G0U335-WG040-00" to "X70907-2",
        "0B1-G0Z335BC-WG040" to "X70562-1",
        "0B1-G0Z335BCX-WG040" to "X70563-1",
        "0B1-G0Z335BCX-WG040 (3911)" to "X70563-2",
        "0B1-GL9335BNX-WG040" to "X70565-1",
        "0B1-GD2335-WG040" to "X72802-5",
        "0B1-GD1335-WG040" to "X72806-3",
        "0B1-GC3335-WG040" to "X72807-2",
        "0B1-GZ9335-WG040" to "X72802-3",
        "0B1-GCY335-WG040" to "X72812-2",
    )

    // FI0052_200.json（原本，detail 全為字串）：與新檔只差第 4 筆的 name 與 detail
    private val fi0052OldExpected = fi0052NewExpected.entries.associate { (name, detail) ->
        if (name == "0B1-G0G335-WG040") "0B1-G0G335-WG040N" to "X72808-1" else name to detail
    }

    @Test
    fun `FI0052_200 舊檔每個型號的 Detail 顯示`() = assertDetails("FI0052_200.json", fi0052OldExpected)

    @Test
    fun `FI0052_0 新檔每個型號的 Detail 顯示`() = assertDetails("FI0052_0.json", fi0052NewExpected)

    @Test
    fun `FI0052 新舊檔每個型號都能被選到且可組出寫入值`() {
        listOf("FI0052_200.json", "FI0052_0.json").forEach { file ->
            val items = load(file).productionList.orEmpty()
            // 畫面以 name 做 firstOrNull，重名會讓後面那筆永遠選不到
            assertEquals(file, items.size, items.map { it.name }.toSet().size)
            items.forEach {
                assertTrue("$file ${it.name}", it.type.isNotBlank() && !it.type.contains("|:|"))
                assertTrue("$file ${it.name}", it.version.isNotEmpty() && it.version.all { v -> v.isNotBlank() && !v.contains("|:|") })
                assertTrue("$file ${it.name}", it.isComplete())
            }
        }
    }

    @Test
    fun `缺 name、type、version 或 null 項目都視為不完整`() {
        fun items(list: String) =
            Gson().fromJson("""{"model":"FI0047","productionList":$list}""", ProductionModel::class.java).productionList.orEmpty()
        assertTrue(items("""[{"name":"A","type":"7A","version":["100"]}]""").all { it.isComplete() })
        assertFalse(items("""[{"type":"7A","version":["100"]}]""").all { it.isComplete() })
        assertFalse(items("""[{"name":"A","version":["100"]}]""").all { it.isComplete() })
        assertFalse(items("""[{"name":"A","type":"7A"}]""").all { it.isComplete() })
        assertFalse(items("""[{"name":"A","type":"7A","version":[null]}]""").all { it.isComplete() })
        assertFalse(items("""[null]""").all { it.isComplete() })
    }

    private fun assertDetails(file: String, expected: Map<String, String>) {
        val model = load(file)
        assertEquals(file, "FI0052", model.model)
        val items = model.productionList.orEmpty()
        assertEquals(file, expected.keys.toList(), items.map { it.name })
        items.forEach { assertEquals("$file ${it.name}", expected[it.name], it.detailText) }
    }

    private fun load(file: String): ProductionModel {
        val json = javaClass.classLoader?.getResource(file)?.readText() ?: error("缺少測試資源 $file")
        return Gson().fromJson(json, ProductionModel::class.java)
    }

    @Test
    fun `detail 陣列含數字與 null`() {
        assertEquals("[1、B]", detailOf("""{"name":"A","detail":[1,null,"B"],"type":"7A","version":["100"]}"""))
        assertEquals("", detailOf("""{"name":"A","detail":[null],"type":"7A","version":["100"]}"""))
    }
}
