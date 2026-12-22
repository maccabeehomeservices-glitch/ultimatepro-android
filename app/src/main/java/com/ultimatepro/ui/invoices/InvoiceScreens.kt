package com.ultimatepro.ui.invoices

import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.util.formatDateOnly

import coil.compose.AsyncImage
import androidx.compose.ui.layout.ContentScale
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.domain.model.*
import com.ultimatepro.ui.common.*
import com.ultimatepro.ui.settings.ReviewPlatformViewModel
import com.ultimatepro.ui.estimates.CustomerPickerSheet
import com.ultimatepro.ui.estimates.EditableLineItem
import com.ultimatepro.ui.estimates.SignatureCanvas
import com.ultimatepro.ui.pricebook.PickedEntry
import com.ultimatepro.ui.pricebook.PricebookPickerViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import javax.inject.Inject

// ─── Invoice ViewModel ────────────────────────────────────────────────────
@HiltViewModel
class InvoiceViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    // David 2026-12-19: "Can add or change tax" (per person). Off: tax shown read only, no Taxable switch, spoken tax ignored.
    val canTax = MutableStateFlow(true)
    private fun loadCanTax() = viewModelScope.launch {
        canTax.value = com.ultimatepro.domain.model.canChangeTax(repo.getMyPermissions().ifEmpty { repo.getStoredPermissions() })
    }
    init { loadCanTax() }
    // David's 81f: PATCH /invoices/:id/notes (any time, signed and paid too).
    suspend fun saveNotes(id: String, notes: String): Boolean = repo.patchInvoiceNotes(id, notes).also { if (it) loadInv(id) }
    private val _invs = MutableStateFlow<List<Invoice>>(emptyList()); val invoices = _invs.asStateFlow()
    private val _sel  = MutableStateFlow<Invoice?>(null);             val selected  = _sel.asStateFlow()
    private val _l    = MutableStateFlow(true);                       val loading   = _l.asStateFlow()
    private val _msg  = MutableStateFlow<String?>(null);              val message   = _msg.asStateFlow()
    private val _qr       = MutableStateFlow<String?>(null);              val qrUrl     = _qr.asStateFlow()
    private val _customer = MutableStateFlow<Customer?>(null);            val customer  = _customer.asStateFlow()

    // ScanPay state
    private val _spQr     = MutableStateFlow<ScanPayQrResponse?>(null);     val scanPayQr     = _spQr.asStateFlow()
    private val _spLink   = MutableStateFlow<ScanPayLinkResponse?>(null);   val scanPayLink   = _spLink.asStateFlow()
    private val _spStatus = MutableStateFlow<ScanPayStatusResponse?>(null); val scanPayStatus = _spStatus.asStateFlow()
    private val _spLoading = MutableStateFlow(false);                        val scanPayLoading = _spLoading.asStateFlow()

    init { load() }

    // David's 103c: delete the whole invoice (unpaid only); its estimate can then be converted again.
    // David's 103e: Record refund (a record only).
    fun recordRefund(id: String, amount: Double, method: String, refundedAt: String, note: String?, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            when (val r = repo.refundInvoice(id, mapOf("amount" to amount, "method" to method, "refunded_at" to refundedAt, "note" to note))) {
                is Result.Success -> { loadInv(id); _msg.value = "Refund recorded"; onResult(true) }
                is Result.Error   -> { _msg.value = r.message; onResult(false) }
            }
        }
    }

    fun deleteInvoice(id: String, onDone: () -> Unit) {
        viewModelScope.launch {
            when (val r = repo.deleteInvoice(id)) {
                is Result.Success -> { _msg.value = "Invoice deleted"; onDone() }
                is Result.Error   -> _msg.value = r.message
            }
        }
    }

    fun load() { viewModelScope.launch { _l.value = true; when (val r = repo.getInvoices()) { is Result.Success -> _invs.value = r.data.invoices; else -> {} }; _l.value = false } }
    // David's 77: Add tax on the invoice. The job's city (else the customer's) picks the area;
    // a city in no area gets "Set tax rate". The server re-taxes every line by the area rule.
    private val _taxLookup = MutableStateFlow<Pair<String, String?>?>(null); val taxLookup = _taxLookup.asStateFlow()
    private val _taxBusy = MutableStateFlow(false); val taxBusy = _taxBusy.asStateFlow()
    private suspend fun applyTax(id: String, area: Map<String, Any?>?) {
        val body: Map<String, Any?> = if (area == null) mapOf("tax_enabled" to false) else mapOf("tax_enabled" to true,
            "tax_area_name" to area["name"], "tax_rate" to (area["rate"] as? Number)?.toDouble(), "tax_labor" to (area["labor_taxable"] == true))
        when (val r = repo.setInvoiceTax(id, body)) {
            is Result.Success -> { loadInv(id); _msg.value = if (area == null) "Tax removed" else "Tax added: ${area["name"]}" }
            is Result.Error -> _msg.value = r.message
        }
    }
    fun addTax(inv: Invoice) = viewModelScope.launch {
        val city = inv.job_city?.takeIf { it.isNotBlank() } ?: inv.cust_city?.takeIf { it.isNotBlank() }
        val state = if (inv.job_city?.isNotBlank() == true) inv.job_state else inv.cust_state
        if (city == null) { _taxLookup.value = "" to null; return@launch }
        _taxBusy.value = true
        when (val r = repo.getTaxArea(city, state)) {
            is Result.Success -> {
                @Suppress("UNCHECKED_CAST")
                val a = r.data["area"] as? Map<String, Any?>
                if (a != null) applyTax(inv.id, a) else _taxLookup.value = city to state
            }
            is Result.Error -> _msg.value = r.message
        }
        _taxBusy.value = false
    }
    fun setRateForCity(invId: String, rate: Double) = viewModelScope.launch {
        val (city, state) = _taxLookup.value ?: return@launch
        _taxBusy.value = true
        when (val r = repo.quickTaxArea(city, state, rate)) {
            is Result.Success -> { _taxLookup.value = null; @Suppress("UNCHECKED_CAST") applyTax(invId, r.data["area"] as? Map<String, Any?>) }
            is Result.Error -> _msg.value = r.message
        }
        _taxBusy.value = false
    }
    fun removeTax(invId: String) = viewModelScope.launch { _taxBusy.value = true; applyTax(invId, null); _taxBusy.value = false }
    fun dismissTaxLookup() { _taxLookup.value = null }
    private val _taxAreas = MutableStateFlow<List<com.ultimatepro.ui.settings.TaxRateOpt>>(emptyList()); val taxAreas = _taxAreas.asStateFlow()
    // David 2026-12-14: a rate for this invoice only follows the company labor setting, same as estimates.
    private val _companyLaborTaxable = MutableStateFlow(false); val companyLaborTaxable = _companyLaborTaxable.asStateFlow()
    fun loadTaxAreas() = viewModelScope.launch { (repo.getTaxSettings() as? Result.Success)?.let { _taxAreas.value = it.data.rates; _companyLaborTaxable.value = it.data.laborTaxable } }
    fun applyArea(invId: String, name: String?, rate: Double, labor: Boolean) = viewModelScope.launch {
        _taxBusy.value = true; applyTax(invId, mapOf("name" to name, "rate" to rate, "labor_taxable" to labor)); _taxBusy.value = false
    }

    fun loadInv(id: String) { viewModelScope.launch { when (val r = repo.getInvoice(id)) { is Result.Success -> _sel.value = r.data; else -> {} } } }
    fun send(id: String, sms: Boolean = true, email: Boolean = true, emails: List<String> = emptyList(), phones: List<String> = emptyList()) {
        viewModelScope.launch {
            when (val r = repo.sendInvoice(id, sms, email, emails, phones)) {
                is Result.Success -> {
                    val sentTo = (r.data["sent_to"] as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                    val errors = (r.data["errors"] as? List<*>)?.filterIsInstance<String>() ?: emptyList()
                    _msg.value = when {
                        sentTo.isEmpty() -> errors.firstOrNull() ?: "Failed to send"
                        errors.isNotEmpty() -> when {
                            sentTo.any { it.startsWith("Email", ignoreCase = true) } &&
                            sentTo.none { it.startsWith("SMS",   ignoreCase = true) } -> "Sent via email. SMS unavailable."
                            sentTo.any { it.startsWith("SMS",   ignoreCase = true) } &&
                            sentTo.none { it.startsWith("Email", ignoreCase = true) } -> "Sent via SMS. Email unavailable."
                            else -> "Invoice sent! (some channels unavailable)"
                        }
                        else -> "Invoice sent!"
                    }
                }
                is Result.Error -> _msg.value = r.message
            }
        }
    }

    fun sign(id: String, signature: String, onDone: (Boolean) -> Unit) {
        viewModelScope.launch {
            when (val r = repo.signInvoice(id, signature)) {
                is Result.Success -> { loadInv(id); onDone(true) }
                is Result.Error   -> { _msg.value = r.message; onDone(false) }
            }
        }
    }

    // P2.27 #3: a payment beyond the balance returns 409 'overpayment' — surface onNeedsConfirm
    // (the screen shows a confirm dialog) instead of a plain error; confirmOverpayment resends it.
    fun recordPayment(id: String, method: String, amount: Double?, notes: String? = null,
                      confirmOverpayment: Boolean = false, collectedBy: String? = null, onNeedsConfirm: () -> Unit = {}, onDone: () -> Unit) {
        viewModelScope.launch {
            when (val r = repo.recordInvoicePayment(id, method, amount, notes, confirmOverpayment, collectedBy)) {
                is Result.Success -> { loadInv(id); _msg.value = "Payment recorded!"; onDone() }
                is Result.Error   -> if (r.code == 409 && r.message == "overpayment") onNeedsConfirm() else _msg.value = r.message
            }
        }
    }

    fun sendReceipt(id: String, sms: Boolean = true, email: Boolean = true, emails: List<String> = emptyList(), phones: List<String> = emptyList(), sendReviewRequest: Boolean = false, onDone: () -> Unit) {
        viewModelScope.launch { when (val r = repo.sendInvoiceReceipt(id, sms, email, emails, phones, sendReviewRequest)) { is Result.Success -> { _msg.value = "Receipt sent!"; onDone() }; is Result.Error -> _msg.value = r.message } }
    }

    fun loadQr(id: String) {
        viewModelScope.launch { when (val r = repo.getInvoiceScanpayQr(id)) { is Result.Success -> _qr.value = r.data["qr_url"] as? String; is Result.Error -> _msg.value = r.message } }
    }

    fun createScanPayQr(invoiceId: String, amount: Double) {
        viewModelScope.launch {
            _spLoading.value = true
            when (val r = repo.createScanPayQr(invoiceId, amount)) {
                is Result.Success -> _spQr.value = r.data
                is Result.Error   -> _msg.value = r.message
            }
            _spLoading.value = false
        }
    }

    fun createScanPayLink(invoiceId: String, amount: Double, customerPhone: String? = null,
                          customerEmail: String? = null, method: String = "sms") {
        viewModelScope.launch {
            _spLoading.value = true
            when (val r = repo.createScanPayLink(invoiceId, amount, customerPhone, customerEmail, method)) {
                is Result.Success -> _spLink.value = r.data
                is Result.Error   -> _msg.value = r.message
            }
            _spLoading.value = false
        }
    }

    fun pollScanPayStatus(invoiceId: String) {
        viewModelScope.launch {
            when (val r = repo.getScanPayStatus(invoiceId)) {
                is Result.Success -> _spStatus.value = r.data
                is Result.Error   -> {}
            }
        }
    }

    fun clearScanPay() {
        _spQr.value = null; _spLink.value = null; _spStatus.value = null
    }

    fun addLineItems(invoiceId: String, entries: Collection<PickedEntry>) {
        viewModelScope.launch {
            val current = _sel.value ?: return@launch
            val newItems = entries.map { e ->
                mapOf("name" to e.item.name, "description" to e.item.description,
                    "quantity" to e.qty.toDouble(), "unit_price" to e.effectivePrice,
                    "item_type" to e.item.item_type, "taxable" to (e.taxOverride ?: e.item.taxable),
                    "tax_rate" to 0.0, "image_url" to e.item.image_url,
                    "pricebook_id" to e.item.id, "price_overridden" to e.priceOverridden,
                    "sku" to e.item.sku, "discount_pct" to 0.0,   // QA#108: keep sku/discount like web
                    "total" to (e.qty.toDouble() * e.effectivePrice)) +
                    (e.taxOverride?.let { mapOf("tax_override" to it) } ?: emptyMap())   // QA#149
            }
            val existingItems = current.line_items.map { li ->
                mapOf("name" to li.name, "description" to li.description,
                    "quantity" to li.quantity, "unit_price" to li.unit_price,
                    "item_type" to li.item_type, "taxable" to li.taxable,
                    "tax_rate" to li.tax_rate, "image_url" to li.image_url,
                    "pricebook_id" to li.pricebook_id, "price_overridden" to li.price_overridden,
                    "sku" to li.sku, "discount_pct" to li.discount_pct,   // QA#108: were dropped on every add
                    "total" to li.total) + discPct(li)
            }
            when (val r = repo.updateInvoice(invoiceId, mapOf("line_items" to existingItems + newItems))) {
                // reload: the PUT reply has no customer join, so the screen showed "Customer null"
                is Result.Success -> { _sel.value = r.data; loadInv(invoiceId); _msg.value = "Item added" }
                is Result.Error   -> _msg.value = r.message
            }
        }
    }

    // David 2026-12-13: Add Discount / remove discount on an invoice, exactly like estimates.
    // Saved through the same PUT as Edit items (server: paid/void refused, never below money
    // collected, a signed invoice must be re-signed). Existing lines keep every field.
    private fun lineMaps(lines: List<LineItem>) = lines.map { li ->
        mapOf("name" to li.name, "description" to li.description,
            "quantity" to li.quantity, "unit_price" to li.unit_price,
            "item_type" to li.item_type, "taxable" to li.taxable,
            "tax_rate" to li.tax_rate, "image_url" to li.image_url,
            "pricebook_id" to li.pricebook_id, "price_overridden" to li.price_overridden,
            "sku" to li.sku, "discount_pct" to li.discount_pct, "total" to li.total) + discPct(li)
    }
    // David's 103: a discount line carries its percent (0 = fixed $) so the server re-works it.
    // QA#149: a line's own Taxable choice (tax_override) is kept on every save too.
    private fun discPct(li: LineItem): Map<String, Any?> = (if (li.item_type == "discount")
        mapOf("discount_percent" to (com.ultimatepro.ui.estimates.DiscountMath.percentOf(li.item_type, li.name, li.discount_percent) ?: 0.0)) else emptyMap()) +
        (li.tax_override?.let { mapOf("tax_override" to it) } ?: emptyMap())
    fun addDiscount(invoiceId: String, d: com.ultimatepro.ui.estimates.EditableLineItem, onResign: () -> Unit) {
        val current = _sel.value ?: return
        val disc = mapOf("name" to d.name, "description" to null, "quantity" to 1.0, "unit_price" to d.unit_price,
            "item_type" to "discount", "taxable" to false, "tax_rate" to 0.0, "image_url" to null,
            "pricebook_id" to null, "price_overridden" to false, "sku" to null, "discount_pct" to 0.0,
            "total" to d.unit_price, "discount_percent" to (d.discount_percent ?: 0.0))
        saveLineItems(invoiceId, lineMaps(current.line_items) + disc, onResign = onResign)
    }
    fun removeDiscount(invoiceId: String, index: Int, onResign: () -> Unit) {
        val current = _sel.value ?: return
        if (index !in current.line_items.indices) return
        saveLineItems(invoiceId, lineMaps(current.line_items.filterIndexed { i, _ -> i != index }), onResign = onResign)
    }

    // P2.40: persist inline line-item edits (remove / price edit). The composable builds the
    // full line_items array; a 400 (money guard: new total < money already collected) surfaces
    // the server's "already collected — refund/void first" message; a 200 whose body carries
    // requires_resign means editing a SIGNED invoice cleared the signature -> onResign re-prompts.
    fun saveLineItems(invoiceId: String, lineItems: List<Map<String, Any?>>, onResign: () -> Unit = {}, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            when (val r = repo.updateInvoice(invoiceId, mapOf("line_items" to lineItems))) {
                is Result.Success -> {
                    val resign = r.data.requires_resign  // read off the PUT body before the refresh
                    loadInv(invoiceId)                    // re-fetch so the JOINed customer name + totals are current
                    if (resign) { _msg.value = "Items changed — the signature was cleared. Please re-sign."; onResign() }
                    else _msg.value = "Invoice updated"
                    onSuccess()
                }
                is Result.Error -> _msg.value = r.message   // 400 money guard: stays in edit mode
            }
        }
    }

    fun createDraftInvoice(customerId: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            when (val r = repo.createInvoice(mapOf("customer_id" to customerId))) {
                is Result.Success -> onDone(r.data.id)
                is Result.Error   -> _msg.value = r.message
            }
        }
    }

    fun updateCustomerContact(customerId: String, field: String, value: String) {
        viewModelScope.launch { repo.updateCustomer(customerId, mapOf(field to value)) }
    }

    fun loadCustomer(customerId: String) { viewModelScope.launch { when (val r = repo.getCustomer(customerId)) { is Result.Success -> _customer.value = r.data; else -> {} } } }
    fun addContact(customerId: String, type: String, value: String, onDone: () -> Unit) {
        viewModelScope.launch {
            when (val r = repo.addCustomerContact(customerId, type, value)) {
                is Result.Success -> { loadCustomer(customerId); onDone() }
                is Result.Error   -> _msg.value = r.message
            }
        }
    }
    fun stopFollowup(id: String) {
        viewModelScope.launch {
            when (val r = repo.stopInvoiceFollowup(id)) {
                is Result.Success -> { loadInv(id); _msg.value = "Follow-up reminders stopped" }
                is Result.Error   -> _msg.value = r.message
            }
        }
    }

    fun resetFollowup(id: String) {
        viewModelScope.launch {
            when (val r = repo.resetInvoiceFollowup(id)) {
                is Result.Success -> { loadInv(id); _msg.value = "Follow-up reminders resumed" }
                is Result.Error   -> _msg.value = r.message
            }
        }
    }

    fun clearMsg() { _msg.value = null }
    fun say(m: String) { _msg.value = m }
    /** Voice to invoice: after the spoken lines are saved, put the notes on top and run Add tax / Remove. */
    fun applyVoiceExtras(inv: Invoice, notes: String?, tax: String?) = viewModelScope.launch {
        if (notes != null) repo.patchInvoiceNotes(inv.id, com.ultimatepro.ui.common.addOnTop(inv.notes, notes))
        if (canTax.value && tax == "on" && inv.tax_enabled != true) addTax(inv).join()
        if (canTax.value && tax == "off" && inv.tax_enabled == true) removeTax(inv.id).join()
        loadInv(inv.id)
    }
}

