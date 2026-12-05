package dev.sargunv.atvremote.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "atv_remote")

data class UserSettings(
  val hapticsEnabled: Boolean = true,
  val backgroundServiceEnabled: Boolean = true,
  val interceptSystemBack: Boolean = false,
  val activeDeviceId: String? = null,
)

/** Paired Apple TVs and UI preferences. */
interface DeviceStore {
  val savedDevices: Flow<List<SavedAppleTv>>
  val settings: Flow<UserSettings>

  /** Save [device], replacing any saved device with the same ID, and make it active. */
  suspend fun saveDevice(device: SavedAppleTv)

  /**
   * Update a saved device in place without changing the active selection. A no-op when the device
   * has since been removed.
   */
  suspend fun updateDevice(deviceId: String, transform: (SavedAppleTv) -> SavedAppleTv)

  suspend fun removeDevice(deviceId: String)

  suspend fun setActiveDeviceId(deviceId: String)

  suspend fun setHapticsEnabled(enabled: Boolean)

  suspend fun setBackgroundServiceEnabled(enabled: Boolean)

  suspend fun setInterceptSystemBack(enabled: Boolean)
}

/**
 * Persists paired Apple TVs with Android Keystore AES-256-GCM encryption for HAP credentials,
 * alongside lightweight UI preferences in DataStore.
 */
class EncryptedDeviceStore(private val context: Context) : DeviceStore {
  private val json = Json { ignoreUnknownKeys = true }

  override val savedDevices: Flow<List<SavedAppleTv>> =
    context.dataStore.data.map { prefs ->
      val encrypted = prefs[KEY_DEVICES_ENC] ?: return@map emptyList()
      runCatching {
          val decrypted = CryptoBox.decrypt(encrypted)
          json.decodeFromString<List<SavedAppleTv>>(decrypted)
        }
        .getOrDefault(emptyList())
    }

  override val settings: Flow<UserSettings> =
    context.dataStore.data.map { prefs ->
      UserSettings(
        hapticsEnabled = prefs[KEY_HAPTICS] ?: true,
        backgroundServiceEnabled = prefs[KEY_BG_SERVICE] ?: true,
        interceptSystemBack = prefs[KEY_INTERCEPT_BACK] ?: false,
        activeDeviceId = prefs[KEY_ACTIVE_DEVICE_ID],
      )
    }

  override suspend fun saveDevice(device: SavedAppleTv) {
    context.dataStore.edit { prefs ->
      val current =
        prefs[KEY_DEVICES_ENC]?.let {
          runCatching { json.decodeFromString<List<SavedAppleTv>>(CryptoBox.decrypt(it)) }
            .getOrDefault(emptyList())
        } ?: emptyList()
      val updated = current.filterNot { it.id == device.id } + device
      prefs[KEY_DEVICES_ENC] = CryptoBox.encrypt(json.encodeToString(updated))
      prefs[KEY_ACTIVE_DEVICE_ID] = device.id
    }
  }

  override suspend fun updateDevice(deviceId: String, transform: (SavedAppleTv) -> SavedAppleTv) {
    context.dataStore.edit { prefs ->
      val current =
        prefs[KEY_DEVICES_ENC]?.let {
          runCatching { json.decodeFromString<List<SavedAppleTv>>(CryptoBox.decrypt(it)) }
            .getOrDefault(emptyList())
        } ?: return@edit
      if (current.none { it.id == deviceId }) return@edit
      val updated = current.map { if (it.id == deviceId) transform(it) else it }
      prefs[KEY_DEVICES_ENC] = CryptoBox.encrypt(json.encodeToString(updated))
    }
  }

  override suspend fun removeDevice(deviceId: String) {
    context.dataStore.edit { prefs ->
      val current =
        prefs[KEY_DEVICES_ENC]?.let {
          runCatching { json.decodeFromString<List<SavedAppleTv>>(CryptoBox.decrypt(it)) }
            .getOrDefault(emptyList())
        } ?: emptyList()
      val updated = current.filterNot { it.id == deviceId }
      prefs[KEY_DEVICES_ENC] = CryptoBox.encrypt(json.encodeToString(updated))
      if (prefs[KEY_ACTIVE_DEVICE_ID] == deviceId) {
        val next = updated.firstOrNull()?.id
        if (next != null) {
          prefs[KEY_ACTIVE_DEVICE_ID] = next
        } else {
          prefs.remove(KEY_ACTIVE_DEVICE_ID)
        }
      }
    }
  }

  override suspend fun setActiveDeviceId(deviceId: String) {
    context.dataStore.edit { it[KEY_ACTIVE_DEVICE_ID] = deviceId }
  }

  override suspend fun setHapticsEnabled(enabled: Boolean) {
    context.dataStore.edit { it[KEY_HAPTICS] = enabled }
  }

  override suspend fun setBackgroundServiceEnabled(enabled: Boolean) {
    context.dataStore.edit { it[KEY_BG_SERVICE] = enabled }
  }

  override suspend fun setInterceptSystemBack(enabled: Boolean) {
    context.dataStore.edit { it[KEY_INTERCEPT_BACK] = enabled }
  }

  companion object {
    private val KEY_DEVICES_ENC = stringPreferencesKey("devices_enc_v1")
    private val KEY_ACTIVE_DEVICE_ID = stringPreferencesKey("active_device_id")
    private val KEY_HAPTICS = booleanPreferencesKey("haptics_enabled")
    private val KEY_BG_SERVICE = booleanPreferencesKey("bg_service_enabled")
    private val KEY_INTERCEPT_BACK = booleanPreferencesKey("intercept_system_back")
  }
}

private object CryptoBox {
  private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
  private const val KEY_ALIAS = "dev.sargunv.atvremote.creds.v1"
  private const val TRANSFORMATION = "AES/GCM/NoPadding"
  private const val GCM_TAG_BITS = 128

  private fun getOrCreateKey(): SecretKey {
    val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
    val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    if (existing != null) return existing

    val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
    val spec =
      KeyGenParameterSpec.Builder(
          KEY_ALIAS,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()
    keyGenerator.init(spec)
    return keyGenerator.generateKey()
  }

  fun encrypt(plaintext: String): String {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
    val iv = cipher.iv
    val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
    val combined = ByteArray(1 + iv.size + ciphertext.size)
    combined[0] = iv.size.toByte()
    System.arraycopy(iv, 0, combined, 1, iv.size)
    System.arraycopy(ciphertext, 0, combined, 1 + iv.size, ciphertext.size)
    return Base64.encodeToString(combined, Base64.NO_WRAP)
  }

  fun decrypt(encoded: String): String {
    val combined = Base64.decode(encoded, Base64.NO_WRAP)
    val ivLen = combined[0].toInt() and 0xFF
    val iv = combined.copyOfRange(1, 1 + ivLen)
    val ciphertext = combined.copyOfRange(1 + ivLen, combined.size)
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
    return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
  }
}
