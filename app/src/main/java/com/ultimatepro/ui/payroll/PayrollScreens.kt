package com.ultimatepro.ui.payroll

import com.ultimatepro.ui.common.AppButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.ultimatepro.data.repository.*
import com.ultimatepro.domain.model.User
import com.ultimatepro.ui.common.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import com.ultimatepro.ui.dashboard.TimesheetViewModel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import javax.inject.Inject

// P2.23: the backend returns SUM(numeric)/pct fields as JSON STRINGS ("780.00", "40.00",
// "3"). `as? Number` was null on strings → every money/commission field defaulted to 0
// (Reports/Payroll showed $0 despite correct backend data). These parse String OR Number.
private fun numD(v: Any?): Double = when (v) {
    is Number -> v.toDouble()
    is String -> v.toDoubleOrNull() ?: 0.0
    else -> 0.0
}
private fun numI(v: Any?): Int = numD(v).toInt()
// P2.27 F-c: report rows showed raw ISO ("2026-07-07T00:00:00.000Z"). Format YYYY-MM-DD → "Jul 7, 2026".
private val REPORT_MONTHS = listOf("Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec")
private fun fmtReportDate(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    val p = raw.take(10).split("-")
    return if (p.size == 3) "${REPORT_MONTHS.getOrElse((p[1].toIntOrNull() ?: 1) - 1) { p[1] }} ${p[2].toIntOrNull() ?: p[2]}, ${p[0]}" else raw.take(10)
}
private fun numDN(v: Any?): Double? = when (v) {   // nullable: null = field absent
    is Number -> v.toDouble()
    is String -> v.toDoubleOrNull()
    else -> null
}
// David 2026-12-23: the Payroll card says who owes whom like the tech report (web payrollShared owed*).
private fun owedAmount(t: TechPaySummary): Double = t.settle_total?.let { kotlin.math.abs(it) } ?: t.balance_owed
private fun owedLabel(t: TechPaySummary, old: String): String = when (t.settle_direction) {
    "tech_owes" -> "owes the company"; "company_owes" -> "the company owes"; "even" -> "even"; else -> old }
private fun owedColor(t: TechPaySummary) = when (t.settle_direction) {
    "tech_owes" -> AppColors.Green; "company_owes" -> AppColors.Red; "even" -> AppColors.Slate
    else -> if (t.balance_owed > 0) AppColors.Green else AppColors.Slate }

// ── Data classes ────────────────────────────────────────────────────────────

data class TechPaySummary(
    val id: String = "",
    val first_name: String = "",
    val last_name: String = "",
    val color: String = "#1565C0",
    val hourly_rate: Double = 0.0,
    val commission_pct: Double = 0.0,
    val jobs_count: Int = 0,
    val total_sales: Double = 0.0,
    val total_material: Double = 0.0,
    val gross_earnings: Double = 0.0,
    val total_hours: Double = 0.0,
    val pending_bonuses: Double = 0.0,
    val pending_deductions: Double = 0.0,
    val balance_owed: Double = 0.0,
    val is_roster: Boolean = false,   // P2.27: actor type for the new /reports/{actor} drill routing
    val is_source: Boolean = false,
    val salary_amount: Double = 0.0,  // David's 93: salary included in this period
    // Refund on a job that was already paid: a minus line on this pay (payroll/summary adjustments).
    val adjustments: List<PayAdjustment> = emptyList(),
    // David 2026-12-23: who owes whom, the same as the tech report (pay minus the money the tech
    // holds). + = the tech owes the company. Null for sources (old balance shown).
    val settle_total: Double? = null,
    val settle_direction: String? = null,
    val settle_text: String? = null,
) {
    val fullName get() = "$first_name $last_name".trim()
    val initials get() = "${first_name.take(1)}${last_name.take(1)}".uppercase()
    val actorType get() = if (is_source) "source" else if (is_roster) "roster" else "tech"
}

data class JobReportRow(
    val job_id: String = "",
    val job_number: String = "",
    val job_title: String = "",
    val job_date: String = "",
    val job_source: String? = null,
    val customer_name: String = "",
    val customer_phone: String? = null,
    val address: String = "",
    val city: String = "",
    val state: String = "",
    val tech_name: String? = null,
    val tech_color: String? = null,
    val total_sale: Double = 0.0,
    val material_cost: Double = 0.0,
    val net_profit: Double = 0.0,
    val source_cost: Double = 0.0,
    val tech_profit: Double = 0.0,
    val company_profit: Double = 0.0,
    val hours_worked: Double = 0.0,
    val pay_type: String = "commission",
    val earning_paid: Boolean = false,
    val invoice_number: String? = null
)

data class TechJobRow(
    val job_id: String = "",
    val job_number: String = "",
    val job_title: String = "",
    val job_date: String = "",
    val job_source: String? = null,
    val customer_name: String = "",
    val address: String = "",
    val city: String = "",
    val total_sale: Double = 0.0,
    val material_cost: Double = 0.0,
    val profit: Double = 0.0,
    val hours_worked: Double = 0.0,
    val pay_type: String = "commission",
    val paid: Boolean = false
)

data class BonusRow(
    val id: String = "",
    val amount: Double = 0.0,
    val reason: String = "",
    val paid: Boolean = false,
    val created_at: String? = null
)

data class DeductionRow(
    val id: String = "",
    val amount: Double = 0.0,
    val reason: String = "",
    val deduction_type: String = "other",
    val applied: Boolean = false,
    val created_at: String? = null
)

// ── ViewModel ───────────────────────────────────────────────────────────────

data class PayrollState(
    val loading: Boolean = true,
    val summaryLoading: Boolean = false,
    val actorReportLoading: Boolean = false,   // P2.27: per-actor /reports/{actor} drill
    val jobReportLoading: Boolean = false,
    val techSummaries: List<TechPaySummary> = emptyList(),
    val totalSales: Double = 0.0,
    val totalTechCost: Double = 0.0,
    val totalCompanyProfit: Double = 0.0,
    val totalMaterial: Double = 0.0,
    val totalSourceCost: Double = 0.0,
    val totalJobs: Int = 0,
    val jobReport: List<JobReportRow> = emptyList(),
    val jobReportTotals: Map<String, Any> = emptyMap(),
    val selectedActorReport: Map<String, Any?> = emptyMap(),   // P2.27: Bundle-4 per-actor report payload
    val techs: List<User> = emptyList(),
    val period: String = "this_month",   // P2.20 + David 2026-12-18 (2): REPORT_CHIPS ids, month to date by default
    val customFrom: String = "",
    val customTo: String = "",
    val error: String? = null,
    val message: String? = null,
    // David's 92: all-time unpaid balance per person (any date) + who may mark jobs paid.
    val unpaid: Map<String, Double> = emptyMap(),
    val canPayOut: Boolean = false,
    val canEditEarnings: Boolean = false,   // David 2026-12-23: remove a "Job moved" line (accounting_earnings full)
    // David's 102 (B/D): Send / Export and source paid marks follow the same keys as web.
    val canReportsView: Boolean = false,
    val canSettleSources: Boolean = false,
    val canSeeSourceRates: Boolean = false,
    val balances: Map<String, Any?>? = null,   // David's 102 D: GET /reports/balances
    // GET /payroll summary: own_only = true (totals null) for people who see only their own pay.
    val ownOnly: Boolean = false,
    val rangeFrom: String = "",   // the dates the summary covers (server "period"), used by Export
    val rangeTo: String = "",
)

@HiltViewModel
class PayrollViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {

    private val _state = MutableStateFlow(PayrollState())
    val state: StateFlow<PayrollState> = _state.asStateFlow()

    private val gson = Gson()

    init {
        viewModelScope.launch {
            val techsResult = repo.getTechnicians()
            _state.update { it.copy(techs = (techsResult as? Result.Success)?.data ?: emptyList()) }
            loadSummary("this_month")   // P2.20: match web Payroll month-to-date default
            val perms = repo.getMyPermissions().ifEmpty { repo.getStoredPermissions() }
            _state.update { it.copy(canEditEarnings = com.ultimatepro.domain.model.canPermission(perms, "accounting_earnings", "full"),
                canPayOut = com.ultimatepro.domain.model.canPermission(perms, "accounting_earnings", "full") &&
                com.ultimatepro.domain.model.canDo(perms, "approve_payout"),
                canReportsView = com.ultimatepro.domain.model.canPermission(perms, "reports", "view"),
                canSettleSources = com.ultimatepro.domain.model.canDo(perms, "settle_sources"),
                canSeeSourceRates = com.ultimatepro.domain.model.canDo(perms, "see_source_rates")) }
            loadUnpaid()
        }
    }

    // Payroll export (same as web Payroll): GET /reports/earnings/export, PDF or CSV, for the dates shown.
    fun exportEarnings(context: android.content.Context, format: String) {
        val f = _state.value.rangeFrom; val t = _state.value.rangeTo
        if (f.isBlank() || t.isBlank()) return
        viewModelScope.launch {
            when (val r = repo.exportEarningsCsv(f, t, format)) {
                is Result.Success -> {
                    val file = com.ultimatepro.ui.common.saveExportToDownloads(context, r.data.bytes(), "payroll-$f-to-$t", format)
                    _state.update { it.copy(message = if (file != null) "$file saved to Downloads" else "Could not save the file") }
                }
                is Result.Error -> _state.update { it.copy(error = r.message ?: "Export failed") }
            }
        }
    }