// ─── SCREEN: Invoice List ─────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InvoiceListScreen(
    onInvoice: (String) -> Unit,
    onBack: () -> Unit,
    onNewInvoice: (String) -> Unit = {},
    vm: InvoiceViewModel = hiltViewModel()
) {
    val invoices by vm.invoices.collectAsState(); val loading by vm.loading.collectAsState()
    var showPicker by remember { mutableStateOf(false) }
    Scaffold(
        topBar = { Column { TopAppBar(title = { Text("Invoices", fontWeight = FontWeight.Bold) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } }); ShineHairline() } },
        floatingActionButton = {
            AppButton(
                onClick = { showPicker = true },
                label = "New Invoice",
                leadingIcon = Icons.Default.Add
            )
        }
    ) { padding ->
        when {
            loading && invoices.isEmpty() -> LoadingView()
            invoices.isEmpty() -> EmptyView("No invoices yet", Icons.Default.Receipt)
            else -> LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(invoices, key = { it.id }) { inv ->
                    InvoiceRow(inv) { onInvoice(inv.id) }
                }
                item { Spacer(Modifier.height(80.dp)) }
            }
        }
    }
    if (showPicker) {
        CustomerPickerSheet(
            onPick    = { cust -> showPicker = false; onNewInvoice(cust.id) },
            onDismiss = { showPicker = false }
        )
    }
}

// ─── Reusable row (list screen + Customer Detail Invoices tab) ────────────
@Composable
fun InvoiceRow(inv: Invoice, onClick: () -> Unit) {
    val sc = AppColors.invoiceStatus(inv.status)
    Card(onClick = onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(inv.invoice_number, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(inv.customerName, fontWeight = FontWeight.SemiBold)
                inv.due_date?.let { Text("Due: ${formatDateOnly(it)}", style = MaterialTheme.typography.bodySmall, color = if (inv.is_overdue) AppColors.Red else MaterialTheme.colorScheme.onSurfaceVariant) }
                if (inv.isSigned) Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Draw, null, tint = AppColors.Green, modifier = Modifier.size(12.dp)); Spacer(Modifier.width(4.dp)); Text("Signed", style = MaterialTheme.typography.labelSmall, color = AppColors.Green) }
            }
            Column(horizontalAlignment = Alignment.End) { Text(formatMoney(inv.total), fontWeight = FontWeight.Bold); Spacer(Modifier.height(4.dp)); StatusBadge(inv.status.replaceFirstChar { it.uppercase() }, sc, small = true) }
        }
    }
}

// ─── SCREEN: Invoice New (create draft + navigate) ─────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InvoiceNewScreen(
    customerId: String,
    onBack: () -> Unit,
    onCreated: (String) -> Unit,
    vm: InvoiceViewModel = hiltViewModel()
) {
    val msg by vm.message.collectAsState()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.clearMsg() } }
    LaunchedEffect(customerId) {
        if (customerId.isNotBlank()) {
            vm.createDraftInvoice(customerId) { invoiceId -> onCreated(invoiceId) }
        }
    }
    Scaffold(snackbarHost = { SnackbarHost(snack) },
        topBar = { Column { TopAppBar(title = { Text("New Invoice", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } }); ShineHairline() } }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
    }
}

