package dev.sargunv.atvremote.ui.components

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color as AndroidColor
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.View
import android.view.ViewStructure
import android.view.autofill.AutofillManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.sargunv.atvremote.data.TextInputSession
import dev.sargunv.atvremote.data.TvKeyboardType
import dev.sargunv.atvremote.data.TvReturnKeyType

/**
 * Native Android [EditText] wired for Android Autofill (Proton Pass, Bitwarden, 1Password, GPM):
 * advertises exact [autofillHints] from tvOS `RTIDocumentTraits` and populates
 * [ViewStructure.setWebDomain] when tvOS reports `associatedDomains`.
 */
private class TvAutofillEditText(context: Context) : EditText(context) {
  var webDomainHint: String? = null

  override fun onProvideAutofillStructure(structure: ViewStructure, flags: Int) {
    super.onProvideAutofillStructure(structure, flags)
    webDomainHint
      ?.takeIf { it.isNotBlank() }
      ?.let { domain ->
        val normalized = if (domain.contains("://")) domain else "https://$domain"
        structure.setWebDomain(normalized)
      }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TvKeyboardBottomSheet(
  session: TextInputSession?,
  onDismiss: () -> Unit,
  onInsertText: (String) -> Unit,
  onDeleteBackward: (Int) -> Unit,
  onSetText: (String) -> Unit,
  onClearText: () -> Unit,
  onSubmit: () -> Unit,
) {
  val sheetState =
    rememberBottomSheetState(
      initialValue = SheetValue.Hidden,
      enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
  var fieldFocused by remember { mutableStateOf(false) }
  val isWindowFocused = LocalWindowInfo.current.isWindowFocused

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    modifier = Modifier.statusBarsPadding(),
    contentWindowInsets = {
      if (fieldFocused && isWindowFocused) {
        WindowInsets.navigationBars.union(WindowInsets.ime)
      } else {
        WindowInsets.navigationBars
      }
    },
  ) {
    // ModalBottomSheet applies navigationBars + focus-gated IME insets via contentWindowInsets.
    TvKeyboardContent(
      session = session,
      onInsertText = onInsertText,
      onDeleteBackward = onDeleteBackward,
      onSetText = onSetText,
      onClearText = onClearText,
      onSubmit = onSubmit,
      onFocusChanged = { fieldFocused = it },
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp),
    )
  }
}

@Composable
fun TvKeyboardContent(
  session: TextInputSession?,
  onInsertText: (String) -> Unit,
  onDeleteBackward: (Int) -> Unit,
  onSetText: (String) -> Unit,
  onClearText: () -> Unit,
  onSubmit: () -> Unit,
  onClose: (() -> Unit)? = null,
  onFocusChanged: ((Boolean) -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val onSurfaceArgb = MaterialTheme.colorScheme.onSurface.toArgb()
  val hintArgb = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f).toArgb()

  var passwordVisible by remember(session?.sessionUuidHex) { mutableStateOf(false) }
  var editTextRef by remember { mutableStateOf<TvAutofillEditText?>(null) }
  var lastSyncedText by remember(session?.sessionUuidHex) { mutableStateOf(session?.text ?: "") }
  var suppressWatcher by remember { mutableStateOf(false) }
  // Latch secure state across session -> null transition so passwords never flash unmasked on
  // dismiss.
  var latchedSecure by remember { mutableStateOf(session?.isSecure == true) }
  if (session != null) {
    latchedSecure = session.isSecure
  }

  DisposableEffect(Unit) {
    onDispose {
      editTextRef?.let { et ->
        suppressWatcher = true
        et.setText("")
        suppressWatcher = false
      }
    }
  }

  val isSecure = if (session != null) session.isSecure else latchedSecure
  val fieldLabel =
    when {
      !session?.prompt.isNullOrBlank() -> session.prompt
      !session?.title.isNullOrBlank() -> session.title
      isSecure -> "Password"
      session?.textContentType == "username" -> "Username"
      session?.textContentType == "email-address" -> "Email"
      session?.textContentType == "one-time-code" -> "Verification code"
      session != null -> "Apple TV Keyboard"
      else -> "Select a text field on Apple TV"
    }

  Column(
    modifier = modifier,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Header + tvOS app / domain context for fast Proton Pass lookup.
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = fieldLabel,
          style = MaterialTheme.typography.titleMedium,
        )
        val contextLine =
          listOfNotNull(
              session?.appName ?: session?.bundleId,
              session?.primaryDomain,
            )
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" · ")
        if (contextLine.isNotEmpty()) {
          Text(
            text = contextLine,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
          )
        }
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        if (isSecure) {
          AssistChip(
            onClick = {},
            label = { Text("Secure") },
            leadingIcon = {
              Icon(Icons.Rounded.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
            },
          )
        }
        if (onClose != null) {
          IconButton(
            onClick = {
              editTextRef?.let { et ->
                val imm = context.getSystemService(InputMethodManager::class.java)
                imm?.hideSoftInputFromWindow(et.windowToken, 0)
                et.clearFocus()
              }
              onClose()
            },
          ) {
            Icon(Icons.Rounded.Close, contentDescription = "Close keyboard")
          }
        }
      }
    }

    // Real Android EditText so IME inline Autofill (Proton Pass) works seamlessly.
    Surface(
      shape = RoundedCornerShape(20.dp),
      color = MaterialTheme.colorScheme.surfaceContainerHighest,
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
          Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
      ) {
        AndroidView(
          factory = { ctx ->
            TvAutofillEditText(ctx).apply {
              background = null
              setTextColor(onSurfaceArgb)
              setHintTextColor(hintArgb)
              setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
              isSingleLine = true
              importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
              setBackgroundColor(AndroidColor.TRANSPARENT)
              setPadding(0, 18, 0, 18)

              addTextChangedListener(
                object : TextWatcher {
                  override fun beforeTextChanged(
                    s: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int,
                  ) = Unit

                  override fun onTextChanged(
                    s: CharSequence?,
                    start: Int,
                    before: Int,
                    count: Int,
                  ) = Unit

                  override fun afterTextChanged(editable: Editable?) {
                    if (suppressWatcher) return
                    val next = editable?.toString().orEmpty()
                    val prev = lastSyncedText
                    if (next == prev) return
                    lastSyncedText = next

                    when {
                      next.isEmpty() -> onClearText()
                      next.startsWith(prev) -> onInsertText(next.substring(prev.length))
                      prev.startsWith(next) -> onDeleteBackward(prev.length - next.length)
                      else -> onSetText(next)
                    }
                  }
                },
              )

              setOnEditorActionListener { _, actionId, _ ->
                if (
                  actionId == EditorInfo.IME_ACTION_DONE ||
                    actionId == EditorInfo.IME_ACTION_GO ||
                    actionId == EditorInfo.IME_ACTION_SEARCH ||
                    actionId == EditorInfo.IME_ACTION_SEND ||
                    actionId == EditorInfo.IME_ACTION_NEXT
                ) {
                  onSubmit()
                  true
                } else {
                  false
                }
              }

              setOnFocusChangeListener { _, hasFocus -> onFocusChanged?.invoke(hasFocus) }

              editTextRef = this
              post {
                requestFocus()
                val imm = ctx.getSystemService(InputMethodManager::class.java)
                imm?.showSoftInput(this, 0)
              }
            }
          },
          update = { view ->
            view.setTextColor(onSurfaceArgb)
            view.setHintTextColor(hintArgb)
            view.hint =
              if (session != null) "Type or autofill to Apple TV…"
              else "Waiting for Apple TV text field…"
            view.webDomainHint = session?.primaryDomain

            val hints = mapAutofillHints(session)
            if (hints.isNotEmpty()) {
              view.setAutofillHints(*hints.toTypedArray())
            } else {
              view.setAutofillHints(View.AUTOFILL_HINT_USERNAME)
            }

            // Clear immediately when tvOS ends the session BEFORE updating inputType so passwords
            // never flash unmasked on screen.
            val remoteText = session?.text.orEmpty()
            if (session == null) {
              if (view.text.isNotEmpty()) {
                suppressWatcher = true
                lastSyncedText = ""
                view.setText("")
                suppressWatcher = false
              }
            } else {
              val desiredInputType = mapInputType(session, passwordVisible)
              if (view.inputType != desiredInputType) {
                val sel = view.selectionEnd
                view.inputType = desiredInputType
                if (sel in 0..view.text.length) view.setSelection(sel)
              }

              view.imeOptions =
                mapImeAction(session.returnKeyType) or EditorInfo.IME_FLAG_NO_EXTRACT_UI

              // Sync remote updates from Apple TV without fighting the user's cursor.
              if (remoteText != lastSyncedText && remoteText != view.text.toString()) {
                suppressWatcher = true
                lastSyncedText = remoteText
                view.setText(remoteText)
                view.setSelection(remoteText.length)
                suppressWatcher = false
              }
            }
          },
          modifier = Modifier.weight(1f),
        )

        if (isSecure) {
          IconButton(onClick = { passwordVisible = !passwordVisible }) {
            Icon(
              imageVector =
                if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
              contentDescription = if (passwordVisible) "Hide password" else "Show password",
            )
          }
        }

        IconButton(
          onClick = {
            editTextRef?.let { et ->
              suppressWatcher = true
              et.setText("")
              lastSyncedText = ""
              suppressWatcher = false
            }
            onClearText()
          },
        ) {
          Icon(Icons.Rounded.Clear, contentDescription = "Clear text")
        }
      }
    }

    // Quick actions: Autofill (Proton Pass), Paste, Backspace, and Done/Submit on one clean row.
    Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.fillMaxWidth(),
    ) {
      FilledTonalButton(
        onClick = {
          val et = editTextRef ?: return@FilledTonalButton
          et.requestFocus()
          val afm = context.getSystemService(AutofillManager::class.java)
          afm?.requestAutofill(et)
        },
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
      ) {
        Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Autofill")
      }

      FilledTonalIconButton(
        onClick = {
          val cm = context.getSystemService(ClipboardManager::class.java)
          val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
          if (!clip.isNullOrEmpty()) {
            editTextRef?.let { et ->
              val updated = et.text.toString() + clip
              suppressWatcher = true
              et.setText(updated)
              et.setSelection(updated.length)
              lastSyncedText = updated
              suppressWatcher = false
            }
            onInsertText(clip)
          }
        },
      ) {
        Icon(
          Icons.Rounded.ContentPaste,
          contentDescription = "Paste from clipboard",
          modifier = Modifier.size(20.dp),
        )
      }

      FilledTonalIconButton(
        onClick = {
          editTextRef?.let { et ->
            val current = et.text.toString()
            if (current.isNotEmpty()) {
              val next = current.dropLast(1)
              suppressWatcher = true
              et.setText(next)
              et.setSelection(next.length)
              lastSyncedText = next
              suppressWatcher = false
            }
          }
          onDeleteBackward(1)
        },
      ) {
        Icon(
          Icons.AutoMirrored.Rounded.Backspace,
          contentDescription = "Backspace",
          modifier = Modifier.size(20.dp),
        )
      }

      Spacer(Modifier.weight(1f))

      Button(
        onClick = onSubmit,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
      ) {
        Icon(
          Icons.AutoMirrored.Rounded.Send,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(returnActionLabel(session?.returnKeyType))
      }
    }

    Spacer(Modifier.height(2.dp))
  }
}

