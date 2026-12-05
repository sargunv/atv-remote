package dev.sargunv.atvremote.data

import android.content.Context
import android.util.Log
import android.util.LruCache
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Resilient disk- and memory-cached image repository for Apple TV app icons and Up Next poster
 * artwork.
 *
 * Resolution order for app icons:
 * 1. Native tvOS icon bytes supplied in [AppEntry.iconBytes] (`IncludeAppMetadataKey = true`).
 * 2. In-memory LRU / on-disk cache (`cacheDir/app_icons/`).
 * 3. Batched Apple iTunes Lookup API
 *    (`https://itunes.apple.com/lookup?bundleId=...&entity=tvSoftware`) for third-party App Store
 *    apps, protected by strict timeouts, negative caching, and an exponential backoff circuit
 *    breaker on HTTP 429 / 5xx / network outages.
 * 4. Built-in `com.apple.*` apps skip iTunes lookup and render curated Material icons in the UI.
 */
class AppIconRepository(
  private val cacheDir: File,
  private val clockMs: () -> Long = System::currentTimeMillis,
) {
  constructor(context: Context) : this(File(context.cacheDir, "app_icons"))

  private val json = Json { ignoreUnknownKeys = true }
  private val memoryCache =
    object : LruCache<String, ByteArray>(MAX_MEMORY_BYTES) {
      override fun sizeOf(key: String, value: ByteArray): Int = value.size
    }
  private val negativeCache = ConcurrentHashMap<String, Long>()
  private val inFlightMutex = Mutex()
  private val consecutiveFailures = AtomicInteger(0)
  private val circuitOpenUntilMs = AtomicLong(0L)

  init {
    cacheDir.mkdirs()
  }

  /** Return cached icon bytes synchronously if already available in memory or native payload. */
  fun peekAppIcon(app: AppEntry): ByteArray? {
    val native = app.iconBytes
    if (native != null && native.isNotEmpty()) return native
    return memoryCache.get(appCacheKey(app.bundleId))
  }

  /**
   * Prefetch icons for a list of [apps], persisting native tvOS icons to cache and batch-fetching
   * missing third-party icons via Apple's iTunes Lookup API. Returns a map of `bundleId -> bytes`
   * for every resolved icon. Never throws.
   */
  suspend fun resolveAppIcons(apps: List<AppEntry>): Map<String, ByteArray> =
    withContext(Dispatchers.IO) {
      val resolved = LinkedHashMap<String, ByteArray>(apps.size)
      val missingForItunes = mutableListOf<String>()

      for (app in apps) {
        val key = appCacheKey(app.bundleId)
        val native = app.iconBytes
        if (native != null && native.isNotEmpty()) {
          putCache(key, native)
          resolved[app.bundleId] = native
          continue
        }

        val cached = getFromMemoryOrDisk(key)
        if (cached != null) {
          resolved[app.bundleId] = cached
          continue
        }

        if (shouldLookupOnItunes(app.bundleId)) {
          val missedAt = negativeCache[app.bundleId]
          if (missedAt == null || clockMs() - missedAt > NEGATIVE_CACHE_TTL_MS) {
            missingForItunes.add(app.bundleId)
          }
        }
      }

      if (missingForItunes.isEmpty() || isCircuitOpen()) {
        return@withContext resolved
      }

      inFlightMutex.withLock {
        for (batch in missingForItunes.distinct().chunked(ITUNES_BATCH_SIZE)) {
          if (isCircuitOpen()) break
          val artworkUrls = fetchItunesArtworkUrls(batch) ?: break
          for (bundleId in batch) {
            val artUrl = artworkUrls[bundleId]
            if (artUrl == null) {
              negativeCache[bundleId] = clockMs()
              continue
            }
            val bytes = downloadImageBytes(artUrl)
            if (bytes != null && bytes.isNotEmpty()) {
              putCache(appCacheKey(bundleId), bytes)
              resolved[bundleId] = bytes
            } else {
              negativeCache[bundleId] = clockMs()
            }
          }
        }
      }

      resolved
    }

  /**
   * Resolve and cache an Apple TV artwork URL template (e.g. from Up Next or Companion
   * NowPlayingInfo) at the requested dimensions. Returns `null` gracefully on any failure.
   */
  suspend fun resolveArtworkTemplate(
    template: String,
    width: Int = 480,
    height: Int = 270,
  ): ByteArray? =
    withContext(Dispatchers.IO) {
      val resolvedUrl = expandArtworkTemplate(template, width, height) ?: return@withContext null
      val key = "art_${sha256Hex(resolvedUrl)}"
      getFromMemoryOrDisk(key)?.let {
        return@withContext it
      }
      if (isCircuitOpen()) return@withContext null
      val missedAt = negativeCache[key]
      if (missedAt != null && clockMs() - missedAt <= NEGATIVE_CACHE_TTL_MS) {
        return@withContext null
      }
      val bytes = downloadImageBytes(resolvedUrl)
      if (bytes != null && bytes.isNotEmpty()) {
        putCache(key, bytes)
        bytes
      } else {
        negativeCache[key] = clockMs()
        null
      }
    }

  private fun isCircuitOpen(): Boolean = clockMs() < circuitOpenUntilMs.get()

  private fun recordSuccess() {
    consecutiveFailures.set(0)
    circuitOpenUntilMs.set(0L)
  }

  private fun recordFailure(isRateLimit: Boolean) {
    val count = consecutiveFailures.incrementAndGet()
    val baseBackoffMs = if (isRateLimit) 120_000L else 30_000L
    val multiplier = 1L shl (count - 1).coerceAtMost(4)
    val cooldownMs = (baseBackoffMs * multiplier).coerceAtMost(MAX_CIRCUIT_COOLDOWN_MS)
    circuitOpenUntilMs.set(clockMs() + cooldownMs)
  }

  private fun fetchItunesArtworkUrls(bundleIds: List<String>): Map<String, String>? {
    val joined = bundleIds.joinToString(",")
    val encoded = URLEncoder.encode(joined, "UTF-8")
    val tvUrls =
      queryItunesEndpoint("https://itunes.apple.com/lookup?bundleId=$encoded&entity=tvSoftware")
        ?: return null

    // Some universal iOS/tvOS apps only appear under the default entity without `tvSoftware`.
    val remaining = bundleIds.filterNot { tvUrls.containsKey(it) }
    if (remaining.isEmpty() || isCircuitOpen()) return tvUrls

    val encodedRem = URLEncoder.encode(remaining.joinToString(","), "UTF-8")
    val fallbackUrls =
      queryItunesEndpoint("https://itunes.apple.com/lookup?bundleId=$encodedRem") ?: return tvUrls

    return LinkedHashMap<String, String>(tvUrls.size + fallbackUrls.size).apply {
      putAll(tvUrls)
      for ((k, v) in fallbackUrls) {
        putIfAbsent(k, v)
      }
    }
  }

  private fun queryItunesEndpoint(urlStr: String): Map<String, String>? {
    var conn: HttpURLConnection? = null
    return try {
      conn =
        (URL(urlStr).openConnection() as HttpURLConnection).apply {
          requestMethod = "GET"
          connectTimeout = HTTP_TIMEOUT_MS
          readTimeout = HTTP_TIMEOUT_MS
          setRequestProperty("Accept", "application/json")
          setRequestProperty("User-Agent", "ATVRemote-Android/1.0")
        }
      val code = conn.responseCode
      if (code == 429 || code in 500..599) {
        Log.w(TAG, "iTunes Lookup unavailable (HTTP $code); backing off")
        recordFailure(isRateLimit = code == 429)
        return null
      }
      if (code != 200) {
        return emptyMap()
      }
      val body = conn.inputStream.bufferedReader().use { it.readText() }
      recordSuccess()
      parseItunesLookupResponse(body)
    } catch (ex: Exception) {
      Log.w(TAG, "iTunes Lookup request failed: ${ex.message}")
      recordFailure(isRateLimit = false)
      null
    } finally {
      conn?.disconnect()
    }
  }

  private fun downloadImageBytes(urlStr: String): ByteArray? {
    var conn: HttpURLConnection? = null
    return try {
      conn =
        (URL(urlStr).openConnection() as HttpURLConnection).apply {
          requestMethod = "GET"
          connectTimeout = HTTP_TIMEOUT_MS
          readTimeout = HTTP_TIMEOUT_MS
          instanceFollowRedirects = true
          setRequestProperty("User-Agent", "ATVRemote-Android/1.0")
        }
      val code = conn.responseCode
      if (code == 429 || code in 500..599) {
        recordFailure(isRateLimit = code == 429)
        return null
      }
      if (code != 200) return null
      val bytes =
        conn.inputStream.use { input ->
          val out = java.io.ByteArrayOutputStream()
          val buf = ByteArray(8192)
          var total = 0
          while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > MAX_SINGLE_IMAGE_BYTES) return null
            out.write(buf, 0, n)
          }
          out.toByteArray()
        }
      recordSuccess()
      bytes.takeIf { it.isNotEmpty() }
    } catch (ex: Exception) {
      Log.d(TAG, "Image download failed for $urlStr: ${ex.message}")
      null
    } finally {
      conn?.disconnect()
    }
  }

  internal fun parseItunesLookupResponse(body: String): Map<String, String> {
    val root =
      runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyMap()
    val results = root["results"]?.jsonArray ?: return emptyMap()
    val out = LinkedHashMap<String, String>()
    for (el in results) {
      val obj = el as? JsonObject ?: continue
      val bundleId = obj["bundleId"]?.jsonPrimitive?.content ?: continue
      val rawUrl =
        obj["artworkUrl512"]?.jsonPrimitive?.content
          ?: obj["artworkUrl100"]?.jsonPrimitive?.content
          ?: obj["artworkUrl60"]?.jsonPrimitive?.content
          ?: continue
      // Upscale small 100x100bb icons to crisp 256x256bb without exceeding cache budget.
      val sizedUrl = rawUrl.replace("100x100bb", "256x256bb").replace("60x60bb", "256x256bb")
      out.putIfAbsent(bundleId, sizedUrl)
    }
    return out
  }

  private fun getFromMemoryOrDisk(key: String): ByteArray? {
    memoryCache.get(key)?.let {
      return it
    }
    val file = File(cacheDir, "$key.img")
    if (!file.exists()) return null
    if (clockMs() - file.lastModified() > DISK_CACHE_TTL_MS) {
      file.delete()
      return null
    }
    val bytes =
      runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
    memoryCache.put(key, bytes)
    return bytes
  }

  private fun putCache(key: String, bytes: ByteArray) {
    memoryCache.put(key, bytes)
    // The disk copy is only a cache; the memory copy already serves this run.
    try {
      File(cacheDir, "$key.img").writeBytes(bytes)
    } catch (_: IOException) {}
  }

  companion object {
    private const val TAG = "AppIconRepository"
    private const val MAX_MEMORY_BYTES = 12 * 1024 * 1024 // 12 MiB
    private const val MAX_SINGLE_IMAGE_BYTES = 2 * 1024 * 1024 // 2 MiB
    private const val HTTP_TIMEOUT_MS = 4_000
    private const val ITUNES_BATCH_SIZE = 20
    private const val DISK_CACHE_TTL_MS = 14L * 24 * 60 * 60 * 1000 // 14 days
    private const val NEGATIVE_CACHE_TTL_MS = 24L * 60 * 60 * 1000 // 24 hours
    private const val MAX_CIRCUIT_COOLDOWN_MS = 30L * 60 * 1000 // 30 minutes

    internal fun shouldLookupOnItunes(bundleId: String): Boolean =
      bundleId.isNotBlank() && !bundleId.startsWith("com.apple.")

    internal fun expandArtworkTemplate(template: String, width: Int, height: Int): String? {
      if (!template.startsWith("http://") && !template.startsWith("https://")) return null
      return template
        .replace("{w}", width.toString())
        .replace("{h}", height.toString())
        .replace("{f}", "jpg")
        .replace("{c}", "bb")
    }

    private fun appCacheKey(bundleId: String): String = "app_${sha256Hex(bundleId)}"

    private fun sha256Hex(value: String): String {
      val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
      return digest.joinToString("") { "%02x".format(it) }.take(32)
    }
  }
}
