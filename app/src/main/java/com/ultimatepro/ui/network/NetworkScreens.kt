package com.ultimatepro.ui.network

import com.ultimatepro.ui.common.MondayDatePicker
import com.ultimatepro.ui.common.rememberMondayDatePickerState
import com.ultimatepro.util.asDouble
import com.ultimatepro.util.asInt

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.domain.model.CompanySearchResult
import com.ultimatepro.domain.model.ContractorAgreement
import com.ultimatepro.domain.model.ContractorConnection
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppSwitch
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.CRMCard
import com.ultimatepro.ui.common.ErrorView
import com.ultimatepro.ui.common.LoadingView
import com.ultimatepro.ui.common.SectionLabel
import com.ultimatepro.ui.common.ShineHairline
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.TimeZone
import javax.inject.Inject

// ─── ViewModel ────────────────────────────────────────────────────────────────

@HiltViewModel
class NetworkViewModel @Inject constructor(
    private val repo: CrmRepository
) : ViewModel() {

    private val _connections = MutableStateFlow<List<ContractorConnection>>(emptyList())
    val connections = _connections.asStateFlow()

    private val _selectedConnection = MutableStateFlow<ContractorConnection?>(null)
    val selectedConnection = _selectedConnection.asStateFlow()

    private val _agreements = MutableStateFlow<List<ContractorAgreement>>(emptyList())
    val agreements = _agreements.asStateFlow()

    private val _searchResults = MutableStateFlow<List<CompanySearchResult>>(emptyList())
    val searchResults = _searchResults.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading = _loading.asStateFlow()

    private val _searching = MutableStateFlow(false)
    val searching = _searching.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    private val _msg = MutableStateFlow<String?>(null)
    val msg = _msg.asStateFlow()

    fun clearMsg() { _msg.value = null }
    fun clearError() { _error.value = null }

    fun loadConnections() {
        viewModelScope.launch {
            _loading.value = true
            when (val r = repo.getConnections()) {
                is Result.Success -> _connections.value = r.data.map { it.toConnection() }
                is Result.Error   -> _error.value = r.message
            }
            _loading.value = false
        }
    }

    fun loadConnection(id: String) {
        viewModelScope.launch {
            when (val r = repo.getConnection(id)) {
                is Result.Success -> _selectedConnection.value = r.data.toConnection()
                is Result.Error   -> _error.value = r.message
            }
        }
    }

    fun loadAgreements(connectionId: String) {
        viewModelScope.launch {
            when (val r = repo.getAgreements(connectionId)) {
                is Result.Success -> _agreements.value = r.data.map { it.toAgreement() }
                is Result.Error   -> _error.value = r.message
            }
        }
    }

    fun searchCompanies(q: String, type: String) {
        if (q.isBlank()) { _searchResults.value = emptyList(); return }
        viewModelScope.launch {
            _searching.value = true
            when (val r = repo.searchCompanies(q, type)) {
                is Result.Success -> _searchResults.value = r.data.map { it.toSearchResult() }
                is Result.Error   -> _error.value = r.message
            }
            _searching.value = false
        }
    }

    fun clearSearch() { _searchResults.value = emptyList() }

    fun inviteConnection(searchValue: String, searchType: String, onDone: () -> Unit = {}) {
        viewModelScope.launch {
            _loading.value = true
            when (val r = repo.inviteConnection(mapOf("search_value" to searchValue, "search_type" to searchType))) {
                is Result.Success -> {
                    _msg.value = "Connection request sent!"
                    loadConnections()
                    onDone()
                }
                is Result.Error -> _error.value = r.message
            }
            _loading.value = false
        }
    }

    fun respondConnection(id: String, action: String) {
        viewModelScope.launch {
            when (val r = repo.respondConnection(id, action)) {
                is Result.Success -> {
                    _msg.value = if (action == "accept") "Connection accepted!" else "Connection declined"
                    loadConnections()
                    loadConnection(id)
                }
                is Result.Error -> _error.value = r.message
            }
        }
    }

    // QA#41: save one partner permission toggle, then reload the connection.
    fun setPartnerPermission(id: String, key: String, value: Boolean) {
        viewModelScope.launch {
            when (val r = repo.setPartnerPermissions(id, mapOf(key to value))) {
                is Result.Success -> { loadConnection(id); _msg.value = "Partner permissions saved" }
                is Result.Error   -> _error.value = r.message
            }
        }
    }

    fun pauseConnection(id: String) {
        viewModelScope.launch {
            when (val r = repo.pauseConnection(id)) {
                is Result.Success -> {
                    loadConnection(id)
                    loadConnections()
                }
                is Result.Error -> _error.value = r.message
            }
        }
    }

    fun proposeAgreement(
        connectionId: String,
        senderPct: Double,
        receiverPct: Double,
        reviewGoesTo: String,
        notes: String?,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            val body = buildMap<String, Any?> {
                put("connection_id", connectionId)
                put("sender_keeps_pct", senderPct)
                put("receiver_keeps_pct", receiverPct)
                put("review_goes_to", reviewGoesTo)
                if (!notes.isNullOrBlank()) put("notes", notes)
            }
            when (val r = repo.proposeAgreement(body)) {
                is Result.Success -> {
                    _msg.value = "Agreement proposal sent!"
                    loadAgreements(connectionId)
                    onDone()
                }
                is Result.Error -> _error.value = r.message
            }
        }
    }

    fun respondAgreement(
        id: String,
        connectionId: String,
        action: String,
        counterSenderPct: Double? = null,
        counterReceiverPct: Double? = null,
        counterNotes: String? = null,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            val body = buildMap<String, Any?> {
                put("action", action)
                if (action == "counter") {
                    put("counter_sender_pct", counterSenderPct)
                    put("counter_receiver_pct", counterReceiverPct)
                    if (!counterNotes.isNullOrBlank()) put("counter_notes", counterNotes)
                }
            }
            when (val r = repo.respondAgreement(id, body)) {
                is Result.Success -> {
                    _msg.value = when (action) {
                        "accept"  -> "Agreement accepted!"
                        "decline" -> "Agreement declined"
                        "counter" -> "Counter-proposal sent!"
                        else      -> "Done"
                    }
                    loadAgreements(connectionId)
                    onDone()
                }
                is Result.Error -> _error.value = r.message
            }
        }
    }

    // ── Raw map → domain helpers ──────────────────────────────────────────────

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any>.toConnection(): ContractorConnection {
        val la = (this["latest_agreement_id"] as? String)?.let {
            ContractorAgreement(
                id              = it,
                connectionId    = (this["id"] as? String) ?: "",
                proposedBy      = (this["latest_agreement_proposed_by"] as? String) ?: "",
                status          = (this["latest_agreement_status"] as? String) ?: "pending",
                senderKeptPct   = this["latest_sender_keeps_pct"].asDouble() ?: 0.0,
                receiverKeptPct = this["latest_receiver_keeps_pct"].asDouble() ?: 0.0,
                reviewGoesTo    = (this["latest_review_goes_to"] as? String) ?: "receiver"
            )
        }
        return ContractorConnection(
            id                   = (this["id"] as? String) ?: "",
            partnerCompanyId     = (this["partner_id"] as? String) ?: "",
            partnerCompanyName   = (this["partner_name"] as? String) ?: "",
            partnerUltimatecrmId = this["partner_ultimatecrm_id"] as? String,
            status               = (this["status"] as? String) ?: "pending",
            invitedBy            = this["invited_by"] as? String,
            latestAgreement      = la,
            createdAt            = this["created_at"] as? String,
            partnerPermissions   = (this["my_partner_permissions"] as? Map<*, *>)
                ?.mapNotNull { (k, v) -> (k as? String)?.let { key -> (v as? Boolean)?.let { key to it } } }?.toMap()
                ?: mapOf("collect_payments" to true, "edit_details" to false, "cancel_job" to false)
        )
    }

    private fun Map<String, Any>.toAgreement() = ContractorAgreement(
        id              = (this["id"] as? String) ?: "",
        connectionId    = (this["connection_id"] as? String) ?: "",
        proposedBy      = (this["proposed_by"] as? String) ?: "",
        status          = (this["status"] as? String) ?: "pending",
        senderKeptPct   = this["sender_keeps_pct"].asDouble() ?: 0.0,
        receiverKeptPct = this["receiver_keeps_pct"].asDouble() ?: 0.0,
        reviewGoesTo    = (this["review_goes_to"] as? String) ?: "receiver",
        notes           = this["notes"] as? String,
        createdAt       = this["created_at"] as? String,
        respondedAt     = this["responded_at"] as? String
    )

    private fun Map<String, Any>.toSearchResult() = CompanySearchResult(
        id             = (this["id"] as? String) ?: "",
        name           = (this["name"] as? String) ?: "",
        city           = this["city"] as? String,
        state          = this["state"] as? String,
        ultimatecrmId  = this["ultimatecrm_id"] as? String,
        profileMode    = this["profile_mode"] as? String
    )

    // ── Partner Report ────────────────────────────────────────────────────────

    private val _report = MutableStateFlow<Map<String, Any>?>(null)
    val report = _report.asStateFlow()

    private val _reportLoading = MutableStateFlow(false)
    val reportLoading = _reportLoading.asStateFlow()

    private val _reportSending = MutableStateFlow(false)
    val reportSending = _reportSending.asStateFlow()

    private val _reportMsg = MutableStateFlow<String?>(null)
    val reportMsg = _reportMsg.asStateFlow()

    fun clearReportMsg() { _reportMsg.value = null }

    private fun last30Days(): Pair<String, String> {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val cal = Calendar.getInstance()
        val to = sdf.format(cal.time)
        cal.add(Calendar.DAY_OF_MONTH, -30)
        return sdf.format(cal.time) to to
    }

    // QA#53 / QA#10: map the /reports/partner settlement onto the keys this screen renders
    // (summary.total_jobs/total_invoiced/your_total/their_total/balance + jobs[]). The old
    // legacy report used different names, so every figure read 0.
    @Suppress("UNCHECKED_CAST")
    private fun normalizeSettlement(raw: Map<String, Any>): Map<String, Any> {
        val weSent   = (raw["we_sent"]   as? List<Map<String, Any?>>) ?: emptyList()
        val theySent = (raw["they_sent"] as? List<Map<String, Any?>>) ?: emptyList()
        val summary  = (raw["summary"] as? Map<String, Any?>) ?: emptyMap()
        fun sum(rows: List<Map<String, Any?>>, key: String) = rows.sumOf { it[key].asDouble() ?: 0.0 }
        val all = weSent + theySent
        val jobs = weSent.map { it to "sender" } + theySent.map { it to "receiver" }
        return mapOf(
            "period" to (raw["period"] ?: emptyMap<String, Any>()),
            "connection" to mapOf("partner_name" to ((raw["actor"] as? Map<String, Any?>)?.get("name")?.toString() ?: "Partner")),
            "summary" to mapOf(
                "total_jobs"     to (summary["total_jobs"].asInt() ?: all.size),
                "total_invoiced" to sum(all, "total_sale"),
                "your_total"     to sum(all, "our_profit"),
                "their_total"    to sum(all, "their_profit"),
                "balance"        to (summary["net_balance"].asDouble() ?: 0.0),
            ),
            // David's 87: jobs still waiting for one side (not in the balance until both agree).
            "waiting" to ((raw["waiting"] as? List<Map<String, Any?>>) ?: emptyList()),
            // David 2026-12-23: jobs the sending company took back (web Reports shows the same list).
            "taken_back" to ((raw["taken_back"] as? List<Map<String, Any?>>) ?: emptyList()),
            "taken_back_owed" to (raw["taken_back_owed"].asDouble() ?: 0.0),
            "jobs" to jobs.map { (row, role) ->
                mapOf(
                    "description"   to listOfNotNull(row["ticket"]?.toString(), row["customer_name"]?.toString()?.takeIf { it.isNotBlank() }).joinToString(" · ").ifBlank { "Job" },
                    "your_role"     to role,
                    "completed_at"  to (row["closed"]?.toString() ?: row["date"]?.toString() ?: ""),
                    "invoice_total" to (row["total_sale"].asDouble() ?: 0.0),
                    "your_split"    to (row["our_profit"].asDouble() ?: 0.0),
                    // David's 102 C: parts and card fee per job, and who paid each (Us / Partner).
                    "parts"         to (row["parts"].asDouble() ?: 0.0),
                    "parts_paid_by" to (row["parts_paid_by"]?.toString() ?: ""),
                    "fees"          to (row["fees"].asDouble() ?: 0.0),
                    "fees_paid_by"  to (row["fees_paid_by"]?.toString() ?: ""),
                )
            },
        )
    }

    fun loadReport(connectionId: String, dateFrom: String? = null, dateTo: String? = null) {
        viewModelScope.launch {
            _reportLoading.value = true
            when (val r = repo.getPartnerReport(connectionId, dateFrom, dateTo)) {
                is Result.Success -> _report.value = normalizeSettlement(r.data)
                is Result.Error   -> _error.value = r.message
            }
            _reportLoading.value = false
        }
    }

    fun sendReport(
        connectionId: String,
        dateFrom: String? = null,
        dateTo: String? = null,
        recipientEmail: String? = null,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            _reportSending.value = true
            // QA#53: /reports/partner/:id/send requires from + to; default to the last 30 days
            // (the same window GET /reports/partner uses when none is given).
            val (defFrom, defTo) = last30Days()
            val body = buildMap<String, Any?> {
                put("from", dateFrom ?: defFrom)
                put("to", dateTo ?: defTo)
                put("via", "email")
                put("format", "pdf")
                // The settlement route defaults to the PARTNER owner's email. Keep the old behaviour
                // (it comes to us unless an address is typed): default = the signed-in user's email.
                (recipientEmail?.takeIf { it.isNotBlank() } ?: repo.getCurrentUser()?.email?.takeIf { it.isNotBlank() })
                    ?.let { put("recipient_email", it) }
            }
            when (val r = repo.sendPartnerReport(connectionId, body)) {
                is Result.Success -> { _reportMsg.value = "Report sent!"; onDone() }
                is Result.Error   -> _error.value = r.message
            }
            _reportSending.value = false
        }
    }
}

