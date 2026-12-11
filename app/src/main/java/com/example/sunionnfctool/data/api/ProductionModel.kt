package com.example.sunionnfctool.data.api

import com.google.gson.JsonElement

data class ProductionModel(
    val model:String?,
    val productionList: List<ProductionItem>?,
)

// Gson 不理會 Kotlin 的非 null 型別：缺欄位或 null 項目會變成 null。下載後用這個整份擋掉，不讓畫面 NPE
@Suppress("SENSELESS_COMPARISON")
fun ProductionItem?.isComplete(): Boolean =
    this != null && name != null && type != null && version != null && version.none { it == null }

data class ProductionItem(
    val name: String,
    // 正式環境的舊 JSON 是字串、新 JSON 是陣列，舊檔不可改，兩種都要吃
    val detail: JsonElement?,
    val type: String,
    val version: List<String>
) {
    // 陣列顯示成 [字串1、字串2]，過長由 Text 自動換行；空陣列顯示空白
    val detailText: String
        get() = when {
            detail == null || detail.isJsonNull -> ""
            detail.isJsonArray -> detail.asJsonArray
                .filterNot { it.isJsonNull }
                .takeIf { it.isNotEmpty() }
                ?.joinToString("、", "[", "]") { if (it.isJsonPrimitive) it.asString else it.toString() }
                ?: ""
            detail.isJsonPrimitive -> detail.asString
            else -> detail.toString()
        }
}
