@file:OptIn(ExperimentalMaterial3Api::class)

package com.ultimatepro.ui.customers

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Business
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.domain.model.Customer
import com.ultimatepro.domain.model.CustomerLocation
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.CRMCard
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

// David's 112: business accounts (companies) and their service locations. Same API and flow as web
// (components/LocationsCard.jsx, AddLocationModal.jsx, JobForm Private/Company picker).

@HiltViewModel
class CompanyLocationsViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _locations = MutableStateFlow<List<CustomerLocation>>(emptyList())
    val locations = _locations.asStateFlow()
    private val _results = MutableStateFlow<List<Customer>>(emptyList())
    val results = _results.asStateFlow()
    private val _msg = MutableStateFlow<String?>(null)
    val msg = _msg.asStateFlow()
    private val _canAdd = MutableStateFlow(false)
    val canAdd = _canAdd.asStateFlow()
    private val _canEdit = MutableStateFlow(false)
    val canEdit = _canEdit.asStateFlow()
    private var searchJob: Job? = null

    init { viewModelScope.launch {
        val perms = repo.getMyPermissions().ifEmpty { repo.getStoredPermissions() }
        val role = repo.getCurrentUser()?.role
        _canAdd.value = com.ultimatepro.domain.model.canUi(role, perms, "customers", "edit_self")
        _canEdit.value = com.ultimatepro.domain.model.canUi(role, perms, "customers", "full")
    } }

    suspend fun load(customerId: String): List<CustomerLocation> {
        val list = (repo.getCustomerLocations(customerId) as? Result.Success)?.data?.locations ?: emptyList()
        _locations.value = list
        return list
    }
    fun clear() { _locations.value = emptyList() }

    /** Company search (type = commercial), debounced. */
    fun search(q: String) {
        searchJob?.cancel()
        if (q.trim().length < 2) { _results.value = emptyList(); return }
        searchJob = viewModelScope.launch {
            delay(300)
            _results.value = (repo.getCustomers(q.trim(), "commercial") as? Result.Success)?.data?.customers ?: emptyList()
        }
    }
    fun clearResults() { searchJob?.cancel(); _results.value = emptyList() }

    fun save(customerId: String, locId: String?, body: Map<String, Any?>, onDone: (CustomerLocation?) -> Unit) = viewModelScope.launch {
        val r = if (locId == null) repo.addCustomerLocation(customerId, body) else repo.updateCustomerLocation(customerId, locId, body)
        when (r) {
            is Result.Success -> { load(customerId); _msg.value = if (locId == null) "Location added" else "Location saved"; onDone(r.data) }
            is Result.Error -> _msg.value = r.message
            else -> {}
        }
    }
    fun remove(customerId: String, locId: String) = viewModelScope.launch {
        when (val r = repo.deleteCustomerLocation(customerId, locId)) {
            is Result.Success -> { load(customerId); _msg.value = "Location removed" }
            is Result.Error -> _msg.value = r.message
            else -> {}
        }
    }
    fun clearMsg() { _msg.value = null }
}

/**
 * David's 112 (2026-12-17 review): a small two-option toggle in the app's style, sized to its
 * labels (not full-width buttons). Each option keeps a 44dp tap area; the visible pill is
 * smaller. Web twin: web/src/components/ModeToggle.jsx.
 */
