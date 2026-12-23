package com.ultimatepro.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.domain.model.TextingRegistration
import com.ultimatepro.domain.model.canUi
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.AppSwitch
import com.ultimatepro.ui.common.formatMoney
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

// "Turn on texting" (David 2026-12-18, full plan in MISSION_CONTROL). Carriers require each business to
// register its own brand + campaign before its number can text. One pre-filled screen: review the details,
// tick what you text about, look over your own texting pages, see the cost, Submit. UltimatePro files it
// automatically. Hidden unless the server switch is on. Web mirrors this (pages/settings/TextingRegistration.jsx).

/** Field key, label, keyboard, or a dropdown list key ("business_types" | "industries" | "positions"). */
private data class RegField(val key: String, val label: String, val kb: KeyboardType = KeyboardType.Text, val pick: String? = null)

private val STANDARD_FIELDS = listOf(
    RegField("legal_name", "Legal business name (as on your EIN letter)"),
    RegField("business_type", "Business type", pick = "business_types"),
    RegField("ein", "EIN (9 digits)", KeyboardType.Number),
    RegField("industry", "Industry", pick = "industries"),
    RegField("website", "Business website", KeyboardType.Uri),
    RegField("street", "Business street address"),
    RegField("street2", "Suite / unit (optional)"),
    RegField("city", "City"),
    RegField("state", "State (2 letters)"),
    RegField("zip", "ZIP", KeyboardType.Number),
    RegField("rep_first", "Contact first name"),
    RegField("rep_last", "Contact last name"),
    RegField("rep_title", "Contact job title"),
    RegField("rep_position", "Contact position", pick = "positions"),
    RegField("rep_email", "Contact email", KeyboardType.Email),
    RegField("rep_phone", "Contact phone", KeyboardType.Phone),
)
private val SOLE_FIELDS = listOf(
    RegField("legal_name", "Business name"),
    RegField("rep_first", "Your first name"),
    RegField("rep_last", "Your last name"),
    RegField("street", "Street address"),
    RegField("street2", "Suite / unit (optional)"),
    RegField("city", "City"),
    RegField("state", "State (2 letters)"),
    RegField("zip", "ZIP", KeyboardType.Number),
    RegField("rep_email", "Your email", KeyboardType.Email),
    RegField("owner_mobile", "Your own mobile number (gets a one-time YES text)", KeyboardType.Phone),
)
private val PAGES = listOf("privacy" to "Privacy policy", "terms" to "Terms", "opt_in" to "How customers agree to texts")

/** "PROFESSIONAL_SERVICES" -> "Professional services"; other values unchanged. */
internal fun regOptionLabel(v: String): String =
    if (v.isNotEmpty() && v == v.uppercase() && v.any { it.isLetter() }) v.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() } else v

private fun cents(c: Int) = formatMoney(c / 100.0)

data class TextingRegState(
    val loading: Boolean = true,
    val canEdit: Boolean = false,
    val reg: TextingRegistration = TextingRegistration(),
    val fields: Map<String, String> = emptyMap(),
    val path: String = "standard",
    val useCases: List<String> = emptyList(),
    val pagesOk: Boolean = false,
    val costOk: Boolean = false,
    val busy: Boolean = false,
    val note: String? = null,
    val noteError: Boolean = false,
)

