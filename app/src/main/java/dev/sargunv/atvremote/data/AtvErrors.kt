package dev.sargunv.atvremote.data

import uniffi.atv_ffi.AtvException

// User-facing text for failures from the native bridge. `AtvException.message` is the raw
// `ratv` detail (protocol jargon, LAN addresses), so it belongs in logs, never in the UI.

private const val SAME_NETWORK_HINT =
  "Make sure it's on and connected to the same Wi-Fi network as this phone."

/** Message for a failure while connecting to, or talking with, a paired Apple TV. */
fun Throwable.connectionErrorMessage(): String =
  when (this) {
    is AtvException.AuthenticationFailed ->
      "Apple TV no longer recognizes this phone. Pair it again from the device menu."
    else -> commonMessage() ?: "Couldn't connect to Apple TV."
  }

/** Message for a failure during pairing; [fallback] covers errors with no better explanation. */
fun Throwable.pairingErrorMessage(fallback: String): String =
  when (this) {
    is AtvException.AuthenticationFailed ->
      "Incorrect PIN. Check the code on your TV and try again."
    else -> commonMessage() ?: fallback
  }

private fun Throwable.commonMessage(): String? =
  when (this) {
    is AtvException.Timeout -> "Apple TV isn't responding. $SAME_NETWORK_HINT"
    is AtvException.Unreachable -> "Can't reach Apple TV. $SAME_NETWORK_HINT"
    is AtvException.ConnectionLost -> "Lost connection to Apple TV."
    is AtvException.Busy ->
      "Apple TV is busy or has had too many pairing attempts. Wait a minute and try again."
    else -> null
  }

const val APPLE_TV_NOT_FOUND_MESSAGE = "Can't find Apple TV on this network. $SAME_NETWORK_HINT"
