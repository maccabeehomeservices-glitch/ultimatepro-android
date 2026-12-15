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
import androidx.compose.material.icons.filled.Stop
import androidx.compose.foundation.background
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
    return remember { android.speech.SpeechRecognizer.isRecognitionAvailable(ctx) }
}

/**
 * Framed mic button: opens the phone's speech recognizer and hands back the words.
 * Voice to job (2026-12-14): [prompt], a longer pause before it stops ([longPause]) and
 * [autoStart] (listen as soon as it shows). The notes mic (80) uses the defaults, unchanged.
 */
@Composable
fun MicButton(onText: (String) -> Unit, modifier: Modifier = Modifier, prompt: String = "Speak your note",
              longPause: Boolean = false, autoStart: Boolean = false, continuous: Boolean = false) {
    // continuous = Speak Job / voice items (same as web): each finished sentence goes in as it is heard.
    // Otherwise (notes, message box) everything said goes in as one piece when he taps stop.
    // David's 106: no Google dialog. The phone's speech service listens in the background
    // (SpeechRecognizer) and our own small bar shows it is listening; tap the mic or the bar to stop.
    val ctx = LocalContext.current
    if (!speechAvailable()) return
    var listening by remember { mutableStateOf(false) }
    var partial by remember { mutableStateOf("") }
    var level by remember { mutableStateOf(0f) }
    // David's mic fix (2026-12-15): one tap = one recording. The phone's recognizer ends at every
    // pause, so while our bar is up we start it again at once and keep what was heard; everything
    // goes into the field as ONE piece when he taps stop (so a note "on top" reads in order).
    var wanted by remember { mutableStateOf(false) }
    var heard by remember { mutableStateOf("") }
    var quietTries by remember { mutableStateOf(0) }
    val sendText by rememberUpdatedState(onText)
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val recognizer = remember { android.speech.SpeechRecognizer.createSpeechRecognizer(ctx) }
    val intent = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.packageName)
            if (longPause) {
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 4000)
            }
        }
    }
    fun listenAgain() {
        partial = ""; level = 0f
        runCatching { recognizer.cancel(); recognizer.startListening(intent); listening = true }
            .onFailure { listening = false; wanted = false }
    }
    fun finish() {
        listening = false; wanted = false; partial = ""; quietTries = 0
        val all = heard.trim(); heard = ""
        if (all.isNotBlank()) sendText(all)
    }
    DisposableEffect(recognizer) {
        recognizer.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) {}
            override fun onBeginningOfSpeech() { quietTries = 0 }
            override fun onRmsChanged(rmsdB: Float) { level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                val quiet = error == android.speech.SpeechRecognizer.ERROR_NO_MATCH || error == android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                // A pause: keep going (about a minute of silence ends it so the mic is never left on).
                if (wanted && quiet && quietTries < 8) { quietTries++; partial = ""; main.postDelayed({ if (wanted) listenAgain() }, 150); return }
                if (quiet && heard.isBlank())
                    android.widget.Toast.makeText(ctx, "Didn't catch that. Tap the mic and try again.", android.widget.Toast.LENGTH_SHORT).show()
                else if (error == android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
                    android.widget.Toast.makeText(ctx, "Allow the microphone to speak.", android.widget.Toast.LENGTH_SHORT).show()
                finish()
            }
            override fun onResults(results: android.os.Bundle?) {
                val words = results?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                if (!words.isNullOrBlank()) { if (continuous) sendText(words) else heard = if (heard.isBlank()) words else "${heard.trim()} $words" }
                partial = ""
                if (wanted) main.postDelayed({ if (wanted) listenAgain() }, 150) else finish()
            }
            override fun onPartialResults(partialResults: android.os.Bundle?) {
                partialResults?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { if (it.isNotBlank()) partial = it }
            }
            override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
        })
        onDispose {
            // Leaving the screen while listening keeps what was already heard.
            wanted = false; main.removeCallbacksAndMessages(null)
            val all = heard.trim(); heard = ""
            if (all.isNotBlank()) sendText(all)
            runCatching { recognizer.destroy() }
        }
    }
    fun begin() { heard = ""; quietTries = 0; wanted = true; listenAgain() }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) begin() else android.widget.Toast.makeText(ctx, "Allow the microphone to speak.", android.widget.Toast.LENGTH_SHORT).show()
    }
    fun tap() {
        if (wanted || listening) {
            // Stop: the recognizer hands over its last words (onResults), then finish() puts it all in.
            wanted = false; main.removeCallbacksAndMessages(null)
            if (listening) runCatching { recognizer.stopListening() } else finish()
            return
        }
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) begin() else askMic.launch(android.Manifest.permission.RECORD_AUDIO)
    }
    LaunchedEffect(Unit) { if (autoStart) tap() }
    val showBar = wanted || listening
    Box(modifier) {
        AppButton(onClick = { tap() }, label = "", leadingIcon = if (showBar) Icons.Default.Stop else Icons.Default.Mic)
        if (showBar) {
            androidx.compose.ui.window.Popup(popupPositionProvider = remember { MicBarPosition() },
                properties = androidx.compose.ui.window.PopupProperties(focusable = false)) {
                ListeningBar(partial = listOf(heard, partial).filter { it.isNotBlank() }.joinToString(" ").takeLast(160), level = level, onStop = { tap() })
            }
        }
    }
}

/** Our small "listening" bar: a red dot that grows with the voice, the words so far, tap to stop. */
@Composable
private fun ListeningBar(partial: String, level: Float, onStop: () -> Unit) {
    Surface(
        onClick = onStop,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
        shadowElevation = 6.dp,
        modifier = Modifier.widthIn(max = 280.dp)
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size((10f + 12f * level).dp).background(AppColors.Red.copy(alpha = 0.25f), androidx.compose.foundation.shape.CircleShape))
                Box(Modifier.size(10.dp).background(AppColors.Red, androidx.compose.foundation.shape.CircleShape))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text("Listening, tap to stop", style = MaterialTheme.typography.labelLarge)
                if (partial.isNotBlank()) Text(partial, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            }
        }
    }
}

/** Puts the bar just above the mic (below it when there is no room), kept inside the screen. */
private class MicBarPosition : androidx.compose.ui.window.PopupPositionProvider {
    override fun calculatePosition(anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize,
                                   layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize): androidx.compose.ui.unit.IntOffset {
        val gap = 16
        val edge = 24
        val x = (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(edge, maxOf(edge, windowSize.width - popupContentSize.width - edge))
        val above = anchorBounds.top - popupContentSize.height - gap
        val y = if (above >= 0) above else anchorBounds.bottom + gap
        return androidx.compose.ui.unit.IntOffset(x, y)
    }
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
                        prompt = "Speak the job", longPause = true, autoStart = true, continuous = true)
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
