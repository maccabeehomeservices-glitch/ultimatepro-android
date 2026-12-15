package com.ultimatepro.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

// Voice to estimate / invoice (David 2026-12-14). The phone's own speech to text writes the words;
// "Make lines" sends them to POST /ai/voice-lines, which matches the company price book and returns
// a DRAFT (lines, tax on/off, notes, this month's allowance). Nothing is saved here: the screen adds
// the lines and the person reviews and saves. Ailot feature with a free monthly allowance.
// Same flow as web VoiceLinesDialog.jsx / lib/voiceLines.js.

data class VoiceLine(
    val name: String, val description: String?, val sku: String?, val imageUrl: String?,
    val quantity: Double, val unitPrice: Double?, val itemType: String, val taxable: Boolean,
    val pricebookId: String?, val priceOverridden: Boolean, val check: Boolean, val percent: Double?,
)
data class VoiceUsage(val used: Int, val free: Int, val remaining: Int, val addon: Boolean)
data class VoiceDraft(val lines: List<VoiceLine>, val tax: String?, val notes: String?)

/** Goods to add, priced discounts, and discounts that still need an amount (name, percent). */
data class VoicePlan(val goods: List<VoiceLine>, val discounts: List<VoiceLine>, val ask: List<Pair<String, Double?>>)

private fun num(v: Any?): Double? = (v as? Number)?.toDouble() ?: v?.toString()?.toDoubleOrNull()

fun parseVoiceUsage(m: Any?): VoiceUsage? {
    val u = m as? Map<*, *> ?: return null
    return VoiceUsage(num(u["used"])?.toInt() ?: 0, num(u["free"])?.toInt() ?: 0, num(u["remaining"])?.toInt() ?: 0, u["addon"] == true)
}

fun parseVoiceDraft(m: Map<String, Any?>): VoiceDraft {
    val lines = (m["lines"] as? List<*>).orEmpty().mapNotNull { x ->
        val l = x as? Map<*, *> ?: return@mapNotNull null
        VoiceLine(
            name = l["name"]?.toString().orEmpty(), description = l["description"]?.toString(), sku = l["sku"]?.toString(),
            imageUrl = l["image_url"]?.toString(), quantity = num(l["quantity"]) ?: 1.0, unitPrice = num(l["unit_price"]),
            itemType = l["item_type"]?.toString() ?: "labor", taxable = l["taxable"] == true,
            pricebookId = l["pricebook_id"]?.toString(), priceOverridden = l["price_overridden"] == true,
            check = l["check"] == true, percent = num(l["discount_percent"]),
        )
    }
    val tax = m["tax"]?.toString()?.takeIf { it == "on" || it == "off" }
    return VoiceDraft(lines, tax, m["notes"]?.toString()?.trim()?.takeIf { it.isNotBlank() })
}

/**
 * A percent discount becomes dollars against ALL labor + materials (what is already there plus the
 * new lines), like the Add Discount dialog. If any of those still needs a price, or a discount has
 * no amount, it goes back in [VoicePlan.ask] so the screen asks for it.
 */
fun planVoice(existingGoodsTotal: Double, existingAllPriced: Boolean, lines: List<VoiceLine>): VoicePlan {
    val goods = lines.filter { it.itemType != "discount" }
    val allPriced = existingAllPriced && goods.all { it.unitPrice != null }
    val base = existingGoodsTotal + goods.sumOf { (it.unitPrice ?: 0.0) * it.quantity }
    val discounts = mutableListOf<VoiceLine>(); val ask = mutableListOf<Pair<String, Double?>>()
    for (d in lines.filter { it.itemType == "discount" }) {
        val bare = d.name.replace(Regex("""\s*\(?\d+(\.\d+)?\s*%\)?\s*$"""), "").trim().ifBlank { "Discount" }
        when {
            d.percent != null && allPriced && base > 0 -> {
                val dollars = Math.round(base * d.percent * 100.0 / 100.0) / 100.0
                val pctText = d.percent.toBigDecimal().stripTrailingZeros().toPlainString()
                discounts += d.copy(name = "$bare ($pctText%)", quantity = 1.0, unitPrice = dollars, check = false)
            }
            d.percent == null && !d.check && d.unitPrice != null -> discounts += d.copy(quantity = 1.0)
            else -> ask += bare to d.percent
        }
    }
    return VoicePlan(goods, discounts, ask)
}

