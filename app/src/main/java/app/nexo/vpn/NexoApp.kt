package app.nexo.vpn

import android.app.Application
import android.util.Log
import app.nexo.vpn.core.Geo
import app.nexo.vpn.data.Store
import app.nexo.vpn.data.SubscriptionWorker
import libv2ray.Libv2ray

class NexoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Geo.prepare(this)
        runCatching { Libv2ray.initCoreEnv(filesDir.absolutePath, "") }
            .onFailure { Log.e("Nexo", "initCoreEnv failed", it) }
        runCatching { SubscriptionWorker.schedule(this) }
            .onFailure { Log.e("Nexo", "cannot schedule subscription updates", it) }
    }
}