    // David's 92: GET /payroll/unpaid -> [{id, is_roster, name, unpaid_jobs, unpaid_balance}]
    fun loadUnpaid() {
        viewModelScope.launch {
            val r = repo.getUnpaid()
            if (r is Result.Success) _state.update { it.copy(unpaid = r.data.associate { u -> u["id"].toString() to numD(u["unpaid_balance"]) }) }
        }
    }

    // David's 92: per-job Paid / Unpaid (POST /payroll/earnings/job/:jobId/paid).
    fun setJobPaid(jobId: String, paid: Boolean, after: () -> Unit) {
        viewModelScope.launch {
            when (val r = repo.setJobPaid(jobId, paid)) {
                is Result.Success -> { loadUnpaid(); after() }
                is Result.Error -> _state.update { it.copy(error = r.message) }
            }
        }
    }

    // David 2026-12-23: the owner lets a moved tech keep money already paid (removes the minus line).
    fun keepMoved(earningId: String, done: (String) -> Unit) {
        viewModelScope.launch {
            when (val r = repo.keepMovedEarning(earningId)) {
                is Result.Success -> { done("Line removed. They keep the money."); val st = _state.value; loadSummary(st.period, st.customFrom, st.customTo) }
                is Result.Error -> done(r.message ?: "Could not remove the line")
            }
        }
    }

    fun loadSummary(period: String, from: String = "", to: String = "") {
        viewModelScope.launch {
            _state.update { it.copy(summaryLoading = true, period = period, customFrom = from, customTo = to) }
            val params = buildPeriodParams(period, from, to)
            when (val r = repo.getPayrollSummary(params)) {
                is Result.Success -> {
                    val data = r.data
                    @Suppress("UNCHECKED_CAST")
                    val techList = (data["techs"] as? List<Map<String, Any>>) ?: emptyList()
                    @Suppress("UNCHECKED_CAST")
                    val totals = (data["totals"] as? Map<String, Any>) ?: emptyMap()

                    _state.update { it.copy(
                        summaryLoading  = false,
                        techSummaries   = techList.map { parseTechSummary(it) },
                        totalSales      = numD(totals["total_sales"]),
                        totalMaterial   = numD(totals["total_material"]),
                        totalSourceCost = numD(totals["total_source_cost"]),
                        totalTechCost   = numD(totals["total_tech_cost"]),
                        totalCompanyProfit = numD(totals["total_company_profit"]),
                        totalJobs       = numI(totals["total_jobs"]),
                        ownOnly         = data["own_only"] == true,
                        loading         = false,
                    )}
                    // David's 102 D (item 16): who owes whom for the same dates (403 = not allowed, card hidden).
                    @Suppress("UNCHECKED_CAST")
                    val per = (data["period"] as? Map<String, Any?>) ?: emptyMap()
                    val bf = per["from"]?.toString()?.take(10); val bt = per["to"]?.toString()?.take(10)
                    _state.update { it.copy(rangeFrom = bf.orEmpty(), rangeTo = bt.orEmpty()) }
                    if (bf != null && bt != null) {
                        val br = repo.getBalances(mapOf("from" to bf, "to" to bt))
                        @Suppress("UNCHECKED_CAST")
                        _state.update { it.copy(balances = (br as? Result.Success)?.data as? Map<String, Any?>) }
                    }
                }
                is Result.Error -> _state.update { it.copy(summaryLoading = false, error = r.message, loading = false) }
            }
        }
    }

    fun loadJobReport(period: String, from: String = "", to: String = "", techId: String? = null) {
        viewModelScope.launch {
            _state.update { it.copy(jobReportLoading = true) }
            val params = buildPeriodParams(period, from, to) + if (techId != null) mapOf("tech_id" to techId) else emptyMap()
            when (val r = repo.getJobReport(params)) {
                is Result.Success -> {
                    val data = r.data
                    @Suppress("UNCHECKED_CAST")
                    val jobs = (data["jobs"] as? List<Map<String, Any>>) ?: emptyList()
                    @Suppress("UNCHECKED_CAST")
                    val totals = (data["totals"] as? Map<String, Any>) ?: emptyMap()
                    _state.update { it.copy(
                        jobReportLoading = false,
                        jobReport = jobs.map { parseJobRow(it) },
                        jobReportTotals = totals
                    )}
                }
                is Result.Error -> _state.update { it.copy(jobReportLoading = false, error = r.message) }
            }
        }
    }

    // P2.27 (Bundle 4): drill an actor (tech/roster/source/partner/self) onto the NEW
    // /reports/{actor} endpoints that web + the report PDFs use — same reference columns
    // (payment-method split, parts, fees, tip, balance) and the same numbers, replacing the
    // old payroll/tech-report path that diverged from web (P2.27 KEY FINDING).
    /** QA#88: DELETE /payroll/bonuses/:id or /payroll/deductions/:id (unpaid / unapplied only). */
    fun deletePayrollEntry(kind: String, entryId: String, onDone: () -> Unit) {
        viewModelScope.launch {
            val r = if (kind == "bonuses") repo.deleteBonus(entryId) else repo.deleteDeduction(entryId)
            if (r is Result.Error) _state.update { it.copy(error = r.message) }
            onDone()
        }
    }

    fun loadActorReport(actorType: String, id: String, period: String, from: String = "", to: String = "") {
        viewModelScope.launch {
            _state.update { it.copy(actorReportLoading = true, selectedActorReport = emptyMap()) }
            // The /reports/{actor} endpoints read from/to (NOT period) and default to a rolling
            // 30 days when absent. Send explicit month-to-date / week-to-date / today bounds —
            // the SAME window payroll/summary uses for the Overview cards — so the drill
            // reconciles to the cent with Overview + web (which also send explicit from/to).
            val (rangeFrom, rangeTo) = actorReportRange(period, from, to)
            val params = mapOf("from" to rangeFrom, "to" to rangeTo)
            when (val r = repo.getActorReport(actorType, id, params)) {
                is Result.Success -> _state.update { it.copy(actorReportLoading = false, selectedActorReport = r.data) }
                is Result.Error   -> _state.update { it.copy(actorReportLoading = false, error = r.message) }
            }
        }
    }

    // A chip id (REPORT_CHIPS) to explicit [from,to], the same dates the Reports screen uses.
    private fun actorReportRange(period: String, from: String, to: String): Pair<String, String> = periodDates(period, from, to)

    fun addBonus(userId: String, amount: Double, reason: String) {
        viewModelScope.launch {
            when (repo.addBonus(mapOf("user_id" to userId, "amount" to amount, "reason" to reason))) {
                is Result.Success -> { _state.update { it.copy(message = "Bonus added") }; refreshCurrentPeriod() }
                is Result.Error   -> _state.update { it.copy(error = "Failed to add bonus") }
            }
        }
    }

    fun addDeduction(userId: String, amount: Double, reason: String, type: String) {
        viewModelScope.launch {
            when (repo.addDeduction(mapOf("user_id" to userId, "amount" to amount, "reason" to reason, "deduction_type" to type))) {
                is Result.Success -> { _state.update { it.copy(message = "Deduction added") }; refreshCurrentPeriod() }
                is Result.Error   -> _state.update { it.copy(error = "Failed to add deduction") }
            }
        }
    }

    // Option-1 pay run: mark every earning in the current range paid. Reuses the same
    // period/from-to the summary is showing; backend resolves dates identically.
    fun markRangePaid() {
        viewModelScope.launch {
            val s = _state.value
            when (val r = repo.markEarningsPaid(buildPeriodParams(s.period, s.customFrom, s.customTo))) {
                is Result.Success -> {
                    val n = numI(r.data["count"])
                    _state.update { it.copy(message = "Marked $n earning(s) paid") }
                    refreshCurrentPeriod()
                }
                is Result.Error -> _state.update { it.copy(error = r.message ?: "Failed to mark paid") }
            }
        }
    }

    fun clearMessages() { _state.update { it.copy(error = null, message = null) } }

    private fun refreshCurrentPeriod() {
        val s = _state.value
        loadSummary(s.period, s.customFrom, s.customTo)
    }

