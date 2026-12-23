package com.ultimatepro.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.domain.model.AdChannel
import com.ultimatepro.domain.model.CommissionRule
import com.ultimatepro.domain.model.JobSource
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppSwitch
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.ShineHairline
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

// ── ViewModel ─────────────────────────────────────────────────────────────────

@HiltViewModel
class JobSourceViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {

    private val _contacts = MutableStateFlow<List<JobSource>>(emptyList())
    val contacts = _contacts.asStateFlow()

    private val _channels = MutableStateFlow<List<AdChannel>>(emptyList())
    val channels = _channels.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading = _loading.asStateFlow()

    private val _msg = MutableStateFlow<String?>(null)
    val msg = _msg.asStateFlow()

    fun clearMsg() { _msg.value = null }

    private val _canEdit = MutableStateFlow(false)
    val canEdit = _canEdit.asStateFlow()
    private val _canSeeRates = MutableStateFlow(false)
    val canSeeRates = _canSeeRates.asStateFlow()
    private val _payMethods = MutableStateFlow<List<String>>(emptyList())
    val payMethods = _payMethods.asStateFlow()
    init { viewModelScope.launch {
        val perms = repo.getMyPermissions().ifEmpty { repo.getStoredPermissions() }
        _canEdit.value = com.ultimatepro.domain.model.canUi(repo.getCurrentUser()?.role, perms, "job_sources_commissions", "full")
        (repo.getSourceMeta() as? Result.Success)?.data?.let { m ->
            _canSeeRates.value = m["can_see_rates"] as? Boolean ?: false
            _payMethods.value = (m["pay_methods"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
        }
    } }

    fun addContactBody(body: Map<String, Any?>, onDone: () -> Unit) {
        viewModelScope.launch {
            _loading.value = true
            when (val r = repo.createSourceContactBody(body)) {
                is Result.Success -> { _contacts.value = _contacts.value + r.data; onDone() }
                is Result.Error   -> _msg.value = r.message
            }
            _loading.value = false
        }
    }

    fun loadContacts() {
        viewModelScope.launch {
            when (val r = repo.getSourceContacts()) {
                is Result.Success -> _contacts.value = r.data
                is Result.Error   -> _msg.value = r.message
            }
        }
    }

    fun loadChannels() {
        viewModelScope.launch {
            when (val r = repo.getAdChannels()) {
                is Result.Success -> _channels.value = r.data
                is Result.Error   -> _msg.value = r.message
            }
        }
    }

    fun addContact(
        name: String, companyName: String?, phone: String?, email: String?,
        profitPct: Double, sendUpdates: Boolean, sendClosings: Boolean, notes: String?,
        onDone: () -> Unit
    ) {
        viewModelScope.launch {
            _loading.value = true
            when (val r = repo.createSourceContact(name, companyName, phone, email, profitPct, sendUpdates, sendClosings, notes)) {
                is Result.Success -> { _contacts.value = _contacts.value + r.data; onDone() }
                is Result.Error   -> _msg.value = r.message
            }
            _loading.value = false
        }
    }

    fun updateContact(id: String, body: Map<String, Any?>, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            when (val r = repo.updateSourceContact(id, body)) {
                is Result.Success -> {
                    _contacts.value = _contacts.value.map { if (it.id == id) r.data else it }
                    onDone()
                }
                is Result.Error -> _msg.value = r.message
            }
        }
    }

    fun deleteContact(id: String) {
        viewModelScope.launch {
            when (val r = repo.deleteSourceContact(id)) {
                is Result.Success -> _contacts.value = _contacts.value.filter { it.id != id }
                is Result.Error   -> _msg.value = r.message
            }
        }
    }

    fun addChannel(name: String, onDone: () -> Unit) {
        viewModelScope.launch {
            _loading.value = true
            when (val r = repo.createAdChannel(name)) {
                is Result.Success -> { _channels.value = _channels.value + r.data; onDone() }
                is Result.Error   -> _msg.value = r.message
            }
            _loading.value = false
        }
    }

    fun updateChannel(id: String, name: String? = null, isActive: Boolean? = null) {
        viewModelScope.launch {
            when (val r = repo.updateAdChannel(id, name, isActive)) {
                is Result.Success -> _channels.value = _channels.value.map { if (it.id == id) r.data else it }
                is Result.Error   -> _msg.value = r.message
            }
        }
    }

    private val _commissionRules = MutableStateFlow<List<CommissionRule>>(emptyList())
    val commissionRules = _commissionRules.asStateFlow()

    fun loadCommissionRules() {
        viewModelScope.launch {
            when (val r = repo.getCommissionRules()) {
                is Result.Success -> _commissionRules.value = r.data
                is Result.Error   -> _msg.value = r.message
            }
        }
    }

    fun saveCommissionRule(
        ruleType: String, jobSourceId: String? = null, adChannelId: String? = null,
        pct: Double, notes: String? = null, onDone: () -> Unit
    ) {
        viewModelScope.launch {
            _loading.value = true
            when (val r = repo.upsertCommissionRule(ruleType, jobSourceId, adChannelId, pct, notes)) {
                is Result.Success -> {
                    val existing = _commissionRules.value.filter {
                        !(it.ruleType == r.data.ruleType &&
                          it.jobSourceId == r.data.jobSourceId &&
                          it.adChannelId == r.data.adChannelId)
                    }
                    _commissionRules.value = existing + r.data
                    onDone()
                }
                is Result.Error -> _msg.value = r.message
            }
            _loading.value = false
        }
    }

    fun deleteCommissionRule(id: String) {
        viewModelScope.launch {
            when (val r = repo.deleteCommissionRule(id)) {
                is Result.Success -> _commissionRules.value = _commissionRules.value.filter { it.id != id }
                is Result.Error   -> _msg.value = r.message
            }
        }
    }
}

// ── Screen ────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JobSourcesScreen(onBack: () -> Unit, vm: JobSourceViewModel = hiltViewModel()) {
    val contacts        by vm.contacts.collectAsState()
    val channels        by vm.channels.collectAsState()
    val commissionRules by vm.commissionRules.collectAsState()
    val loading         by vm.loading.collectAsState()
    val msg             by vm.msg.collectAsState()
    val canEdit         by vm.canEdit.collectAsState()
    val canSeeRates     by vm.canSeeRates.collectAsState()
    val payMethods      by vm.payMethods.collectAsState()

