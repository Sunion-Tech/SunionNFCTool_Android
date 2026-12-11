package com.example.sunionnfctool

import android.app.Application
import android.util.Log
import timber.log.Timber

class NfcToolApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        } else {
            Timber.plant(ReleaseTree())
        }
    }
}

// 不可在 Tree 內呼叫 Timber.*：會再派發回本 Tree 造成無限遞迴。
// Timber 已把 Throwable 的 stack trace 附進 message，直接寫 Log 即可。
class ReleaseTree : Timber.Tree() {
    override fun isLoggable(tag: String?, priority: Int) = priority == Log.ERROR

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        Log.println(priority, tag, message)
    }
}