@Composable
fun ModeToggle(options: List<Pair<String, String>>, value: String, onChange: (String) -> Unit) {
    // Same look as the web's tabs: a soft track, the picked option a white pill with blue text.
    // Each option is 48dp tall to tap (Android minimum); the track is drawn 4dp in from the top
    // and bottom, so what you see stays the same size (about 40dp).
    val track = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    Row(
        Modifier.height(IntrinsicSize.Min).heightIn(min = 48.dp)
            .drawBehind {
                val inset = 4.dp.toPx()
                drawRoundRect(track, topLeft = androidx.compose.ui.geometry.Offset(0f, inset),
                    size = androidx.compose.ui.geometry.Size(size.width, size.height - 2 * inset),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()))
            }
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { (k, label) ->
            val on = value == k
            Box(
                Modifier.fillMaxHeight().heightIn(min = 48.dp)
                    .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { onChange(k) }
                    .semantics { role = androidx.compose.ui.semantics.Role.Tab; selected = on },
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (on) MaterialTheme.colorScheme.surface else androidx.compose.ui.graphics.Color.Transparent,
                    shadowElevation = if (on) 1.dp else 0.dp,
                ) {
                    Text(label, Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Personal / Business toggle at the top of the New Job customer section. */
@Composable
fun CustomerModePicker(mode: String, onMode: (String) -> Unit) =
    ModeToggle(listOf("private" to "Personal", "company" to "Business"), mode, onMode)

/** Search existing business accounts; tap one to pick it. */
@Composable
fun CompanySearchField(query: String, onQuery: (String) -> Unit, onPick: (Customer) -> Unit, vm: CompanyLocationsViewModel = hiltViewModel()) {
    val results by vm.results.collectAsState()
    OutlinedTextField(query, { onQuery(it); vm.search(it) }, label = { Text("Company name") }, singleLine = true,
        leadingIcon = { Icon(Icons.Default.Business, null) },
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
    if (results.isNotEmpty()) {
        Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
            results.take(6).forEach { c ->
                Row(Modifier.fillMaxWidth().clickable { vm.clearResults(); onPick(c) }.padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(c.first_name, fontWeight = FontWeight.SemiBold)
                        val sub = listOfNotNull(c.contact_name?.takeIf { it.isNotBlank() }, c.phone?.takeIf { it.isNotBlank() }).joinToString(" · ")
                        if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            Text("Not listed? Fill in the fields below to create it.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
        }
    }
}


/** Service location dropdown for a picked company: HQ, its sites, and "+ Add location". */
@Composable
fun ServiceLocationPicker(customerId: String, selectedId: String, onPick: (CustomerLocation) -> Unit, vm: CompanyLocationsViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val locations by vm.locations.collectAsState()
    val msg by vm.msg.collectAsState()
    LaunchedEffect(msg) { msg?.let { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show(); vm.clearMsg() } }
    var open by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    val sel = locations.find { it.id == selectedId }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = sel?.let { "${it.label}${if (it.line.isNotBlank()) " · ${it.line}" else ""}" } ?: "Choose a location",
            onValueChange = {}, readOnly = true, label = { Text("Service location") },
            leadingIcon = { Icon(Icons.Default.LocationOn, null) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(), shape = RoundedCornerShape(12.dp))
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            locations.forEach { l ->
                DropdownMenuItem(text = {
                    Column {
                        Text(l.label, fontWeight = FontWeight.SemiBold)
                        if (l.line.isNotBlank()) Text(l.line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }, onClick = { open = false; onPick(l) })
            }
            DropdownMenuItem(text = { Text("+ Add location", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold) },
                onClick = { open = false; adding = true })
        }
    }
    sel?.note?.takeIf { it.isNotBlank() }?.let { Text("Note: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (adding) LocationDialog(null, onDismiss = { adding = false }) { body ->
        vm.save(customerId, null, body) { loc -> adding = false; loc?.let(onPick) }
    }
}

/** Add / edit one location (AlertDialog: text input, Note 9 rule). */
@Composable
fun LocationDialog(existing: CustomerLocation?, onDismiss: () -> Unit, onSave: (Map<String, Any?>) -> Unit) {
    var nickname by remember { mutableStateOf(existing?.nickname ?: "") }
    var address by remember { mutableStateOf(existing?.address ?: "") }
    var city by remember { mutableStateOf(existing?.city ?: "") }
    var st by remember { mutableStateOf(existing?.state ?: "") }
    var zip by remember { mutableStateOf(existing?.zip ?: "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var err by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add Location" else "Edit Location") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(nickname, { nickname = it }, label = { Text("Location name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
                OutlinedTextField(address, { address = it }, label = { Text("Address") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
                OutlinedTextField(city, { city = it }, label = { Text("City") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(st, { st = it }, label = { Text("State") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp))
                    OutlinedTextField(zip, { zip = it }, label = { Text("Zip") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp))
                }
                OutlinedTextField(note, { note = it }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
                err?.let { Text(it, color = AppColors.Red, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { AppButton(onClick = {
            when {
                nickname.isBlank() -> err = "Give the location a name"
                address.isBlank() -> err = "Address is required"
                else -> onSave(mapOf("nickname" to nickname.trim(), "address" to address.trim(), "city" to city.trim(),
                    "state" to st.trim(), "zip" to zip.trim(), "note" to note.trim()))
            }
        }, label = "Save") },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") }
    )
}


/** Customer Detail card listing a business account's locations. */
@Composable
fun LocationsCard(customerId: String, vm: CompanyLocationsViewModel = hiltViewModel()) {
    val ctx = LocalContext.current
    val locations by vm.locations.collectAsState()
    val canAdd by vm.canAdd.collectAsState()
    val canEdit by vm.canEdit.collectAsState()
    val msg by vm.msg.collectAsState()
    LaunchedEffect(customerId) { vm.load(customerId) }
    LaunchedEffect(msg) { msg?.let { Toast.makeText(ctx, it, Toast.LENGTH_SHORT).show(); vm.clearMsg() } }
    var editing by remember { mutableStateOf<CustomerLocation?>(null) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<CustomerLocation?>(null) }
    CRMCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("SERVICE LOCATIONS", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                if (canAdd) AppButton(onClick = { adding = true }, label = "+ Add")
            }
            locations.forEach { l ->
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Default.LocationOn, null, tint = AppColors.Blue, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(l.label, fontWeight = FontWeight.SemiBold)
                        Text(l.line.ifBlank { "No address" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        l.note?.takeIf { it.isNotBlank() }?.let { Text("Note: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (!l.is_hq && canEdit) {
                        AppButton(onClick = { editing = l }, label = "Edit")
                        Spacer(Modifier.width(6.dp))
                        IconButton(onClick = { removing = l }, modifier = Modifier.size(44.dp)) { Icon(Icons.Default.Close, "Remove") }
                    }
                }
            }
            if (locations.size <= 1) Text("Add the company's other sites so each job can pick where the work is.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (adding) LocationDialog(null, onDismiss = { adding = false }) { body -> vm.save(customerId, null, body) { adding = false } }
    editing?.let { e -> LocationDialog(e, onDismiss = { editing = null }) { body -> vm.save(customerId, e.id, body) { editing = null } } }
    removing?.let { r ->
        AlertDialog(onDismissRequest = { removing = null }, title = { Text("Remove location?") },
            text = { Text("${r.nickname} will no longer be offered on new jobs. Past jobs keep their address.") },
            confirmButton = { AppButton(onClick = { vm.remove(customerId, r.id); removing = null }, label = "Remove", labelColor = AppColors.Red) },
            dismissButton = { AppButton(onClick = { removing = null }, label = "Cancel") })
    }
}