    var selectedTab          by remember { mutableStateOf(0) }
    var showAddContact       by remember { mutableStateOf(false) }
    var editContact          by remember { mutableStateOf<JobSource?>(null) }
    var showDeleteContact    by remember { mutableStateOf<JobSource?>(null) }
    var showAddChannel       by remember { mutableStateOf(false) }
    var editChannel          by remember { mutableStateOf<AdChannel?>(null) }
    var showCommissionDialog by remember { mutableStateOf(false) }
    var editRule             by remember { mutableStateOf<CommissionRule?>(null) }
    var confirmDeleteRule    by remember { mutableStateOf<CommissionRule?>(null) }
    confirmDeleteRule?.let { rule ->
        AlertDialog(
            onDismissRequest = { confirmDeleteRule = null },
            title = { Text("Delete this rule?") },
            text = { Text("Jobs already paid keep their amounts. New jobs fall back to the next matching rule.") },
            confirmButton = { com.ultimatepro.ui.common.AppButton(onClick = { confirmDeleteRule = null; vm.deleteCommissionRule(rule.id) }, label = "Delete", labelColor = MaterialTheme.colorScheme.error) },
            dismissButton = { com.ultimatepro.ui.common.AppButton(onClick = { confirmDeleteRule = null }, label = "Cancel") },
        )
    }

