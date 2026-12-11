package com.ultimatepro.ui.payments

import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.util.asDouble
import com.ultimatepro.util.formatJobInstant
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*; import androidx.compose.foundation.lazy.LazyColumn; import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons; import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*; import androidx.compose.runtime.*
import androidx.compose.ui.Alignment; import androidx.compose.ui.Modifier; import androidx.compose.ui.text.font.FontWeight; import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel; import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.*
import com.ultimatepro.domain.model.Payment; import com.ultimatepro.ui.common.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*; import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.TimeZone
import javax.inject.Inject

// QA#64: Android Payments now matches web: optional from/to date range, total collected for the
// range, tap a payment to open its invoice, and paging (Load more, 50 at a time).
// QA#25 (David 2026-12-05): default = last 30 days, with quick chips Today, Yesterday, This Week,
// Last Week, Last 30 Days, Custom (date range). Same ids and Monday-Sunday weeks as the Jobs chips
// (dateBoundsFor in JobScreens.kt) and web Payments.jsx.
val PAY_CHIPS = listOf("today" to "Today", "yesterday" to "Yesterday", "this_week" to "This Week",
    "last_week" to "Last Week", "last_30d" to "Last 30 Days", "custom" to "Custom")
private fun chipDates(id: String): Pair<String?, String?> =
    com.ultimatepro.ui.jobs.dateBoundsFor(id).let { (f, t) -> f?.take(10) to t?.take(10) }
data class PaymentsUi(
    val payments: List<Payment> = emptyList(),
    val loading: Boolean = true,
    val loadingMore: Boolean = false,
    val page: Int = 1,
    val totalCount: Int = 0,
    val totalCollected: Double = 0.0,
    val range: String = "last_30d",
    val from: String? = chipDates("last_30d").first,
    val to: String? = chipDates("last_30d").second,
    val error: String? = null,
)

@HiltViewModel
class PaymentsViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _s = MutableStateFlow(PaymentsUi()); val state = _s.asStateFlow()
    init { load() }

    fun setRange(from: String?, to: String?) { _s.update { it.copy(range = "custom", from = from, to = to) }; load() }
    fun pickChip(id: String) {
        if (id == "custom") { _s.update { it.copy(range = "custom") }; return }
        val (f, t) = chipDates(id); _s.update { it.copy(range = id, from = f, to = t) }; load()
    }

    fun load() = fetch(page = 1)
    fun loadMore() { val st = _s.value; if (!st.loadingMore && st.payments.size < st.totalCount) fetch(st.page + 1) }

    @Suppress("UNCHECKED_CAST")
    private fun fetch(page: Int) {
        viewModelScope.launch {
            _s.update { if (page == 1) it.copy(loading = true, error = null) else it.copy(loadingMore = true) }
            val st = _s.value
            when (val r = repo.getPayments(page = page, from = st.from, to = st.to)) {
                is Result.Success -> {
                    val list = (r.data["payments"] as? List<*>)?.filterIsInstance<Map<String, Any>>().orEmpty().map { m ->
                        Payment(id = m["id"]?.toString() ?: "", customer_id = m["customer_id"]?.toString() ?: "",
                            invoice_id = m["invoice_id"]?.toString(), amount = m["amount"].asDouble() ?: 0.0,
                            method = m["method"]?.toString() ?: "cash", status = m["status"]?.toString() ?: "completed",
                            notes = m["notes"]?.toString(), processed_at = m["processed_at"]?.toString(),
                            invoice_number = m["invoice_number"]?.toString(),
                            cust_first = m["cust_first"]?.toString(), cust_last = m["cust_last"]?.toString())
                    }
                    _s.update { it.copy(
                        payments = if (page == 1) list else it.payments + list,
                        page = page,
                        totalCount = r.data["total"].asDouble()?.toInt() ?: list.size,
                        totalCollected = r.data["total_collected"].asDouble() ?: 0.0,
                        loading = false, loadingMore = false) }
                }
                is Result.Error -> _s.update { it.copy(loading = false, loadingMore = false, error = r.message) }
                else -> _s.update { it.copy(loading = false, loadingMore = false) }
            }
        }
    }
}