data class VoiceUiState(val busy: Boolean = false, val error: String? = null, val usage: VoiceUsage? = null)

@HiltViewModel
class VoiceLinesViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _s = MutableStateFlow(VoiceUiState()); val state = _s.asStateFlow()
    fun loadUsage() = viewModelScope.launch {
        when (val r = repo.aiUsage()) { is Result.Success -> _s.value = _s.value.copy(usage = parseVoiceUsage(r.data["voice_estimate"])); else -> {} }
    }
    fun reset() { _s.value = _s.value.copy(busy = false, error = null) }
    fun makeLines(text: String, docType: String, onDraft: (VoiceDraft) -> Unit) = viewModelScope.launch {
        _s.value = _s.value.copy(busy = true, error = null)
        when (val r = repo.voiceLines(text, docType)) {
            is Result.Success -> {
                _s.value = _s.value.copy(busy = false, usage = parseVoiceUsage(r.data["usage"]) ?: _s.value.usage)
                @Suppress("UNCHECKED_CAST") onDraft(parseVoiceDraft(r.data as Map<String, Any?>))
            }
            is Result.Error -> _s.value = _s.value.copy(busy = false, error = r.message.ifBlank { "Could not make the lines. Please try again." })
        }
    }
}

@Composable
fun VoiceLinesDialog(docType: String, onDismiss: () -> Unit, onDraft: (VoiceDraft) -> Unit, vm: VoiceLinesViewModel = hiltViewModel()) {
    val st by vm.state.collectAsState()
    var text by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.reset(); vm.loadUsage() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Speak the Items") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MicButton(onText = { spoken -> text = if (text.isBlank()) spoken else "${text.trim()} $spoken" },
                        prompt = "Speak the items", longPause = true, autoStart = true, continuous = true)
                    Spacer(Modifier.width(10.dp))
                    Text("Say each item, how many, and a price if it is different. Also a discount, \"add tax\" or \"no tax\", and notes.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                    placeholder = { Text("Your words show here. You can fix them before Make lines.") })
                st.usage?.let { u ->
                    Text(if (u.addon) "Voice add-on is on" else "${u.remaining} of ${u.free} free voice ${if (docType == "invoice") "invoices" else "estimates"} left this month",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                st.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { AppButton(onClick = { text.trim().takeIf { it.isNotBlank() }?.let { vm.makeLines(it, docType, onDraft) } },
            enabled = text.isNotBlank() && !st.busy, loading = st.busy, label = "Make lines") },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** The orange "Check this" chip on a spoken line that needs a price. */
@Composable
fun CheckThisChip() {
    Text("Check this", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
        color = androidx.compose.ui.graphics.Color(0xFFC2410C),
        modifier = Modifier.background(androidx.compose.ui.graphics.Color(0xFFFFEDD5), RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 2.dp))
}

/** Ailot card: this month's free voice allowance (read only; the add-on is switched on by UltimatePro). */
@Composable
fun VoiceUsageCard(vm: VoiceLinesViewModel = hiltViewModel()) {
    val st by vm.state.collectAsState()
    LaunchedEffect(Unit) { vm.loadUsage() }
    val u = st.usage ?: return
    CRMCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Mic, null, tint = AppColors.Blue, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
            Text("Voice estimates", fontWeight = FontWeight.SemiBold)
        }
        Text("Speak the items on an estimate or invoice and Ailot fills the lines from your price book.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Text("${u.used} of ${u.free} free used this month, ${u.remaining} left")
        LinearProgressIndicator(progress = { if (u.free > 0) (u.used.toFloat() / u.free).coerceIn(0f, 1f) else 1f },
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
        Text(if (u.addon) "Voice add-on is on: no monthly limit." else "When the free ones are used, voice items stop until next month unless the voice add-on is on.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