// ─── Status chip helpers ──────────────────────────────────────────────────────

@Composable
private fun StatusChip(status: String) {
    val (label, color) = when (status) {
        "active"   -> "Active"   to AppColors.Green
        "pending"  -> "Pending"  to AppColors.Gold
        "paused"   -> "Paused"   to AppColors.Slate
        "declined" -> "Declined" to AppColors.Red
        else       -> status.replaceFirstChar { it.uppercase() } to AppColors.Blue
    }
    Surface(
        shape  = RoundedCornerShape(20.dp),
        color  = color.copy(alpha = 0.15f)
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            style    = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color    = color
        )
    }
}

@Composable
private fun AgreementStatusChip(status: String) {
    val (label, color) = when (status) {
        "accepted"  -> "Active"   to AppColors.Green
        "pending"   -> "Pending"  to AppColors.Gold
        "declined"  -> "Declined" to AppColors.Red
        "countered" -> "Countered" to AppColors.Orange
        else        -> status.replaceFirstChar { it.uppercase() } to AppColors.Blue
    }
    Surface(shape = RoundedCornerShape(20.dp), color = color.copy(alpha = 0.15f)) {
        Text(label, modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = color)
    }
}

// ─── NetworkListScreen ────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkListScreen(
    onConnection: (String) -> Unit,
    vm: NetworkViewModel = hiltViewModel()
) {
    val connections by vm.connections.collectAsState()
    val loading     by vm.loading.collectAsState()
    val error       by vm.error.collectAsState()
    val msg         by vm.msg.collectAsState()
    var showFind    by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.loadConnections() }

    val snackState = remember { SnackbarHostState() }
    LaunchedEffect(msg) { msg?.let { snackState.showSnackbar(it); vm.clearMsg() } }
    LaunchedEffect(error) { error?.let { snackState.showSnackbar(it); vm.clearError() } }

    Scaffold(
        topBar = {
            Column {
            TopAppBar(
                title = { Text("My Network", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = { showFind = true }) {
                        Icon(Icons.Default.PersonAdd, "Find Contractor")
                    }
                    IconButton(onClick = { vm.loadConnections() }) {
                        Icon(androidx.compose.ui.res.painterResource(com.ultimatepro.R.drawable.up_refresh), "Refresh")
                    }
                }
            )
            ShineHairline()
            }
        },
        snackbarHost = { SnackbarHost(snackState) }
    ) { padding ->
        when {
            loading && connections.isEmpty() -> LoadingView()
            else -> {
                if (connections.isEmpty()) {
                    // Empty state
                    Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Default.People, null,
                                modifier = Modifier.size(64.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("No connections yet",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold)
                            Text("Connect with other contractors to share jobs",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            AppButton(
                                onClick = { showFind = true },
                                label = "Find Contractor",
                                leadingIcon = Icons.Default.PersonAdd
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        Modifier.fillMaxSize().padding(padding),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(connections) { conn ->
                            ConnectionCard(conn, onClick = { onConnection(conn.id) })
                        }
                    }
                }
            }
        }
    }

    if (showFind) {
        FindContractorSheet(vm = vm, onDismiss = { showFind = false })
    }
}

@Composable
private fun ConnectionCard(conn: ContractorConnection, onClick: () -> Unit) {
    CRMCard {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text(conn.partnerCompanyName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f))
                StatusChip(conn.status)
            }
            conn.partnerUltimatecrmId?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val agr = conn.latestAgreement
            when {
                agr == null -> Text("No agreement",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                agr.status == "accepted" -> Text(
                    "Agreement active: You ${agr.senderKeptPct.toInt()}% / Them ${agr.receiverKeptPct.toInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.Green)
                agr.status == "pending"  -> Text("Agreement pending response",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppColors.Gold)
                else -> Text("No active agreement",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ─── NetworkDetailScreen ──────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkDetailScreen(
    connectionId: String,
    onBack: () -> Unit,
    onReport: () -> Unit = {},
    vm: NetworkViewModel = hiltViewModel()
) {
    val conn       by vm.selectedConnection.collectAsState()
    val agreements by vm.agreements.collectAsState()
    val msg        by vm.msg.collectAsState()
    val error      by vm.error.collectAsState()
    var showPropose by remember { mutableStateOf(false) }
    var showCounter by remember { mutableStateOf<ContractorAgreement?>(null) }

    LaunchedEffect(connectionId) {
        vm.loadConnection(connectionId)
        vm.loadAgreements(connectionId)
    }

    val snackState = remember { SnackbarHostState() }
    LaunchedEffect(msg)   { msg?.let   { snackState.showSnackbar(it); vm.clearMsg() } }
    LaunchedEffect(error) { error?.let { snackState.showSnackbar(it); vm.clearError() } }

    Scaffold(
        topBar = {
            Column {
            TopAppBar(
                title = { Text(conn?.partnerCompanyName ?: "Connection", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") } }
            )
            ShineHairline()
            }
        },
        snackbarHost = { SnackbarHost(snackState) }
    ) { padding ->
        if (conn == null) {
            LoadingView()
        } else {
            val c = conn!!
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // ── QA#41: partner job permissions (same toggles on web) ──
                if (c.status in listOf("active", "paused")) item {
                    CRMCard {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SectionLabel("PARTNER PERMISSIONS")
                            Text("On jobs you send this partner. Notes, photos and job history are always allowed.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            listOf("collect_payments" to "Collect payments", "edit_details" to "Edit job details", "cancel_job" to "Cancel the job").forEach { (key, label) ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(label)
                                    AppSwitch(checked = c.partnerPermissions[key] == true,
                                        onCheckedChange = { v -> vm.setPartnerPermission(connectionId, key, v) })
                                }
                            }
                        }
                    }
                }
                // ── Connection status card ─────────────────────────────
                item {
                    CRMCard {
                        Column(Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SectionLabel("CONNECTION STATUS")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                StatusChip(c.status)
                                c.createdAt?.let {
                                    Text("Since ${com.ultimatepro.util.formatLocalInstant(it)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            c.partnerUltimatecrmId?.let {
                                Text("ID: $it",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (c.status in listOf("active", "paused")) {
                                AppButton(
                                    onClick = { vm.pauseConnection(connectionId) },
                                    label = if (c.status == "active") "Pause Connection" else "Resume Connection",
                                    modifier = Modifier.fillMaxWidth(),
                                    leadingIcon = if (c.status == "active") Icons.Default.Pause else Icons.Default.PlayArrow
                                )
                            }
                            if (c.status == "pending" && c.invitedBy != null) {
                                // Show accept/decline only for the non-inviting party (server enforces this too)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AppButton(
                                        onClick  = { vm.respondConnection(connectionId, "decline") },
                                        label    = "Decline",
                                        modifier = Modifier.weight(1f),
                                        labelColor = AppColors.Red
                                    )
                                    AppButton(
                                        onClick  = { vm.respondConnection(connectionId, "accept") },
                                        label    = "Accept",
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }

                // ── Agreement card ────────────────────────────────────
                item {
                    CRMCard {
                        Column(Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically) {
                                SectionLabel("AGREEMENT")
                                if (c.status == "active") {
                                    AppButton(onClick = { showPropose = true }, label = "Propose", leadingIcon = Icons.Default.Add)
                                }
                            }

                            val activeAgreement = agreements.firstOrNull { it.status == "accepted" }
                            val pendingAgreement = agreements.firstOrNull { it.status == "pending" }

                            when {
                                activeAgreement != null -> {
                                    Text("You keep ${activeAgreement.senderKeptPct.toInt()}% when sending jobs",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold, color = AppColors.Green)
                                    Text("They keep ${activeAgreement.receiverKeptPct.toInt()}% when receiving jobs",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("Reviews go to: ${activeAgreement.reviewGoesTo.replaceFirstChar { it.uppercase() }}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                pendingAgreement != null -> {
                                    Row(verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        AgreementStatusChip("pending")
                                        Text("${pendingAgreement.senderKeptPct.toInt()}% / ${pendingAgreement.receiverKeptPct.toInt()}%",
                                            style = MaterialTheme.typography.bodySmall)
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        AppButton(
                                            onClick  = { showCounter = pendingAgreement },
                                            label    = "Counter",
                                            modifier = Modifier.weight(1f)
                                        )
                                        AppButton(
                                            onClick = { vm.respondAgreement(pendingAgreement.id, connectionId, "decline") },
                                            label = "Decline",
                                            modifier = Modifier.weight(1f),
                                            labelColor = AppColors.Red
                                        )
                                        AppButton(
                                            onClick = { vm.respondAgreement(pendingAgreement.id, connectionId, "accept") },
                                            label = "Accept",
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                                else -> Text("No active agreement. Propose terms to start sharing jobs.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }

                // ── Agreement history ─────────────────────────────────
                if (agreements.size > 1) {
                    item { SectionLabel("AGREEMENT HISTORY") }
                    items(agreements.drop(if (agreements.firstOrNull()?.status in listOf("accepted","pending")) 1 else 0)) { agr ->
                        CRMCard {
                            Row(Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("${agr.senderKeptPct.toInt()}% / ${agr.receiverKeptPct.toInt()}%",
                                    style = MaterialTheme.typography.bodySmall)
                                AgreementStatusChip(agr.status)
                            }
                        }
                    }
                }

                // ── Partner Reports button ────────────────────────────
                item {
                    AppButton(
                        onClick  = onReport,
                        label    = "Partner Reports",
                        modifier = Modifier.fillMaxWidth(),
                        leadingIcon = Icons.Default.Assessment
                    )
                }
            }
        }
    }

    if (showPropose) {
        AgreementProposalSheet(
            connectionId = connectionId,
            vm           = vm,
            onDismiss    = { showPropose = false }
        )
    }

    showCounter?.let { pendingAgr ->
        AgreementProposalSheet(
            connectionId   = connectionId,
            vm             = vm,
            counterTo      = pendingAgr,
            onDismiss      = { showCounter = null }
        )
    }
}

// ─── AgreementProposalSheet ───────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgreementProposalSheet(
    connectionId: String,
    vm: NetworkViewModel,
    counterTo: ContractorAgreement? = null,
    onDismiss: () -> Unit
) {
    var senderPctText   by remember { mutableStateOf(counterTo?.senderKeptPct?.toInt()?.toString() ?: "50") }
    var receiverPctText by remember { mutableStateOf(counterTo?.receiverKeptPct?.toInt()?.toString() ?: "50") }
    var reviewGoesTo    by remember { mutableStateOf(counterTo?.reviewGoesTo ?: "receiver") }
    var notes           by remember { mutableStateOf("") }
    var editingField    by remember { mutableStateOf<String?>(null) }  // "sender" or "receiver"

    // Auto-balance the other field
    fun onSenderChange(v: String) {
        senderPctText = v
        val n = v.toIntOrNull()
        if (n != null && n in 0..100) receiverPctText = (100 - n).toString()
    }
    fun onReceiverChange(v: String) {
        receiverPctText = v
        val n = v.toIntOrNull()
        if (n != null && n in 0..100) senderPctText = (100 - n).toString()
    }

    val senderPct   = senderPctText.toDoubleOrNull()
    val receiverPct = receiverPctText.toDoubleOrNull()
    val valid       = senderPct != null && receiverPct != null &&
                      Math.abs(senderPct + receiverPct - 100.0) < 0.01

    ModalBottomSheet(onDismissRequest = onDismiss, windowInsets = WindowInsets(0)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                if (counterTo != null) "Counter Proposal" else "Propose Agreement Terms",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Text("When receiving a job from them, you keep:",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value         = senderPctText,
                onValueChange = { onSenderChange(it.filter { c -> c.isDigit() }.take(3)) },
                label         = { Text("You keep %") },
                suffix        = { Text("%") },
                singleLine    = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                modifier      = Modifier.fillMaxWidth()
            )

            Text("They keep when receiving a job from you:",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value         = receiverPctText,
                onValueChange = { onReceiverChange(it.filter { c -> c.isDigit() }.take(3)) },
                label         = { Text("They keep %") },
                suffix        = { Text("%") },
                singleLine    = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                modifier      = Modifier.fillMaxWidth()
            )

            if (!valid) {
                Text("Percentages must add up to 100%",
                    style = MaterialTheme.typography.bodySmall, color = AppColors.Red)
            }

            // Review goes to — segmented control
            Text("Reviews go to:", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("sender" to "Sender", "receiver" to "Receiver", "both" to "Both").forEach { (value, label) ->
                    val selected = reviewGoesTo == value
                    FilterChip(
                        selected = selected,
                        onClick  = { reviewGoesTo = value },
                        label    = { Text(label) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            OutlinedTextField(
                value         = notes,
                onValueChange = { notes = it },
                label         = { Text("Notes (optional)") },
                minLines      = 2,
                modifier      = Modifier.fillMaxWidth()
            )

            AppButton(
                onClick = {
                    if (valid) {
                        if (counterTo != null) {
                            vm.respondAgreement(
                                id               = counterTo.id,
                                connectionId     = connectionId,
                                action           = "counter",
                                counterSenderPct = senderPct,
                                counterReceiverPct = receiverPct,
                                counterNotes     = notes.ifBlank { null },
                                onDone           = onDismiss
                            )
                        } else {
                            vm.proposeAgreement(
                                connectionId = connectionId,
                                senderPct    = senderPct!!,
                                receiverPct  = receiverPct!!,
                                reviewGoesTo = reviewGoesTo,
                                notes        = notes.ifBlank { null },
                                onDone       = onDismiss
                            )
                        }
                    }
                },
                label = if (counterTo != null) "Send Counter-Proposal" else "Send Proposal",
                enabled  = valid,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

// ─── FindContractorSheet ──────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FindContractorSheet(
    vm: NetworkViewModel,
    onDismiss: () -> Unit
) {
    val searchResults by vm.searchResults.collectAsState()
    val searching     by vm.searching.collectAsState()
    val loading       by vm.loading.collectAsState()
    val error         by vm.error.collectAsState()

    var searchType  by remember { mutableStateOf("phone") }
    var searchQuery by remember { mutableStateOf("") }

    val typeOptions = listOf("phone" to "Phone", "email" to "Email", "ultimatecrm_id" to "UCM ID")

    ModalBottomSheet(onDismissRequest = { vm.clearSearch(); onDismiss() }, windowInsets = WindowInsets(0)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("Find a Contractor",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold)

            // Search type tabs
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                typeOptions.forEach { (value, label) ->
                    FilterChip(
                        selected = searchType == value,
                        onClick  = { searchType = value; vm.clearSearch() },
                        label    = { Text(label, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            OutlinedTextField(
                value         = searchQuery,
                onValueChange = { searchQuery = it },
                label         = { Text(typeOptions.first { it.first == searchType }.second) },
                singleLine    = true,
                trailingIcon  = {
                    if (searching) CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    else IconButton(onClick = { vm.searchCompanies(searchQuery, searchType) }) {
                        Icon(Icons.Default.Search, "Search")
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.searchCompanies(searchQuery, searchType) }),
                modifier      = Modifier.fillMaxWidth()
            )

            error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = AppColors.Red)
            }

            if (searchResults.isEmpty() && !searching && searchQuery.isNotBlank()) {
                Text("No results found",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            searchResults.forEach { result ->
                CRMCard {
                    Row(
                        Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(result.name, fontWeight = FontWeight.SemiBold)
                            val location = listOfNotNull(result.city, result.state).joinToString(", ")
                            if (location.isNotBlank()) {
                                Text(location, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            result.ultimatecrmId?.let {
                                Text(it, style = MaterialTheme.typography.labelSmall,
                                    color = AppColors.Blue)
                            }
                        }
                        AppButton(
                            onClick  = {
                                // Prefer UCM ID (globally unique); fall back to the query that found this result
                                val (sv, st) = if (result.ultimatecrmId != null)
                                    result.ultimatecrmId to "ultimatecrm_id"
                                else
                                    searchQuery to searchType
                                vm.inviteConnection(sv, st) { vm.clearSearch(); onDismiss() }
                            },
                            label    = "Connect",
                            enabled  = !loading
                        )
                    }
                }
            }
        }
    }
}

// ─── PartnerReportScreen ──────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PartnerReportScreen(
    connectionId: String,
    onBack: () -> Unit,
    initialFrom: String = "",   // opened from Reports > Partners with the Reports period
    initialTo: String = "",
    vm: NetworkViewModel = hiltViewModel()
) {
    val report        by vm.report.collectAsState()
    val reportLoading by vm.reportLoading.collectAsState()
    val error         by vm.error.collectAsState()
    val reportMsg     by vm.reportMsg.collectAsState()

    var dateFrom by remember { mutableStateOf(initialFrom) }
    var dateTo   by remember { mutableStateOf(initialTo) }
    var showSend by remember { mutableStateOf(false) }
    var showFromPicker by remember { mutableStateOf(false) }
    var showToPicker   by remember { mutableStateOf(false) }
    val fromPickerState = rememberMondayDatePickerState()
    val toPickerState   = rememberMondayDatePickerState()

    LaunchedEffect(Unit) { vm.loadReport(connectionId, dateFrom.ifBlank { null }, dateTo.ifBlank { null }) }

    val snackState = remember { SnackbarHostState() }
    // Export (PDF / CSV) of the settlement shown, same as web Reports partner tab (GET /reports/partner/:id?format=).
    val exportVm: com.ultimatepro.ui.payroll.ReportToolsViewModel = hiltViewModel()
    val exportCtx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { exportVm.msg.collect { snackState.showSnackbar(it) } }
    LaunchedEffect(reportMsg) { reportMsg?.let { snackState.showSnackbar(it); vm.clearReportMsg() } }
    LaunchedEffect(error)     { error?.let     { snackState.showSnackbar(it); vm.clearError() } }

    @Suppress("UNCHECKED_CAST")
    fun reportSummary()    = (report?.get("summary")    as? Map<String, Any>)
    @Suppress("UNCHECKED_CAST")
    fun reportJobs()       = (report?.get("jobs")       as? List<Map<String, Any>>) ?: emptyList()
    @Suppress("UNCHECKED_CAST")
    fun reportPeriod()     = (report?.get("period")     as? Map<String, Any>)
    @Suppress("UNCHECKED_CAST")
    fun reportConnection() = (report?.get("connection") as? Map<String, Any>)

    Scaffold(
        topBar = {
            Column {
            TopAppBar(
                title = {
                    val partnerName = reportConnection()?.get("partner_name") as? String ?: "Partner"
                    Text("Report: $partnerName", fontWeight = FontWeight.Bold)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") }
                },
                actions = {
                    if (report != null) {
                        val pFrom = dateFrom.ifBlank { reportPeriod()?.get("from")?.toString().orEmpty() }
                        val pTo   = dateTo.ifBlank { reportPeriod()?.get("to")?.toString().orEmpty() }
                        com.ultimatepro.ui.common.ExportChoiceButton(iconOnly = true, onExport = { f ->
                            exportVm.export(exportCtx, "partner", connectionId, pFrom.take(10), pTo.take(10), f, "partner-report")
                        })
                    }
                    IconButton(onClick = {
                        vm.loadReport(connectionId, dateFrom.ifBlank { null }, dateTo.ifBlank { null })
                    }) { Icon(androidx.compose.ui.res.painterResource(com.ultimatepro.R.drawable.up_refresh), "Refresh") }
                }
            )
            ShineHairline()
            }
        },
        floatingActionButton = {
            if (report != null) {
                AppButton(
                    onClick = { showSend = true },
                    label   = "Send Report",
                    leadingIcon = Icons.Default.Send
                )
            }
        },
        snackbarHost = { SnackbarHost(snackState) }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Date range filter
            item {
                CRMCard {
                    Column(Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        SectionLabel("DATE RANGE")
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value         = if (dateFrom.isNotBlank()) formatNetDate(dateFrom) else "",
                                onValueChange = {},
                                label         = { Text("From") },
                                placeholder   = { Text("Tap to select") },
                                readOnly      = true,
                                singleLine    = true,
                                trailingIcon  = { Icon(Icons.Default.CalendarMonth, null) },
                                enabled       = false,
                                colors        = OutlinedTextFieldDefaults.colors(
                                    disabledTextColor         = MaterialTheme.colorScheme.onSurface,
                                    disabledBorderColor       = MaterialTheme.colorScheme.outline,
                                    disabledLabelColor        = MaterialTheme.colorScheme.onSurfaceVariant,
                                    disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    disabledPlaceholderColor  = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier      = Modifier.weight(1f).clickable { showFromPicker = true }
                            )
                            OutlinedTextField(
                                value         = if (dateTo.isNotBlank()) formatNetDate(dateTo) else "",
                                onValueChange = {},
                                label         = { Text("To") },
                                placeholder   = { Text("Tap to select") },
                                readOnly      = true,
                                singleLine    = true,
                                trailingIcon  = { Icon(Icons.Default.CalendarMonth, null) },
                                enabled       = false,
                                colors        = OutlinedTextFieldDefaults.colors(
                                    disabledTextColor         = MaterialTheme.colorScheme.onSurface,
                                    disabledBorderColor       = MaterialTheme.colorScheme.outline,
                                    disabledLabelColor        = MaterialTheme.colorScheme.onSurfaceVariant,
                                    disabledTrailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    disabledPlaceholderColor  = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier      = Modifier.weight(1f).clickable { showToPicker = true }
                            )
                        }
                        AppButton(
                            onClick  = { vm.loadReport(connectionId, dateFrom.ifBlank { null }, dateTo.ifBlank { null }) },
                            label    = "Load Report",
                            modifier = Modifier.fillMaxWidth(),
                            enabled  = !reportLoading,
                            loading  = reportLoading
                        )
                    }
                }
            }

            if (reportLoading && report == null) {
                item { LoadingView() }
                return@LazyColumn
            }

            report?.let {
                // Summary card
                reportSummary()?.let { summary ->
                    item {
                        CRMCard {
                            Column(Modifier.fillMaxWidth().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                SectionLabel("SUMMARY")
                                reportPeriod()?.let { period ->
                                    val from = (period["from"] as? String)?.take(10) ?: "All time"
                                    val to   = (period["to"]   as? String)?.take(10) ?: "Today"
                                    Text("Period: $from → $to",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                HorizontalDivider()

                                @Composable fun sRow(label: String, value: String) {
                                    Row(Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(label, style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(value, style = MaterialTheme.typography.bodySmall)
                                    }
                                }

                                val totalJobs     = summary["total_jobs"].asInt()    ?: 0
                                val totalInvoiced = summary["total_invoiced"].asDouble() ?: 0.0
                                val yourTotal     = summary["your_total"].asDouble() ?: 0.0
                                val theirTotal    = summary["their_total"].asDouble() ?: 0.0
                                val balance       = summary["balance"].asDouble() ?: 0.0
                                sRow("Total Jobs",      totalJobs.toString())
                                sRow("Total Invoiced",  "$${"%.2f".format(totalInvoiced)}")
                                sRow("Your Earnings",   "$${"%.2f".format(yourTotal)}")
                                sRow("Their Earnings",  "$${"%.2f".format(theirTotal)}")
                                HorizontalDivider()
                                Row(Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text("Balance",
                                        style      = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold)
                                    val balColor = when {
                                        balance > 0  -> AppColors.Green
                                        balance < 0  -> AppColors.Red
                                        else         -> MaterialTheme.colorScheme.onSurface
                                    }
                                    val balLabel = when {
                                        balance > 0  -> "$${"%.2f".format(balance)} owed to you"
                                        balance < 0  -> "$${"%.2f".format(-balance)} you owe"
                                        else         -> "Even"
                                    }
                                    Text(balLabel,
                                        style      = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color      = balColor)
                                }
                            }
                        }
                    }
                }

                // David's 87: jobs still waiting for one side (web Reports shows the same list).
                @Suppress("UNCHECKED_CAST")
                val waiting = (report?.get("waiting") as? List<Map<String, Any?>>) ?: emptyList()
                if (waiting.isNotEmpty()) {
                    item { SectionLabel("WAITING (NOT IN THE BALANCE YET)") }
                    items(waiting) { w ->
                        CRMCard {
                            Text(listOfNotNull(w["job_number"]?.toString(), w["title"]?.toString()?.takeIf { it.isNotBlank() }).joinToString(" · ") +
                                " · waiting for " + (if (w["waiting_for"] == "you") "you" else "your partner") +
                                (if (w["has_change"] == true) " (change proposed)" else ""),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().padding(12.dp))
                        }
                    }
                }
                // David 2026-12-23: jobs the sending company took back. Money the partner had already
                // collected is owed between the two (not in the balance above). Same list on web.
                @Suppress("UNCHECKED_CAST")
                val takenBack = (report?.get("taken_back") as? List<Map<String, Any?>>) ?: emptyList()
                if (takenBack.isNotEmpty()) {
                    item { SectionLabel("TAKEN BACK (NOT IN THE BALANCE ABOVE)") }
                    items(takenBack) { t ->
                        val o = t["owed"].asDouble() ?: 0.0
                        CRMCard {
                            Text(listOfNotNull(t["job_number"]?.toString(), t["title"]?.toString()?.takeIf { it.isNotBlank() }).joinToString(" · ") +
                                " · taken back by " + (if (t["taken_by"] == "you") "you" else "your partner") + " · " +
                                when { o > 0 -> "they owe you " + com.ultimatepro.ui.common.formatMoney(o); o < 0 -> "you owe them " + com.ultimatepro.ui.common.formatMoney(-o); else -> "nothing owed" },
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().padding(12.dp).testTag("partner-taken-back"))
                        }
                    }
                    val tbOwed = report?.get("taken_back_owed").asDouble() ?: 0.0
                    if (tbOwed != 0.0) item {
                        Text(if (tbOwed > 0) "They owe you " + com.ultimatepro.ui.common.formatMoney(tbOwed) + " for jobs taken back"
                             else "You owe them " + com.ultimatepro.ui.common.formatMoney(-tbOwed) + " for jobs taken back",
                            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 4.dp).testTag("partner-taken-back-total"))
                    }
                }
                // Jobs list
                val jobs = reportJobs()
                if (jobs.isNotEmpty()) {
                    item { SectionLabel("COMPLETED JOBS") }
                    items(jobs) { job ->
                        CRMCard {
                            Column(Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text((job["description"] as? String) ?: "Job",
                                        style      = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier   = Modifier.weight(1f))
                                    val role = (job["your_role"] as? String) ?: ""
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = if (role == "sender") AppColors.Blue.copy(alpha = 0.15f)
                                                else AppColors.Green.copy(alpha = 0.15f)
                                    ) {
                                        Text(
                                            if (role == "sender") "Sent" else "Received",
                                            modifier   = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            style      = MaterialTheme.typography.labelSmall,
                                            color      = if (role == "sender") AppColors.Blue else AppColors.Green,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                (job["completed_at"] as? String)?.let { at ->
                                    Text("Completed: ${com.ultimatepro.util.formatLocalInstant(at)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                val partsAmt = job["parts"].asDouble() ?: 0.0
                                val feeAmt = job["fees"].asDouble() ?: 0.0
                                if (partsAmt > 0 || feeAmt > 0) Text(
                                    listOfNotNull(
                                        if (partsAmt > 0) "Parts " + com.ultimatepro.ui.common.formatMoney(partsAmt) + (job["parts_paid_by"]?.toString()?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") else null,
                                        if (feeAmt > 0) "Card fee " + com.ultimatepro.ui.common.formatMoney(feeAmt) + (job["fees_paid_by"]?.toString()?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: "") else null,
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Invoice: $${"%.2f".format(job["invoice_total"].asDouble() ?: 0.0)}",
                                        style = MaterialTheme.typography.bodySmall)
                                    Text("Your split: $${"%.2f".format(job["your_split"].asDouble() ?: 0.0)}",
                                        style      = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color      = AppColors.Green)
                                }
                            }
                        }
                    }
                } else {
                    item {
                        Box(Modifier.fillMaxWidth().padding(32.dp),
                            contentAlignment = Alignment.Center) {
                            Text("No completed jobs in this period",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }

    if (showSend) {
        SendReportSheet(
            connectionId = connectionId,
            dateFrom     = dateFrom.ifBlank { null },
            dateTo       = dateTo.ifBlank { null },
            vm           = vm,
            onDismiss    = { showSend = false }
        )
    }

    if (showFromPicker) {
        DatePickerDialog(
            onDismissRequest = { showFromPicker = false },
            confirmButton = {
                AppButton(onClick = {
                    fromPickerState.selectedDateMillis?.let { dateFrom = netMillisToIso(it) }
                    showFromPicker = false
                }, label = "OK")
            },
            dismissButton = { AppButton(onClick = { showFromPicker = false }, label = "Cancel") }
        ) { MondayDatePicker(state = fromPickerState) }
    }
    if (showToPicker) {
        DatePickerDialog(
            onDismissRequest = { showToPicker = false },
            confirmButton = {
                AppButton(onClick = {
                    toPickerState.selectedDateMillis?.let { dateTo = netMillisToIso(it) }
                    showToPicker = false
                }, label = "OK")
            },
            dismissButton = { AppButton(onClick = { showToPicker = false }, label = "Cancel") }
        ) { MondayDatePicker(state = toPickerState) }
    }
}

// ─── SendReportSheet ──────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SendReportSheet(
    connectionId: String,
    dateFrom: String?,
    dateTo: String?,
    vm: NetworkViewModel,
    onDismiss: () -> Unit
) {
    val sending by vm.reportSending.collectAsState()
    var recipientEmail by remember { mutableStateOf("") }

    ModalBottomSheet(onDismissRequest = onDismiss, windowInsets = WindowInsets(0)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("Send Partner Report",
                style      = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold)

            Text("The settlement PDF is emailed to you (your login email). Enter a partner address to send it to them instead.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)

            OutlinedTextField(
                value         = recipientEmail,
                onValueChange = { recipientEmail = it },
                label         = { Text("Send to instead (optional)") },
                singleLine    = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier      = Modifier.fillMaxWidth()
            )

            AppButton(
                onClick = {
                    vm.sendReport(
                        connectionId   = connectionId,
                        dateFrom       = dateFrom,
                        dateTo         = dateTo,
                        recipientEmail = recipientEmail.ifBlank { null },
                        onDone         = onDismiss
                    )
                },
                label       = "Send Report",
                modifier    = Modifier.fillMaxWidth(),
                enabled     = !sending,
                loading     = sending,
                leadingIcon = Icons.Default.Send
            )
        }
    }
}

private fun netMillisToIso(millis: Long): String {
    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
    cal.timeInMillis = millis
    return "%04d-%02d-%02d".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
}

private fun formatNetDate(isoDate: String): String = try {
    val p = isoDate.split("-")
    val months = listOf("Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec")
    "${months[p[1].toInt() - 1]} ${p[2].toInt()}, ${p[0]}"
} catch (e: Exception) { isoDate }
