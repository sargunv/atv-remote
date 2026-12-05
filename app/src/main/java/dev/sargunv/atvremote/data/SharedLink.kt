package dev.sargunv.atvremote.data

private val URL_REGEX = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
private const val TRAILING_PUNCTUATION = ".,;:!?)]}>'\"”’»"

/**
 * Pull the first web link out of text shared via `ACTION_SEND`. Apps often wrap the link in prose
 * ("Check this out: https://… via @app"), so the whole text can't be sent as-is.
 */
fun extractSharedUrl(text: CharSequence?): String? {
  if (text.isNullOrBlank()) return null
  val match = URL_REGEX.find(text) ?: return null
  return match.value.trimEnd { it in TRAILING_PUNCTUATION }.takeIf { it.contains("://") }
}