    val snack = remember { SnackbarHostState() }
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.clearMsg() } }

    LaunchedEffect(Unit) { vm.loadContacts(); vm.loadChannels(); vm.loadCommissionRules() }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Job Sources", fontWeight = FontWeight.Bold) },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } }
                )
                ShineHairline()
            }
        },
        floatingActionButton = {
            if (selectedTab == 0 && canEdit) {
                FloatingActionButton(onClick = { showAddContact = true }, containerColor = AppColors.Blue) {
                    Icon(Icons.Default.Add, null, tint = androidx.compose.ui.graphics.Color.White)
                }
            } else if (selectedTab == 2 && canEdit) {
                FloatingActionButton(onClick = { editRule = null; showCommissionDialog = true }, containerColor = AppColors.Blue) {
                    Icon(Icons.Default.Add, null, tint = androidx.compose.ui.graphics.Color.White)
                }
            }
        },
        snackbarHost = { SnackbarHost(snack) }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { com.ultimatepro.ui.common.FitText("Source Contacts") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { com.ultimatepro.ui.common.FitText("Ad Channels") })
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { com.ultimatepro.ui.common.FitText("Commission") })
            }

            when (selectedTab) {
                0 -> SourceContactsTab(
                    contacts       = contacts,
                    loading        = loading,
                    canEdit        = canEdit,
                    onToggle       = { c -> vm.updateContact(c.id, mapOf("is_active" to !c.isActive)) },
                    onEdit         = { editContact = it },
                    onDelete       = { showDeleteContact = it }
                )
                1 -> AdChannelsTab(
                    channels       = channels,
                    loading        = loading,
                    onToggle       = { c -> vm.updateChannel(c.id, isActive = !c.isActive) },
                    onEditName     = { editChannel = it },
                    onAddCustom    = { showAddChannel = true }
                )
                2 -> CommissionRulesTab(
                    rules    = commissionRules,
                    onEdit   = { editRule = it; showCommissionDialog = true },
                    onDelete = { confirmDeleteRule = it }   // ask first (web asks too)
                )
            }
        }
    }

    // ── Add/Edit Contact Dialog ─────────────────────────────────────────────
    if (showAddContact || editContact != null) {
        AddEditContactDialog(
            initial     = editContact,
            loading     = loading,
            canSeeRates = canSeeRates,
            payMethods  = payMethods,
            onDismiss   = { showAddContact = false; editContact = null },
            onSave      = { body ->
                val initial = editContact
                if (initial == null) vm.addContactBody(body) { showAddContact = false }
                else vm.updateContact(initial.id, body) { editContact = null }
            }
        )
    }

    // ── Delete Confirm ──────────────────────────────────────────────────────
    showDeleteContact?.let { c ->
        AlertDialog(
            onDismissRequest = { showDeleteContact = null },
            title   = { Text("Remove Source?") },
            text    = { Text("\"${c.name}\" will be archived and won't appear in new job forms.") },
            confirmButton = {
                AppButton(onClick = { vm.deleteContact(c.id); showDeleteContact = null }, label = "Remove", labelColor = AppColors.Red)
            },
            dismissButton = { AppButton(onClick = { showDeleteContact = null }, label = "Cancel") }
        )
    }

    // ── Commission Rule Dialog ─────────────────────────────────────────────
    if (showCommissionDialog || editRule != null) {
        CommissionRuleDialog(
            initial   = editRule,
            contacts  = contacts,
            channels  = channels,
            loading   = loading,
            onDismiss = { showCommissionDialog = false; editRule = null },
            onSave    = { ruleType, sourceId, channelId, pct, notes ->
                vm.saveCommissionRule(ruleType, sourceId, channelId, pct, notes) {
                    showCommissionDialog = false; editRule = null
                }
            }
        )
    }

    // ── Add Custom Channel Dialog ───────────────────────────────────────────
    if (showAddChannel || editChannel != null) {
        var channelName by remember(editChannel) { mutableStateOf(editChannel?.name ?: "") }
        AlertDialog(
            onDismissRequest = { showAddChannel = false; editChannel = null },
            title   = { Text(if (editChannel != null) "Rename Channel" else "Add Custom Channel", fontWeight = FontWeight.Bold) },
            text    = {
                OutlinedTextField(
                    value         = channelName,
                    onValueChange = { channelName = it },
                    label         = { Text("Channel name") },
                    singleLine    = true,
                    modifier      = Modifier.fillMaxWidth(),
                    shape         = RoundedCornerShape(10.dp)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val ch = editChannel
                        if (ch == null) {
                            vm.addChannel(channelName.trim()) { showAddChannel = false }
                        } else {
                            vm.updateChannel(ch.id, name = channelName.trim())
                            editChannel = null
                        }
                    },
                    enabled = channelName.isNotBlank()
                ) { Text(if (editChannel != null) "Save" else "Add") }
            },
            dismissButton = {
                AppButton(onClick = { showAddChannel = false; editChannel = null }, label = "Cancel")
            }
        )
    }
}

// ── Source Contacts Tab ───────────────────────────────────────────────────────

@Composable
private fun SourceContactsTab(
    contacts: List<JobSource>,
    loading:  Boolean,
    canEdit:  Boolean,
    onToggle: (JobSource) -> Unit,
    onEdit:   (JobSource) -> Unit,
    onDelete: (JobSource) -> Unit
) {
    if (loading && contacts.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }
    if (contacts.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.People, null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("No source contacts yet", fontWeight = FontWeight.SemiBold)
                Text("Tap + to add referral partners, home warranty companies,\nor anyone who sends you jobs.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 32.dp),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(contacts, key = { it.id }) { contact ->
            SourceContactCard(contact, canEdit, onToggle, onEdit, onDelete)
        }
    }
}

