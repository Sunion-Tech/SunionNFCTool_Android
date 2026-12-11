package com.example.sunionnfctool.data.api

import com.example.sunionnfctool.BuildConfig
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.IOException

sealed interface LoadError {
    data object JsonFormat : LoadError
    data class Http(val code: Int) : LoadError
    data class Network(val message: String?) : LoadError
}

class ProductLoadException(val error: LoadError) : Exception(error.toString())

private val client = OkHttpClient()

// fileName 例：FI0052/FI0052_0。log 只記檔名不記 URL：endpoint 實值不可進 log
suspend fun fetchProductionModel(fileName: String): ProductionModel = withContext(Dispatchers.IO) {
    val request = Request.Builder().url("${BuildConfig.API_GATEWAY_ENDPOINT}$fileName.json").build()
    val body = try {
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Timber.e("Fetch $fileName.json http error: ${response.code}")
                throw ProductLoadException(LoadError.Http(response.code))
            }
            response.body?.string().orEmpty()
        }
    } catch (e: IOException) {
        // 只留例外類別名：UnknownHostException 等的 message 會帶 host（endpoint）
        val reason = e.javaClass.simpleName
        Timber.e("Fetch $fileName.json failed: $reason")
        throw ProductLoadException(LoadError.Network(reason))
    }
    val model = runCatching { Gson().fromJson(body, ProductionModel::class.java) }.getOrNull()
    if (model == null || model.model.isNullOrBlank() || model.productionList.isNullOrEmpty() ||
        model.productionList.any { !it.isComplete() }
    ) {
        Timber.e("Fetch $fileName.json format error")
        throw ProductLoadException(LoadError.JsonFormat)
    }
    model
}