    // Every chip goes to the server as explicit dates (never a bare period name), so "Mark range
    // paid" always covers exactly the dates on screen.
    private fun buildPeriodParams(period: String, from: String, to: String): Map<String, String> {
        val (f, t) = periodDates(period, from, to)
        return mapOf("from" to f, "to" to t)
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseTechSummary(m: Map<String, Any>) = TechPaySummary(
        id             = m["id"]?.toString() ?: "",
        first_name     = m["first_name"]?.toString() ?: "",
        last_name      = m["last_name"]?.toString() ?: "",
        color          = m["color"]?.toString() ?: "#1565C0",
        hourly_rate    = numD(m["hourly_rate"]),
        commission_pct = numD(m["commission_pct"]),
        jobs_count     = numI(m["jobs_count"]),
        total_sales    = numD(m["total_sales"]),
        total_material = numD(m["total_material"]),
        gross_earnings = numD(m["gross_earnings"]),
        total_hours    = numD(m["total_hours"]),
        pending_bonuses = numD(m["pending_bonuses"]),
        pending_deductions = numD(m["pending_deductions"]),
        balance_owed   = numD(m["balance_owed"]),
        is_roster      = m["is_roster"] as? Boolean ?: false,
        is_source      = m["is_source"] as? Boolean ?: false,
        salary_amount  = numD(m["salary_amount"]),
        settle_total   = (m["settle"] as? Map<*, *>)?.let { numDN(it["total"]) },
        settle_direction = (m["settle"] as? Map<*, *>)?.get("direction")?.toString(),
        settle_text    = (m["settle"] as? Map<*, *>)?.get("text")?.toString(),
        adjustments    = (m["adjustments"] as? List<*>)?.mapNotNull { a ->
            (a as? Map<*, *>)?.let {
                PayAdjustment(
                    job_id = it["job_id"]?.toString() ?: "",
                    job_number = it["job_number"]?.toString() ?: "",
                    amount = (it["amount"] as? Number)?.toDouble() ?: it["amount"]?.toString()?.toDoubleOrNull() ?: 0.0,
                    refunded_at = it["refunded_at"]?.toString(),
                    moved = it["moved"] == true,
                    earning_id = it["earning_id"]?.toString(),
                    label = it["label"]?.toString()
                )
            }
        } ?: emptyList()
    )

    @Suppress("UNCHECKED_CAST")
    private fun parseJobRow(m: Map<String, Any>) = JobReportRow(
        job_id         = m["job_id"]?.toString() ?: "",
        job_number     = m["job_number"]?.toString() ?: "",
        job_title      = m["job_title"]?.toString() ?: "",
        job_date       = m["job_date"]?.toString() ?: "",
        job_source     = m["job_source"]?.toString(),
        customer_name  = m["customer_name"]?.toString() ?: "",
        customer_phone = m["customer_phone"]?.toString(),
        address        = m["address"]?.toString() ?: "",
        city           = m["city"]?.toString() ?: "",
        state          = m["state"]?.toString() ?: "",
        tech_name      = m["tech_name"]?.toString(),
        tech_color     = m["tech_color"]?.toString(),
        total_sale     = numD(m["total_sale"]),
        material_cost  = numD(m["material_cost"]),
        net_profit     = numD(m["net_profit"]),
        source_cost    = numD(m["source_cost"]),
        tech_profit    = numD(m["tech_profit"]),
        company_profit = numD(m["company_profit"]),
        hours_worked   = numD(m["hours_worked"]),
        pay_type       = m["pay_type"]?.toString() ?: "commission",
        earning_paid   = m["earning_paid"] as? Boolean ?: false,
        invoice_number = m["invoice_number"]?.toString()
    )
}

// ── Main Payroll Screen ──────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PayrollScreen(
    onActorDetail:    (String, String) -> Unit,   // P2.27: (actorType, id) → Bundle-4 per-actor report
    onTechSettings:   (String) -> Unit,
    onReimbursements: () -> Unit,
    onSimulator:      () -> Unit,
    onBack:           () -> Unit,
    vm: PayrollViewModel = hiltViewModel()
) {
    val state by vm.state.collectAsState()
    val authVm: com.ultimatepro.ui.auth.AuthViewModel = androidx.hilt.navigation.compose.hiltViewModel()
    val perms by authVm.permissions.collectAsState()
    val role by authVm.role.collectAsState()
    var tab       by remember { mutableIntStateOf(0) }
    // Start from the view model (it outlives this screen while a statement is open), so the chip,
    // the dates on screen and "Mark range paid" always agree. Month to date by default (P2.20).
    var period    by remember { mutableStateOf(vm.state.value.period) }
    var customFrom by remember { mutableStateOf(vm.state.value.customFrom) }
    var customTo   by remember { mutableStateOf(vm.state.value.customTo) }
    var pickWhich  by remember { mutableStateOf<String?>(null) }
    var showMarkPaid by remember { mutableStateOf(false) }
    val snack     = remember { SnackbarHostState() }

    val tabs = listOf("Overview", "Job Report", "By Tech")

    LaunchedEffect(state.message) { if (state.message != null) { snack.showSnackbar(state.message!!); vm.clearMessages() } }
    LaunchedEffect(state.error)   { if (state.error   != null) { snack.showSnackbar(state.error!!);   vm.clearMessages() } }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            Column {
            TopAppBar(
                title = { Text("Payroll & Reports", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } },
                actions = {
                    if (com.ultimatepro.domain.model.canUi(role, perms, "accounting_earnings", "full"))
                        IconButton(onClick = { showMarkPaid = true }) { Icon(Icons.Default.Paid, "Mark range paid", tint = AppColors.Green) }
                    val exportCtx = androidx.compose.ui.platform.LocalContext.current
                    if (state.rangeFrom.isNotBlank()) com.ultimatepro.ui.common.ExportChoiceButton(
                        onExport = { f -> vm.exportEarnings(exportCtx, f) }, iconOnly = true)
                    IconButton(onClick = { vm.loadSummary(period, customFrom, customTo); if (tab == 1) vm.loadJobReport(period, customFrom, customTo) }) { Icon(androidx.compose.ui.res.painterResource(com.ultimatepro.R.drawable.up_refresh), null) }
                }
            )
            ShineHairline()
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {

            // ── Quick-access row ────────────────────────────────────────
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(onClick = onSimulator, label = "Simulator", modifier = Modifier.weight(1f),
                    leadingIcon = Icons.Default.Calculate)
                AppButton(onClick = onReimbursements, label = "Reimburse", modifier = Modifier.weight(1f),
                    leadingIcon = Icons.Default.Receipt)
            }

            // David 2026-12-18 (2): the same period chips as Reports (REPORT_CHIPS)
            PeriodChipRow(period, onPick = { key ->
                period = key
                if (key == "custom") {
                    if (customFrom.isBlank()) { val (f, t) = periodDates(state.period, state.customFrom, state.customTo); customFrom = f; customTo = t }
                }
                vm.loadSummary(key, customFrom, customTo)
                if (tab == 1) vm.loadJobReport(key, customFrom, customTo)
            }, modifier = Modifier.padding(horizontal = 16.dp))
            if (period == "custom") Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton(onClick = { pickWhich = "from" }, label = customFrom.ifBlank { "From" }, modifier = Modifier.weight(1f), leadingIcon = Icons.Default.CalendarToday)
                AppButton(onClick = { pickWhich = "to" }, label = customTo.ifBlank { "To" }, modifier = Modifier.weight(1f), leadingIcon = Icons.Default.CalendarToday)
            }
            if (state.rangeFrom.isNotBlank()) Text("${state.rangeFrom} to ${state.rangeTo}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))

            TabRow(selectedTabIndex = tab) {
                tabs.forEachIndexed { i, t ->
                    Tab(selected = tab == i, onClick = {
                        tab = i
                        when (i) {
                            0 -> vm.loadSummary(period, customFrom, customTo)
                            1 -> vm.loadJobReport(period, customFrom, customTo)
                        }
                    }, text = { com.ultimatepro.ui.common.FitText(t) })
                }
            }

            when (tab) {
                0 -> OverviewTab(state, onActorDetail, onTechSettings, vm)
                1 -> JobReportTab(state, vm, period, role == "owner" && perms.isNullOrEmpty() || com.ultimatepro.domain.model.canDo(perms, "see_source_rates"))
                2 -> ByTechTab(state, onActorDetail, onTechSettings, vm, period)
            }
        }
    }

    // Mark range paid (confirm — it's a money action)
    if (showMarkPaid) {
        AlertDialog(
            onDismissRequest = { showMarkPaid = false },
            title = { Text("Mark range paid?", fontWeight = FontWeight.Bold) },
            text = { Text("Mark all earnings in ${periodLabel(period)} (${state.rangeFrom} to ${state.rangeTo}) as paid? This records that the team was paid for this range and lowers balance owed. Earnings can still recompute if a payment or refund lands later.") },
            confirmButton = {
                AppButton(onClick = { showMarkPaid = false; vm.markRangePaid() }, label = "Mark Paid", labelColor = AppColors.Green)
            },
            dismissButton = { AppButton(onClick = { showMarkPaid = false }, label = "Cancel") }
        )
    }

    // Custom dates (DatePickerDialog, Monday-first)
    pickWhich?.let { which ->
        val ps = rememberMondayDatePickerState()
        DatePickerDialog(onDismissRequest = { pickWhich = null },
            confirmButton = { AppButton(onClick = {
                ps.selectedDateMillis?.let { ms ->
                    val d = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()
                    if (which == "from") customFrom = d else customTo = d
                }
                pickWhich = null
                vm.loadSummary("custom", customFrom, customTo)
                if (tab == 1) vm.loadJobReport("custom", customFrom, customTo)
            }, label = "OK") },
            dismissButton = { AppButton(onClick = { pickWhich = null }, label = "Cancel") }) { MondayDatePicker(state = ps) }
    }
}