private fun millisToIso(millis: Long): String {
    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")); cal.timeInMillis = millis
    return "%04d-%02d-%02d".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaymentsScreen(onBack: () -> Unit, onInvoice: (String) -> Unit = {}, vm: PaymentsViewModel = hiltViewModel()) {
    val st by vm.state.collectAsState()
    var pickFrom by remember { mutableStateOf(false) }
    var pickTo by remember { mutableStateOf(false) }

    Scaffold(topBar = { Column { TopAppBar(title = { Text("Payments", fontWeight = FontWeight.Bold) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } }); ShineHairline() } }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // Quick range chips (QA#25), then From/To only for Custom
            androidx.compose.foundation.lazy.LazyRow(Modifier.fillMaxWidth().padding(top = 8.dp), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(PAY_CHIPS) { (key, label) ->
                    FilterChip(selected = st.range == key, onClick = { vm.pickChip(key) }, label = { Text(label) },
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = AppColors.Blue, selectedLabelColor = androidx.compose.ui.graphics.Color.White))
                }
            }
            if (st.range == "custom") Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                AppButton(onClick = { pickFrom = true }, label = st.from?.let { com.ultimatepro.util.formatDateOnly(it) } ?: "From", modifier = Modifier.weight(1f), leadingIcon = Icons.Default.CalendarToday)
                AppButton(onClick = { pickTo = true }, label = st.to?.let { com.ultimatepro.util.formatDateOnly(it) } ?: "To", modifier = Modifier.weight(1f), leadingIcon = Icons.Default.CalendarToday)
            }
            // Total collected (same card as web)
            if (!st.loading) Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = RoundedCornerShape(12.dp)) {
                Column(Modifier.padding(14.dp)) {
                    Text("Total Collected", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatMoney(st.totalCollected), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineSmall, color = AppColors.Green)
                    Text("${st.totalCount} payments" + (if (st.from != null || st.to != null) " · ${st.from?.let { com.ultimatepro.util.formatDateOnly(it) } ?: "start"} to ${st.to?.let { com.ultimatepro.util.formatDateOnly(it) } ?: "today"}" else " · all dates"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (st.loading) LoadingView()
            else if (st.payments.isEmpty()) EmptyView(if (st.error != null) st.error!! else "No payments found", Icons.Default.Payments)
            else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(st.payments, key = { it.id }) { p ->
                    val sc = when (p.status) { "completed" -> AppColors.Green; "failed" -> AppColors.Red; "refunded" -> AppColors.Orange; else -> AppColors.Slate }
                    val invId = p.invoice_id
                    Card(Modifier.fillMaxWidth().then(if (!invId.isNullOrBlank()) Modifier.clickable { onInvoice(invId) } else Modifier), shape = RoundedCornerShape(12.dp)) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(when (p.method) { "cash" -> Icons.Default.Money; "check" -> Icons.Default.Description; else -> Icons.Default.CreditCard }, null, tint = AppColors.Blue, modifier = Modifier.size(28.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("${(p.cust_first ?: "")} ${(p.cust_last ?: "")}".trim().ifBlank { "Customer" }, fontWeight = FontWeight.SemiBold)
                                Text(listOfNotNull(p.method.replace("_", " ").replaceFirstChar { it.uppercase() }, p.invoice_number).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                p.processed_at?.let { Text(formatJobInstant(it, null, "MMM d, yyyy h:mm a"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            Column(horizontalAlignment = Alignment.End) { Text(formatMoney(p.amount), fontWeight = FontWeight.Bold); Spacer(Modifier.height(4.dp)); StatusBadge(p.status.replaceFirstChar { it.uppercase() }, sc, small = true) }
                        }
                    }
                }
                if (st.payments.size < st.totalCount) item {
                    AppButton(onClick = { vm.loadMore() }, label = "Load more (${st.payments.size} of ${st.totalCount})", loading = st.loadingMore, fillMaxWidth = true)
                }
            }
        }
    }

    if (pickFrom) {
        val ps = rememberMondayDatePickerState()
        DatePickerDialog(onDismissRequest = { pickFrom = false },
            confirmButton = { AppButton(onClick = { ps.selectedDateMillis?.let { vm.setRange(millisToIso(it), st.to) }; pickFrom = false }, label = "OK") },
            dismissButton = { AppButton(onClick = { pickFrom = false }, label = "Cancel") }) { MondayDatePicker(state = ps) }
    }
    if (pickTo) {
        val ps = rememberMondayDatePickerState()
        DatePickerDialog(onDismissRequest = { pickTo = false },
            confirmButton = { AppButton(onClick = { ps.selectedDateMillis?.let { vm.setRange(st.from, millisToIso(it)) }; pickTo = false }, label = "OK") },
            dismissButton = { AppButton(onClick = { pickTo = false }, label = "Cancel") }) { MondayDatePicker(state = ps) }
    }
}
