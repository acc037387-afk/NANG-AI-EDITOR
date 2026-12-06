package vn.nang.aieditor

import android.app.Application
import vn.nang.aieditor.core.AppGraph

class NangApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppGraph.init(this)
    }
}