/** One row of period chips (REPORT_CHIPS), scrolls sideways. Used by Payroll and the pay statements. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PeriodChipRow(selected: String, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    androidx.compose.foundation.lazy.LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(com.ultimatepro.ui.reports.REPORT_CHIPS.size) { i ->
            val (key, label) = com.ultimatepro.ui.reports.REPORT_CHIPS[i]
            FilterChip(selected = selected == key, onClick = { onPick(key) }, label = { Text(label, fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AppColors.Blue, selectedLabelColor = Color.White))
        }
    }
}

// ── Overview Tab ─────────────────────────────────────────────────────────────

@Composable
private fun OverviewTab(state: PayrollState, onActorDetail: (String, String) -> Unit, onTechSettings: (String) -> Unit, vm: PayrollViewModel) {
    if (state.summaryLoading) { LoadingView(); return }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {

        // Company profit summary (not for own-only people: the server sends no company totals)
        if (!state.ownOnly) item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = AppColors.Blue.copy(alpha = 0.08f))) {
                Column(Modifier.padding(16.dp)) {
                    Text("Company Overview", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        FinStat("Total Sales",   formatMoney(state.totalSales),           AppColors.Blue)
                        FinStat("Material",      "-${formatMoney(state.totalMaterial)}",  AppColors.Slate)
                        // David's 102 D (item 15): only with "See source rates", same as web
                        if (state.canSeeSourceRates) FinStat("Source Cost",   "-${formatMoney(state.totalSourceCost)}", AppColors.Orange)
                    }
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        FinStat("Tech Payout",   formatMoney(state.totalTechCost),       AppColors.Purple)
                        FinStat("Company Profit",formatMoney(state.totalCompanyProfit),  AppColors.Green)
                        FinStat("Jobs",          "${state.totalJobs}",                   AppColors.Slate)
                    }
                }
            }
        }

        if (!state.ownOnly) state.balances?.let { bal -> item { BalancesCard(bal) } }

        // Tech payroll cards
        item {
            Text(if (state.ownOnly) "My Pay" else "Technician Payroll", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
        }

        if (state.techSummaries.isEmpty()) {
            item { EmptyView("No completed jobs in this period", Icons.Default.Work) }
        } else {
            items(state.techSummaries, key = { it.id }) { tech ->
                TechPayCard(tech = tech, onDetail = { onActorDetail(tech.actorType, tech.id) }, onSettings = { onTechSettings(tech.id) }, vm = vm)
            }
        }

        item { Spacer(Modifier.height(80.dp)) }
    }
}

@Composable
private fun TechPayCard(tech: TechPaySummary, onDetail: () -> Unit, onSettings: () -> Unit, vm: PayrollViewModel) {
    val color     = try { Color(android.graphics.Color.parseColor(tech.color)) } catch (e: Exception) { AppColors.Blue }
    var expanded  by remember { mutableStateOf(false) }
    var showBonus by remember { mutableStateOf(false) }
    var keepFor by remember { mutableStateOf<PayAdjustment?>(null) }   // David 2026-12-23
    val keepCtx = androidx.compose.ui.platform.LocalContext.current
    keepFor?.let { k ->
        AlertDialog(onDismissRequest = { keepFor = null },
            title = { Text("Let them keep the money?") },
            text = { Text("${k.label ?: "Job moved"}. ${(tech.first_name + " " + tech.last_name).trim()} was already paid for it. Remove this line and nothing is taken back from the next pay.") },
            confirmButton = { AppButton(onClick = { val id = k.earning_id ?: return@AppButton; keepFor = null; vm.keepMoved(id) { m -> android.widget.Toast.makeText(keepCtx, m, android.widget.Toast.LENGTH_LONG).show() } }, label = "Remove line") },
            dismissButton = { AppButton(onClick = { keepFor = null }, label = "Cancel") })
    }
    var showDeduct by remember { mutableStateOf(false) }

    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(14.dp)) {
            // Tech header row
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AvatarCircle(tech.initials, color, 44.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(tech.fullName, fontWeight = FontWeight.Bold)
                    Text(
                        if (tech.hourly_rate > 0 && tech.commission_pct == 0.0)
                            "Hourly @ ${formatMoney(tech.hourly_rate)}/hr"
                        else
                            "Commission ${tech.commission_pct.toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text("${tech.jobs_count} jobs  •  ${String.format("%.1f", tech.total_hours)}h",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                // Settings gear
                IconButton(onClick = onSettings, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.Settings, "Pay Settings",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(formatMoney(owedAmount(tech)), fontWeight = FontWeight.Bold,
                        fontSize = 18.sp, color = owedColor(tech),
                        modifier = Modifier.testTag("pay-card-owed"))
                    Text(owedLabel(tech, "balance owed"), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("pay-card-owed-label"))
                    val st = tech.settle_total
                    if (st != null && kotlin.math.abs(tech.balance_owed + st) > 0.004)
                        Text("Pay only ${formatMoney(tech.balance_owed)}", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    vm.state.collectAsState().value.unpaid[tech.id]?.let { u ->
                        Text("All time unpaid ${formatMoney(u)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (tech.salary_amount > 0) Text("incl. salary ${formatMoney(tech.salary_amount)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Spacer(Modifier.height(10.dp))

            // Earnings breakdown
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MiniStat("Sales",    formatMoney(tech.total_sales),    AppColors.Blue)
                MiniStat("Material","-${formatMoney(tech.total_material)}", AppColors.Slate)
                MiniStat("Earnings", formatMoney(tech.gross_earnings), AppColors.Purple)
                MiniStat("Bonuses", "+${formatMoney(tech.pending_bonuses)}", AppColors.Green)
                MiniStat("Deducts", "-${formatMoney(tech.pending_deductions)}", AppColors.Red)
            }

            // Refund on a job that was already paid: comes off this pay as a minus line.
            if (tech.adjustments.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Column(
                    Modifier.fillMaxWidth()
                        .background(AppColors.Red.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    tech.adjustments.forEach { a ->
                        Row(Modifier.fillMaxWidth().then(if (a.moved) Modifier.testTag("moved-line") else Modifier), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            val day = a.refunded_at?.take(10)?.let { " ($it)" } ?: ""
                            Text(if (a.moved) (a.label ?: "Job moved, ${a.job_number}") else "${if (a.amount < 0) "Refund" else "Change"} on paid job ${a.job_number}$day",
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            if (a.moved && a.earning_id != null && vm.state.collectAsState().value.canEditEarnings)
                                TextButton(onClick = { keepFor = a }, modifier = Modifier.testTag("keep-moved")) { Text("Let them keep it", style = MaterialTheme.typography.labelSmall) }
                            Text(if (a.amount < 0) "-${formatMoney(-a.amount)}" else "+${formatMoney(a.amount)}",
                                style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold,
                                color = if (a.amount < 0) AppColors.Red else AppColors.Green)
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Action buttons
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AppButton(onClick = onDetail, label = "Full Report", modifier = Modifier.weight(1f),
                    leadingIcon = Icons.Default.OpenInNew)
                AppButton(onClick = { showBonus = true }, label = "Bonus", modifier = Modifier.weight(1f),
                    leadingIcon = Icons.Default.Add)
                AppButton(onClick = { showDeduct = true }, label = "Deduct", modifier = Modifier.weight(1f),
                    leadingIcon = Icons.Default.Remove, labelColor = AppColors.Red)
            }
        }
    }

    // Bonus dialog
    if (showBonus) {
        AddAmountDialog(
            title = "Add Bonus for ${tech.fullName}",
            confirmLabel = "Add Bonus",
            confirmColor = AppColors.Green,
            onConfirm = { amount, reason -> vm.addBonus(tech.id, amount, reason); showBonus = false },
            onDismiss = { showBonus = false }
        )
    }

    // Deduction dialog
    if (showDeduct) {
        AddAmountDialog(
            title = "Add Deduction for ${tech.fullName}",
            confirmLabel = "Add Deduction",
            confirmColor = AppColors.Red,
            onConfirm = { amount, reason -> vm.addDeduction(tech.id, amount, reason, "other"); showDeduct = false },
            onDismiss = { showDeduct = false }
        )
    }
}

// ── Job Report Tab ─────────────────────────────────────────────────────────

@Composable
// David's 102: the job source and Source Cost show only with "See source rates" (the server strips them too).
private fun JobReportTab(state: PayrollState, vm: PayrollViewModel, period: String, seeSource: Boolean) {
    LaunchedEffect(Unit) { vm.loadJobReport(state.period, state.customFrom, state.customTo) }
    if (state.jobReportLoading) { LoadingView(); return }

    val totals = state.jobReportTotals

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {

        // Totals bar
        item {
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = AppColors.Blue.copy(alpha = 0.08f))) {
                Column(Modifier.padding(12.dp)) {
                    Text("${state.jobReport.size} Jobs", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        MiniStat("Sales",    formatMoney(numD(totals["total_sales"])), AppColors.Blue)
                        MiniStat("Material", formatMoney(numD(totals["total_material"])), AppColors.Slate)
                        if (seeSource) MiniStat("Source",   formatMoney(numD(totals["total_source_cost"])), AppColors.Orange)
                        MiniStat("Tech",     formatMoney(numD(totals["total_tech_profit"])), AppColors.Purple)
                        MiniStat("Company",  formatMoney(numD(totals["total_company_profit"])), AppColors.Green)
                    }
                }
            }
        }

        if (state.jobReport.isEmpty()) {
            item { EmptyView("No completed jobs in this period", Icons.Default.Work) }
        } else {
            items(state.jobReport, key = { it.job_id }) { job ->
                JobReportCard(job, seeSource)
            }
        }

        item { Spacer(Modifier.height(80.dp)) }
    }
}

@Composable
private fun JobReportCard(job: JobReportRow, seeSource: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    val techColor = try { job.tech_color?.let { Color(android.graphics.Color.parseColor(it)) } ?: AppColors.Blue }
                   catch (e: Exception) { AppColors.Blue }

    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier
            .padding(12.dp)
            .clickable { expanded = !expanded }) {
            // Row 1: job number + date + paid badge
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(job.job_number, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (seeSource) job.job_source?.let { StatusBadge(it, AppColors.Accent, small = true) }
                    if (job.earning_paid) StatusBadge("Paid", AppColors.Green, small = true)
                    Text(fmtReportDate(job.job_date), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Spacer(Modifier.height(4.dp))

            // Row 2: customer name + address
            Text(job.customer_name, fontWeight = FontWeight.SemiBold)
            val addr = listOf(job.address, job.city, job.state).filter { it.isNotBlank() }.joinToString(", ")
            if (addr.isNotBlank()) Text(addr, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)

            // Row 3: tech name
            job.tech_name?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AvatarCircle(it.take(2), techColor, 18.dp, 9.sp)
                    Spacer(Modifier.width(5.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Spacer(Modifier.height(8.dp))

            // Row 4: key financials (always visible)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MiniStat("Sale",    formatMoney(job.total_sale),     AppColors.Blue)
                MiniStat("Material",formatMoney(job.material_cost),  AppColors.Slate)
                MiniStat("Tech",    formatMoney(job.tech_profit),    AppColors.Purple)
                MiniStat("Company", formatMoney(job.company_profit), AppColors.Green)
            }

            // Expanded: full breakdown
            AnimatedVisibility(visible = expanded) {
                Column(Modifier.padding(top = 10.dp)) {
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))
                    listOfNotNull(
                        "Gross Sale"     to job.total_sale,
                        "Material Cost"  to -job.material_cost,
                        "Net Profit"     to job.net_profit,
                        if (seeSource) "Source Cost" to -job.source_cost else null,
                        "Tech Profit"    to job.tech_profit,
                        "Company Profit" to job.company_profit
                    ).forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                (if (value < 0) "-" else "") + formatMoney(Math.abs(value)),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = when {
                                    label == "Company Profit" -> AppColors.Green
                                    label == "Tech Profit"    -> AppColors.Purple
                                    value < 0                 -> AppColors.Red
                                    else                      -> MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
                    if (job.pay_type == "hourly" && job.hours_worked > 0) {
                        Spacer(Modifier.height(4.dp))
                        Text("${String.format("%.2f", job.hours_worked)} hours worked (hourly)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    job.invoice_number?.let {
                        Text("Invoice: $it", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Expand/collapse indicator
            Icon(
                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                null, Modifier.align(Alignment.CenterHorizontally).size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

// ── By Tech Tab ──────────────────────────────────────────────────────────────

@Composable
private fun ByTechTab(state: PayrollState, onActorDetail: (String, String) -> Unit, onTechSettings: (String) -> Unit, vm: PayrollViewModel, period: String) {
    // P2.27 F-b: source from the payroll/summary actor set (techSummaries) — which includes
    // ROSTER techs and SOURCES — not getTechnicians (users only). Roster techs were the
    // actors that carried the money on staging and were absent from this tab before.
    if (state.summaryLoading) { LoadingView(); return }
    if (state.techSummaries.isEmpty()) { EmptyView("No completed jobs in this period", Icons.Default.People); return }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text("Tap an actor to see their full reference report", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(state.techSummaries, key = { it.id }) { tech ->
            val color = try { Color(android.graphics.Color.parseColor(tech.color)) } catch (e: Exception) { AppColors.Blue }
            Card(onClick = { onActorDetail(tech.actorType, tech.id) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    AvatarCircle(tech.initials, color, 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(tech.fullName, fontWeight = FontWeight.SemiBold)
                        Text(
                            when {
                                tech.actorType == "source" -> "Source • ${tech.commission_pct.toInt()}% allocation"
                                tech.actorType == "roster"  -> "Roster • Commission ${tech.commission_pct.toInt()}%"
                                tech.hourly_rate > 0 && tech.commission_pct == 0.0 -> "Hourly @ ${formatMoney(tech.hourly_rate)}/hr"
                                else -> "Commission ${tech.commission_pct.toInt()}%"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("${tech.jobs_count} jobs this period",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(formatMoney(owedAmount(tech)), fontWeight = FontWeight.Bold, color = owedColor(tech))
                        Text(owedLabel(tech, "owed"), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Default.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item { Spacer(Modifier.height(80.dp)) }
    }
}

// ── Actor Detail Report Screen (P2.27 Bundle 4) ────────────────────────────
// Reference-column per-actor report (Pay Statement / Source Settlement) driven by the
// NEW /reports/{actor} endpoints that web + the report PDFs use — same reference columns
// (payment-method split, parts, fees, tip, balance) and the SAME numbers, replacing the
// old payroll/tech-report path that diverged from web (P2.27 KEY FINDING).

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActorReportScreen(
    actorType: String,
    id: String,
    onBack: () -> Unit,
    vm: PayrollViewModel = hiltViewModel(),
    tsVm: TimesheetViewModel = hiltViewModel()
) {
    val state    by vm.state.collectAsState()
    val tsReport by tsVm.report.collectAsState()
    var period   by remember { mutableStateOf("this_month") }   // match Overview month-to-date default

    var customFrom by remember { mutableStateOf("") }
    var customTo by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(setOf<String>()) }
    val reload: () -> Unit = { picked = emptySet(); vm.loadActorReport(actorType, id, period, customFrom, customTo) }
    LaunchedEffect(actorType, id) { vm.loadActorReport(actorType, id, period) }
    // QA#88: delete confirm for a bonus / deduction
    var toDelete by remember { mutableStateOf<Pair<String, Map<String, Any?>>?>(null) }
    toDelete?.let { (kind, row) ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(if (kind == "bonuses") "Delete bonus?" else "Delete deduction?") },
            text = { Text("${row["reason"] ?: "This entry"} (${formatMoney(numD(row["amount"]))}) will be removed. This cannot be undone.") },
            confirmButton = { AppButton(onClick = {
                toDelete = null
                vm.deletePayrollEntry(kind, row["id"].toString()) { reload() }
            }, label = "Delete", labelColor = AppColors.Red) },
            dismissButton = { AppButton(onClick = { toDelete = null }, label = "Cancel") },
        )
    }

    // Timesheet hours only apply to USER technicians (roster/source have none).
    LaunchedEffect(actorType, id, period) {
        if (actorType == "tech") {
            val (start, end) = payrollPeriodToDates(period)
            tsVm.loadReport(start, end, id)
        }
    }

    val report = state.selectedActorReport
    @Suppress("UNCHECKED_CAST")
    val actor   = (report["actor"] as? Map<String, Any?>) ?: emptyMap()
    @Suppress("UNCHECKED_CAST")
    val jobs    = (report["jobs"] as? List<Map<String, Any?>>) ?: emptyList()
    @Suppress("UNCHECKED_CAST")
    val summary = (report["summary"] as? Map<String, Any?>) ?: emptyMap()
    @Suppress("UNCHECKED_CAST")
    val bonuses = (report["bonuses"] as? List<Map<String, Any?>>) ?: emptyList()
    @Suppress("UNCHECKED_CAST")
    val deducts = (report["deductions"] as? List<Map<String, Any?>>) ?: emptyList()
    @Suppress("UNCHECKED_CAST")
    val allTime = (report["all_time_balance"] as? Map<String, Any?>) ?: emptyMap()

    val isSource  = actorType == "source"
    val actorName = actor["name"]?.toString()?.takeIf { it.isNotBlank() } ?: "Report"
    val actorLabel = when (actorType) {
        "source"  -> "Source Settlement"
        "roster"  -> "Pay Statement (Roster)"
        "partner" -> "Partner Settlement"
        "self"    -> "Company Operations"
        else      -> "Pay Statement"
    }
    val commPct = numD(actor["commission_pct"]).let { if (it > 0) it else numD(actor["rate"]) }

    // Per-job reference roll-ups (Technician_Report reference summary boxes) — summed on the
    // client from the row data so the payment-method / parts / fees columns roll up on-screen.
    val sumTotal       = jobs.sumOf { numD(it["total_sale"]) }
    val sumFees        = jobs.sumOf { numD(it["fees"]) }
    val sumTParts      = jobs.sumOf { numD(it["tech_parts"]) }
    val sumCParts      = jobs.sumOf { numD(it["company_parts"]) }
    val sumCard        = jobs.sumOf { numD(it["card"]) }
    val sumCash        = jobs.sumOf { numD(it["cash"]) }
    val sumCheck       = jobs.sumOf { numD(it["check_amt"]) }
    val sumScan        = jobs.sumOf { numD(it["scanpay"]) }
    val sumVenmo       = jobs.sumOf { numD(it["venmo"]) }
    val sumTip         = jobs.sumOf { numD(it["tip"]) }
    val sumTechProfit  = jobs.sumOf { numD(it["tech_profit"]) }
    val sumSourceParts = jobs.sumOf { numD(it["parts"]) }
    val sumSourceEarned= jobs.sumOf { numD(it["source_earned"]) }
    val bonusTotal     = bonuses.sumOf { numD(it["amount"]) }
    val deductTotal    = deducts.sumOf { numD(it["amount"]) }

    // REPORT BALANCE (all-time, unpaid side). Source carries no bonuses/deductions ledger, so
    // its owed balance is the period settlement total.
    val allTimeOwed = numDN(allTime["unpaid"]) ?: (if (isSource) sumSourceEarned else 0.0)
    val allTimePaid = numD(allTime["paid"])
    // Net pay this period = period earnings + bonuses - deductions (source: settlement owed).
    val periodEarnings = if (isSource) sumSourceEarned else sumTechProfit
    val netPay = periodEarnings + bonusTotal - deductTotal

    val snack = remember { SnackbarHostState() }
    val toolsVm: ReportToolsViewModel = hiltViewModel()
    // toolsVm is the same instance ActorReportTools uses; its messages show through that panel.
    val scope = rememberCoroutineScope()
    @Suppress("UNCHECKED_CAST")
    val periodMap = (report["period"] as? Map<String, Any?>) ?: emptyMap()
    val shownFrom = periodMap["from"]?.toString()?.take(10).orEmpty()
    val shownTo = periodMap["to"]?.toString()?.take(10).orEmpty()
    var pickWhich by remember { mutableStateOf<String?>(null) }
    val canMarkSource = isSource && state.canSettleSources && state.canSeeSourceRates
    // The Paid switch answers 409 while a job is in a Zelle payment waiting for the office: show it.
    LaunchedEffect(state.error) { state.error?.let { snack.showSnackbar(it); vm.clearMessages() } }
    pickWhich?.let { which ->
        val ps = rememberMondayDatePickerState()
        DatePickerDialog(onDismissRequest = { pickWhich = null },
            confirmButton = { AppButton(onClick = {
                ps.selectedDateMillis?.let { ms ->
                    val d = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()
                    if (which == "from") customFrom = d else customTo = d
                }
                pickWhich = null
                if (customFrom.isNotBlank() && customTo.isNotBlank()) {
                    vm.loadActorReport(actorType, id, "custom", customFrom, customTo)
                    if (actorType == "tech") { val (start, end) = payrollPeriodToDates("custom", customFrom, customTo); tsVm.loadReport(start, end, id) }
                }
            }, label = "OK") },
            dismissButton = { AppButton(onClick = { pickWhich = null }, label = "Cancel") }) { MondayDatePicker(state = ps) }
    }

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = {
        Column {
        TopAppBar(
            title = {
                Column {
                    Text(actorName, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(actorLabel, style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } },
        )
        ShineHairline()
        }
    }) { padding ->
        if (state.actorReportLoading) { LoadingView(); return@Scaffold }
        if (report.isEmpty()) { EmptyView("No report data", Icons.Default.Assessment); return@Scaffold }

        LazyColumn(Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {

            // ── Period (David's 102: any period, incl. a custom range) + Export / Send ──
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // David 2026-12-18 (2): the same period chips as Reports (REPORT_CHIPS)
                    PeriodChipRow(period, onPick = { key ->
                        period = key
                        if (key == "custom") {
                            if (customFrom.isBlank()) { customFrom = shownFrom; customTo = shownTo }
                            vm.loadActorReport(actorType, id, "custom", customFrom, customTo)
                        } else vm.loadActorReport(actorType, id, key)
                        if (actorType == "tech") {
                            val (start, end) = payrollPeriodToDates(key, customFrom, customTo)
                            tsVm.loadReport(start, end, id)
                        }
                    })
                    if (period == "custom") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton(onClick = { pickWhich = "from" }, label = customFrom.ifBlank { "From" },
                            modifier = Modifier.weight(1f), leadingIcon = Icons.Default.CalendarToday)
                        AppButton(onClick = { pickWhich = "to" }, label = customTo.ifBlank { "To" },
                            modifier = Modifier.weight(1f), leadingIcon = Icons.Default.CalendarToday)
                    }
                    if (shownFrom.isNotBlank()) Text("$shownFrom to $shownTo", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // Export (PDF / CSV) on every actor report (tech, roster, source, partner, self);
                    // Send stays on tech / roster / source.
                    if (actorType in listOf("tech", "roster", "source", "partner", "self")) ActorReportTools(
                        actorType = actorType, id = id, from = shownFrom, to = shownTo, actorName = actorName,
                        defaultEmail = actor["email"]?.toString(), defaultPhone = actor["phone"]?.toString(),
                        canSend = actorType in listOf("tech", "roster", "source") &&
                            (if (isSource) state.canSettleSources else state.canReportsView),
                        onMessage = { m -> scope.launch { snack.showSnackbar(m) } })
                }
            }

            // ── David 2026-12-18: the tech's own report link + his Zelle claims. Roster techs, and
            //    (2) team members set as 1099 (worker type Subcontractor) through the team-link routes. ──
            val linkKind = when {
                actorType == "roster" -> "roster"
                actorType == "tech" && actor["worker_type"] == "subcontractor" -> "team"
                else -> null
            }
            @Suppress("UNCHECKED_CAST")
            val claims = (report["payment_claims"] as? List<Map<String, Any?>>) ?: emptyList()
            if (linkKind != null) item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    RosterLinkButton(rosterId = id, name = actorName, kind = linkKind, onMessage = { m -> scope.launch { snack.showSnackbar(m) } })
                    PendingZelleCards(claims = claims, canDecide = state.canPayOut, onChanged = reload,
                        onMessage = { m -> scope.launch { snack.showSnackbar(m) } })
                }
            } else if (actorType == "tech" && claims.any { it["status"] == "pending" }) item {
                PendingZelleCards(claims = claims, canDecide = state.canPayOut, onChanged = reload,
                    onMessage = { m -> scope.launch { snack.showSnackbar(m) } })
            }
            // ── David 2026-12-18 (2): changes on jobs already paid (a refund, an edit) carry to the next pay ──
            @Suppress("UNCHECKED_CAST")
            val carried = (report["carried"] as? List<Map<String, Any?>>) ?: emptyList()
            if (!isSource && carried.isNotEmpty()) item { CarriedCard(carried) }

            // ── (source only) David's 102: who owes whom, this period and all time (not settled).
            //    + = we owe the source, - = the source owes us. Same as web SourceReport. ──
            if (isSource) item {
                val periodBal = numD(summary["total_balance"])
                val allBal = numD(allTime["unpaid"])
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SourceBalanceCard("This period", periodBal,
                        "Their share, minus what they collected, minus jobs already marked paid.")
                    SourceBalanceCard("All time, not settled", allBal,
                        "${numD(allTime["unsettled_jobs"]).toInt()} open jobs · ${formatMoney(kotlin.math.abs(numD(allTime["paid"])))} settled so far")
                }
            }
            if (isSource) item {
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = AppColors.Blue.copy(alpha = 0.06f))) {
                    Column(Modifier.padding(14.dp)) {
                        listOf(listOf("Jobs" to "${jobs.size}", "Revenue" to formatMoney(sumTotal), "Fees" to formatMoney(sumFees)),
                               listOf("Their Share" to formatMoney(sumSourceEarned), "They Collected" to formatMoney(numD(summary["total_source_collected"])), "Rate" to (if (commPct > 0) "${commPct.toInt()}%" else "-")))
                            .forEach { rowBoxes ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    rowBoxes.forEach { (label, value) -> Box(Modifier.weight(1f)) { MiniStat(label, value, AppColors.Slate) } }
                                }
                            }
                    }
                }
            }
            if (canMarkSource && jobs.isNotEmpty()) item {
                val unpaid = jobs.count { it["source_paid"] != true }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (picked.isNotEmpty()) {
                        AppButton(onClick = { toolsVm.settleSource(id, picked.toList(), shownFrom, shownTo, true, reload) },
                            label = "Mark ${picked.size} paid", modifier = Modifier.weight(1f))
                        AppButton(onClick = { toolsVm.settleSource(id, picked.toList(), shownFrom, shownTo, false, reload) },
                            label = "Mark not paid", modifier = Modifier.weight(1f))
                    } else if (unpaid > 0) {
                        AppButton(onClick = { toolsVm.settleSource(id, null, shownFrom, shownTo, true, reload) },
                            label = "Mark all $unpaid paid", fillMaxWidth = true)
                    }
                }
            }

            // ── Per-job rows: Tech Balance Sheet (tech/roster) or source settlement rows ──
            item {
                Text(if (isSource) "Jobs This Period" else "Tech Balance Sheet",
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            if (jobs.isEmpty()) {
                item { EmptyView("No completed jobs in this period", Icons.Default.Work) }
            } else {
                items(jobs) { j -> if (isSource) SourceJobRow(j, selected = j["job_id"]?.toString() in picked,
                    onSelect = if (canMarkSource) { on -> val jid = j["job_id"].toString(); picked = if (on) picked + jid else picked - jid } else null) else TechBalanceRow(j,
                    onTogglePaid = if (state.canPayOut) { paid -> vm.setJobPaid(j["job_id"].toString(), paid) { reload() } } else null) }
            }
            // ── Bottom TOTAL + REPORT BALANCE (settlement) — Tech Balance Sheet only ──
            if (!isSource) item {
                val reportBalance = numD(summary["total_balance"])
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = AppColors.Blue.copy(alpha = 0.06f))) {
                    Column(Modifier.padding(16.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            FinStat("Total", formatMoney(sumTotal), AppColors.Blue)
                            FinStat("Tech Cut", formatMoney(sumTechProfit), AppColors.Purple)
                            FinStat("Jobs", "${jobs.size}", AppColors.Slate)
                        }
                        Spacer(Modifier.height(10.dp)); HorizontalDivider(); Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("REPORT BALANCE", fontWeight = FontWeight.Bold)
                                Text("These dates, paid and unpaid jobs",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                // "Who owes whom" = what is still open: unpaid jobs + changes after paid (server open_balance).
                                val openBal = numD((report["open_balance"] as? Map<String, Any?>)?.get("total"))
                                Text("Still open: " + balanceDirection(openBal).replaceFirstChar { it.lowercase() },
                                    style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
                                    color = if (openBal > 0.004) AppColors.Orange else if (openBal < -0.004) AppColors.Green else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("balance-direction"))
                            }
                            Text(fmtSignedMoney(reportBalance), fontWeight = FontWeight.Bold, fontSize = 22.sp,
                                color = if (reportBalance < 0) AppColors.Green else AppColors.Orange)
                        }
                    }
                }
            }

            // ── David's 102 D (item 12): salary for these dates (salaried team members) ──
            @Suppress("UNCHECKED_CAST")
            val salary = report["salary"] as? Map<String, Any?>
            if (actorType == "tech" && salary != null && numD(salary["amount"]) > 0) item {
                val per = when (salary["pay_period"]?.toString()) { "weekly" -> "week"; "biweekly" -> "two weeks"; else -> "month" }
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = AppColors.Blue.copy(alpha = 0.06f))) {
                    Column(Modifier.padding(16.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("Salary for these dates", fontWeight = FontWeight.SemiBold)
                            Text(formatMoney(numD(salary["amount"])), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        }
                        Text("${formatMoney(numD(salary["base_salary"]))} per $per, counted by days. Paid outside the app; not in the balance above.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // ── Bonuses (user techs only) ────────────────────────────────
            if (bonuses.isNotEmpty()) {
                item { Text("Bonuses", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                items(bonuses) { b ->
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = AppColors.Green.copy(alpha = 0.08f))) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Star, null, tint = AppColors.Green, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(b["reason"]?.toString() ?: "", fontWeight = FontWeight.Medium)
                                b["created_at"]?.toString()?.let { com.ultimatepro.util.formatLocalInstant(it, "yyyy-MM-dd") }?.let {
                                    Text(fmtReportDate(it), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text("+${formatMoney(numD(b["amount"]))}", fontWeight = FontWeight.Bold, color = AppColors.Green)
                            // QA#88: delete an unpaid bonus (server refuses paid ones), same as web
                            if (b["paid"] != true && b["id"] != null) IconButton(onClick = { toDelete = "bonuses" to b }) {
                                Icon(Icons.Default.Delete, "Delete bonus", tint = AppColors.Red)
                            }
                        }
                    }
                }
            }

            // ── Deductions (user techs only) ─────────────────────────────
            if (deducts.isNotEmpty()) {
                item { Text("Deductions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                items(deducts) { d ->
                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = AppColors.Red.copy(alpha = 0.08f))) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Remove, null, tint = AppColors.Red, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(d["reason"]?.toString() ?: "", fontWeight = FontWeight.Medium)
                                Text(d["deduction_type"]?.toString()?.replaceFirstChar { it.uppercase() } ?: "",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("-${formatMoney(numD(d["amount"]))}", fontWeight = FontWeight.Bold, color = AppColors.Red)
                            if (d["applied"] != true && d["id"] != null) IconButton(onClick = { toDelete = "deductions" to d }) {
                                Icon(Icons.Default.Delete, "Delete deduction", tint = AppColors.Red)
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(80.dp)) }
        }
    }
}

// P2.27 Tech Balance Sheet (David's spec) — signed money + method-display map (mirrors the
// report PDF): credit_card/scanpay/venmo/cashapp/payment_link→CC, zelle/check→Check,
// cash→Cash, other→Other. Collector: tech='Tech', else 'Co.'.
// + = the tech owes the company, - = the company owes the tech (David 2026-12-18 (2)).
internal fun balanceDirection(v: Double): String = when {
    kotlin.math.abs(v) < 0.005 -> "All settled"
    v > 0 -> "Tech owes the company ${formatMoney(v)}"
    else -> "Company owes the tech ${formatMoney(-v)}"
}

/** "Changes after paid": jobs changed after they were marked paid; the change goes to the next pay. */
@Composable
private fun CarriedCard(carried: List<Map<String, Any?>>) {
    val total = carried.sumOf { numD(it["change"]) }
    Card(Modifier.fillMaxWidth().testTag("carried-card"), shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = AppColors.Orange.copy(alpha = 0.08f))) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Changes after paid", fontWeight = FontWeight.Bold)
            Text("These jobs changed after they were paid (for example a refund). The change is added to the next pay.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            carried.forEach { c ->
                val ch = numD(c["change"])
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(listOf(c["ticket"], c["customer_name"]).mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Text(c["reason"]?.toString().orEmpty() + if (c["pending_payment"] == true) " (in a Zelle payment waiting)" else "",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text((if (ch >= 0) "+" else "-") + formatMoney(kotlin.math.abs(ch)), fontWeight = FontWeight.SemiBold,
                        color = if (ch < 0) AppColors.Green else AppColors.Orange)
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Carried to the next pay", fontWeight = FontWeight.SemiBold)
                Text((if (total >= 0) "+" else "-") + formatMoney(kotlin.math.abs(total)), fontWeight = FontWeight.Bold)
            }
            Text(balanceDirection(total), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun fmtSignedMoney(v: Double): String = (if (v < 0) "-" else "") + formatMoney(kotlin.math.abs(v))
private val BS_METHOD = mapOf(
    "credit_card" to "CC", "card" to "CC", "scanpay" to "CC", "venmo" to "CC", "cashapp" to "CC",
    "payment_link" to "CC", "paypal" to "CC", "zelle" to "Check", "check" to "Check", "cash" to "Cash")
private fun bsMethod(m: String?) = BS_METHOD[m] ?: "Other"
private fun bsCollector(c: String?) = if (c == "tech") "Tech" else "Co."

@Composable
private fun LabeledLines(label: String, lines: List<String>) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, Modifier.width(92.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium) }
        }
    }
}

