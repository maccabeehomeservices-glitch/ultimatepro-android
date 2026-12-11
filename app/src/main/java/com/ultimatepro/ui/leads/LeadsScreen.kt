package com.ultimatepro.ui.leads

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.domain.model.Lead
import com.ultimatepro.ui.common.*
import com.ultimatepro.util.formatPhone
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

// QA#84 (2026-12-11): Android had no Leads screen. Same data and actions as web pages/Leads.jsx:
// list with a status filter, add / edit (name, phone, email, company, address, source, status,
// value, notes), delete with a confirm, and Convert (POST /leads/:id/convert creates the
// customer and marks the lead won; then the customer opens).
val LEAD_STATUSES = listOf("new", "contacted", "qualified", "proposal", "won", "lost")

data class LeadsState(val loading: Boolean = true, val leads: List<Lead> = emptyList(), val filter: String? = null,
                      val saving: Boolean = false, val message: String? = null)

@HiltViewModel
class LeadsViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _s = MutableStateFlow(LeadsState()); val state = _s.asStateFlow()
    init { load() }

    fun load(filter: String? = _s.value.filter) = viewModelScope.launch {
        _s.update { it.copy(loading = true, filter = filter) }
        when (val r = repo.getLeads(filter)) {
            is Result.Success -> _s.update { it.copy(loading = false, leads = r.data) }
            is Result.Error -> _s.update { it.copy(loading = false, message = r.message) }
        }
    }

    fun save(id: String?, body: Map<String, Any?>, onDone: () -> Unit) = viewModelScope.launch {
        _s.update { it.copy(saving = true) }
        val r = if (id == null) repo.createLead(body) else repo.updateLead(id, body)
        when (r) {
            is Result.Success -> { _s.update { it.copy(saving = false, message = if (id == null) "Lead added" else "Lead saved") }; load(); onDone() }
            is Result.Error -> _s.update { it.copy(saving = false, message = r.message) }
        }
    }

    fun delete(id: String) = viewModelScope.launch {
        when (val r = repo.deleteLead(id)) {
            is Result.Success -> { _s.update { it.copy(message = "Lead deleted") }; load() }
            is Result.Error -> _s.update { it.copy(message = r.message) }
        }
    }

    fun convert(id: String, onCustomer: (String) -> Unit) = viewModelScope.launch {
        when (val r = repo.convertLead(id)) {
            is Result.Success -> {
                @Suppress("UNCHECKED_CAST")
                val cid = ((r.data["customer"] as? Map<String, Any?>)?.get("id"))?.toString()
                _s.update { it.copy(message = "Converted to customer") }
                load()
                if (cid != null) onCustomer(cid)
            }
            is Result.Error -> _s.update { it.copy(message = r.message) }
        }
    }
    fun clearMessage() { _s.update { it.copy(message = null) } }
}