@HiltViewModel
class TextingRegistrationViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _s = MutableStateFlow(TextingRegState())
    val state = _s.asStateFlow()

    init { load() }

    fun load(note: String? = null, noteError: Boolean = false) {
        viewModelScope.launch {
            val canEdit = canUi(repo.getStoredRole(), repo.getStoredPermissions(), "team_settings", "full")
            when (val r = repo.getTextingRegistration()) {
                is Result.Success -> {
                    val d = r.data
                    _s.update { it.copy(
                        loading = false, canEdit = canEdit, reg = d,
                        fields = d.details.mapValues { (_, v) -> v ?: "" },
                        path = d.path, useCases = d.use_cases, pagesOk = d.pages_approved, costOk = d.cost_accepted,
                        busy = false, note = note, noteError = noteError,
                    )}
                }
                is Result.Error -> _s.update { it.copy(loading = false, canEdit = canEdit, busy = false, note = note ?: r.message, noteError = true) }
            }
        }
    }

    fun set(key: String, value: String) = _s.update { it.copy(fields = it.fields + (key to value)) }
    fun setPath(sole: Boolean) = _s.update { it.copy(path = if (sole) "sole_prop" else "standard") }
    fun tickUseCase(key: String, on: Boolean) = _s.update { it.copy(useCases = if (on) (it.useCases + key).distinct() else it.useCases - key) }
    fun setPagesOk(v: Boolean) = _s.update { it.copy(pagesOk = v) }
    fun setCostOk(v: Boolean) = _s.update { it.copy(costOk = v) }

    /** Save; when [send] also Submit. Always reloads from the server after. */
    fun save(send: Boolean) {
        viewModelScope.launch {
            _s.update { it.copy(busy = true, note = null) }
            val st = _s.value
            val list = if (st.path == "sole_prop") SOLE_FIELDS else STANDARD_FIELDS
            val body = list.associate { f -> f.key to (st.fields[f.key] ?: "").trim() }   // blanks sent too, so a field can be cleared
            when (val r = repo.saveTextingRegistration(st.path, body, st.useCases)) {
                is Result.Error -> { load(r.message, true); return@launch }
                is Result.Success -> if (!send) { load("Saved"); return@launch }
            }
            when (val r = repo.submitTextingRegistration(st.pagesOk, st.costOk)) {
                is Result.Success -> load(r.data.message ?: "Sent")
                is Result.Error -> load(r.message, true)
            }
        }
    }

    fun resendOtp() {
        viewModelScope.launch {
            _s.update { it.copy(busy = true) }
            when (val r = repo.resendTextingOtp()) {
                is Result.Success -> load(r.data.message ?: "Sent again")
                is Result.Error -> load(r.message, true)
            }
        }
    }
}