// One per-job Tech Balance Sheet card (tech/roster): Ticket/Client/Date/Type + Total + signed
// Balance headline, then Payment ("Method (Collector) $amt", one line per payment) / Parts &
// Fees / Tech Profit (Cut + Rate or Hours) — content parity with the report PDF + web.
@Composable
private fun TechBalanceRow(j: Map<String, Any?>, onTogglePaid: ((Boolean) -> Unit)? = null) {
    val bal = numD(j["balance"])
    val hours = numD(j["hours"]); val rate = numD(j["hourly_rate"]); val pct = numD(j["commission_pct"])
    // David's 85: the parts and card fees the split really took off.
    val techParts = numD(j["parts_tech"] ?: j["tech_parts"]); val coParts = numD(j["parts_company"] ?: j["company_parts"]); val fees = numD(j["fees"])
    @Suppress("UNCHECKED_CAST")
    val payments = (j["payments"] as? List<Map<String, Any?>>) ?: emptyList()

    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(j["ticket"]?.toString() ?: "", style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    j["job_type"]?.toString()?.takeIf { it.isNotBlank() }?.let {
                        StatusBadge(it.replaceFirstChar { c -> c.uppercase() }, AppColors.Accent, small = true)
                    }
                    Text(fmtReportDate(j["date"]?.toString()), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(j["customer_name"]?.toString() ?: "", fontWeight = FontWeight.SemiBold)
            j["address"]?.toString()?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("Total", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatMoney(numD(j["total_sale"])), fontWeight = FontWeight.Bold, color = AppColors.Blue)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(fmtSignedMoney(bal), fontWeight = FontWeight.Bold, fontSize = 16.sp,
                        color = if (bal < 0) AppColors.Green else AppColors.Orange)
                    Text(if (kotlin.math.abs(bal) < 0.005) "even" else if (bal < 0) "company owes tech" else "tech owes company",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp)); HorizontalDivider(); Spacer(Modifier.height(6.dp))
            LabeledLines("Payment", if (payments.isEmpty()) listOf("—")
                else payments.map { "${bsMethod(it["method"]?.toString())} (${bsCollector(it["collected_by"]?.toString())})  ${formatMoney(numD(it["amount"]))}" })
            val pf = buildList {
                if (techParts > 0) add("T.Part: ${formatMoney(techParts)}")
                if (coParts > 0) add("C.Part: ${formatMoney(coParts)}")
                if (fees > 0) add("Fees: ${formatMoney(fees)}")
            }
            LabeledLines("Parts & Fees", if (pf.isEmpty()) listOf("—") else pf)
            val tp = buildList {
                add("Cut: ${formatMoney(numD(j["tech_profit"]))}")
                if (hours > 0 && rate > 0) add("Hours: ${if (hours % 1.0 == 0.0) hours.toInt().toString() else String.format("%.1f", hours)} @ ${formatMoney(rate)}/hr")
                // David's 88: the rate the job used; an override is marked (the profile rate is unchanged).
                if (pct > 0) add("Rate: ${pct.toInt()}%" + if (j["overridden"] == true) " (overridden)" else "")
                if (numD(j["parts_tech"]) > 0) add("Parts back: ${formatMoney(numD(j["parts_tech"]))}")
                if (!(hours > 0 && rate > 0) && !(pct > 0)) add("Rate: —")
            }
            LabeledLines("Tech Profit", tp)
            // David's 92: paid / unpaid per job
            val paid = j["paid"] == true
            val paidLabel = if (paid) { if (numD(j["net_payout"]) != numD(j["paid_amount"] ?: j["net_payout"])) "Paid, more owed" else "✓ Paid" } else "Unpaid"
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Paid", Modifier.width(92.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // David 2026-12-18: Zelle sent from the tech's link; confirm or reject it in the Zelle card above.
                if (j["pending_payment"] == true) StatusBadge("Pending (Zelle)", AppColors.Orange, small = true)
                else if (onTogglePaid != null) AppButton(onClick = { onTogglePaid(!paid) }, label = paidLabel, labelColor = if (paid) AppColors.Green else MaterialTheme.colorScheme.onSurfaceVariant)
                else Text(if (paid) "Paid" else "Unpaid", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

// One per-job reference row: core columns always visible + an expandable payment-method /
// parts / fees / tip breakdown (the full Technician_Report reference column set).
@Composable
private fun ActorJobRow(j: Map<String, Any?>, isSource: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    val balance = numD(j["balance"])
    val commPct = numD(if (isSource) j["rate"] else j["commission_pct"])

    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(12.dp).clickable { expanded = !expanded }) {
            // Row 1: ticket + date + balance
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Text(j["ticket"]?.toString() ?: "", style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (balance > 0) StatusBadge("Bal ${formatMoney(balance)}", AppColors.Orange, small = true)
                    Text(fmtReportDate(j["date"]?.toString()), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(4.dp))
            // Row 2: customer + address
            Text(j["customer_name"]?.toString() ?: "", fontWeight = FontWeight.SemiBold)
            j["address"]?.toString()?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            if (isSource) j["job_info"]?.toString()?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Spacer(Modifier.height(8.dp))
            // Row 3: core financials
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MiniStat("Total", formatMoney(numD(j["total_sale"])), AppColors.Blue)
                MiniStat(if (isSource) "Rate" else "Comm", if (commPct > 0) "${commPct.toInt()}%" else "—", AppColors.Slate)
                MiniStat(if (isSource) "Earned" else "Tech Profit",
                    formatMoney(numD(if (isSource) j["source_earned"] else j["tech_profit"])), AppColors.Purple)
            }
            // Expanded: full payment-method / parts / fees / tip breakdown
            AnimatedVisibility(visible = expanded) {
                Column(Modifier.padding(top = 10.dp)) {
                    HorizontalDivider()
                    Spacer(Modifier.height(8.dp))
                    val rows = if (isSource)
                        listOf("Parts" to numD(j["parts"]), "Balance" to balance)
                    else
                        listOf("Cash" to numD(j["cash"]), "Card" to numD(j["card"]),
                               "Check" to numD(j["check_amt"]), "Venmo" to numD(j["venmo"]),
                               "ScanPay" to numD(j["scanpay"]), "Tip" to numD(j["tip"]),
                               "Tech Parts" to numD(j["tech_parts"]), "Company Parts" to numD(j["company_parts"]),
                               "Fees" to numD(j["fees"]), "Balance" to balance)
                    rows.filter { it.second != 0.0 }.forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(formatMoney(value), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        }
                    }
                    if (rows.none { it.second != 0.0 }) {
                        Text("No payment breakdown recorded", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null,
                Modifier.align(Alignment.CenterHorizontally).size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ── Helper composables ────────────────────────────────────────────────────

/** Chip id to dates (com.ultimatepro.ui.reports.reportPeriod); Custom uses the picked dates. */
internal fun periodDates(period: String, from: String = "", to: String = ""): Pair<String, String> =
    if (period == "custom") {
        if (from.isNotBlank() && to.isNotBlank()) from to to else com.ultimatepro.ui.reports.reportPeriod("this_month")
    } else com.ultimatepro.ui.reports.reportPeriod(period)

private fun payrollPeriodToDates(period: String, from: String = "", to: String = ""): Pair<String, String> = periodDates(period, from, to)

@Composable
private fun FinStat(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontWeight = FontWeight.Bold, color = color, fontSize = 14.sp, textAlign = TextAlign.Center)
        Text(label, style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun MiniStat(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = color, textAlign = TextAlign.Center)
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun AddAmountDialog(
    title: String,
    confirmLabel: String,
    confirmColor: Color,
    onConfirm: (Double, String) -> Unit,
    onDismiss: () -> Unit
) {
    var amount by remember { mutableStateOf("") }
    var reason by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = amount, onValueChange = { amount = it },
                    label = { Text("Amount ($)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal
                    )
                )
                OutlinedTextField(
                    value = reason, onValueChange = { reason = it },
                    label = { Text("Reason") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)
                )
            }
        },
        confirmButton = {
            AppButton(onClick = {
                    val amt = amount.toDoubleOrNull()
                    if (amt != null && amt > 0 && reason.isNotBlank()) onConfirm(amt, reason)
                }, enabled = amount.toDoubleOrNull()?.let { it > 0 } == true && reason.isNotBlank(), label = confirmLabel, labelColor = confirmColor)
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") }
    )
}

private fun periodLabel(period: String) = com.ultimatepro.ui.reports.reportChipLabel(period)

data class PayAdjustment(
    val job_id: String,
    val job_number: String,
    val amount: Double,
    val refunded_at: String?,
    val moved: Boolean = false,          // David 2026-12-23: "Job moved to NAME, JOB-x"
    val earning_id: String? = null,
    val label: String? = null,
)


// David's 102: source balance with direction (+ we owe the source, - the source owes us).
@Composable
private fun SourceBalanceCard(label: String, amount: Double, note: String) {
    val settled = kotlin.math.abs(amount) < 0.005
    val color = when { settled -> AppColors.Slate; amount > 0 -> Color(0xFFB4342B); else -> Color(0xFF2C6E4A) }
    val words = when { settled -> "Settled up"; amount > 0 -> "We owe the source"; else -> "The source owes us" }
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.08f))) {
        Column(Modifier.padding(16.dp)) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(formatMoney(kotlin.math.abs(amount)), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = color)
            Text(words, color = color, style = MaterialTheme.typography.bodyMedium)
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// David's 102: one source job: their ticket, each payment and who collected it, fees, share,
// what they collected, balance and the paid mark. No tech anywhere (same as web + PDF).
@Composable
private fun SourceJobRow(j: Map<String, Any?>, selected: Boolean, onSelect: ((Boolean) -> Unit)?) {
    val bal = numD(j["balance"])
    val paid = j["source_paid"] == true
    @Suppress("UNCHECKED_CAST")
    val pays = (j["payments"] as? List<Map<String, Any?>>) ?: emptyList()
    val payLabel = mapOf("card" to "Card", "credit_card" to "Card", "cash" to "Cash", "check" to "Check", "zelle" to "Zelle",
        "venmo" to "Venmo", "ach" to "ACH", "scanpay" to "Card", "payment_link" to "Card", "other" to "Other")
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.padding(12.dp)) {
            if (onSelect != null) Checkbox(checked = selected, onCheckedChange = { onSelect(it) })
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(listOfNotNull(j["ticket"]?.toString(), j["source_ticket"]?.toString()?.takeIf { it.isNotBlank() && it != "null" }?.let { "Their # $it" }).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (paid) StatusBadge("Paid", Color(0xFF2C6E4A), small = true)
                    else Text(fmtReportDate(j["date"]?.toString()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(j["customer_name"]?.toString() ?: "", fontWeight = FontWeight.SemiBold)
                if (pays.isEmpty()) Text("Not paid yet", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                pays.forEach { p ->
                    Text("${payLabel[p["method"]?.toString()] ?: p["method"]} ${formatMoney(numD(p["amount"]))} (${if (p["collected_by"] == "source") "Source" else "Us"})",
                        style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MiniStat("Total", formatMoney(numD(j["total_sale"])), AppColors.Blue)
                    MiniStat("Fees", formatMoney(numD(j["fees"])), AppColors.Slate)
                    MiniStat("Share ${numD(j["rate"]).toInt()}%", formatMoney(numD(j["source_earned"])), AppColors.Purple)
                    MiniStat("Collected", formatMoney(numD(j["source_collected"])), AppColors.Slate)
                }
                // David's 102 item 20: parts the source paid are owed back to them.
                if (numD(j["source_parts"]) > 0) Text("+ ${formatMoney(numD(j["source_parts"]))} their parts / card fees back", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                val c = when { kotlin.math.abs(bal) < 0.005 -> AppColors.Slate; bal > 0 -> Color(0xFFB4342B); else -> Color(0xFF2C6E4A) }
                Text(when { kotlin.math.abs(bal) < 0.005 -> "Balance $0.00"; bal > 0 -> "We owe ${formatMoney(bal)}"; else -> "They owe ${formatMoney(-bal)}" },
                    fontWeight = FontWeight.Bold, color = c)
            }
        }
    }
}


// David's 102 D (item 16): who owes whom. Every party paid from a job (team, roster, sources,
// partners), this period and all time. + = we owe them, - = they owe us. Same as web Payroll.
@Composable
private fun BalancesCard(data: Map<String, Any?>) {
    @Suppress("UNCHECKED_CAST")
    val parties = (data["parties"] as? List<Map<String, Any?>>) ?: emptyList()
    @Suppress("UNCHECKED_CAST")
    val t = (data["totals"] as? Map<String, Any?>) ?: emptyMap()
    @Suppress("UNCHECKED_CAST")
    val per = (data["period"] as? Map<String, Any?>) ?: emptyMap()
    val red = Color(0xFFB4342B); val green = Color(0xFF2C6E4A)
    fun owed(n: Double): Pair<String, Color> = when {
        kotlin.math.abs(n) < 0.005 -> "Settled" to AppColors.Slate
        n > 0 -> "We owe ${formatMoney(n)}" to red
        else -> "They owe ${formatMoney(-n)}" to green
    }
    val label = mapOf("tech" to "Team", "roster" to "Roster", "source" to "Source", "partner" to "Partner")
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("Who owes whom", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("Team, roster, sources and partners. This period (${per["from"]} to ${per["to"]}) and all time, not settled.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("THIS PERIOD" to ("we_owe_period" to "they_owe_period"), "ALL TIME" to ("we_owe_all_time" to "they_owe_all_time")).forEach { (h, keys) ->
                    Card(Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.padding(10.dp)) {
                            Text(h, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("We owe ${formatMoney(numD(t[keys.first]))}", color = red, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                            Text("Owed to us ${formatMoney(numD(t[keys.second]))}", color = green, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (parties.isEmpty()) Text("Everyone is settled.", style = MaterialTheme.typography.bodySmall)
            parties.forEach { p ->
                val (allT, allC) = owed(numD(p["all_time"])); val (perT, perC) = owed(numD(p["period"]))
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p["name"]?.toString() ?: "", fontWeight = FontWeight.Medium, maxLines = 1)
                        Text(label[p["type"]?.toString()] ?: p["type"].toString(), style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(allT, color = allC, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                        Text("Period: $perT", color = perC, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}
