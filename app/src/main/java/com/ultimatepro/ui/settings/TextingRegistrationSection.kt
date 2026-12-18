package com.ultimatepro.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.domain.model.TextingRegOptions
import com.ultimatepro.domain.model.canUi
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

// Texting registration (David 2026-12-18). Carriers require each business to register its own
// brand + campaign before its number can text. The owner fills this in once; UltimatePro files it.
// Calls work right away; texting turns on by itself once the carriers approve.

/** Field key, label, keyboard, or a dropdown list key ("business_types" | "industries" | "positions"). */
private data class RegField(val key: String, val label: String, val kb: KeyboardType = KeyboardType.Text, val pick: String? = null)

private val REG_FIELDS = listOf(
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

/** "PROFESSIONAL_SERVICES" -> "Professional services"; other values unchanged. */
internal fun regOptionLabel(v: String): String =
    if (v.isNotEmpty() && v == v.uppercase() && v.any { it.isLetter() }) v.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() } else v

data class TextingRegState(
    val loading: Boolean = true,
    val available: Boolean = false,
    val canEdit: Boolean = false,
    val status: String = "draft",
    val statusText: String = "Not sent yet",
    val editable: Boolean = true,
    val lastError: String? = null,
    val fields: Map<String, String> = emptyMap(),
    val options: TextingRegOptions = TextingRegOptions(),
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
                        loading = false, available = d.available, canEdit = canEdit, status = d.status,
                        statusText = d.status_text ?: d.status, editable = d.editable ?: true,
                        lastError = d.last_error,
                        fields = d.details.mapValues { (_, v) -> v ?: "" },
                        options = d.options ?: it.options,
                        busy = false, note = note, noteError = noteError,
                    )}
                }
                is Result.Error -> _s.update { it.copy(loading = false, canEdit = canEdit, busy = false, note = note ?: r.message, noteError = true) }
            }
        }
    }

    fun set(key: String, value: String) = _s.update { it.copy(fields = it.fields + (key to value)) }

    /** Save; when [send] also hand it to UltimatePro. Always reloads from the server after. */
    fun save(send: Boolean) {
        viewModelScope.launch {
            _s.update { it.copy(busy = true, note = null) }
            val body = REG_FIELDS.associate { f -> f.key to (_s.value.fields[f.key] ?: "").trim() }   // blanks sent too, so a field can be cleared
            when (val r = repo.saveTextingRegistration(body)) {
                is Result.Error -> { load(r.message, true); return@launch }
                is Result.Success -> if (!send) { load("Saved"); return@launch }
            }
            when (val r = repo.submitTextingRegistration()) {
                is Result.Success -> load(r.data.message ?: "Sent")
                is Result.Error -> load(r.message, true)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextingRegistrationSection(vm: TextingRegistrationViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    if (s.loading || !s.available) return   // on hold until UltimatePro's Twilio ISV approval

    Column(Modifier.fillMaxWidth().testTag("texting_registration"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("TEXTING REGISTRATION", style = MaterialTheme.typography.labelSmall, color = AppColors.Blue, fontWeight = FontWeight.Bold)
        val chipColor = when (s.status) {
            "active" -> AppColors.Green
            "needs_attention" -> MaterialTheme.colorScheme.error
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        Text("Texting: ${s.statusText}", fontWeight = FontWeight.SemiBold, color = chipColor)
        if (s.status != "active") {
            Text(
                "Carriers require every business to register before its number can send texts. Calls work now. " +
                    "Fill this in once and send it; texting turns on by itself once approved (usually a few business days).",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        s.lastError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }

        if (s.canEdit && s.editable) {
            REG_FIELDS.forEach { f ->
                val value = s.fields[f.key] ?: ""
                if (f.pick != null) {
                    val list = when (f.pick) {
                        "business_types" -> s.options.business_types
                        "industries" -> s.options.industries
                        else -> s.options.positions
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
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = f.kb),
                    )
                }
            }
            s.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (s.noteError) MaterialTheme.colorScheme.error else AppColors.Green) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.save(false) }, enabled = !s.busy, modifier = Modifier.weight(1f).height(48.dp)) { Text("Save") }
                AppButton(onClick = { vm.save(true) }, label = if (s.status == "draft") "Send for approval" else "Send again",
                    modifier = Modifier.weight(1f).height(48.dp), enabled = !s.busy, loading = s.busy)
            }
        } else {
            s.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (s.noteError) MaterialTheme.colorScheme.error else AppColors.Green) }
        }
    }
}