// ─── SCREEN: Invoice Detail ───────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InvoiceDetailScreen(
    id: String, onBack: () -> Unit,
    onSign: (String) -> Unit = {}, onPayment: (String) -> Unit = {},
    onReceipt: (String) -> Unit = {}, onSend: (String) -> Unit = {},
    onAddItem: () -> Unit = {},
    pickerVm: PricebookPickerViewModel? = null,
    vm: InvoiceViewModel = hiltViewModel()
) {
    val inv    by vm.selected.collectAsState()
    // David's 77: the job's city is in no tax area -> Set tax rate
    val taxLookup by vm.taxLookup.collectAsState()
    taxLookup?.let { (city, state) ->
        var rateText by remember(city) { mutableStateOf("") }
        val busy by vm.taxBusy.collectAsState()
        AlertDialog(onDismissRequest = { vm.dismissTaxLookup() }, title = { Text("Set tax rate") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (city.isBlank()) "This invoice has no city, so no tax area matches." else "$city${state?.takeIf { it.isNotBlank() }?.let { ", $it" } ?: ""} is outside your tax areas.")
                if (city.isNotBlank()) {
                    OutlinedTextField(rateText, { rateText = it }, label = { Text("Tax rate for this city (%)") }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    Text("It applies to this job and is added to Settings, Tax Rules.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } },
            confirmButton = { if (city.isNotBlank()) AppButton(onClick = { rateText.toDoubleOrNull()?.let { r -> inv?.id?.let { vm.setRateForCity(it, r) } } }, label = "Set tax rate",
                enabled = rateText.toDoubleOrNull()?.let { it in 0.0..100.0 } == true, loading = busy)
                else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    // no city: pick an existing area, or a rate for this invoice only
                    val areas by vm.taxAreas.collectAsState()
                    val companyLabor by vm.companyLaborTaxable.collectAsState()
                    LaunchedEffect(Unit) { vm.loadTaxAreas() }
                    areas.forEach { a -> AppButton(onClick = { inv?.id?.let { vm.applyArea(it, a.name, a.rate, a.laborTaxable) }; vm.dismissTaxLookup() },
                        label = "${a.name}  ${com.ultimatepro.ui.settings.fmtRate(a.rate)}%", modifier = Modifier.fillMaxWidth()) }
                    OutlinedTextField(rateText, { rateText = it }, label = { Text("Or a rate for this invoice only (%)") }, singleLine = true,
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    AppButton(onClick = { rateText.toDoubleOrNull()?.let { r -> inv?.id?.let { vm.applyArea(it, null, r, companyLabor) } }; vm.dismissTaxLookup() },
                        label = "Use this rate", enabled = rateText.toDoubleOrNull()?.let { it in 0.0..100.0 } == true, modifier = Modifier.fillMaxWidth())
                } },
            dismissButton = { AppButton(onClick = { vm.dismissTaxLookup() }, label = "Cancel") })
    }
    val msg    by vm.message.collectAsState()
    val picked by (pickerVm?.picked?.collectAsState() ?: remember { mutableStateOf(emptyMap<String, PickedEntry>()) })
    // QA#149: the picker's Taxable switch starts at this invoice's tax rule
    SideEffect { pickerVm?.laborTaxed = inv?.tax_labor == true }
    val authVm: com.ultimatepro.ui.auth.AuthViewModel = androidx.hilt.navigation.compose.hiltViewModel()
    val perms by authVm.permissions.collectAsState()
    val role by authVm.role.collectAsState()
    val snack  = remember { SnackbarHostState() }
    var showPaymentOptions by remember { mutableStateOf(false) }
    var showDeleteInvoice by remember { mutableStateOf(false) }
    var showRefund by remember { mutableStateOf(false) }   // David's 103e
    var deletingInvoice by remember { mutableStateOf(false) }
    // P2.40: inline line-item edit mode + the editable draft (seeded from the invoice on open).
    var editing by remember(id) { mutableStateOf(false) }
    val draft = remember(id) { mutableStateListOf<EditItem>() }
    // Voice to invoice (David 2026-12-14): the spoken draft goes into the item editor; notes and the
    // tax on/off apply after Save changes. A discount still needing an amount is a "Check this" row.
    var showVoice by remember(id) { mutableStateOf(false) }
    var voicePending by remember(id) { mutableStateOf<Pair<String?, String?>?>(null) }
    val canSpeak = com.ultimatepro.ui.common.speechAvailable()
    var showLinkPicker by remember(id) { mutableStateOf(false) } // P2.41 #4
    // David 2026-12-13: Add Discount on an invoice, same dialog as the estimate builder.
    var showInvDiscount by remember(id) { mutableStateOf(false) }
    if (showInvDiscount) inv?.let { cur ->
        val base = cur.line_items.filter { it.item_type != "discount" }.sumOf { it.quantity * it.unit_price }
        com.ultimatepro.ui.estimates.DiscountDialog(subtotal = base, onDismiss = { showInvDiscount = false }, onAdd = { d ->
            showInvDiscount = false
            vm.addDiscount(cur.id, d) { onSign(cur.id) }
        })
    }
    // Picker is activity-scoped; clear stale picks from a previous caller on mount.
    LaunchedEffect(Unit) { pickerVm?.clearPicked() }
    LaunchedEffect(id) { vm.loadInv(id) }
    if (showVoice) inv?.let { cur ->
        com.ultimatepro.ui.common.VoiceLinesDialog(docType = "invoice", onDismiss = { showVoice = false }, onDraft = { d ->
            showVoice = false
            if (!editing) { draft.clear(); draft.addAll(cur.line_items.map { EditItem.from(it) }); fillPercentRows(draft); editing = true }
            val goodsNow = draft.filter { it.item_type != "discount" }
            val plan = com.ultimatepro.ui.common.planVoice(goodsNow.sumOf { it.lineTotal }, goodsNow.none { it.check && it.priceText.isBlank() }, d.lines)
            fun q(x: Double) = if (x == x.toLong().toDouble()) x.toLong().toString() else x.toString()
            val rows = (plan.goods + plan.discounts).map { v ->
                EditItem(v.name, q(v.quantity), v.unitPrice?.let { "%.2f".format(it) } ?: "", v.description,
                    when (v.itemType) { "material", "part" -> "material"; "discount" -> "discount"; else -> "labor" },
                    v.taxable, 0.0, v.imageUrl, v.pricebookId, v.priceOverridden, check = v.check, sku = v.sku)
            } + plan.ask.map { (n, p) -> EditItem(if (p != null) "$n (${p.toBigDecimal().stripTrailingZeros().toPlainString()}%)" else n, "1", "",
                null, "discount", false, 0.0, null, null, false, check = true, pct = p) }
            draft.addAll(rows)
            fillPercentRows(draft)
            if (d.notes != null || d.tax != null) voicePending = d.notes to d.tax
            val toCheck = rows.count { it.check && it.price <= 0.0 }
            vm.say(if (toCheck > 0) "${rows.size} lines added. $toCheck need a price (marked Check this). Save changes when ready." else "${rows.size} lines added. Save changes when ready.")
        })
    }
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.clearMsg() } }
    // Card payments only with this company's own ScanPay account.
    val detailPm: com.ultimatepro.ui.payments.PaymentMethodsViewModel = androidx.hilt.navigation.compose.hiltViewModel()
    val cardReady by detailPm.cardReady.collectAsState()
    LaunchedEffect(picked) {
        if (picked.isNotEmpty()) {
            vm.addLineItems(id, picked.values)
            pickerVm?.clearPicked()
        }
    }

    if (showPaymentOptions) {
        val i = inv
        if (i != null) {
            ModalBottomSheet(onDismissRequest = { showPaymentOptions = false }) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Collect Payment", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 8.dp))
                    AppButton(
                        onClick = { showPaymentOptions = false; onPayment(i.id) },
                        label = "Charge on site",
                        leadingIcon = Icons.Default.Payment,
                        modifier = Modifier.fillMaxWidth()
                    )
                    // P2.41b duplicate-control removal: the sheet's "Send payment link" actually
                    // called onSend (send the WHOLE invoice), duplicating the body "Send Invoice"
                    // and bypassing the P2.41 pre-send picker. The canonical picker-backed
                    // "Send Payment Link" is the action-card button (createScanPayLink). Removed.
                }
            }
        }
    }

    if (showLinkPicker) {
        val i = inv
        if (i != null) {
            val spLoading by vm.scanPayLoading.collectAsState()
            SendLinkPickerDialog(
                amount = i.balance_due, defaultEmail = i.cust_email, defaultPhone = i.cust_phone, loading = spLoading,
                onDismiss = { showLinkPicker = false },
                onSend = { method, email, phone -> vm.createScanPayLink(i.id, i.balance_due, phone, email, method); showLinkPicker = false }
            )
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = {
        Column {
        TopAppBar(title = { Text(inv?.invoice_number ?: "Invoice", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } },
            actions = { inv?.let { i -> if (i.status != "paid") IconButton(onClick = { onSend(i.id) }) { Icon(Icons.Default.Send, null) } } })
        ShineHairline()
        }
    }) { padding ->
        inv?.let { i ->
            LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
                // Header
                item { CRMCard {
                    InfoRow(Icons.Default.Person, "Customer", i.customerName)
                    InfoRow(Icons.Default.Info, "Status", i.status.replaceFirstChar { it.uppercase() })
                    // David 2026-12-22: due the day the job is completed; before that there is no date.
                    InfoRow(Icons.Default.CalendarToday, "Due", i.due_date?.let { formatDateOnly(it) } ?: "On completion")
                    if (i.isSigned) InfoRow(Icons.Default.Draw, "Signed", i.customer_signature_date?.let { com.ultimatepro.util.formatLocalInstant(it) } ?: "Yes")
                    i.payment_link?.let { InfoRow(Icons.Default.Link, "Payment Link", it) }
                } }
                // Services / Materials / Discounts / Others
                val svcs = i.line_items.filter { it.item_type in listOf("service","labor") }
                val mats = i.line_items.filter { it.item_type == "material" }
                val discs = i.line_items.filter { it.item_type == "discount" }
                val others = i.line_items.filter { it.item_type !in listOf("service","labor","material","discount") }
                if (editing) {
                    // P2.40: inline editor — per-row remove + name/qty/price edit + add, one flat list.
                    item {
                        EditableInvoiceItemsCard(
                            draft = draft,
                            amountPaid = i.amount_paid,
                            onAdd = { draft.add(EditItem("", "1", "0.00", null, "service", false, 0.0, null, null, false)) },
                            onRemove = { idx -> if (idx in draft.indices) { draft.removeAt(idx); fillPercentRows(draft) } },
                            onChange = { idx, item -> if (idx in draft.indices) { draft[idx] = item; fillPercentRows(draft) } },
                            // QA#149 (David 2026-12-16): up/down arrows reorder the lines (web ▲▼)
                            onMove = { idx, up -> val j = if (up) idx - 1 else idx + 1; if (idx in draft.indices && j in draft.indices) { val t = draft[idx]; draft[idx] = draft[j]; draft[j] = t } },
                            onCancel = { editing = false; draft.clear(); voicePending = null },
                            onSave = {
                                val needs = draft.firstOrNull { it.check && it.priceText.isBlank() }
                                if (needs != null) { vm.say("Add a price for \"${needs.name}\" before saving"); return@EditableInvoiceItemsCard }
                                val payload = draft.filter { it.name.isNotBlank() }.map { it.toApiMap() }
                                vm.saveLineItems(i.id, payload, onResign = { onSign(i.id) }, onSuccess = {
                                    editing = false; draft.clear()
                                    voicePending?.let { (n, t) -> vm.applyVoiceExtras(i, n, t) }; voicePending = null
                                })
                            },
                            onSpeak = if (canSpeak) ({ showVoice = true }) else null
                        )
                    }
                } else {
                    if (svcs.isNotEmpty()) item { InvLineItemsCard("LABOR", svcs) }
                    if (mats.isNotEmpty()) item { InvLineItemsCard("MATERIALS", mats) }
                    // David 2026-12-13: Discounts card exactly like the estimate builder: Add Discount
                    // (Fixed $ / Percentage %) and "name, -$X" rows with remove, while it can change.
                    val canDiscount = i.status !in listOf("paid", "void", "cancelled")
                    if (discs.isNotEmpty() || canDiscount) item { CRMCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            SectionLabel("DISCOUNTS")
                            if (canDiscount) AppButton(onClick = { showInvDiscount = true }, label = "Add Discount")
                        }
                        i.line_items.forEachIndexed { idx, li ->
                            if (li.item_type == "discount") Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text(li.name, fontWeight = FontWeight.Medium); Text("-${formatMoney(li.quantity * li.unit_price)}", color = AppColors.Orange) }
                                if (canDiscount) IconButton(onClick = { vm.removeDiscount(i.id, idx) { onSign(i.id) } }, Modifier.size(32.dp)) { Icon(Icons.Default.Close, "Remove discount", Modifier.size(16.dp)) }
                            }
                        }
                    } }
                    if (others.isNotEmpty()) item { InvLineItemsCard("ITEMS", others) }
                    // Edit items (P2.40) + Add Item
                    item {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (i.status != "paid" && i.status != "void") {
                                AppButton(
                                    onClick = { draft.clear(); draft.addAll(i.line_items.map { EditItem.from(it) }); fillPercentRows(draft); editing = true },
                                    label = "Edit items",
                                    leadingIcon = Icons.Default.Edit,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (canSpeak && i.status != "paid" && i.status != "void") {
                                AppButton(onClick = { showVoice = true }, label = "Speak", leadingIcon = Icons.Default.Mic, modifier = Modifier.weight(1f))
                            }
                            AppButton(
                                onClick = onAddItem,
                                label = "Add Item",
                                leadingIcon = Icons.Default.Add,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                // Totals
                // David's 77: Add tax on the invoice (inherited from the estimate, or set here).
                // David 2026-12-19: a tech who charges through the company sees no tax card; the company's tax applies.
                item { val canTax by vm.canTax.collectAsState(); if (canTax) CRMCard {
                    SectionLabel("TAX")
                    val taxOn = i.tax_enabled == true
                    Text(if (taxOn) "${i.tax_area_name?.let { "$it " } ?: ""}${com.ultimatepro.ui.settings.fmtRate(i.doc_tax_rate ?: 0.0)}% on materials${if (i.tax_labor == true) " and labor" else ""}"
                         else if (i.tax_enabled == null && i.tax_total > 0) "Taxed by line" else "No tax on this invoice",
                         color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (i.status !in listOf("paid", "void", "cancelled")) {
                        Spacer(Modifier.height(8.dp))
                        val busy by vm.taxBusy.collectAsState()
                        if (taxOn) AppButton(onClick = { vm.removeTax(i.id) }, label = "Remove tax", loading = busy, modifier = Modifier.fillMaxWidth())
                        else AppButton(onClick = { vm.addTax(i) }, label = "Add tax", loading = busy, modifier = Modifier.fillMaxWidth())
                    }
                } }
                item { CRMCard {
                    SectionLabel("SUMMARY")
                    // David 2026-12-13: same rows as the estimate builder: Subtotal (before
                    // discounts), Potential Savings, Tax, Grand Total.
                    val invDisc = i.line_items.filter { it.item_type == "discount" }.sumOf { it.quantity * it.unit_price }
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Subtotal"); Text(formatMoney(i.subtotal + invDisc)) }
                    if (invDisc > 0) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Potential Savings", color = AppColors.Orange); Text("-${formatMoney(invDisc)}", color = AppColors.Orange) }
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text(if (i.tax_enabled == true && i.tax_area_name != null) "Tax, ${i.tax_area_name} ${com.ultimatepro.ui.settings.fmtRate(i.doc_tax_rate ?: 0.0)}%" else "Tax"); Text(formatMoney(i.tax_total)) }
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Grand Total", fontWeight = FontWeight.Bold); Text(formatMoney(i.total), fontWeight = FontWeight.Bold, color = AppColors.Blue) }
                    if (i.deposit_paid > 0) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column {
                                Text("Deposit paid", color = AppColors.Green)
                                i.deposit_paid_at?.let { Text("Paid on ${com.ultimatepro.util.formatLocalInstant(it)}", style = MaterialTheme.typography.labelSmall, color = AppColors.Green) }
                            }
                            Text("-${formatMoney(i.deposit_paid)}", color = AppColors.Green, fontWeight = FontWeight.SemiBold)
                        }
                        val additionalPaid = i.amount_paid - i.deposit_paid
                        if (additionalPaid > 0.01) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Paid", color = AppColors.Green); Text(formatMoney(additionalPaid), color = AppColors.Green) }
                    } else if (i.amount_paid > 0) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Paid", color = AppColors.Green); Text(formatMoney(i.amount_paid), color = AppColors.Green) }
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Balance Due", fontWeight = FontWeight.Bold); Text(formatMoney(i.balance_due), fontWeight = FontWeight.Bold, color = if (i.balance_due > 0) AppColors.Red else AppColors.Green) }
                    // David's Q3: payments over the total (items replaced after a deposit) = credit owed back.
                    val credit = i.amount_paid - i.total
                    if (credit > 0.009) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Customer credit, refund due", fontWeight = FontWeight.Bold, color = AppColors.Orange); Text(formatMoney(credit), fontWeight = FontWeight.Bold, color = AppColors.Orange) }
                } }
                // QA#62: payment history, same as web (GET /invoices/:id returns payments[]).
                if (i.payments.isNotEmpty() || i.refunds.isNotEmpty()) item { CRMCard {
                    SectionLabel("PAYMENT HISTORY")
                    // David's 103e: recorded refunds, as minus lines.
                    i.refunds.forEach { r ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Refund, ${refundMethodLabel(r.method)}", fontWeight = FontWeight.Medium)
                                Text(com.ultimatepro.util.formatJobInstant(r.refunded_at, null, "MMM d, yyyy") + (r.note?.let { " · $it" } ?: ""), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("-${formatMoney(r.amount)}", color = AppColors.Red, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    i.payments.forEach { p ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column {
                                Text(p.method.replace("_", " ").replaceFirstChar { it.uppercase() }, fontWeight = FontWeight.Medium)
                                Text(com.ultimatepro.util.formatJobInstant(p.processed_at ?: p.created_at, null, "MMM d, yyyy"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(formatMoney(p.amount), color = AppColors.Green, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } }
                // Notes
                // David's 80/81f: invoice notes editable at any time (signed and paid too), autosave + top toast, mic on top.
                item { CRMCard { SectionLabel("NOTES")
                    com.ultimatepro.ui.common.AutoSaveField("", i.notes.orEmpty(), { v -> vm.saveNotes(i.id, v) }, Modifier.fillMaxWidth(),
                        toastLabel = "Notes", multiline = true, mic = true, placeholder = "Add notes…") } }
                // Terms (P2.17 PART 2 — company default or per-document override)
                i.terms?.takeIf { it.isNotBlank() }?.let { terms ->
                    item { CRMCard { SectionLabel("TERMS"); Text(terms, style = MaterialTheme.typography.bodyMedium) } }
                }
                // Actions
                item { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (i.status) {
                        "draft", "sent" -> {
                            AppButton(onClick = { onSign(i.id) }, label = "Get Signature", leadingIcon = Icons.Default.Draw, modifier = Modifier.fillMaxWidth())
                            AppButton(onClick = { onSend(i.id) }, label = "Send Invoice", leadingIcon = Icons.Default.Send, modifier = Modifier.fillMaxWidth())
                        }
                        "signed" -> { /* Charge Payment is shown below for every unpaid status (QA#33) */ }
                        "paid" -> {
                            if (!i.receipt_sent) AppButton(onClick = { onReceipt(i.id) }, label = "Send Receipt", leadingIcon = Icons.Default.Receipt, modifier = Modifier.fillMaxWidth())
                            else {
                                Card(colors = CardDefaults.cardColors(containerColor = AppColors.Green.copy(alpha = 0.1f)), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) { Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.CheckCircle, null, tint = AppColors.Green); Spacer(Modifier.width(8.dp)); Text("Payment complete — receipt sent", color = AppColors.Green, fontWeight = FontWeight.SemiBold) } }
                                // David's 107: send the receipt again, as many times as needed (same receipt screen).
                                AppButton(onClick = { onReceipt(i.id) }, label = "Resend Receipt", leadingIcon = Icons.Default.Receipt, modifier = Modifier.fillMaxWidth())
                            }
                        }
                        "partial", "partially_paid" -> {
                            AppButton(onClick = { onReceipt(i.id) }, label = if (i.receipt_sent) "Resend Partial Receipt" else "Send Partial Receipt", leadingIcon = Icons.Default.Receipt, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    // David's 107: the full invoice (items, photos, the one customer page) can be sent again after it is signed or paid.
                    if (i.status !in listOf("draft", "sent", "void", "cancelled"))
                        AppButton(onClick = { onSend(i.id) }, label = "Resend Invoice", leadingIcon = Icons.Default.Send, modifier = Modifier.fillMaxWidth())
                    // David's 103c: Delete Invoice, only while nothing is paid (same rule as web + server).
                    if (i.status !in listOf("paid", "partial", "partially_paid", "void") && i.amount_paid <= 0.0 &&
                        com.ultimatepro.domain.model.canUi(role, perms, "estimates_invoices", "full")) {
                        AppButton(onClick = { showDeleteInvoice = true }, label = "Delete Invoice", labelColor = AppColors.Red, leadingIcon = Icons.Default.Delete, modifier = Modifier.fillMaxWidth())
                    }
                    if (showDeleteInvoice) {
                        AlertDialog(
                            onDismissRequest = { if (!deletingInvoice) showDeleteInvoice = false },
                            title = { Text("Delete Invoice") },
                            text = { Text("Delete ${i.invoice_number}? This cannot be undone. Its estimate can be converted to a new invoice.") },
                            confirmButton = { AppButton(enabled = !deletingInvoice, onClick = {
                                deletingInvoice = true
                                vm.deleteInvoice(i.id) { deletingInvoice = false; showDeleteInvoice = false; onBack() }
                            }, label = if (deletingInvoice) "Deleting..." else "Delete", labelColor = AppColors.Red) },
                            dismissButton = { AppButton(enabled = !deletingInvoice, onClick = { showDeleteInvoice = false }, label = "Cancel") }
                        )
                    }
                    // David's 103e: Record refund whenever money is on the invoice (same rule as web + server).
                    if (i.amount_paid > 0.0 && com.ultimatepro.domain.model.canUi(role, perms, "payments_refunds", "edit_self") &&
                        com.ultimatepro.domain.model.canDo(perms, "refunds")) {
                        AppButton(onClick = { showRefund = true }, label = "Record Refund", leadingIcon = Icons.Default.Undo, modifier = Modifier.fillMaxWidth())
                    }
                    if (showRefund) RecordRefundDialog(paid = i.amount_paid, credit = i.amount_paid - i.total,
                        onDismiss = { showRefund = false },
                        onSave = { amt, m, at, note, done -> vm.recordRefund(i.id, amt, m, at, note) { ok -> done(); if (ok) showRefund = false } })
                    // QA#33: on-site payment (cash/check/card/QR) for ANY unpaid invoice, same as web
                    // (InvoiceDetail "Charge Payment" when status != paid). It was only offered once the
                    // invoice was "signed", so sent / partial / deposit-converted invoices could only
                    // be sent a link.
                    if (i.status !in listOf("paid", "void", "cancelled") &&
                        com.ultimatepro.domain.model.canUi(role, perms, "payments_refunds", "edit_self")) {
                        AppButton(
                            onClick = { showPaymentOptions = true },
                            label = "Charge Payment",
                            leadingIcon = Icons.Default.Payment,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    // P2.37: ScanPay payment link — available for ANY invoice with a
                    // balance due, regardless of signature state (David collects after
                    // approval too). Creates the ScanPay invoice + texts the pay link.
                    if (i.status != "paid" && i.balance_due > 0 && !cardReady &&
                        com.ultimatepro.domain.model.canUi(role, perms, "payments_refunds", "edit_self")) {
                        Text(com.ultimatepro.ui.payments.NO_CARD_TEXT, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (i.status != "paid" && i.balance_due > 0 && cardReady &&
                        com.ultimatepro.domain.model.canUi(role, perms, "payments_refunds", "edit_self")) {
                        val spLoading by vm.scanPayLoading.collectAsState()
                        AppButton(
                            onClick = { showLinkPicker = true },   // P2.41 #4: open the picker
                            label = "Send Payment Link",
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !spLoading,
                            loading = spLoading,
                            leadingIcon = Icons.Default.Link
                        )
                    }
                } }
                // Follow-up reminders status
                if (i.status in listOf("sent", "overdue")) {
                    item {
                        var showStopDialog   by remember { mutableStateOf(false) }
                        var showResumeDialog by remember { mutableStateOf(false) }
                        CRMCard {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    if (i.followup_stopped) Icons.Default.NotificationsOff else Icons.Default.Notifications,
                                    contentDescription = null,
                                    tint = if (i.followup_stopped) MaterialTheme.colorScheme.onSurfaceVariant else AppColors.Blue,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text("Follow-up Reminders", fontWeight = FontWeight.SemiBold)
                                    Text(
                                        when {
                                            i.followup_stopped -> "Stopped"
                                            i.followup_count == 0 -> "No reminders sent yet"
                                            else -> "${i.followup_count} reminder${if (i.followup_count > 1) "s" else ""} sent"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (i.followup_stopped) {
                                    AppButton(onClick = { showResumeDialog = true }, label = "Resume")
                                } else {
                                    AppButton(onClick = { showStopDialog = true }, label = "Stop")
                                }
                            }
                        }
                        if (showStopDialog) {
                            AlertDialog(
                                onDismissRequest = { showStopDialog = false },
                                title = { Text("Stop Follow-up Reminders") },
                                text = { Text("No more automatic reminders will be sent for this invoice. You can resume them later.") },
                                confirmButton = { AppButton(onClick = { vm.stopFollowup(i.id); showStopDialog = false }, label = "Stop") },
                                dismissButton = { AppButton(onClick = { showStopDialog = false }, label = "Cancel") }
                            )
                        }
                        if (showResumeDialog) {
                            AlertDialog(
                                onDismissRequest = { showResumeDialog = false },
                                title = { Text("Resume Follow-up Reminders") },
                                text = { Text("Automatic reminders will resume for this invoice and the count will be reset.") },
                                confirmButton = { AppButton(onClick = { vm.resetFollowup(i.id); showResumeDialog = false }, label = "Resume") },
                                dismissButton = { AppButton(onClick = { showResumeDialog = false }, label = "Cancel") }
                            )
                        }
                    }
                }
            }
        } ?: LoadingView()
    }
}

// ─── P2.40: inline invoice line-item editor ────────────────────────────────
// A lightweight editable row model (qty/price held as text for smooth typing; parsed for
// the total + the API). Mirrors the estimate builder's inline edit, kept local to invoices.
private data class EditItem(
    val name: String, val qtyText: String, val priceText: String,
    val description: String?, val item_type: String, val taxable: Boolean,
    val tax_rate: Double, val image_url: String?, val pricebook_id: String?, val price_overridden: Boolean,
    val check: Boolean = false,   // voice to invoice: a spoken line that needs a price ("Check this")
    val sku: String? = null,
    val pct: Double? = null,      // voice to invoice: a spoken % discount, turned into dollars once all lines are priced
    val tax_override: Boolean? = null   // QA#149: kept through Edit items
) {
    val qty get() = qtyText.toDoubleOrNull() ?: 1.0
    val price get() = priceText.toDoubleOrNull() ?: 0.0
    val lineTotal get() = qty * price
    fun toApiMap(): Map<String, Any?> = mapOf(
        "name" to name, "description" to description, "quantity" to qty, "unit_price" to price,
        "item_type" to item_type, "taxable" to taxable, "tax_rate" to tax_rate,
        "image_url" to image_url, "pricebook_id" to pricebook_id,
        "price_overridden" to price_overridden, "sku" to sku, "total" to lineTotal) +
        (if (item_type == "discount") mapOf("discount_percent" to (pct ?: 0.0)) else emptyMap()) +
        (tax_override?.let { mapOf("tax_override" to it) } ?: emptyMap())
    companion object {
        fun from(li: LineItem): EditItem {
            val q = if (li.quantity == li.quantity.toLong().toDouble()) li.quantity.toLong().toString() else li.quantity.toString()
            return EditItem(li.name, q, "%.2f".format(li.unit_price), li.description, li.item_type,
                li.taxable, li.tax_rate, li.image_url, li.pricebook_id, li.price_overridden, sku = li.sku,
                pct = com.ultimatepro.ui.estimates.DiscountMath.percentOf(li.item_type, li.name, li.discount_percent),
                tax_override = li.tax_override)
        }
    }
}

// Same rule as web (lib/voiceLines fillPercentRows): once every non-discount line has a price, a
// spoken % discount row gets its dollars from labor + materials; until then it stays "Check this".
private fun fillPercentRows(draft: MutableList<EditItem>) {
    if (draft.none { it.pct != null }) return
    val goods = draft.filter { it.item_type != "discount" }
    val priced = goods.none { it.check && it.priceText.isBlank() }
    val base = goods.sumOf { it.lineTotal }
    draft.indices.forEach { i ->
        val r = draft[i]; val p = r.pct ?: return@forEach
        val next = if (priced && base > 0) r.copy(priceText = "%.2f".format(Math.round(base * p) / 100.0), check = false)
                   else r.copy(priceText = "", check = true)
        if (next != r) draft[i] = next
    }
}

@Composable
private fun EditableInvoiceItemsCard(
    draft: List<EditItem>, amountPaid: Double,
    onAdd: () -> Unit, onRemove: (Int) -> Unit, onChange: (Int, EditItem) -> Unit,
    onCancel: () -> Unit, onSave: () -> Unit, onSpeak: (() -> Unit)? = null,
    onMove: (Int, Boolean) -> Unit = { _, _ -> }
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    CRMCard {
        SectionLabel("LINE ITEMS")
        draft.forEachIndexed { idx, it ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    OutlinedTextField(it.name, { v -> onChange(idx, it.copy(name = v)) },
                        label = { Text(if (it.item_type == "discount") "Discount" else "Item") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))
                    // QA#149 (David 2026-12-16): description editable in place, SKU shown (discounts have neither)
                    if (it.item_type != "discount") {
                        OutlinedTextField(it.description ?: "", { v -> onChange(idx, it.copy(description = v.ifBlank { null })) },
                            label = { Text("Description") }, maxLines = 4, modifier = Modifier.fillMaxWidth().padding(top = 4.dp), shape = RoundedCornerShape(8.dp))
                        it.sku?.takeIf { s -> s.isNotBlank() }?.let { s -> Text("SKU: $s", style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.padding(top = 2.dp)) }
                    }
                    if (it.check) Box(Modifier.padding(top = 4.dp)) { com.ultimatepro.ui.common.CheckThisChip() }
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(it.qtyText, { v -> onChange(idx, it.copy(qtyText = v)) },
                            label = { Text("Qty") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(84.dp), shape = RoundedCornerShape(8.dp))
                        OutlinedTextField(it.priceText, { v -> onChange(idx, it.copy(priceText = v, price_overridden = true, check = it.check && v.isBlank(), pct = if (v.isBlank()) it.pct else null)) },
                            label = { Text("Price") }, prefix = { Text("$") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.width(120.dp), shape = RoundedCornerShape(8.dp))
                        Spacer(Modifier.weight(1f))
                        Text(formatMoney(it.lineTotal), fontWeight = FontWeight.SemiBold)
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(onClick = { onRemove(idx) }) { Icon(Icons.Default.Close, "Remove", tint = AppColors.Red) }
                    IconButton(onClick = { onMove(idx, true) }, enabled = idx > 0, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.KeyboardArrowUp, "Move up", tint = if (idx > 0) muted else muted.copy(alpha = 0.3f)) }
                    IconButton(onClick = { onMove(idx, false) }, enabled = idx < draft.lastIndex, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Default.KeyboardArrowDown, "Move down", tint = if (idx < draft.lastIndex) muted else muted.copy(alpha = 0.3f)) }
                }
            }
            HorizontalDivider()
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton(onClick = onAdd, label = "Add item", modifier = Modifier.padding(top = 4.dp), ghost = true, leadingIcon = Icons.Default.Add)
            if (onSpeak != null) AppButton(onClick = onSpeak, label = "Speak items", modifier = Modifier.padding(top = 4.dp), ghost = true, leadingIcon = Icons.Default.Mic)
        }
        val editTotal = draft.sumOf { if (it.item_type == "discount") -it.lineTotal else it.lineTotal }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Total", fontWeight = FontWeight.Bold); Text(formatMoney(editTotal), fontWeight = FontWeight.Bold, color = AppColors.Blue)
        }
        if (amountPaid > 0) {
            Text("${formatMoney(amountPaid)} already collected — the new total can't go below that (refund or void first).",
                style = MaterialTheme.typography.labelSmall, color = AppColors.Orange, modifier = Modifier.padding(top = 4.dp))
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppButton(onClick = onCancel, label = "Cancel", modifier = Modifier.weight(1f))
            AppButton(onClick = onSave, label = "Save changes", modifier = Modifier.weight(1f))
        }
    }
}

// P2.41 #4: pre-send picker for "Send Payment Link" (recipient + channel), so it no longer
// fires an SMS immediately. Mirrors the send-invoice picker; single recipient per channel
// (the ScanPay-link backend takes one phone + one email).
@Composable
private fun SendLinkPickerDialog(
    amount: Double, defaultEmail: String?, defaultPhone: String?, loading: Boolean,
    onDismiss: () -> Unit, onSend: (method: String, email: String?, phone: String?) -> Unit
) {
    var sendEmail by remember { mutableStateOf(!defaultEmail.isNullOrBlank()) }
    var sendSms   by remember { mutableStateOf(!defaultPhone.isNullOrBlank()) }
    var email by remember { mutableStateOf(defaultEmail ?: "") }
    var phone by remember { mutableStateOf(defaultPhone ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Send Payment Link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Send a secure payment link for ${formatMoney(amount)}.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(sendEmail, { sendEmail = it }); Text("Email") }
                if (sendEmail) OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(sendSms, { sendSms = it }); Text("SMS") }
                if (sendSms) OutlinedTextField(phone, { phone = it }, label = { Text("Phone") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
            }
        },
        confirmButton = {
            Button(
                enabled = !loading && (sendEmail || sendSms) && (!sendEmail || email.isNotBlank()) && (!sendSms || phone.isNotBlank()),
                onClick = {
                    val method = if (sendEmail && sendSms) "both" else if (sendEmail) "email" else "sms"
                    onSend(method, if (sendEmail) email.trim() else null, if (sendSms) phone.trim() else null)
                }
            ) { Text(if (loading) "Sending…" else "Send Link") }
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") }
    )
}

@Composable
private fun InvLineItemsCard(label: String, items: List<LineItem>, isDiscount: Boolean = false) {
    CRMCard {
        SectionLabel(label)
        items.forEach { li ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!li.image_url.isNullOrBlank()) {
                    AsyncImage(
                        model = li.image_url,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp).clip(RoundedCornerShape(6.dp)),
                        contentScale = ContentScale.Crop
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(li.name, fontWeight = FontWeight.Medium)
                        if (li.price_overridden) { Spacer(Modifier.width(4.dp)); Icon(Icons.Default.Warning, null, tint = AppColors.Orange, modifier = Modifier.size(12.dp)) }
                    }
                    if (!li.description.isNullOrBlank()) {
                        Text(li.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row {
                        if (!li.sku.isNullOrBlank()) {
                            Text("SKU: ${li.sku}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("${formatQty(li.quantity)} × ${formatMoney(li.unit_price)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    text = if (isDiscount) "-${formatMoney(li.total)}" else formatMoney(li.total),
                    fontWeight = FontWeight.SemiBold,
                    color = if (isDiscount) AppColors.Red else Color.Unspecified
                )
            }
            HorizontalDivider()
        }
    }
}

// ─── SCREEN: Invoice Signature ────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InvoiceSignScreen(
    invoiceId: String, onBack: () -> Unit, onSigned: () -> Unit,
    vm: InvoiceViewModel = hiltViewModel()
) {
    val inv    by vm.selected.collectAsState()
    val msg    by vm.message.collectAsState()
    val snack  = remember { SnackbarHostState() }
    var agreed by remember { mutableStateOf(false) }
    var signing by remember { mutableStateOf(false) }
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var currentStroke = remember { mutableStateListOf<Offset>() }

    LaunchedEffect(invoiceId) { vm.loadInv(invoiceId) }
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.clearMsg() } }

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = {
        Column {
        TopAppBar(title = { Text("Customer Signature", fontWeight = FontWeight.Bold) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } })
        ShineHairline()
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            inv?.let { i ->
                Card(shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(i.invoice_number, fontWeight = FontWeight.Bold, color = AppColors.Blue)
                        Text(i.customerName)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Balance Due", fontWeight = FontWeight.SemiBold); Text(formatMoney(i.balance_due), fontWeight = FontWeight.Bold, color = AppColors.Red) }
                    }
                }
            }
            Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Text("I find and agree that all work has been completed satisfactorily.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = agreed, onCheckedChange = { agreed = it }); Text("I agree that all work has been completed satisfactorily") }
            Text("Sign Below", fontWeight = FontWeight.SemiBold)
            SignatureCanvas(strokes = strokes, currentStroke = currentStroke)
            val density = LocalDensity.current
            AppButton(onClick = {
                if (strokes.isEmpty()) return@AppButton
                signing = true
                val w = with(density) { 380.dp.toPx().toInt() }; val h = with(density) { 200.dp.toPx().toInt() }
                val bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val ac = android.graphics.Canvas(bm); ac.drawColor(android.graphics.Color.WHITE)
                val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK; strokeWidth = 6f; style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND }
                strokes.forEach { stroke -> val path = android.graphics.Path(); stroke.forEachIndexed { i, pt -> if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y) }; ac.drawPath(path, p) }
                val baos = ByteArrayOutputStream(); bm.compress(Bitmap.CompressFormat.PNG, 90, baos)
                val b64 = "data:image/png;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                vm.sign(invoiceId, b64) { success ->
                    signing = false
                    if (success) onSigned()
                }
            }, label = "Confirm & Sign", modifier = Modifier.fillMaxWidth().height(52.dp), enabled = agreed && strokes.isNotEmpty() && !signing, loading = signing, leadingIcon = Icons.Default.Check)
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ─── SCREEN: Payment ──────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaymentScreen(
    invoiceId: String, onBack: () -> Unit, onPaid: (String) -> Unit,
    vm: InvoiceViewModel = hiltViewModel()
) {
    val inv    by vm.selected.collectAsState()
    val msg    by vm.message.collectAsState()
    val snack  = remember { SnackbarHostState() }
    var method      by remember { mutableStateOf("cash") }
    var notes       by remember { mutableStateOf("") }
    var paying      by remember { mutableStateOf(false) }
    var showOverpay by remember { mutableStateOf(false) }   // P2.27 #3 overpayment confirm
    var showLinkPicker by remember { mutableStateOf(false) } // P2.41 #4
    var showQr      by remember { mutableStateOf(false) }
    var amountText  by remember { mutableStateOf("") }
    var collectedBy by remember { mutableStateOf("") }   // David's 90: Tech / Company, empty = server default
    val pmVm: com.ultimatepro.ui.payments.PaymentMethodsViewModel = androidx.hilt.navigation.compose.hiltViewModel()
    val pmList by pmVm.methods.collectAsState()
    val payCardReady by pmVm.cardReady.collectAsState()

    LaunchedEffect(invoiceId) { vm.loadInv(invoiceId) }
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.clearMsg() } }
    // QA#109: no legacy GET /invoices/:id/scanpay-qr here; it saved an unusable /pay/invoice URL
    // and its result was never shown. The QR comes from POST /payments/scanpay-qr (Generate QR).
    // Pre-fill amount once invoice loads
    LaunchedEffect(inv) { if (amountText.isBlank() && inv != null) amountText = "%.2f".format(inv!!.balance_due) }

    data class PayMethod(val id: String, val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val color: Color)
    // David's 91: only the methods the owner switched on (Settings, Payment Methods); the in-app
    // card (ScanPay QR / link) shows unless "Card in the app" is off. Custom methods get a generic icon.
    val known = mapOf(
        "cash" to (Icons.Default.AttachMoney to Color(0xFF2e7d32)), "credit_card" to (Icons.Default.CreditCard to Color(0xFF1976D2)),
        "check" to (Icons.Default.Description to Color(0xFF5D4037)), "ach" to (Icons.Default.AccountBalance to Color(0xFF00695C)),
        "zelle" to (Icons.Default.PhoneAndroid to Color(0xFF6A1B9A)), "venmo" to (Icons.Default.PhoneAndroid to Color(0xFF1E88E5)),
        "cashapp" to (Icons.Default.PhoneAndroid to Color(0xFF00C853)), "other" to (Icons.Default.MoreHoriz to Color(0xFF616161)),
    )
    val methods = (if (payCardReady && pmVm.inAppCardOn()) listOf(
        PayMethod("scanpay_qr",   "ScanPay QR",    Icons.Default.QrCode,       Color(0xFF16a34a)),
        PayMethod("scanpay_link", "ScanPay Link",  Icons.Default.Link,          Color(0xFF1565C0)),
    ) else emptyList()) + pmList.filter { it.enabled && it.key != "payment_link" }.map { m ->
        val (ic, col) = known[m.key] ?: (Icons.Default.Payments to Color(0xFF616161))
        PayMethod(m.key, m.label, ic, col)
    }
    LaunchedEffect(methods.map { it.id }) { if (methods.isNotEmpty() && methods.none { it.id == method }) method = (methods.firstOrNull { !it.id.startsWith("scanpay") } ?: methods.first()).id }

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = {
        Column {
        TopAppBar(title = { Text("Process Payment", fontWeight = FontWeight.Bold) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } })
        ShineHairline()
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            // Amount — editable, pre-filled with balance due
            inv?.let { i ->
                val enteredAmount = amountText.toDoubleOrNull() ?: 0.0
                val remaining = i.balance_due - enteredAmount
                Card(Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = AppColors.Blue.copy(alpha = 0.08f))) {
                    Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Charge Amount", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = amountText,
                            onValueChange = { amountText = it.filter { c -> c.isDigit() || c == '.' } },
                            label = { Text("Amount") },
                            prefix = { Text("$") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        )
                        if (remaining > 0.01) {
                            Spacer(Modifier.height(6.dp))
                            Text("Remaining balance: ${formatMoney(remaining)}", style = MaterialTheme.typography.bodySmall, color = AppColors.Orange)
                        }
                        Text(i.invoice_number, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }

            Text("Select Payment Method", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            if (!payCardReady) Text(com.ultimatepro.ui.payments.NO_CARD_TEXT, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))

            // Method grid (2 cols)
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                methods.chunked(2).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { m ->
                            val sel = method == m.id
                            Card(onClick = { method = m.id }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                                border = if (sel) androidx.compose.foundation.BorderStroke(2.dp, m.color) else null,
                                colors = CardDefaults.cardColors(containerColor = if (sel) m.color.copy(alpha = 0.1f) else MaterialTheme.colorScheme.surfaceVariant)) {
                                Column(Modifier.padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(m.icon, null, tint = if (sel) m.color else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
                                    Text(m.label, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, style = MaterialTheme.typography.bodySmall, color = if (sel) m.color else MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }

            // Notes (only for non-scanpay methods)
            if (method !in listOf("scanpay_qr", "scanpay_link")) {
                com.ultimatepro.ui.payments.CollectedByPicker(collectedBy, method, { collectedBy = it }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), showSource = inv?.job_has_source == true)
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes (optional)") }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), shape = RoundedCornerShape(10.dp))
            }

            Spacer(Modifier.height(8.dp))

            val chargeAmount = amountText.toDoubleOrNull() ?: (inv?.balance_due ?: 0.0)
            val spLoading by vm.scanPayLoading.collectAsState()

            when (method) {
                "scanpay_qr" -> AppButton(
                    onClick = { vm.createScanPayQr(invoiceId, chargeAmount) },
                    label = "Generate QR (${formatMoney(chargeAmount)})",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(52.dp),
                    enabled = !spLoading && chargeAmount > 0,
                    loading = spLoading,
                    leadingIcon = Icons.Default.QrCode
                )
                "scanpay_link" -> AppButton(
                    onClick = { showLinkPicker = true },   // P2.41 #4: open the picker
                    label = "Send Payment Link — ${formatMoney(chargeAmount)}",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(52.dp),
                    enabled = !spLoading && chargeAmount > 0,
                    loading = spLoading,
                    leadingIcon = Icons.Default.Link
                )
                else -> AppButton(
                    onClick = { paying = true; vm.recordPayment(invoiceId, method, chargeAmount, notes.ifBlank { null }, collectedBy = collectedBy.ifBlank { null },
                        onNeedsConfirm = { paying = false; showOverpay = true },
                        onDone = { paying = false; onPaid(invoiceId) }) },
                    label = "Record Payment — ${formatMoney(chargeAmount)}",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(52.dp),
                    enabled = !paying && chargeAmount > 0,
                    loading = paying,
                    leadingIcon = Icons.Default.CheckCircle
                )
            }

            // P2.27 #3: overpayment confirm — payment exceeds the remaining balance.
            if (showOverpay) {
                val bal = inv?.balance_due ?: 0.0
                AlertDialog(
                    onDismissRequest = { showOverpay = false },
                    title = { Text("Payment exceeds balance", fontWeight = FontWeight.Bold) },
                    text = { Text("This payment of ${formatMoney(chargeAmount)} exceeds the remaining balance of ${formatMoney(bal)} by ${formatMoney(chargeAmount - bal)}. Record it anyway?") },
                    confirmButton = {
                        AppButton(onClick = {
                            showOverpay = false; paying = true
                            vm.recordPayment(invoiceId, method, chargeAmount, notes.ifBlank { null },
                                confirmOverpayment = true, collectedBy = collectedBy.ifBlank { null }, onDone = { paying = false; onPaid(invoiceId) })
                        }, label = "Record anyway")
                    },
                    dismissButton = { AppButton(onClick = { showOverpay = false }, label = "Cancel") }
                )
            }

            // P2.41 #4: pre-send picker for the ScanPay payment link.
            if (showLinkPicker) {
                SendLinkPickerDialog(
                    amount = chargeAmount, defaultEmail = inv?.cust_email, defaultPhone = inv?.cust_phone, loading = spLoading,
                    onDismiss = { showLinkPicker = false },
                    onSend = { m, email, phone -> vm.createScanPayLink(invoiceId, chargeAmount, phone, email, m); showLinkPicker = false }
                )
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    // ── ScanPay QR dialog ─────────────────────────────────────────────────
    val spQr     by vm.scanPayQr.collectAsState()
    val spStatus by vm.scanPayStatus.collectAsState()

    spQr?.let { qrResp ->
        ScanPayQrDialog(
            qrDataUrl    = qrResp.qr_data_url,
            paymentUrl   = qrResp.payment_url,
            amount       = amountText.toDoubleOrNull() ?: (inv?.balance_due ?: 0.0),
            invoiceId    = invoiceId,
            pollInterval = 3000L,
            vm           = vm,
            onPaid       = { vm.clearScanPay(); onPaid(invoiceId) },
            onDismiss    = { vm.clearScanPay() }
        )
    }

    // ── ScanPay Link dialog ───────────────────────────────────────────────
    val spLink by vm.scanPayLink.collectAsState()

    spLink?.let { linkResp ->
        ScanPayLinkDialog(
            paymentUrl   = linkResp.payment_url,
            smsSent      = linkResp.sms_sent,
            phoneUsed    = linkResp.phone_used,
            amount       = amountText.toDoubleOrNull() ?: (inv?.balance_due ?: 0.0),
            invoiceId    = invoiceId,
            pollInterval = 5000L,
            vm           = vm,
            onPaid       = { vm.clearScanPay(); onPaid(invoiceId) },
            onDismiss    = { vm.clearScanPay() }
        )
    }
}

// ── ScanPay QR full-screen dialog ─────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScanPayQrDialog(
    qrDataUrl: String,
    paymentUrl: String,
    amount: Double,
    invoiceId: String,
    pollInterval: Long,
    vm: InvoiceViewModel,
    onPaid: () -> Unit,
    onDismiss: () -> Unit
) {
    val spStatus by vm.scanPayStatus.collectAsState()
    val clipboard = LocalClipboardManager.current

    // Decode base64 QR to Bitmap
    val qrBitmap = remember(qrDataUrl) {
        runCatching {
            val b64 = qrDataUrl.substringAfter("base64,")
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    // Poll for payment status
    LaunchedEffect(invoiceId) {
        while (true) {
            delay(pollInterval)
            vm.pollScanPayStatus(invoiceId)
        }
    }
    LaunchedEffect(spStatus) {
        if (spStatus?.status == "paid") onPaid()
    }

    BasicAlertDialog(onDismissRequest = onDismiss) {
        Card(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("Scan to Pay", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(formatMoney(amount), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = AppColors.Green)

                if (qrBitmap != null) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "QR Code",
                        modifier = Modifier.size(240.dp).clip(RoundedCornerShape(8.dp))
                    )
                } else {
                    Box(Modifier.size(240.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Default.QrCode, null, Modifier.size(80.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("Waiting for payment…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                AppButton(
                    onClick = { clipboard.setText(AnnotatedString(paymentUrl)) },
                    label = "Copy Link",
                    leadingIcon = Icons.Default.ContentCopy,
                    modifier = Modifier.fillMaxWidth()
                )

                AppButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth(), label = "Cancel")
            }
        }
    }
}

// ── ScanPay Link dialog ───────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScanPayLinkDialog(
    paymentUrl: String,
    smsSent: Boolean,
    phoneUsed: String?,
    amount: Double,
    invoiceId: String,
    pollInterval: Long,
    vm: InvoiceViewModel,
    onPaid: () -> Unit,
    onDismiss: () -> Unit
) {
    val spStatus by vm.scanPayStatus.collectAsState()
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(invoiceId) {
        while (true) {
            delay(pollInterval)
            vm.pollScanPayStatus(invoiceId)
        }
    }
    LaunchedEffect(spStatus) {
        if (spStatus?.status == "paid") onPaid()
    }

    BasicAlertDialog(onDismissRequest = onDismiss) {
        Card(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Icon(Icons.Default.Link, null, Modifier.size(48.dp), tint = AppColors.Blue)
                Text("Payment Link Sent", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(formatMoney(amount), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = AppColors.Blue)

                if (smsSent && phoneUsed != null) {
                    Card(colors = CardDefaults.cardColors(containerColor = AppColors.Green.copy(alpha = 0.1f)), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Sms, null, tint = AppColors.Green, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("SMS sent to $phoneUsed", style = MaterialTheme.typography.bodySmall, color = AppColors.Green)
                        }
                    }
                }

                // Copyable link
                OutlinedTextField(
                    value = paymentUrl,
                    onValueChange = {},
                    label = { Text("Payment Link") },
                    readOnly = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    trailingIcon = {
                        IconButton(onClick = { clipboard.setText(AnnotatedString(paymentUrl)) }) {
                            Icon(Icons.Default.ContentCopy, null, Modifier.size(18.dp))
                        }
                    }
                )

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("Waiting for customer to pay…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                AppButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth(), label = "Close")
            }
        }
    }
}

// ─── SCREEN: Receipt ──────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiptScreen(
    invoiceId: String, onBack: () -> Unit, onDone: (String?) -> Unit,
    vm: InvoiceViewModel = hiltViewModel(),
    reviewVm: ReviewPlatformViewModel = hiltViewModel()
) {
    val inv       by vm.selected.collectAsState()
    val customer  by vm.customer.collectAsState()
    val msg       by vm.message.collectAsState()
    val platforms by reviewVm.platforms.collectAsState()
    val snack     = remember { SnackbarHostState() }
    var sending   by remember { mutableStateOf(false) }
    var saveToProfile   by remember { mutableStateOf(true) }
    val hasActivePlatform = platforms.any { it.isActive }
    var sendReviewRequest by remember { mutableStateOf(true) }

    data class ContactEntry(val value: String, var checked: Boolean = true, var editText: String = value)

    val emailEntries = remember { mutableStateListOf<ContactEntry>() }
    val phoneEntries = remember { mutableStateListOf<ContactEntry>() }

    LaunchedEffect(customer, inv) {
        val emailPrimary = inv?.cust_email
        val emailExtras  = customer?.emails ?: emptyList()
        val allEmails = buildList {
            emailPrimary?.let { add(it) }
            emailExtras.filter { it != emailPrimary }.forEach { add(it) }
        }
        val existingEmailValues = emailEntries.map { it.value }.toSet()
        allEmails.filter { it !in existingEmailValues }.forEach { emailEntries.add(ContactEntry(it, true)) }

        val phonePrimary = inv?.cust_phone
        val phoneExtras  = customer?.phones ?: emptyList()
        val allPhones = buildList {
            phonePrimary?.let { add(it) }
            phoneExtras.filter { it != phonePrimary }.forEach { add(it) }
        }
        val existingPhoneValues = phoneEntries.map { it.value }.toSet()
        allPhones.filter { it !in existingPhoneValues }.forEach { phoneEntries.add(ContactEntry(it, true)) }
    }
    var showAddEmail by remember { mutableStateOf(false) }
    var showAddPhone by remember { mutableStateOf(false) }
    var newEmail by remember { mutableStateOf("") }
    var newPhone by remember { mutableStateOf("") }

    LaunchedEffect(invoiceId) { vm.loadInv(invoiceId) }
    LaunchedEffect(inv) { inv?.customer_id?.let { vm.loadCustomer(it) } }
    LaunchedEffect(msg) {
        msg?.let {
            snack.showSnackbar(it); vm.clearMsg()
            if (it.contains("receipt", true) || it.contains("sent", true)) sending = false
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = {
        Column {
        TopAppBar(title = { Text("Payment Receipt", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } })
        ShineHairline()
        }
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Payment confirmation card
            Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = AppColors.Green.copy(alpha = 0.1f)), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.CheckCircle, null, tint = AppColors.Green, modifier = Modifier.size(64.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("Payment Confirmed!", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, color = AppColors.Green)
                    inv?.let { i ->
                        Spacer(Modifier.height(8.dp))
                        Text(formatMoney(i.amount_paid), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineMedium)
                        Text(i.payment_method?.replaceFirstChar { it.uppercase() } ?: "Payment", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(i.invoice_number, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Email contacts
            CRMCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("EMAIL")
                    IconButton(onClick = { showAddEmail = true }, Modifier.size(32.dp)) {
                        Icon(Icons.Default.Add, null, Modifier.size(18.dp), tint = AppColors.Blue)
                    }
                }
                emailEntries.forEachIndexed { i, entry ->
                    var editing by remember { mutableStateOf(false) }
                    var editVal by remember(entry.value) { mutableStateOf(entry.value) }
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = entry.checked, onCheckedChange = { emailEntries[i] = entry.copy(checked = it) })
                        if (editing) {
                            OutlinedTextField(editVal, { editVal = it }, singleLine = true, modifier = Modifier.weight(1f).padding(end = 4.dp), shape = RoundedCornerShape(8.dp))
                            IconButton(onClick = { emailEntries[i] = entry.copy(value = editVal, editText = editVal); editing = false }, Modifier.size(32.dp)) {
                                Icon(Icons.Default.Check, null, tint = AppColors.Green, modifier = Modifier.size(16.dp))
                            }
                        } else {
                            Text(entry.value, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            IconButton(onClick = { editing = true }, Modifier.size(32.dp)) {
                                Icon(Icons.Default.Edit, null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (showAddEmail) {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(newEmail, { newEmail = it }, placeholder = { Text("Enter email") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                        IconButton(onClick = {
                            if (newEmail.isNotBlank()) {
                                emailEntries.add(ContactEntry(newEmail.trim(), true))
                                if (saveToProfile) inv?.customer_id?.let { cid -> vm.addContact(cid, "email", newEmail.trim()) {} }
                                newEmail = ""; showAddEmail = false
                            }
                        }) { Icon(Icons.Default.Check, null, tint = AppColors.Green) }
                        IconButton(onClick = { newEmail = ""; showAddEmail = false }) {
                            Icon(Icons.Default.Close, null, tint = AppColors.Red)
                        }
                    }
                }
                if (emailEntries.isEmpty() && !showAddEmail) {
                    Text("No email on file", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // Phone contacts
            CRMCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("SMS / PHONE")
                    IconButton(onClick = { showAddPhone = true }, Modifier.size(32.dp)) {
                        Icon(Icons.Default.Add, null, Modifier.size(18.dp), tint = AppColors.Blue)
                    }
                }
                phoneEntries.forEachIndexed { i, entry ->
                    var editing by remember { mutableStateOf(false) }
                    var editVal by remember(entry.value) { mutableStateOf(entry.value) }
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = entry.checked, onCheckedChange = { phoneEntries[i] = entry.copy(checked = it) })
                        if (editing) {
                            OutlinedTextField(editVal, { editVal = it }, singleLine = true, modifier = Modifier.weight(1f).padding(end = 4.dp), shape = RoundedCornerShape(8.dp))
                            IconButton(onClick = { phoneEntries[i] = entry.copy(value = editVal, editText = editVal); editing = false }, Modifier.size(32.dp)) {
                                Icon(Icons.Default.Check, null, tint = AppColors.Green, modifier = Modifier.size(16.dp))
                            }
                        } else {
                            Text(entry.value, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            IconButton(onClick = { editing = true }, Modifier.size(32.dp)) {
                                Icon(Icons.Default.Edit, null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (showAddPhone) {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(newPhone, { newPhone = it }, placeholder = { Text("Enter phone") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                        IconButton(onClick = {
                            if (newPhone.isNotBlank()) {
                                phoneEntries.add(ContactEntry(newPhone.trim(), true))
                                if (saveToProfile) inv?.customer_id?.let { cid -> vm.addContact(cid, "phone", newPhone.trim()) {} }
                                newPhone = ""; showAddPhone = false
                            }
                        }) { Icon(Icons.Default.Check, null, tint = AppColors.Green) }
                        IconButton(onClick = { newPhone = ""; showAddPhone = false }) {
                            Icon(Icons.Default.Close, null, tint = AppColors.Red)
                        }
                    }
                }
                if (phoneEntries.isEmpty() && !showAddPhone) {
                    Text("No phone on file", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // Save to profile toggle
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AppSwitch(checked = saveToProfile, onCheckedChange = { saveToProfile = it })
                Spacer(Modifier.width(12.dp))
                Text("Save new contacts to customer profile", style = MaterialTheme.typography.bodySmall)
            }

            // Review request toggle (only shown if company has active platforms)
            if (hasActivePlatform) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    AppSwitch(checked = sendReviewRequest, onCheckedChange = { sendReviewRequest = it })
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Include review request", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                        Text("Append a review link to the receipt", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            val hasRecipient = emailEntries.any { it.checked } || phoneEntries.any { it.checked }
            AppButton(
                onClick = {
                    sending = true
                    val checkedEmails = emailEntries.filter { it.checked }.map { it.value }
                    val checkedPhones = phoneEntries.filter { it.checked }.map { it.value }
                    vm.sendReceipt(invoiceId, checkedPhones.isNotEmpty(), checkedEmails.isNotEmpty(), checkedEmails, checkedPhones, sendReviewRequest && hasActivePlatform) { sending = false; onDone(inv?.job_id) }
                },
                label = "Send Receipt",
                modifier = Modifier.fillMaxWidth().height(52.dp),
                enabled = hasRecipient && !sending,
                loading = sending,
                leadingIcon = Icons.Default.Send
            )

            AppButton(onClick = { onDone(inv?.job_id) }, label = "Done", modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ReceiptMethodCard(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, info: String, onClick: () -> Unit, modifier: Modifier) {
    Card(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(12.dp),
        border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, AppColors.Blue) else null,
        colors = CardDefaults.cardColors(containerColor = if (selected) AppColors.Blue.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = if (selected) AppColors.Blue else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
            Text(label, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall, color = if (selected) AppColors.Blue else MaterialTheme.colorScheme.onSurface)
            Text(info, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

// ─── SCREEN: Invoice Send ─────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InvoiceSendScreen(
    invoiceId: String, onBack: () -> Unit, onSent: () -> Unit,
    vm: InvoiceViewModel = hiltViewModel()
) {
    val inv      by vm.selected.collectAsState()
    val customer by vm.customer.collectAsState()
    val msg      by vm.message.collectAsState()
    val snack    = remember { SnackbarHostState() }
    var sending  by remember { mutableStateOf(false) }
    var saveToProfile by remember { mutableStateOf(true) }

    data class ContactEntry(val value: String, var checked: Boolean = true, var editText: String = value)

    val emailEntries = remember { mutableStateListOf<ContactEntry>() }
    val phoneEntries = remember { mutableStateListOf<ContactEntry>() }

    LaunchedEffect(customer, inv) {
        val emailPrimary = inv?.cust_email
        val emailExtras  = customer?.emails ?: emptyList()
        val allEmails = buildList {
            emailPrimary?.let { add(it) }
            emailExtras.filter { it != emailPrimary }.forEach { add(it) }
        }
        val existingEmailValues = emailEntries.map { it.value }.toSet()
        allEmails.filter { it !in existingEmailValues }.forEach { emailEntries.add(ContactEntry(it, true)) }

        val phonePrimary = inv?.cust_phone
        val phoneExtras  = customer?.phones ?: emptyList()
        val allPhones = buildList {
            phonePrimary?.let { add(it) }
            phoneExtras.filter { it != phonePrimary }.forEach { add(it) }
        }
        val existingPhoneValues = phoneEntries.map { it.value }.toSet()
        allPhones.filter { it !in existingPhoneValues }.forEach { phoneEntries.add(ContactEntry(it, true)) }
    }
    var showAddEmail by remember { mutableStateOf(false) }
    var showAddPhone by remember { mutableStateOf(false) }
    var newEmail by remember { mutableStateOf("") }
    var newPhone by remember { mutableStateOf("") }

    LaunchedEffect(invoiceId) { vm.loadInv(invoiceId) }
    LaunchedEffect(inv) { inv?.customer_id?.let { vm.loadCustomer(it) } }
    LaunchedEffect(msg) {
        msg?.let {
            snack.showSnackbar(it)
            vm.clearMsg()
            sending = false  // always re-enable button (success or error)
            if (it.contains("sent", ignoreCase = true)) onSent()
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = {
        Column {
        TopAppBar(title = { Text(if (inv?.status in listOf(null, "draft", "sent")) "Send Invoice" else "Resend Invoice", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } })
        ShineHairline()
        }
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Summary card
            inv?.let { i ->
                Card(shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(i.invoice_number, fontWeight = FontWeight.Bold)
                        Text(i.customerName)
                        Text(formatMoney(i.total), fontWeight = FontWeight.Bold, color = AppColors.Blue)
                    }
                }
            }

            // Email contacts
            CRMCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("EMAIL")
                    IconButton(onClick = { showAddEmail = true }, Modifier.size(32.dp)) {
                        Icon(Icons.Default.Add, null, Modifier.size(18.dp), tint = AppColors.Blue)
                    }
                }
                emailEntries.forEachIndexed { i, entry ->
                    var editing by remember { mutableStateOf(false) }
                    var editVal by remember(entry.value) { mutableStateOf(entry.value) }
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = entry.checked, onCheckedChange = { emailEntries[i] = entry.copy(checked = it) })
                        if (editing) {
                            OutlinedTextField(editVal, { editVal = it }, singleLine = true, modifier = Modifier.weight(1f).padding(end = 4.dp), shape = RoundedCornerShape(8.dp))
                            IconButton(onClick = { emailEntries[i] = entry.copy(value = editVal, editText = editVal); editing = false }, Modifier.size(32.dp)) {
                                Icon(Icons.Default.Check, null, tint = AppColors.Green, modifier = Modifier.size(16.dp))
                            }
                        } else {
                            Text(entry.value, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            IconButton(onClick = { editing = true }, Modifier.size(32.dp)) {
                                Icon(Icons.Default.Edit, null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (showAddEmail) {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(newEmail, { newEmail = it }, placeholder = { Text("Enter email") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                        IconButton(onClick = {
                            if (newEmail.isNotBlank()) {
                                emailEntries.add(ContactEntry(newEmail.trim(), true))
                                if (saveToProfile) inv?.customer_id?.let { cid -> vm.addContact(cid, "email", newEmail.trim()) {} }
                                newEmail = ""; showAddEmail = false
                            }
                        }) { Icon(Icons.Default.Check, null, tint = AppColors.Green) }
                        IconButton(onClick = { newEmail = ""; showAddEmail = false }) {
                            Icon(Icons.Default.Close, null, tint = AppColors.Red)
                        }
                    }
                }
                if (emailEntries.isEmpty() && !showAddEmail) {
                    Text("No email on file", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // Phone contacts
            CRMCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("SMS / PHONE")
                    IconButton(onClick = { showAddPhone = true }, Modifier.size(32.dp)) {
                        Icon(Icons.Default.Add, null, Modifier.size(18.dp), tint = AppColors.Blue)
                    }
                }
                phoneEntries.forEachIndexed { i, entry ->
                    var editing by remember { mutableStateOf(false) }
                    var editVal by remember(entry.value) { mutableStateOf(entry.value) }
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = entry.checked, onCheckedChange = { phoneEntries[i] = entry.copy(checked = it) })
                        if (editing) {
                            OutlinedTextField(editVal, { editVal = it }, singleLine = true, modifier = Modifier.weight(1f).padding(end = 4.dp), shape = RoundedCornerShape(8.dp))
                            IconButton(onClick = { phoneEntries[i] = entry.copy(value = editVal, editText = editVal); editing = false }, Modifier.size(32.dp)) {
                                Icon(Icons.Default.Check, null, tint = AppColors.Green, modifier = Modifier.size(16.dp))
                            }
                        } else {
                            Text(entry.value, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            IconButton(onClick = { editing = true }, Modifier.size(32.dp)) {
                                Icon(Icons.Default.Edit, null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if (showAddPhone) {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(newPhone, { newPhone = it }, placeholder = { Text("Enter phone") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                        IconButton(onClick = {
                            if (newPhone.isNotBlank()) {
                                phoneEntries.add(ContactEntry(newPhone.trim(), true))
                                if (saveToProfile) inv?.customer_id?.let { cid -> vm.addContact(cid, "phone", newPhone.trim()) {} }
                                newPhone = ""; showAddPhone = false
                            }
                        }) { Icon(Icons.Default.Check, null, tint = AppColors.Green) }
                        IconButton(onClick = { newPhone = ""; showAddPhone = false }) {
                            Icon(Icons.Default.Close, null, tint = AppColors.Red)
                        }
                    }
                }
                if (phoneEntries.isEmpty() && !showAddPhone) {
                    Text("No phone on file", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // Save to profile toggle
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AppSwitch(checked = saveToProfile, onCheckedChange = { saveToProfile = it })
                Spacer(Modifier.width(12.dp))
                Text("Save new contacts to customer profile", style = MaterialTheme.typography.bodySmall)
            }

            val hasRecipient = emailEntries.any { it.checked } || phoneEntries.any { it.checked }
            AppButton(
                onClick = {
                    sending = true
                    val sendEmail     = emailEntries.any { it.checked }
                    val sendSms       = phoneEntries.any { it.checked }
                    val checkedEmails = emailEntries.filter { it.checked }.map { it.value }
                    val checkedPhones = phoneEntries.filter { it.checked }.map { it.value }
                    vm.send(invoiceId, sendSms, sendEmail, checkedEmails, checkedPhones)
                },
                label = if (inv?.status in listOf(null, "draft", "sent")) "Send Invoice" else "Resend Invoice",
                modifier = Modifier.fillMaxWidth().height(52.dp),
                enabled = hasRecipient && !sending,
                loading = sending,
                leadingIcon = Icons.Default.Send
            )
        }
    }
}

// David's 103e: how the money was given back (a record only; nothing is sent to a processor).
private val REFUND_METHODS = listOf("cash" to "Cash", "check" to "Check", "zelle" to "Zelle", "card" to "Card (outside)", "scanpay" to "ScanPay", "other" to "Other")
internal fun refundMethodLabel(m: String?): String = REFUND_METHODS.firstOrNull { it.first == m }?.second?.removeSuffix(" (outside)") ?: (m ?: "")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordRefundDialog(paid: Double, credit: Double, onDismiss: () -> Unit,
                       onSave: (amount: Double, method: String, refundedAt: String, note: String?, done: () -> Unit) -> Unit) {
    var amountText by remember { mutableStateOf(if (credit > 0.009) "%.2f".format(credit) else "") }
    var method by remember { mutableStateOf("cash") }
    var date by remember { mutableStateOf(java.time.LocalDate.now()) }
    var note by remember { mutableStateOf("") }
    var pickDate by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val amt = amountText.toDoubleOrNull() ?: 0.0
    val ok = amt > 0.0 && amt <= paid + 0.004
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Record Refund") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Records money you gave back to the customer. It does not send money; do the refund in cash, Zelle, your card processor or the ScanPay account first.", style = MaterialTheme.typography.bodySmall)
            if (credit > 0.009) Text("Customer credit: ${formatMoney(credit)}", color = AppColors.Orange, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(value = amountText, onValueChange = { amountText = it }, label = { Text("Amount (up to ${formatMoney(paid)})") },
                prefix = { Text("$") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
            Text("How it was refunded", style = MaterialTheme.typography.labelMedium)
            REFUND_METHODS.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (k, l) -> FilterChip(selected = method == k, onClick = { method = k }, label = { Text(l) }, modifier = Modifier.weight(1f)) }
                }
            }
            AppButton(onClick = { pickDate = true }, label = "Date: " + date.format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy")), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note (optional)") }, modifier = Modifier.fillMaxWidth())
        } },
        confirmButton = { AppButton(enabled = ok && !saving, onClick = {
            saving = true
            onSave(amt, method, date.atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toString(), note.ifBlank { null }) { saving = false }
        }, label = if (saving) "Saving..." else "Record Refund") },
        dismissButton = { AppButton(enabled = !saving, onClick = onDismiss, label = "Cancel") }
    )
    if (pickDate) {
        val st = com.ultimatepro.ui.common.rememberMondayDatePickerState(date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = { AppButton(onClick = {
                st.selectedDateMillis?.let { date = java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate() }
                pickDate = false
            }, label = "OK") },
            dismissButton = { AppButton(onClick = { pickDate = false }, label = "Cancel") }
        ) { com.ultimatepro.ui.common.MondayDatePicker(state = st) }
    }
}