@Composable
private fun Tick(checked: Boolean, enabled: Boolean, tag: String, label: String, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(enabled = enabled) { onChange(!checked) }.testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange, enabled = enabled)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextingRegistrationSection(vm: TextingRegistrationViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    val reg = s.reg
    if (s.loading || !reg.available) return   // switched off on the server until UltimatePro's platform account is approved
    val ctx = LocalContext.current
    val editable = reg.editable ?: true
    val small = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val err = MaterialTheme.colorScheme.error
    val noteText: @Composable () -> Unit = { s.note?.let { Text(it, style = small, color = if (s.noteError) err else AppColors.Green) } }

    Column(Modifier.fillMaxWidth().testTag("texting_registration"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("TURN ON TEXTING", style = MaterialTheme.typography.labelSmall, color = AppColors.Blue, fontWeight = FontWeight.Bold)
        val chipColor = when (reg.status) { "active" -> AppColors.Green; "needs_attention" -> err; else -> muted }
        Text("Texting: ${reg.status_text ?: reg.status}", fontWeight = FontWeight.SemiBold, color = chipColor, modifier = Modifier.testTag("texting_status"))
        if (reg.status == "draft") {
            Text(
                "Carriers require every business to register before its number can send texts. Calls work now. " +
                    "Check your details, then press Submit. UltimatePro files it for you; texting turns on by itself once approved.",
                style = small, color = muted,
            )
        } else {
            reg.steps.forEach { st ->
                val c = when (st.status) { "approved" -> AppColors.Green; "failed" -> err; "action" -> AppColors.Blue; else -> muted }
                Column(Modifier.testTag("texting_step_${st.key}")) {
                    Row { Text("${st.label}: ", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium); Text(st.text, color = c, style = MaterialTheme.typography.bodyMedium) }
                    st.error?.let { Text(it, style = small, color = err) }
                }
            }
        }
        reg.last_error?.let { Text(it, style = small, color = err) }
        if (s.canEdit && reg.can_resend_otp) {
            OutlinedButton(onClick = { vm.resendOtp() }, enabled = !s.busy, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Send the YES text again") }
        }

        if (s.canEdit && editable) {
            if (reg.prefilled.isNotEmpty()) Text("Filled in from your company profile. Check each one.", style = small, color = muted)
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("texting_sole_toggle"), verticalAlignment = Alignment.CenterVertically) {
                AppSwitch(checked = s.path == "sole_prop", onCheckedChange = { if (!s.busy) vm.setPath(it) })
                Spacer(Modifier.width(12.dp))
                Text("No EIN, I'm a sole owner", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
            if (s.path == "sole_prop") {
                Text("No Social Security number is needed. Once the brand is approved, your mobile gets a text from +1 915-278-2000: reply YES. One number can text.", style = small, color = muted)
            }
            (if (s.path == "sole_prop") SOLE_FIELDS else STANDARD_FIELDS).forEach { f ->
                val value = s.fields[f.key] ?: ""
                if (f.pick != null) {
                    val list = when (f.pick) {
                        "business_types" -> reg.options?.business_types.orEmpty()
                        "industries" -> reg.options?.industries.orEmpty()
                        else -> reg.options?.positions.orEmpty()
                    }
                    var open by remember { mutableStateOf(false) }
                    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
                        OutlinedTextField(
                            value = if (value.isBlank()) "" else regOptionLabel(value), onValueChange = {}, readOnly = true,
                            label = { Text(f.label) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
                            modifier = Modifier.fillMaxWidth().menuAnchor(), shape = RoundedCornerShape(12.dp),
                        )
                        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                            list.forEach { o -> DropdownMenuItem(text = { Text(regOptionLabel(o)) }, onClick = { open = false; vm.set(f.key, o) }) }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = value, onValueChange = { vm.set(f.key, it) }, label = { Text(f.label) },
                        modifier = Modifier.fillMaxWidth().testTag("reg_${f.key}"), shape = RoundedCornerShape(12.dp), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = f.kb),
                    )
                }
            }

            Text("What do you text customers about?", style = small, fontWeight = FontWeight.SemiBold)
            reg.use_case_options.forEach { u ->
                Tick(u.key in s.useCases, !s.busy, "uc_${u.key}", u.label) { vm.tickUseCase(u.key, it) }
            }

            Text("Your texting pages", style = small, fontWeight = FontWeight.SemiBold)
            PAGES.forEach { (k, label) ->
                reg.pages[k]?.let { url ->
                    Text(label, color = AppColors.Blue, textDecoration = TextDecoration.Underline, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.heightIn(min = 36.dp).clickable { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) })
                }
            }
            Tick(s.pagesOk, !s.busy, "reg_pages_ok", "I looked at my pages and they are correct") { vm.setPagesOk(it) }

            Text("Cost (added to your UltimatePro bill)", style = small, fontWeight = FontWeight.SemiBold)
            (reg.cost_by_path[s.path] ?: reg.cost)?.let { c ->
                Column(Modifier.testTag("texting_cost")) {
                    c.lines.forEach { l -> Row(Modifier.fillMaxWidth()) { Text(l.label, Modifier.weight(1f), style = small); Text(cents(l.cents), style = small) } }
                    Row(Modifier.fillMaxWidth()) { Text("One time", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, style = small); Text(cents(c.one_time_cents), fontWeight = FontWeight.SemiBold, style = small) }
                    Row(Modifier.fillMaxWidth()) { Text("Monthly", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, style = small); Text(cents(c.monthly_cents), fontWeight = FontWeight.SemiBold, style = small) }
                }
                c.note?.let { Text(it, style = small, color = muted) }
            }
            Tick(s.costOk, !s.busy, "reg_cost_ok", "I agree to these charges") { vm.setCostOk(it) }

            noteText()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.save(false) }, enabled = !s.busy, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Save") }
                AppButton(onClick = { vm.save(true) }, label = if (reg.status == "needs_attention") "Fix and resend" else "Submit",
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp), enabled = !s.busy && s.pagesOk && s.costOk && s.useCases.isNotEmpty(), loading = s.busy)
            }
        } else {
            noteText()
        }

        if (reg.charges.isNotEmpty()) {
            Text("On your bill", style = small, fontWeight = FontWeight.SemiBold)
            reg.charges.forEach { ch -> Row(Modifier.fillMaxWidth()) { Text(ch.description ?: ch.kind, Modifier.weight(1f), style = small, color = muted); Text(cents(ch.amount_cents), style = small, color = muted) } }
        }
    }
}
