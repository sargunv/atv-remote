package dev.sargunv.atvremote

import android.app.Application
import dev.sargunv.atvremote.data.AppIconRepository
import dev.sargunv.atvremote.data.AtvSessionManager
import dev.sargunv.atvremote.data.DeviceStore
import dev.sargunv.atvremote.data.NsdDiscovery
import dev.sargunv.atvremote.data.UniFFiAtvProtocolBackend

class AtvRemoteApplication : Application() {
  lateinit var sessionManager: AtvSessionManager
    private set

  override fun onCreate() {
    super.onCreate()
    sessionManager =
      AtvSessionManager(
        deviceStore = DeviceStore(this),
        discovery = NsdDiscovery(this),
        backend = UniFFiAtvProtocolBackend(),
        appIconRepository = AppIconRepository(this),
      )
  }
}
