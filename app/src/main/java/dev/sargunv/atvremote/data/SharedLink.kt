package dev.sargunv.atvremote.data

private val URL_REGEX = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
private const val TRAILING_PUNCTUATION = ".,;:!?}>'\"”’»"

/**
 * Pull the first web link out of text shared via `ACTION_SEND`. Apps often wrap the link in prose
 * ("Check this out: https://… via @app"), so the whole text can't be sent as-is.
 */
fun extractSharedUrl(text: CharSequence?): String? {
  if (text.isNullOrBlank()) return null
  var url = URL_REGEX.find(text)?.value ?: return null
  while (url.isNotEmpty()) {
    val strip =
      when (val last = url.last()) {
        // Keep balanced brackets, as in https://en.wikipedia.org/wiki/Alien_(film).
        ')' -> url.count { it == '(' } < url.count { it == ')' }
        ']' -> url.count { it == '[' } < url.count { it == ']' }
        else -> last in TRAILING_PUNCTUATION
      }
    if (!strip) break
    url = url.dropLast(1)
  }
  return url.takeIf { it.substringAfter("://").firstOrNull()?.isLetterOrDigit() == true }
}