private fun statusColor(s: String) = when (s) {
    "new" -> AppColors.Blue; "contacted" -> AppColors.Purple; "qualified" -> AppColors.Orange
    "proposal" -> AppColors.Gold; "won" -> AppColors.Green; "lost" -> AppColors.Red; else -> AppColors.Slate
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LeadsScreen(onBack: () -> Unit, onCustomer: (String) -> Unit, vm: LeadsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    val context = LocalContext.current
    var editing by remember { mutableStateOf<Lead?>(null) }
    var adding by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<Lead?>(null) }
    LaunchedEffect(s.message) { s.message?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show(); vm.clearMessage() } }

    Scaffold(topBar = { Column {
        TopAppBar(title = { Text("Leads", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") } },
            actions = { AppButton(onClick = { adding = true }, label = "Add Lead", leadingIcon = Icons.Default.Add) })
        ShineHairline() } }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item { FilterChip(selected = s.filter == null, onClick = { vm.load(null) }, label = { Text("All") },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AppColors.Blue, selectedLabelColor = Color.White)) }
                items(LEAD_STATUSES) { st ->
                    FilterChip(selected = s.filter == st, onClick = { vm.load(st) }, label = { Text(st.replaceFirstChar { it.uppercase() }) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AppColors.Blue, selectedLabelColor = Color.White))
                }
            }
            when {
                s.loading && s.leads.isEmpty() -> LoadingView()
                s.leads.isEmpty() -> EmptyView("No leads", Icons.Default.TrendingUp)
                else -> LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(s.leads, key = { it.id }) { l ->
                        CRMCard(modifier = Modifier.fillMaxWidth().clickable { editing = l }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(l.name, fontWeight = FontWeight.SemiBold)
                                    l.company?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    listOfNotNull(l.phone?.let { formatPhone(it) }, l.email).takeIf { it.isNotEmpty() }?.let {
                                        Text(it.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    l.value?.takeIf { it > 0 }?.let { Text(formatMoney(it), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium) }
                                }
                                StatusBadge(l.status.replaceFirstChar { it.uppercase() }, statusColor(l.status), small = true)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                                if (l.status != "won") AppButton(onClick = { vm.convert(l.id, onCustomer) }, label = "Convert")
                                IconButton(onClick = { toDelete = l }) { Icon(Icons.Default.Delete, "Delete lead", tint = AppColors.Red) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (adding || editing != null) {
        val l = editing
        LeadDialog(initial = l, saving = s.saving, onDismiss = { adding = false; editing = null }) { body ->
            vm.save(l?.id, body) { adding = false; editing = null }
        }
    }
    toDelete?.let { l ->
        AlertDialog(onDismissRequest = { toDelete = null }, title = { Text("Delete lead?") },
            text = { Text("\"${l.name}\" will be removed.") },
            confirmButton = { AppButton(onClick = { toDelete = null; vm.delete(l.id) }, label = "Delete", labelColor = AppColors.Red) },
            dismissButton = { AppButton(onClick = { toDelete = null }, label = "Cancel") })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LeadDialog(initial: Lead?, saving: Boolean, onDismiss: () -> Unit, onSave: (Map<String, Any?>) -> Unit) {
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var phone by remember { mutableStateOf(initial?.phone ?: "") }
    var email by remember { mutableStateOf(initial?.email ?: "") }
    var company by remember { mutableStateOf(initial?.company ?: "") }
    var address by remember { mutableStateOf(initial?.address ?: "") }
    var source by remember { mutableStateOf(initial?.source ?: "") }
    var status by remember { mutableStateOf(initial?.status ?: "new") }
    var value by remember { mutableStateOf(initial?.value?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") }
    var notes by remember { mutableStateOf(initial?.notes ?: "") }
    var open by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (initial == null) "Add Lead" else "Edit Lead") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(phone, { phone = it }, label = { Text("Phone") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(company, { company = it }, label = { Text("Company") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(address, { address = it }, label = { Text("Address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(source, { source = it }, label = { Text("Source") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
                    OutlinedTextField(status.replaceFirstChar { it.uppercase() }, {}, readOnly = true, label = { Text("Status") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) }, modifier = Modifier.fillMaxWidth().menuAnchor())
                    ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        LEAD_STATUSES.forEach { st -> DropdownMenuItem(text = { Text(st.replaceFirstChar { it.uppercase() }) }, onClick = { status = st; open = false }) }
                    }
                }
                OutlinedTextField(value, { value = it }, label = { Text("Value ($)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { AppButton(onClick = {
            onSave(mapOf("name" to name.trim(), "phone" to phone.trim().ifBlank { null }, "email" to email.trim().ifBlank { null },
                "company" to company.trim().ifBlank { null }, "address" to address.trim().ifBlank { null },
                "source" to source.trim().ifBlank { null }, "status" to status, "value" to value.toDoubleOrNull(),
                "notes" to notes.trim().ifBlank { null }))
        }, label = "Save", enabled = name.isNotBlank() && !saving, loading = saving) },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel", enabled = !saving) },
    )
}
