package com.ultimatepro.ui.common

import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// David's 80 + 81 (2026-12-13). Same behaviour as web (MicButton.jsx, SaveToast.jsx, AutoSaveField.jsx):
//  - 80: a mic on every notes field; the phone's own speech recognition (no per-use cost). Spoken
//        text goes at the TOP of what is already there; nothing is ever erased.
//  - 81a/b/c: a field saves when you leave it (not while typing), also when leaving the screen,
//        pressing Back or the app going to the background; a small toast at the TOP says
//        "Field saved: value" (long text cut with ...) and fades; on failure a red toast and
//        the field goes back to its old value.

fun addOnTop(existing: String?, spoken: String?): String {
    val t = spoken?.trim().orEmpty()
    if (t.isEmpty()) return existing.orEmpty()
    return if (!existing.isNullOrBlank()) "$t\n$existing" else t
}

data class SaveToast(val id: Long, val ok: Boolean, val text: String)

/** App-wide top toasts. Shown by [SaveToastOverlay] (placed once at the app root). */
object SaveToasts {
    private val _items = MutableStateFlow<List<SaveToast>>(emptyList())
    val items = _items.asStateFlow()
    private fun cut(v: String?, n: Int = 40): String {
        val s = v.orEmpty().replace(Regex("\\s+"), " ").trim()
        return if (s.length > n) s.take(n - 1) + "..." else s
    }
    fun show(ok: Boolean, field: String, value: String? = null) {
        val text = if (ok) "$field saved" + (if (!value.isNullOrBlank()) ": ${cut(value)}" else "") else "$field not saved"
        val t = SaveToast(System.nanoTime(), ok, text)
        _items.value = (_items.value.takeLast(2) + t)
    }
    fun drop(id: Long) { _items.value = _items.value.filterNot { it.id == id } }
}

@Composable
fun SaveToastOverlay(modifier: Modifier = Modifier) {
    val items by SaveToasts.items.collectAsState()
    Column(modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { t ->
            LaunchedEffect(t.id) { delay(2600); SaveToasts.drop(t.id) }
            AnimatedVisibility(visible = true, enter = fadeIn(), exit = fadeOut()) {
                Surface(shape = RoundedCornerShape(12.dp), shadowElevation = 4.dp, color = MaterialTheme.colorScheme.surface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, if (t.ok) AppColors.Green else AppColors.Red)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (t.ok) Icons.Default.Check else Icons.Default.Close, null, tint = if (t.ok) AppColors.Green else AppColors.Red, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(t.text, style = MaterialTheme.typography.bodySmall, color = if (t.ok) MaterialTheme.colorScheme.onSurface else AppColors.Red)
                    }
                }
            }
        }
    }
}

/** True when this phone has a speech recognizer (no recognizer: no mic buttons, same as web). */
@Composable
fun speechAvailable(): Boolean {
    val ctx = LocalContext.current
    return remember { Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(ctx.packageManager) != null }
}

/**
 * Framed mic button: opens the phone's speech recognizer and hands back the words.
 * Voice to job (2026-12-14): [prompt], a longer pause before it stops ([longPause]) and
 * [autoStart] (listen as soon as it shows). The notes mic (80) uses the defaults, unchanged.
 */
@Composable
fun MicButton(onText: (String) -> Unit, modifier: Modifier = Modifier, prompt: String = "Speak your note",
              longPause: Boolean = false, autoStart: Boolean = false) {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val words = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!words.isNullOrBlank()) onText(words.trim())
    }
    val intent = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
            if (longPause) {
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
            }
        }
    }
    // No speech recognizer on this device: no button (same as web).
    if (!speechAvailable()) return
    LaunchedEffect(Unit) { if (autoStart) runCatching { launcher.launch(intent) } }
    AppButton(onClick = { runCatching { launcher.launch(intent) } }, label = "", leadingIcon = Icons.Default.Mic, modifier = modifier)
}

