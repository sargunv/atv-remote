package dev.sargunv.atvremote.data

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Live Apple TVs on the local network. */
interface AppleTvDiscovery {
  val devices: StateFlow<List<DiscoveredAppleTv>>

  fun start()

  fun stop()
}

/**
 * Native Android mDNS discovery via [NsdManager] for Apple TV `_companion-link._tcp` and
 * `_airplay._tcp` services. Merges both records per device so ephemeral Companion ports are always
 * fresh even after tvOS reboots.
 */
class NsdDiscovery(context: Context) : AppleTvDiscovery {
  private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
  private val executor = Executors.newSingleThreadExecutor()

  private val companionRecords = ConcurrentHashMap<String, ServiceRecord>()
  private val airplayRecords = ConcurrentHashMap<String, ServiceRecord>()
  private val activeCallbacks = ConcurrentHashMap<String, NsdManager.ServiceInfoCallback>()

  private val _devices = MutableStateFlow<List<DiscoveredAppleTv>>(emptyList())
  override val devices: StateFlow<List<DiscoveredAppleTv>> = _devices.asStateFlow()

  private var companionListener: NsdManager.DiscoveryListener? = null
  private var airplayListener: NsdManager.DiscoveryListener? = null
  private var isScanning = false

  override fun start() {
    if (isScanning) return
    isScanning = true
    companionListener = createDiscoveryListener(SERVICE_COMPANION, companionRecords)
    airplayListener = createDiscoveryListener(SERVICE_AIRPLAY, airplayRecords)
    runCatching {
      nsdManager.discoverServices(SERVICE_COMPANION, NsdManager.PROTOCOL_DNS_SD, companionListener)
    }
      .onFailure { Log.w(TAG, "Failed to start Companion discovery", it) }
    runCatching {
      nsdManager.discoverServices(SERVICE_AIRPLAY, NsdManager.PROTOCOL_DNS_SD, airplayListener)
    }
      .onFailure { Log.w(TAG, "Failed to start AirPlay discovery", it) }
  }