private fun mapAutofillHints(session: TextInputSession?): List<String> {
  if (session == null) return emptyList()
  val contentType = session.textContentType?.lowercase()
  return buildList {
    when (contentType) {
      "username" -> add(View.AUTOFILL_HINT_USERNAME)
      "password" -> add(View.AUTOFILL_HINT_PASSWORD)
      "new-password" -> add(View.AUTOFILL_HINT_PASSWORD)
      "email-address" -> add(View.AUTOFILL_HINT_EMAIL_ADDRESS)
      "one-time-code" -> add("smsOTPCode")
      "name" -> add(View.AUTOFILL_HINT_NAME)
      "telephone-number" -> add(View.AUTOFILL_HINT_PHONE)
      "postal-code" -> add(View.AUTOFILL_HINT_POSTAL_CODE)
      "credit-card-number" -> add(View.AUTOFILL_HINT_CREDIT_CARD_NUMBER)
    }
    if (session.isSecure && View.AUTOFILL_HINT_PASSWORD !in this) {
      add(View.AUTOFILL_HINT_PASSWORD)
    }
    if (isEmpty() && session.keyboardType == TvKeyboardType.EmailAddress) {
      add(View.AUTOFILL_HINT_EMAIL_ADDRESS)
    }
  }
}

private fun mapInputType(session: TextInputSession?, passwordVisible: Boolean): Int {
  if (session == null) return InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
  if (session.isSecure) {
    return InputType.TYPE_CLASS_TEXT or
      if (passwordVisible) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
      else InputType.TYPE_TEXT_VARIATION_PASSWORD
  }
  return when (session.keyboardType) {
    TvKeyboardType.EmailAddress ->
      InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
    TvKeyboardType.Url,
    TvKeyboardType.WebSearch -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
    TvKeyboardType.NumberPad,
    TvKeyboardType.AsciiCapableNumberPad -> InputType.TYPE_CLASS_NUMBER
    TvKeyboardType.DecimalPad -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
    TvKeyboardType.PhonePad -> InputType.TYPE_CLASS_PHONE
    else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
  }
}

private fun mapImeAction(returnKeyType: TvReturnKeyType?): Int =
  when (returnKeyType) {
    TvReturnKeyType.Go -> EditorInfo.IME_ACTION_GO
    TvReturnKeyType.Search,
    TvReturnKeyType.Google,
    TvReturnKeyType.Yahoo -> EditorInfo.IME_ACTION_SEARCH
    TvReturnKeyType.Send -> EditorInfo.IME_ACTION_SEND
    TvReturnKeyType.Next,
    TvReturnKeyType.Continue -> EditorInfo.IME_ACTION_NEXT
    else -> EditorInfo.IME_ACTION_DONE
  }

private fun returnActionLabel(returnKeyType: TvReturnKeyType?): String =
  when (returnKeyType) {
    TvReturnKeyType.Go -> "Go"
    TvReturnKeyType.Search,
    TvReturnKeyType.Google,
    TvReturnKeyType.Yahoo -> "Search"
    TvReturnKeyType.Send -> "Send"
    TvReturnKeyType.Next -> "Next"
    TvReturnKeyType.Continue -> "Continue"
    TvReturnKeyType.Join -> "Join"
    else -> "Done"
  }