@Composable
private fun SourceContactCard(
    contact:  JobSource,
    canEdit:  Boolean,
    onToggle: (JobSource) -> Unit,
    onEdit:   (JobSource) -> Unit,
    onDelete: (JobSource) -> Unit
) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(contact.name, fontWeight = FontWeight.SemiBold)
                contact.companyName?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                contact.phone?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                contact.contactName?.let {
                    Text("Contact: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (contact.leadPhones.isNotEmpty()) {
                    Text("Leads from: " + contact.leadPhones.joinToString(", ") { fmtLeadPhone(it) },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (contact.profitAllocationPct > 0) {
                    Text("${jsPct(contact.profitAllocationPct)}% profit allocation",
                        style = MaterialTheme.typography.labelSmall, color = AppColors.Green)
                }
                contact.payMethod?.let {
                    Text("Paid by ${PAY_LABELS[it] ?: it}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (contact.autoDispatch) {
                    Text("Auto dispatch", style = MaterialTheme.typography.labelSmall, color = AppColors.Blue)
                }
            }
            if (canEdit) {
                AppSwitch(checked = contact.isActive, onCheckedChange = { onToggle(contact) })
                IconButton(onClick = { onEdit(contact) }) { Icon(Icons.Default.Edit, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                IconButton(onClick = { onDelete(contact) }) { Icon(Icons.Default.Delete, null, tint = AppColors.Red) }
            }
        }
    }
}

// ── Ad Channels Tab ───────────────────────────────────────────────────────────

@Composable
private fun AdChannelsTab(
    channels:   List<AdChannel>,
    loading:    Boolean,
    onToggle:   (AdChannel) -> Unit,
    onEditName: (AdChannel) -> Unit,
    onAddCustom: () -> Unit
) {
    if (loading && channels.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    LazyColumn(contentPadding = PaddingValues(bottom = 80.dp)) {
        items(channels, key = { it.id }) { channel ->
            ListItem(
                headlineContent = { Text(channel.name) },
                supportingContent = if (channel.isCustom) { { Text("Custom", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } } else null,
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (channel.isCustom) {
                            IconButton(onClick = { onEditName(channel) }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Default.Edit, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        AppSwitch(checked = channel.isActive, onCheckedChange = { onToggle(channel) })
                    }
                }
            )
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        }
        item {
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                AppButton(
                    onClick = onAddCustom,
                    label = "Add Custom Channel",
                    modifier = Modifier.fillMaxWidth(),
                    leadingIcon = Icons.Default.Add
                )
            }
        }
    }
}

// ── Add/Edit Contact Dialog ───────────────────────────────────────────────────

@Composable
private fun AddEditContactDialog(
    initial:  JobSource?,
    loading:  Boolean,
    canSeeRates: Boolean,
    payMethods: List<String>,
    onDismiss: () -> Unit,
    onSave: (Map<String, Any?>) -> Unit
) {
    val isEdit = initial != null
    var name         by remember(initial) { mutableStateOf(initial?.name ?: "") }
    var company      by remember(initial) { mutableStateOf(initial?.companyName ?: "") }
    var phone        by remember(initial) { mutableStateOf(initial?.phone ?: "") }
    var email        by remember(initial) { mutableStateOf(initial?.email ?: "") }
    var profitPct    by remember(initial) { mutableStateOf(initial?.profitAllocationPct?.let { jsPct(it) } ?: "0") }
    var notify       by remember(initial) { mutableStateOf(com.ultimatepro.domain.model.SOURCE_NOTIFY_EVENTS.associate { (e, _) -> e to (initial?.notify?.get(e) ?: "manual") }) }
    var notes        by remember(initial) { mutableStateOf(initial?.notes ?: "") }
    var contactName  by remember(initial) { mutableStateOf(initial?.contactName ?: "") }
    var leadPhones   by remember(initial) { mutableStateOf(initial?.leadPhones?.joinToString("\n") { fmtLeadPhone(it) } ?: "") }
    var payMethod    by remember(initial) { mutableStateOf(initial?.payMethod ?: "") }
    var payDetails   by remember(initial) { mutableStateOf(initial?.payDetails ?: "") }
    var autoDispatch by remember(initial) { mutableStateOf(initial?.autoDispatch ?: false) }
    var pickPay      by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isEdit) "Edit Source Contact" else "Add Source Contact", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name, onValueChange = { name = it },
                    label = { Text("Name *") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
                )
                OutlinedTextField(
                    value = company, onValueChange = { company = it },
                    label = { Text("Company (optional)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
                )
                OutlinedTextField(
                    value = contactName, onValueChange = { contactName = it },
                    label = { Text("Contact person (optional)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next)
                )
                OutlinedTextField(
                    value = phone, onValueChange = { phone = it },
                    label = { Text("Phone") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone, imeAction = ImeAction.Next)
                )
                OutlinedTextField(
                    value = email, onValueChange = { email = it },
                    label = { Text("Email") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next)
                )
                OutlinedTextField(
                    value = leadPhones, onValueChange = { leadPhones = it },
                    label = { Text("Numbers they send leads from") }, minLines = 2,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    supportingText = { Text("One per line. A text from one of these becomes a new job with this source.") }
                )
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Auto dispatch their leads", style = MaterialTheme.typography.bodyMedium)
                        Text("Offers the job to your auto dispatch list right away, when Auto dispatch is on in Settings.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AppSwitch(checked = autoDispatch, onCheckedChange = { autoDispatch = it })
                }
                if (canSeeRates) {
                    OutlinedTextField(
                        value = profitPct, onValueChange = { profitPct = it },
                        label = { Text("Their rate (profit allocation %)") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
                        supportingText = { Text("% of job net given to this contact") }
                    )
                    Box {
                        OutlinedTextField(
                            value = if (payMethod.isBlank()) "Not set" else (PAY_LABELS[payMethod] ?: payMethod), onValueChange = {},
                            readOnly = true, label = { Text("How we pay them") },
                            trailingIcon = { Icon(Icons.Default.ArrowDropDown, null) },
                            modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)
                        )
                        Box(Modifier.matchParentSize().clickableNoRipple { pickPay = true })
                        DropdownMenu(expanded = pickPay, onDismissRequest = { pickPay = false }) {
                            DropdownMenuItem(text = { Text("Not set") }, onClick = { payMethod = ""; pickPay = false })
                            payMethods.forEach { m -> DropdownMenuItem(text = { Text(PAY_LABELS[m] ?: m) }, onClick = { payMethod = m; pickPay = false }) }
                        }
                    }
                    OutlinedTextField(
                        value = payDetails, onValueChange = { payDetails = it },
                        label = { Text("Pay details (optional)") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                        supportingText = { Text("e.g. Zelle email, check address") }
                    )
                }
                // David's 102: per event Automatic / Manual / Off (same as web).
                Text("Messages to this source", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text("Automatic sends by text and email when it happens. Manual puts a send button on the job, so you can edit it first. They never see the tech's name or pay.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                com.ultimatepro.domain.model.SOURCE_NOTIFY_EVENTS.forEach { (ev, evLabel) ->
                    Column(Modifier.fillMaxWidth()) {
                        Text(evLabel, style = MaterialTheme.typography.bodyMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            com.ultimatepro.domain.model.SOURCE_NOTIFY_MODES.forEach { (m, mLabel) ->
                                FilterChip(selected = notify[ev] == m, onClick = { notify = notify + (ev to m) }, label = { Text(mLabel) })
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = notes, onValueChange = { notes = it },
                    label = { Text("Notes (optional)") }, minLines = 2,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val body = mutableMapOf<String, Any?>(
                        "name" to name.trim(), "company_name" to company.trim().ifBlank { null },
                        "contact_name" to contactName.trim().ifBlank { null },
                        "phone" to phone.trim().ifBlank { null }, "email" to email.trim().ifBlank { null },
                        "lead_phones" to leadPhones.split('\n', ',', ';').map { it.trim() }.filter { it.isNotEmpty() },
                        "auto_dispatch" to autoDispatch,
                        *notify.map { (e, m) -> "notify_$e" to m }.toTypedArray(),
                        "notes" to notes.trim().ifBlank { null }
                    )
                    if (canSeeRates) {
                        body["profit_allocation_pct"] = profitPct.toDoubleOrNull() ?: 0.0
                        body["pay_method"] = payMethod.ifBlank { null }
                        body["pay_details"] = payDetails.trim().ifBlank { null }
                    }
                    onSave(body)
                },
                enabled = name.isNotBlank() && !loading
            ) {
                if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text(if (isEdit) "Save" else "Add")
            }
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") }
    )
}

// ── Commission Rules Tab ──────────────────────────────────────────────────────

@Composable
private fun CommissionRulesTab(
    rules:    List<CommissionRule>,
    onEdit:   (CommissionRule) -> Unit,
    onDelete: (CommissionRule) -> Unit
) {
    val defaultRule = rules.find { it.ruleType == "default" }
    val specificRules = rules.filter { it.ruleType != "default" }

    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        // Default commission card
        item {
            Text("Default Commission", style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold, color = AppColors.Blue)
            Spacer(Modifier.height(6.dp))
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Percent, null, modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        if (defaultRule != null) {
                            Text("Tech keeps ${jsPct(defaultRule.techCommissionPct)}%",
                                fontWeight = FontWeight.SemiBold)
                            Text("Applied to all jobs with no specific source rule",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text("No default set", fontWeight = FontWeight.SemiBold)
                            Text("Uses each tech's individual pay settings",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (defaultRule != null) {
                        IconButton(onClick = { onEdit(defaultRule) }) {
                            Icon(Icons.Default.Edit, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { onDelete(defaultRule) }) {
                            Icon(Icons.Default.Delete, null, tint = AppColors.Red)
                        }
                    } else {
                        AppButton(onClick = {
                            onEdit(CommissionRule(id = "", ruleType = "default", techCommissionPct = 0.0))
                        }, label = "Set Default")
                    }
                }
            }
        }

        // Source-specific rules
        item {
            Spacer(Modifier.height(6.dp))
            Text("Source-Specific Rules", style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold, color = AppColors.Blue)
            Spacer(Modifier.height(6.dp))
        }

        if (specificRules.isEmpty()) {
            item {
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        Text("No source-specific rules set. All jobs use your tech pay settings defaults.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
        } else {
            items(specificRules, key = { it.id }) { rule ->
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val (icon, sourceName) = when (rule.ruleType) {
                            "source_contact" -> Icons.Default.Person to (rule.jobSourceName ?: "Source Contact")
                            "ad_channel"     -> Icons.Default.Campaign to (rule.adChannelName ?: "Ad Channel")
                            "network"        -> Icons.Default.Handshake to "Network Jobs"
                            else             -> Icons.Default.Percent to rule.ruleType
                        }
                        Icon(icon, null, modifier = Modifier.size(22.dp),
                            tint = when (rule.ruleType) {
                                "source_contact" -> AppColors.Blue
                                "ad_channel"     -> AppColors.Orange
                                "network"        -> AppColors.Green
                                else             -> MaterialTheme.colorScheme.onSurfaceVariant
                            })
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(sourceName, fontWeight = FontWeight.SemiBold)
                            Text("Tech keeps ${jsPct(rule.techCommissionPct)}%",
                                style = MaterialTheme.typography.bodySmall, color = AppColors.Purple)
                            rule.notes?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        IconButton(onClick = { onEdit(rule) }) {
                            Icon(Icons.Default.Edit, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { onDelete(rule) }) {
                            Icon(Icons.Default.Delete, null, tint = AppColors.Red)
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(80.dp)) }
    }
}

// ── Commission Rule Dialog ────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CommissionRuleDialog(
    initial:  CommissionRule?,
    contacts: List<JobSource>,
    channels: List<AdChannel>,
    loading:  Boolean,
    onDismiss: () -> Unit,
    onSave: (ruleType: String, jobSourceId: String?, adChannelId: String?,
             pct: Double, notes: String?) -> Unit
) {
    val isEdit = initial != null && initial.id.isNotBlank()

    // Determine initial apply-to selection
    val initApplyTo = when (initial?.ruleType) {
        "source_contact" -> 1
        "ad_channel"     -> 2
        "network"        -> 3
        else             -> 0   // default
    }
    var applyTo      by remember(initial) { mutableIntStateOf(initApplyTo) }
    var sourceId     by remember(initial) { mutableStateOf(initial?.jobSourceId ?: "") }
    var channelId    by remember(initial) { mutableStateOf(initial?.adChannelId ?: "") }
    var pctText      by remember(initial) { mutableStateOf(initial?.techCommissionPct?.let { jsPct(it) } ?: "") }  // QA#46: keep decimals
    var notes        by remember(initial) { mutableStateOf(initial?.notes ?: "") }
    var contactOpen  by remember { mutableStateOf(false) }
    var channelOpen  by remember { mutableStateOf(false) }

    val applyLabels = listOf("Default (all jobs)", "Source contact", "Ad channel", "Network jobs")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isEdit) "Edit Commission Rule" else "Add Commission Rule", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Apply To picker
                Text("Apply to:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                applyLabels.forEachIndexed { i, label ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = applyTo == i, onClick = { applyTo = i; sourceId = ""; channelId = "" })
                        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    }
                }

                // Conditional picker
                if (applyTo == 1 && contacts.isNotEmpty()) {
                    ExposedDropdownMenuBox(
                        expanded = contactOpen,
                        onExpandedChange = { contactOpen = it }
                    ) {
                        OutlinedTextField(
                            value = contacts.find { it.id == sourceId }?.name ?: "Select contact",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Source contact") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(contactOpen) },
                            modifier = Modifier.fillMaxWidth().menuAnchor(),
                            shape = RoundedCornerShape(10.dp)
                        )
                        ExposedDropdownMenu(expanded = contactOpen, onDismissRequest = { contactOpen = false }) {
                            contacts.forEach { c ->
                                DropdownMenuItem(
                                    text = { Text(c.name) },
                                    onClick = { sourceId = c.id; contactOpen = false }
                                )
                            }
                        }
                    }
                }

                if (applyTo == 2 && channels.isNotEmpty()) {
                    ExposedDropdownMenuBox(
                        expanded = channelOpen,
                        onExpandedChange = { channelOpen = it }
                    ) {
                        OutlinedTextField(
                            value = channels.find { it.id == channelId }?.name ?: "Select channel",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Ad channel") },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(channelOpen) },
                            modifier = Modifier.fillMaxWidth().menuAnchor(),
                            shape = RoundedCornerShape(10.dp)
                        )
                        ExposedDropdownMenu(expanded = channelOpen, onDismissRequest = { channelOpen = false }) {
                            channels.filter { it.isActive }.forEach { ch ->
                                DropdownMenuItem(
                                    text = { Text(ch.name) },
                                    onClick = { channelId = ch.id; channelOpen = false }
                                )
                            }
                        }
                    }
                }

                // Commission %
                OutlinedTextField(
                    value = pctText,
                    onValueChange = { pctText = it.filter { c -> c.isDigit() || c == '.' } },
                    label = { Text("Tech commission %") },
                    singleLine = true,
                    trailingIcon = { Text("%", style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(end = 12.dp)) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next)
                )

                // Notes
                OutlinedTextField(
                    value = notes, onValueChange = { notes = it },
                    label = { Text("Notes (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    minLines = 2
                )
            }
        },
        confirmButton = {
            val pct = pctText.toDoubleOrNull() ?: -1.0
            val validSource = applyTo != 1 || sourceId.isNotBlank()
            val validChannel = applyTo != 2 || channelId.isNotBlank()
            Button(
                onClick = {
                    val ruleType = when (applyTo) {
                        1    -> "source_contact"
                        2    -> "ad_channel"
                        3    -> "network"
                        else -> "default"
                    }
                    onSave(ruleType,
                        if (applyTo == 1) sourceId else null,
                        if (applyTo == 2) channelId else null,
                        pct, notes.ifBlank { null })
                },
                enabled = pct in 0.0..100.0 && validSource && validChannel && !loading
            ) {
                if (loading) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text(if (isEdit) "Save" else "Add Rule")
            }
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") }
    )
}

// QA#46: 12.5 -> "12.5", 40.0 -> "40" (was toInt(): decimals were cut off)
private val PAY_LABELS = mapOf("check" to "Check", "ach" to "Bank transfer (ACH)", "zelle" to "Zelle", "cash" to "Cash",
    "card" to "Card", "paypal" to "PayPal", "venmo" to "Venmo", "other" to "Other")

private fun fmtLeadPhone(d: String): String {
    val x = d.filter { it.isDigit() }.takeLast(10)
    return if (x.length == 10) "(${x.substring(0,3)}) ${x.substring(3,6)}-${x.substring(6)}" else d
}

@Composable
private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.then(Modifier.clickable(
        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
        indication = null, onClick = onClick))

private fun jsPct(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else v.toString()