  override fun stop() {
    if (!isScanning) return
    isScanning = false
    companionListener?.let {
      try {
        nsdManager.stopServiceDiscovery(it)
      } catch (_: Exception) {}
    }
    airplayListener?.let {
      try {
        nsdManager.stopServiceDiscovery(it)
      } catch (_: Exception) {}
    }
    companionListener = null
    airplayListener = null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      activeCallbacks.values.forEach { cb ->
        try {
          nsdManager.unregisterServiceInfoCallback(cb)
        } catch (_: Exception) {}
      }
      activeCallbacks.clear()
    }
  }

  private fun createDiscoveryListener(
    serviceType: String,
    targetMap: ConcurrentHashMap<String, ServiceRecord>,
  ): NsdManager.DiscoveryListener =
    object : NsdManager.DiscoveryListener {
      override fun onDiscoveryStarted(regType: String) {
        Log.d(TAG, "mDNS discovery started: $regType")
      }

      override fun onServiceFound(serviceInfo: NsdServiceInfo) {
        resolveService(serviceInfo, serviceType, targetMap)
      }

      override fun onServiceLost(serviceInfo: NsdServiceInfo) {
        val key = serviceInfo.serviceName.lowercase()
        targetMap.remove(key)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
          activeCallbacks.remove("$serviceType:$key")?.let { cb ->
            try {
              nsdManager.unregisterServiceInfoCallback(cb)
            } catch (_: Exception) {}
          }
        }
        rebuildMergedList()
      }

      override fun onDiscoveryStopped(serviceType: String) {
        Log.d(TAG, "mDNS discovery stopped: $serviceType")
      }

      override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
        Log.w(TAG, "mDNS start failed ($serviceType): $errorCode")
      }

      override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
        Log.w(TAG, "mDNS stop failed ($serviceType): $errorCode")
      }
    }

  private fun resolveService(
    serviceInfo: NsdServiceInfo,
    serviceType: String,
    targetMap: ConcurrentHashMap<String, ServiceRecord>,
  ) {
    val key = serviceInfo.serviceName.lowercase()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      val cbKey = "$serviceType:$key"
      if (activeCallbacks.containsKey(cbKey)) return
      val callback =
        object : NsdManager.ServiceInfoCallback {
          override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
            activeCallbacks.remove(cbKey)
          }

          override fun onServiceUpdated(updated: NsdServiceInfo) {
            recordResolved(updated, targetMap)
          }

          override fun onServiceLost() {
            targetMap.remove(key)
            rebuildMergedList()
          }

          override fun onServiceInfoCallbackUnregistered() {
            activeCallbacks.remove(cbKey)
          }
        }
      activeCallbacks[cbKey] = callback
      runCatching { nsdManager.registerServiceInfoCallback(serviceInfo, executor, callback) }
        .onFailure { activeCallbacks.remove(cbKey) }
    } else {
      @Suppress("DEPRECATION")
      nsdManager.resolveService(
        serviceInfo,
        object : NsdManager.ResolveListener {
          override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
            Log.d(TAG, "mDNS resolve failed for ${info.serviceName}: $errorCode")
          }

          override fun onServiceResolved(resolved: NsdServiceInfo) {
            recordResolved(resolved, targetMap)
          }
        },
      )
    }
  }

  private fun recordResolved(
    info: NsdServiceInfo,
    targetMap: ConcurrentHashMap<String, ServiceRecord>,
  ) {
    val host =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        info.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
          ?: info.hostAddresses.firstOrNull()?.hostAddress
      } else {
        @Suppress("DEPRECATION") info.host?.hostAddress
      } ?: return

    val attrs =
      info.attributes.mapValues { (_, bytes) -> bytes?.toString(Charsets.UTF_8).orEmpty() }
    val model = attrs["rpMd"] ?: attrs["model"]
    val deviceId = attrs["deviceid"] ?: attrs["rpBA"] ?: info.serviceName
    val rpFlags = attrs["rpFl"]?.removePrefix("0x")?.removePrefix("0X")?.toIntOrNull(16)

    // Filter out Macs, iPhones, HomePods, and Sonos speakers: keep Apple TVs.
    val isAppleTv =
      model?.startsWith("AppleTV", ignoreCase = true) == true ||
        (rpFlags != null && (rpFlags and 0x4000) != 0)

    val record =
      ServiceRecord(
        name = info.serviceName,
        host = host,
        port = info.port,
        model = model,
        deviceId = deviceId,
        isAppleTv = isAppleTv,
        isPairable = rpFlags == null || (rpFlags and 0x04) == 0,
      )
    targetMap[info.serviceName.lowercase()] = record
    rebuildMergedList()
  }

  // NSD callbacks arrive on several threads; rebuilding under a lock keeps a stale list from being
  // published after a newer one.
  @Synchronized
  private fun rebuildMergedList() {
    val byHost = LinkedHashMap<String, DiscoveredAppleTv>()

    for (rec in companionRecords.values) {
      if (!rec.isAppleTv) continue
      byHost[rec.host] =
        DiscoveredAppleTv(
          id = rec.deviceId,
          name = rec.name,
          host = rec.host,
          model = rec.model,
          companionPort = rec.port,
          airplayPort = null,
          isPairable = rec.isPairable,
        )
    }

    for (rec in airplayRecords.values) {
      val existing = byHost[rec.host]
      if (existing != null) {
        byHost[rec.host] =
          existing.copy(
            airplayPort = rec.port,
            model = existing.model ?: rec.model,
          )
      } else if (rec.isAppleTv) {
        byHost[rec.host] =
          DiscoveredAppleTv(
            id = rec.deviceId,
            name = rec.name,
            host = rec.host,
            model = rec.model,
            companionPort = null,
            airplayPort = rec.port,
            isPairable = true,
          )
      }
    }

    _devices.value = byHost.values.sortedBy { it.name.lowercase() }
  }

  private data class ServiceRecord(
    val name: String,
    val host: String,
    val port: Int,
    val model: String?,
    val deviceId: String,
    val isAppleTv: Boolean,
    val isPairable: Boolean,
  )

  companion object {
    private const val TAG = "NsdDiscovery"
    private const val SERVICE_COMPANION = "_companion-link._tcp."
    private const val SERVICE_AIRPLAY = "_airplay._tcp."
  }
}