/**
 * Voice to job (2026-12-14): speak the job; the words go through the same Paste Ticket route and
 * open the same pre-filled job form and customer choice. Free (phone speech to text + the
 * existing Paste Ticket). The words can be fixed or added to before Fill Job.
 */
@Composable
fun VoiceJobDialog(onDismiss: () -> Unit, onFill: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Speak the Job") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MicButton(onText = { spoken -> text = if (text.isBlank()) spoken else "${text.trim()} $spoken" },
                        prompt = "Speak the job", longPause = true, autoStart = true)
                    Spacer(Modifier.width(10.dp))
                    Text("Say the customer, address, phone, the job, notes and the appointment. Tap the mic to add more.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                    placeholder = { Text("Your words show here. You can fix them before Fill Job.") })
            }
        },
        confirmButton = { AppButton(onClick = { text.trim().takeIf { it.isNotBlank() }?.let(onFill) }, enabled = text.isNotBlank(), label = "Fill Job") },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/**
 * Edit in place: saves on focus loss, on leaving the screen / Back / app to background; top toast;
 * rolls back on failure. [onSave] returns true when the server accepted it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoSaveField(
    label: String,
    value: String,
    onSave: suspend (String) -> Boolean,
    modifier: Modifier = Modifier,
    toastLabel: String = label,
    multiline: Boolean = false,
    mic: Boolean = false,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    placeholder: String = "",
    display: (String) -> String = { it },
) {
    val scope = rememberCoroutineScope()
    var text by remember(value) { mutableStateOf(value) }
    var saved by remember(value) { mutableStateOf(value) }
    val latest by rememberUpdatedState(text)
    val savedNow by rememberUpdatedState(saved)

    fun commit(next: String = latest) {
        if (next == savedNow) return
        val before = savedNow
        saved = next   // optimistic: no double save while the request runs
        scope.launch {
            val ok = runCatching { onSave(next) }.getOrDefault(false)
            if (ok) SaveToasts.show(true, toastLabel, display(next))
            else { saved = before; text = before; SaveToasts.show(false, toastLabel) }
        }
    }

    // Compose keeps focus after the keyboard closes; closing it (Back) or Done ends the edit, which saves.
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible
    LaunchedEffect(imeVisible) { if (!imeVisible && focused) focusManager.clearFocus() }

    // 81c: background / leaving the screen saves what was typed.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) commit() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs); commit() }
    }

    Row(modifier, verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = if (label.isNotBlank()) ({ Text(label) }) else null,
            placeholder = if (placeholder.isNotBlank()) ({ Text(placeholder, color = MaterialTheme.colorScheme.onSurfaceVariant) }) else null,
            enabled = enabled,
            singleLine = !multiline,
            minLines = if (multiline) 3 else 1,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = if (multiline) androidx.compose.ui.text.input.ImeAction.Default else androidx.compose.ui.text.input.ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { focusManager.clearFocus() }),
            colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = MaterialTheme.colorScheme.outline),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.weight(1f).onFocusChanged { st -> if (focused && !st.isFocused) commit(); focused = st.isFocused },
        )
        if (mic && enabled) MicButton(onText = { spoken -> val next = addOnTop(latest, spoken); text = next; commit(next) })
    }
}

/** 81f: warn before leaving a screen with unsaved changes (Back). */
@Composable
fun UnsavedChangesGuard(dirty: Boolean, onLeave: () -> Unit) {
    var ask by remember { mutableStateOf(false) }
    BackHandler(enabled = dirty) { ask = true }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Leave without saving?") },
        text = { Text("You have changes that are not saved.") },
        confirmButton = { AppButton(onClick = { ask = false; onLeave() }, label = "Leave", labelColor = AppColors.Red) },
        dismissButton = { AppButton(onClick = { ask = false }, label = "Stay") },
    )
}

@Suppress("unused") private val keepColor = Color.Unspecified
