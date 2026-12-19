package com.ultimatepro.ui.estimates

import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.util.formatDateOnly

import com.ultimatepro.util.asDouble
import android.util.Log

import coil.compose.AsyncImage
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.domain.model.*
import com.ultimatepro.ui.common.*
import com.ultimatepro.ui.pricebook.PickedEntry
import com.ultimatepro.ui.pricebook.PricebookPickerViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.UUID
import javax.inject.Inject

// ─── Editable line item ───────────────────────────────────────────────────
data class EditableLineItem(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val description: String? = null,
    val sku: String? = null,
    val quantity: Double = 1.0,
    val unit_price: Double = 0.0,
    val item_type: String = "service",
    val taxable: Boolean = false,
    val tax_rate: Double = 0.0,
    val image_url: String? = null,
    val pricebook_id: String? = null,
    val price_overridden: Boolean = false,
    // Voice to estimate: a spoken line not in the price book ("Check this"). Client only; not sent.
    val check: Boolean = false,
    // David's 103: a percentage discount keeps its percent (null = fixed $ or read from the name)
    val discount_percent: Double? = null,
    // QA#149: the line's own Taxable choice; overrides the tax rule (null = follow the rule)
    val tax_override: Boolean? = null
) {
    val total get() = quantity * unit_price
    fun toApiMap() = mapOf(
        "name" to name, "description" to description, "sku" to sku, "quantity" to quantity,
        "unit_price" to unit_price, "item_type" to item_type, "taxable" to taxable,
        "tax_rate" to tax_rate, "image_url" to image_url,
        "pricebook_id" to pricebook_id, "price_overridden" to price_overridden, "total" to total
    ) + (if (item_type == "discount") mapOf("discount_percent" to (DiscountMath.percentOf(item_type, name, discount_percent) ?: 0.0)) else emptyMap()) +
        (tax_override?.let { mapOf("tax_override" to it) } ?: emptyMap())
}

// GBB tier-count policy (mirrors web Session 3)
private const val MAX_TIERS = 5
private const val MIN_TIERS = 1

// ─── GBB tier (edit-time) ─────────────────────────────────────────────────
data class EditableTier(
    val id: String = UUID.randomUUID().toString(),
    val label: String = "",
    val description: String = "",
    val lineItems: List<EditableLineItem> = emptyList()
) {
    val subtotal get() = lineItems.filter { it.item_type != "discount" }.sumOf { it.total }
    val discountTotal get() = lineItems.filter { it.item_type == "discount" }.sumOf { it.quantity * it.unit_price }
    val taxTotal get() = lineItems.filter { it.taxable }.sumOf { it.total * it.tax_rate / 100.0 }
    val total get() = subtotal - discountTotal + taxTotal
    fun toApiMap() = mapOf<String, Any?>(
        "tier_label"  to label,
        "description" to description.ifBlank { null },
        "line_items"  to lineItems.map { it.toApiMap() }
    )
}

// ─── Estimate Build ViewModel ─────────────────────────────────────────────
data class EstimateBuildState(
    val job: Job? = null, val customer: Customer? = null,
    val loading: Boolean = true, val saving: Boolean = false,
    val error: String? = null, val lineItems: List<EditableLineItem> = emptyList(),
    val notes: String = "", val terms: String = "",
    val defaultTaxRate: Double = 0.0, val taxLabel: String = "Sales Tax",
    // QA#57: applied tax rate (null = no tax) + company tax settings
    val appliedTax: Double? = null,
    // David's 77: area snapshot (null labor = legacy estimate, follow the company switch)
    val taxAreaName: String? = null,
    val taxLabor: Boolean? = null,
    val taxLookupCity: String? = null,     // non-null = the job's city is in no area ("" = no city)
    val taxLookupState: String? = null,
    val taxBusy: Boolean = false,
    val estCity: String? = null, val estState: String? = null,
    val taxSettings: com.ultimatepro.ui.settings.TaxSettings = com.ultimatepro.ui.settings.TaxSettings(),
    val depositRequired: Boolean = false,
    val depositType: String = "fixed",
    val depositAmount: Double = 0.0,
    // GBB
    val presentationMode: String = "standard",
    // Default 2 tiers for new GBB estimates (web parity, Session 3).
    // Existing GBB estimates load tiers via getEstimateTiers — this default
    // is only used when toggling into GBB mode for a never-saved estimate.
    val tiers: List<EditableTier> = listOf(
        EditableTier(label = "Tier 1"),
        EditableTier(label = "Tier 2")
    ),
    val selectedGbbTab: Int = 0
)

@HiltViewModel
class EstimateBuildViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _s = MutableStateFlow(EstimateBuildState()); val state = _s.asStateFlow()
    // David 2026-12-19: "Can add or change tax" (per person). Off: tax shown read only, no Taxable switch, spoken tax ignored.
    val canTax = MutableStateFlow(true)
    private fun loadCanTax() = viewModelScope.launch {
        canTax.value = com.ultimatepro.domain.model.canChangeTax(repo.getMyPermissions().ifEmpty { repo.getStoredPermissions() })
    }
    init { loadCanTax() }
    // David's 103: whenever lines change, re-work percentage discounts (main list and every tier).
    private fun withPct(st: EstimateBuildState) = st.copy(
        lineItems = DiscountMath.apply(st.lineItems),
        tiers = st.tiers.map { t -> t.copy(lineItems = DiscountMath.apply(t.lineItems)) })
    init { viewModelScope.launch { _s.collect { st -> val f = withPct(st); if (f != st) _s.value = f } } }

    // QA#57 (David 2026-12-05): "Add tax" applies the company rules to EVERY line however it
    // was added: parts/materials taxed, labor only when Settings > Tax Rates says so, discounts
    // never. Same as web EstimateBuilder.jsx withTax(). A collector keeps the state normalized.
    private fun retaxLine(li: EditableLineItem, rate: Double?, labor: Boolean): EditableLineItem {
        val r = rate ?: 0.0
        // QA#149 (David 2026-12-16): the line's own Taxable choice wins; discounts never taxed.
        val on = when { li.item_type == "discount" -> false; li.tax_override != null -> li.tax_override; li.item_type == "material" || li.item_type == "part" -> true; else -> labor }
        val tr = if (on) r else 0.0
        return if (li.tax_rate == tr && li.taxable == (tr > 0)) li else li.copy(tax_rate = tr, taxable = tr > 0)
    }
    private fun retax(st: EstimateBuildState): EstimateBuildState {
        val labor = st.taxLabor ?: st.taxSettings.laborTaxable
        return st.copy(
            lineItems = st.lineItems.map { retaxLine(it, st.appliedTax, labor) },
            tiers = st.tiers.map { t -> t.copy(lineItems = t.lineItems.map { retaxLine(it, st.appliedTax, labor) }) },
        )
    }
    private fun maxRate(items: List<EditableLineItem>): Double? = items.maxOfOrNull { it.tax_rate }?.takeIf { it > 0 }

    init {
        viewModelScope.launch {
            when (val r = repo.getTaxSettings()) {
                is Result.Success -> _s.update { it.copy(taxSettings = r.data) }
                else -> {}
            }
        }
        viewModelScope.launch {
            _s.collect { st -> val n = retax(st); if (n != st) _s.value = n }
        }
    }

    fun setAppliedTax(rate: Double?) { _s.update { it.copy(appliedTax = rate?.takeIf { r -> r > 0 }, taxAreaName = null, taxLabor = null) } }
    fun setTaxArea(name: String?, rate: Double, labor: Boolean) { taxTouched = true; _s.update { it.copy(appliedTax = rate, taxAreaName = name, taxLabor = labor) } }
    fun removeTax() { taxTouched = true; _s.update { it.copy(appliedTax = null, taxAreaName = null, taxLabor = null) } }

    /** David 2026-12-19: a NEW estimate starts with the company's tax (the job city's area when "Add tax
     *  automatically" is on and the money goes to the company). Same rule the server applies on save. Same as web. */
    private var taxTouched = false
    fun loadTaxDefault(jobId: String?, customerId: String?) = viewModelScope.launch {
        if (taxTouched || (jobId.isNullOrBlank() && customerId.isNullOrBlank())) return@launch
        when (val r = repo.getTaxDefault(jobId, customerId)) {
            is Result.Success -> {
                if (taxTouched) return@launch
                @Suppress("UNCHECKED_CAST")
                val d = r.data["decision"] as? Map<String, Any?>
                if (d?.get("tax_enabled") == true) _s.update { it.copy(appliedTax = (d["tax_rate"] as? Number)?.toDouble() ?: 0.0,
                    taxAreaName = d["tax_area_name"]?.toString(), taxLabor = d["tax_labor"] == true) }
                else _s.update { it.copy(appliedTax = null, taxAreaName = null, taxLabor = null) }
            }
            is Result.Error -> {}
        }
    }
    fun dismissTaxLookup() { _s.update { it.copy(taxLookupCity = null, taxLookupState = null) } }

    /** David's 77: Add tax -> the job's city (else the customer's) picks the tax area. */
    fun addTax() = viewModelScope.launch {
        taxTouched = true
        val st = _s.value
        val city = st.job?.city?.takeIf { it.isNotBlank() } ?: st.estCity?.takeIf { it.isNotBlank() } ?: st.customer?.city?.takeIf { it.isNotBlank() }
        val state = if (st.job?.city?.isNotBlank() == true) st.job.state else if (st.estCity?.isNotBlank() == true) st.estState else st.customer?.state
        if (city == null) { _s.update { it.copy(taxLookupCity = "", taxLookupState = null) }; return@launch }
        _s.update { it.copy(taxBusy = true) }
        when (val r = repo.getTaxArea(city, state)) {
            is Result.Success -> {
                @Suppress("UNCHECKED_CAST")
                val a = r.data["area"] as? Map<String, Any?>
                if (a != null) _s.update { it.copy(taxBusy = false, appliedTax = (a["rate"] as? Number)?.toDouble() ?: 0.0,
                    taxAreaName = a["name"]?.toString(), taxLabor = a["labor_taxable"] == true) }
                else _s.update { it.copy(taxBusy = false, taxLookupCity = city, taxLookupState = state) }
            }
            is Result.Error -> _s.update { it.copy(taxBusy = false, error = r.message) }
        }
    }
    /** "Set tax rate" for a city in no area: applies to this job and adds the area in Settings. */
    fun setRateForCity(rate: Double) = viewModelScope.launch {
        val st = _s.value
        val city = st.taxLookupCity ?: return@launch
        _s.update { it.copy(taxBusy = true) }
        when (val r = repo.quickTaxArea(city, st.taxLookupState, rate)) {
            is Result.Success -> {
                @Suppress("UNCHECKED_CAST")
                val a = r.data["area"] as? Map<String, Any?>
                _s.update { it.copy(taxBusy = false, taxLookupCity = null, taxLookupState = null,
                    appliedTax = (a?.get("rate") as? Number)?.toDouble() ?: rate, taxAreaName = a?.get("name")?.toString(), taxLabor = a?.get("labor_taxable") == true) }
            }
            is Result.Error -> _s.update { it.copy(taxBusy = false, error = r.message) }
        }
    }

    fun loadJob(jobId: String) {
        viewModelScope.launch {
            _s.update { it.copy(loading = true) }
            when (val r = repo.getJob(jobId)) {
                is Result.Success -> _s.update { it.copy(job = r.data, loading = false) }
                is Result.Error   -> _s.update { it.copy(error = r.message, loading = false) }
            }
        }
    }

    fun loadCustomer(customerId: String) {
        viewModelScope.launch {
            _s.update { it.copy(loading = true) }
            when (val r = repo.getCustomer(customerId)) {
                is Result.Success -> _s.update { it.copy(customer = r.data, loading = false) }
                is Result.Error   -> _s.update { it.copy(error = r.message, loading = false) }
            }
        }
    }

    private var loadedExistingId: String? = null
    fun loadExisting(estimateId: String) {
        // P2.24 ROOT CAUSE: returning from the pricebook picker RECREATES EstimateBuildScreen,
        // re-firing LaunchedEffect(jobId,customerId) → this loadExisting re-ran and OVERWROTE
        // lineItems, wiping the just-added item (proven via logs: addFromPricebook newList=2,
        // then loadExisting SETTING lineItems=1). Guard it to load exactly ONCE per estimate so
        // re-composition can't clobber user edits. (CREATE has no loadExisting → it never failed.)
        if (loadedExistingId == estimateId) return
        loadedExistingId = estimateId
        viewModelScope.launch {
            when (val r = repo.getEstimate(estimateId)) {
                is Result.Success -> {
                    val est = r.data
                    val toEditable: (com.ultimatepro.domain.model.LineItem) -> EditableLineItem = { li ->
                        EditableLineItem(name = li.name, description = li.description, sku = li.sku,
                            quantity = li.quantity, unit_price = li.unit_price,
                            item_type = li.item_type, taxable = li.taxable,
                            tax_rate = li.tax_rate, image_url = li.image_url,
                            pricebook_id = li.pricebook_id, price_overridden = li.price_overridden,
                            discount_percent = DiscountMath.percentOf(li.item_type, li.name, li.discount_percent),
                            tax_override = li.tax_override)
                    }
                    val loadedItems = est.line_items.orEmpty().map(toEditable)
                    _s.update { it.copy(
                        // David's 77: the stored decision wins; older estimates use the highest line rate
                        appliedTax = if (est.tax_enabled == true) (est.doc_tax_rate ?: 0.0) else if (est.tax_enabled == false) null else maxRate(loadedItems),
                        taxAreaName = if (est.tax_enabled == true) est.tax_area_name else null,
                        taxLabor = if (est.tax_enabled == true) (est.tax_labor == true) else null,
                        estCity = est.job_city ?: est.cust_city, estState = if (est.job_city != null) est.job_state else est.cust_state,
                        lineItems = loadedItems, // P24LOG below
                        notes = est.notes ?: "", terms = est.terms ?: "",
                        depositRequired = est.deposit_required,
                        depositType = est.deposit_type,
                        depositAmount = est.deposit_amount,
                        presentationMode = est.presentationMode
                    )}
                    // QA#58: an estimate with no job (customer-only) must still know its customer,
                    // or save() has no customer_id and silently does nothing.
                    if (!est.job_id.isNullOrBlank()) loadJob(est.job_id)
                    else if (est.customer_id.isNotBlank() && _s.value.customer == null) loadCustomer(est.customer_id)
                    // Load existing tiers for GBB estimates
                    if (est.presentationMode == "gbb") {
                        val crashlytics = FirebaseCrashlytics.getInstance()
                        crashlytics.log("GBB build-load: estimate=$estimateId presentation_mode=gbb")
                        try {
                            when (val tr = repo.getEstimateTiers(estimateId)) {
                                is Result.Success -> {
                                    val editableTiers = tr.data.map { t ->
                                        EditableTier(id = t.id, label = t.tierLabel,
                                            description = t.description ?: "",
                                            lineItems = t.lineItems.map(toEditable))
                                    }
                                    crashlytics.log("GBB build-load OK: estimate=$estimateId tiers_count=${tr.data.size}")
                                    if (editableTiers.isNotEmpty()) {
                                        _s.update { it.copy(tiers = editableTiers,
                                            appliedTax = it.appliedTax ?: maxRate(editableTiers.flatMap { t -> t.lineItems })) }
                                    }
                                }
                                is Result.Error -> {
                                    crashlytics.log("GBB build-load API ERROR: estimate=$estimateId msg=${tr.message}")
                                    crashlytics.recordException(IllegalStateException("getEstimateTiers failed: ${tr.message}"))
                                }
                            }
                        } catch (e: Exception) {
                            crashlytics.log("GBB build-load THREW: estimate=$estimateId")
                            crashlytics.recordException(e)
                            throw e
                        }
                    }
                }
                else -> {}
            }
        }
    }

    fun addFromPricebook(entries: Collection<PickedEntry>) {
        val list = _s.value.lineItems.toMutableList()
        entries.forEach { e ->
            val idx = list.indexOfFirst { it.pricebook_id == e.item.id }
            val li = EditableLineItem(name = e.item.name, description = e.item.description, sku = e.item.sku,
                quantity = e.qty.toDouble(), unit_price = e.effectivePrice,
                item_type = e.item.item_type, taxable = e.taxOverride ?: e.item.taxable,
                tax_rate = if (e.taxOverride ?: e.item.taxable) _s.value.defaultTaxRate else 0.0,
                image_url = e.item.image_url, pricebook_id = e.item.id,
                price_overridden = e.priceOverridden, tax_override = e.taxOverride)
            if (idx >= 0) list[idx] = li else list.add(li)
        }
        _s.update { it.copy(lineItems = list) }
    }

    fun addLineItem(li: EditableLineItem) { _s.update { it.copy(lineItems = it.lineItems + li) } }
    // QA#149 (David 2026-12-16): up/down arrows move a line within its own section (Labor or
    // Materials). Sections are filtered views of one list, so swap with the nearest line of the same type.
    private fun sectionOf(t: String) = if (t == "service" || t == "labor") "labor" else t
    private fun moveIn(list: List<EditableLineItem>, id: String, up: Boolean): List<EditableLineItem> {
        val i = list.indexOfFirst { it.id == id }; if (i < 0) return list
        val sec = sectionOf(list[i].item_type)
        val range = if (up) (i - 1 downTo 0) else (i + 1 until list.size)
        val j = range.firstOrNull { sectionOf(list[it].item_type) == sec } ?: return list
        return list.toMutableList().also { val t = it[i]; it[i] = it[j]; it[j] = t }
    }
    fun moveLineItem(id: String, up: Boolean) { _s.update { it.copy(lineItems = moveIn(it.lineItems, id, up)) } }
    fun moveTierLineItem(tierIdx: Int, id: String, up: Boolean) { _s.update { st -> st.copy(tiers = st.tiers.mapIndexed { i, t -> if (i == tierIdx) t.copy(lineItems = moveIn(t.lineItems, id, up)) else t }) } }
    fun removeLineItem(id: String) { _s.update { it.copy(lineItems = it.lineItems.filter { l -> l.id != id }) } }
    fun updateLineItem(li: EditableLineItem) { val v = uncheck(li); _s.update { it.copy(lineItems = it.lineItems.map { l -> if (l.id == v.id) v else l }) } }
    private fun uncheck(li: EditableLineItem) = if (li.check && li.unit_price > 0) li.copy(check = false) else li

    /**
     * Voice to estimate (David 2026-12-14): the spoken draft goes into the current lines (or the open
     * option); notes go on top; "add tax" / "no tax" run the same Add tax / Remove. Nothing is saved
     * until Save. Returns the discounts that still need an amount, for the Add Discount dialog.
     */
    fun applyVoice(d: com.ultimatepro.ui.common.VoiceDraft): List<Pair<String, Double?>> {
        val st = _s.value
        val gbb = st.presentationMode == "gbb"
        val current = if (gbb) st.tiers.getOrNull(st.selectedGbbTab)?.lineItems.orEmpty() else st.lineItems
        val goodsNow = current.filter { it.item_type != "discount" }
        val plan = com.ultimatepro.ui.common.planVoice(goodsNow.sumOf { it.total }, goodsNow.none { it.check && it.unit_price == 0.0 }, d.lines)
        val toItem = { v: com.ultimatepro.ui.common.VoiceLine -> EditableLineItem(name = v.name, description = v.description, sku = v.sku,
            quantity = v.quantity, unit_price = v.unitPrice ?: 0.0,
            item_type = when (v.itemType) { "material", "part" -> "material"; "discount" -> "discount"; else -> "labor" },
            taxable = v.taxable, image_url = v.imageUrl, pricebook_id = v.pricebookId, price_overridden = v.priceOverridden, check = v.check) }
        val added = (plan.goods + plan.discounts).map(toItem)
        _s.update { s ->
            val withNotes = if (d.notes != null) s.copy(notes = com.ultimatepro.ui.common.addOnTop(s.notes, d.notes)) else s
            if (gbb) withNotes.copy(tiers = withNotes.tiers.mapIndexed { i, t -> if (i == s.selectedGbbTab) t.copy(lineItems = t.lineItems + added) else t })
            else withNotes.copy(lineItems = withNotes.lineItems + added)
        }
        if (canTax.value && d.tax == "on" && st.appliedTax == null) addTax()
        if (canTax.value && d.tax == "off" && st.appliedTax != null) removeTax()
        val toCheck = added.count { it.check && it.unit_price == 0.0 }
        _s.update { it.copy(error = if (toCheck > 0) "${added.size} lines added. $toCheck need a price (marked Check this)." else "${added.size} lines added") }
        return plan.ask
    }
    fun setNotes(v: String) { _s.update { it.copy(notes = v) } }
    fun setTerms(v: String) { _s.update { it.copy(terms = v) } }
    fun clearError() { _s.update { it.copy(error = null) } }
    fun setDepositRequired(v: Boolean) { _s.update { it.copy(depositRequired = v) } }
    fun setDepositType(v: String) { _s.update { it.copy(depositType = v) } }
    fun setDepositAmount(v: Double) { _s.update { it.copy(depositAmount = v) } }

    // GBB
    fun setPresentationMode(mode: String) { _s.update { it.copy(presentationMode = mode) } }
    fun setGbbTab(tab: Int) { _s.update { it.copy(selectedGbbTab = tab) } }
    fun updateTierLabel(idx: Int, label: String) { _s.update { st -> st.copy(tiers = st.tiers.mapIndexed { i, t -> if (i == idx) t.copy(label = label) else t }) } }
    fun updateTierDescription(idx: Int, desc: String) { _s.update { st -> st.copy(tiers = st.tiers.mapIndexed { i, t -> if (i == idx) t.copy(description = desc) else t }) } }
    fun addTierLineItem(tierIdx: Int, li: EditableLineItem) { _s.update { st -> st.copy(tiers = st.tiers.mapIndexed { i, t -> if (i == tierIdx) t.copy(lineItems = t.lineItems + li) else t }) } }
    fun removeTierLineItem(tierIdx: Int, itemId: String) { _s.update { st -> st.copy(tiers = st.tiers.mapIndexed { i, t -> if (i == tierIdx) t.copy(lineItems = t.lineItems.filter { l -> l.id != itemId }) else t }) } }
    fun updateTierLineItem(tierIdx: Int, li0: EditableLineItem) { val li = uncheck(li0); _s.update { st -> st.copy(tiers = st.tiers.mapIndexed { i, t -> if (i == tierIdx) t.copy(lineItems = t.lineItems.map { l -> if (l.id == li.id) li else l }) else t }) } }
    fun addTier() {
        _s.update { st ->
            if (st.tiers.size >= MAX_TIERS) return@update st
            val n = st.tiers.size + 1
            st.copy(
                tiers = st.tiers + EditableTier(label = "Tier $n"),
                selectedGbbTab = st.tiers.size  // jump to new tier (which becomes index = old size)
            )
        }
    }

    fun removeTier(idx: Int) {
        _s.update { st ->
            if (st.tiers.size <= MIN_TIERS) return@update st
            val next = st.tiers.filterIndexed { i, _ -> i != idx }
            val newSelected = st.selectedGbbTab.coerceAtMost(next.size - 1).coerceAtLeast(0)
            st.copy(tiers = next, selectedGbbTab = newSelected)
        }
    }

    fun duplicateTier(idx: Int) {
        _s.update { st ->
            if (st.tiers.size >= MAX_TIERS) return@update st
            val src = st.tiers.getOrNull(idx) ?: return@update st
            // Fresh ids on tier + every line item so removeTierLineItem keys
            // don't collide between source and copy.
            val copy = src.copy(
                id = UUID.randomUUID().toString(),
                label = "${src.label} (Copy)",
                lineItems = src.lineItems.map { it.copy(id = UUID.randomUUID().toString()) }
            )
            st.copy(tiers = st.tiers + copy, selectedGbbTab = st.tiers.size)
        }
    }

    fun addFromPricebookToTier(tierIdx: Int, entries: Collection<PickedEntry>) {
        _s.update { st ->
            st.copy(tiers = st.tiers.mapIndexed { i, t ->
                if (i != tierIdx) t else {
                    val list = t.lineItems.toMutableList()
                    entries.forEach { e ->
                        val idx2 = list.indexOfFirst { it.pricebook_id == e.item.id }
                        val li = EditableLineItem(name = e.item.name, description = e.item.description, sku = e.item.sku,
                            quantity = e.qty.toDouble(), unit_price = e.effectivePrice,
                            item_type = e.item.item_type, taxable = e.taxOverride ?: e.item.taxable,
                            tax_rate = if (e.taxOverride ?: e.item.taxable) st.defaultTaxRate else 0.0,
                            image_url = e.item.image_url, pricebook_id = e.item.id,
                            price_overridden = e.priceOverridden, tax_override = e.taxOverride)
                        if (idx2 >= 0) list[idx2] = li else list.add(li)
                    }
                    t.copy(lineItems = list)
                }
            })
        }
    }

    val services      get() = _s.value.lineItems.filter { it.item_type in listOf("service","labor") }
    val materials     get() = _s.value.lineItems.filter { it.item_type == "material" }
    val discounts     get() = _s.value.lineItems.filter { it.item_type == "discount" }
    val subtotal      get() = _s.value.lineItems.filter { it.item_type != "discount" }.sumOf { it.total }
    val discountTotal get() = _s.value.lineItems.filter { it.item_type == "discount" }.sumOf { it.quantity * it.unit_price }
    val taxTotal      get() = _s.value.lineItems.filter { it.taxable }.sumOf { it.total * it.tax_rate / 100.0 }
    val grandTotal    get() = subtotal - discountTotal + taxTotal

    fun save(jobId: String, estimateId: String? = null, onDone: (String) -> Unit) {
        // QA#149: a quick blank row left without a name is dropped, not saved (same as web handleSave).
        val st = _s.value.let { s -> s.copy(lineItems = s.lineItems.filter { it.name.isNotBlank() },
            tiers = s.tiers.map { t -> t.copy(lineItems = t.lineItems.filter { it.name.isNotBlank() }) }) }
        val customerId = st.customer?.id ?: st.job?.customer_id
        if (customerId.isNullOrBlank()) {   // QA#58: say why instead of doing nothing
            _s.update { it.copy(error = "Customer not loaded yet. Please try again.") }
            return
        }
        // Voice to estimate: a "Check this" line needs a price before saving.
        val needsPrice = (if (st.presentationMode == "gbb") st.tiers.flatMap { it.lineItems } else st.lineItems).firstOrNull { it.check && it.unit_price == 0.0 }
        if (needsPrice != null) { _s.update { it.copy(error = "Add a price for \"${needsPrice.name}\" before saving") }; return }
        viewModelScope.launch {
            _s.update { it.copy(saving = true, error = null) }
            // For GBB, use first tier's items (or empty) as the base estimate line_items
            val baseItems = if (st.presentationMode == "gbb") {
                st.tiers.firstOrNull()?.lineItems?.map { it.toApiMap() } ?: emptyList<Map<String, Any?>>()
            } else {
                st.lineItems.map { it.toApiMap() }
            }
            val data = buildMap {
                put("customer_id", customerId)
                if (jobId.isNotBlank()) put("job_id", jobId)
                put("line_items", baseItems)
                put("notes", st.notes.ifBlank { null })
                put("terms", st.terms.ifBlank { null })
            }
            val r = if (estimateId == null) repo.createEstimate(data) else repo.updateEstimate(estimateId, data)
            when (r) {
                is Result.Success -> {
                    val newId = r.data.id
                    repo.updateDepositSettings(newId, st.depositRequired, st.depositAmount, st.depositType)
                    // David's 77: store the Add tax decision on the estimate (same as web)
                    repo.setEstimateTax(newId, if (st.appliedTax != null) mapOf("tax_enabled" to true, "tax_area_name" to st.taxAreaName,
                        "tax_rate" to st.appliedTax, "tax_labor" to (st.taxLabor ?: st.taxSettings.laborTaxable)) else mapOf("tax_enabled" to false))
                    // Save tiers if GBB mode
                    if (st.presentationMode == "gbb") {
                        repo.saveEstimateTiers(newId, st.tiers.map { it.toApiMap() })
                    }
                    _s.update { it.copy(saving = false) }
                    onDone(newId)
                }
                is Result.Error   -> _s.update { it.copy(saving = false, error = r.message) }
            }
        }
    }
}

// ─── Estimate List/Detail ViewModel ──────────────────────────────────────
@HiltViewModel
class EstimateViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    // David's 81f: PATCH /estimates/:id/notes (any time, signed too).
    suspend fun saveNotes(id: String, notes: String): Boolean = repo.patchEstimateNotes(id, notes).also { if (it) loadEst(id) }
    private val _ests     = MutableStateFlow<List<Estimate>>(emptyList()); val estimates   = _ests.asStateFlow()
    private val _sel      = MutableStateFlow<Estimate?>(null);             val selected    = _sel.asStateFlow()
    private val _customer = MutableStateFlow<Customer?>(null);             val customer    = _customer.asStateFlow()
    private val _l        = MutableStateFlow(true);                        val loading     = _l.asStateFlow()
    private val _msg      = MutableStateFlow<String?>(null);               val message     = _msg.asStateFlow()
    // P2.38: estimate-deposit ScanPay QR/link + status poll.
    private val _depQr     = MutableStateFlow<ScanPayQrResponse?>(null);     val depositQr     = _depQr.asStateFlow()
    private val _depLink   = MutableStateFlow<ScanPayLinkResponse?>(null);   val depositLink   = _depLink.asStateFlow()
    private val _depStatus = MutableStateFlow<DepositStatusResponse?>(null); val depositStatus = _depStatus.asStateFlow()
    private val _depLoading = MutableStateFlow(false);                       val depositLoading = _depLoading.asStateFlow()
    init { load() }
    fun load() { viewModelScope.launch { _l.value = true; when (val r = repo.getEstimates()) { is Result.Success -> _ests.value = r.data.estimates; else -> {} }; _l.value = false } }
    fun loadEst(id: String) {
        viewModelScope.launch {
            when (val r = repo.getEstimate(id)) {
                is Result.Success -> {
                    var est = r.data
                    loadCustomer(est.customer_id)
                    // Fetch tiers for GBB estimates. The tap-crash on tablet
                    // most likely originates from this branch (GBB-only data
                    // path), so we log to Crashlytics on every entry/exit and
                    // record any thrown exception with full stack trace.
                    if (est.presentationMode == "gbb") {
                        val crashlytics = FirebaseCrashlytics.getInstance()
                        crashlytics.setCustomKey("last_estimate_id", id)
                        crashlytics.log("GBB detail-load: estimate=$id estimate_number=${est.estimate_number}")
                        try {
                            when (val tr = repo.getEstimateTiers(id)) {
                                is Result.Success -> {
                                    est = est.copy(tiers = tr.data)
                                    crashlytics.log("GBB detail-load OK: estimate=$id tiers_count=${tr.data.size} first_label=${tr.data.firstOrNull()?.tierLabel}")
                                }
                                is Result.Error -> {
                                    crashlytics.log("GBB detail-load API ERROR: estimate=$id msg=${tr.message}")
                                    crashlytics.recordException(IllegalStateException("getEstimateTiers failed: ${tr.message}"))
                                }
                            }
                        } catch (e: Exception) {
                            crashlytics.log("GBB detail-load THREW: estimate=$id")
                            crashlytics.recordException(e)
                            throw e
                        }
                    }
                    _sel.value = est
                }
                else -> {}
            }
        }
    }
    fun loadCustomer(customerId: String) { viewModelScope.launch { when (val r = repo.getCustomer(customerId)) { is Result.Success -> _customer.value = r.data; else -> {} } } }
    fun send(id: String, sms: Boolean = true, email: Boolean = true, emails: List<String> = emptyList(), phones: List<String> = emptyList()) {
        android.util.Log.d("SendEstimate", "VM.send emails=$emails phones=$phones")
        viewModelScope.launch {
            when (val r = repo.sendEstimate(id, sms, email, emails, phones)) {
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
                            else -> "Estimate sent! (some channels unavailable)"
                        }
                        else -> "Estimate sent!"
                    }
                }
                is Result.Error -> _msg.value = r.message
            }
        }
    }
    fun sign(id: String, sig: String, signer: String? = null, onDone: (jobId: String?, needsDeposit: Boolean) -> Unit) {
        viewModelScope.launch {
            when (val r = repo.signEstimate(id, sig, signer)) {
                is Result.Success -> {
                    val estMap = r.data["estimate"] as? Map<*, *>
                    val jobId = estMap?.get("job_id") as? String
                    val depositRequired = (estMap?.get("deposit_required") as? Boolean) ?: false
                    val depositCollected = (estMap?.get("deposit_collected") as? Boolean) ?: false
                    loadEst(id)
                    onDone(jobId, depositRequired && !depositCollected)
                }
                is Result.Error -> _msg.value = r.message
            }
        }
    }
    fun convert(id: String, onDone: (String) -> Unit) { viewModelScope.launch { when (val r = repo.convertEstimateToInvoice(id)) { is Result.Success -> { val inv = (r.data["invoice"] as? Map<*,*>)?.get("id") as? String ?: ""; _msg.value = "Converted!"; onDone(inv) }; is Result.Error -> _msg.value = r.message } } }
    // David's 75: ask the server first. If the job already has an unpaid invoice the caller shows
    // Cancel / Replace / Keep & Add; otherwise convert straight away. The old client-side merge
    // (it made a second invoice and could bill twice) is gone.
    fun convertChecked(id: String, onChoose: (Map<String, Any?>) -> Unit, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val opts = (repo.getConvertOptions(id) as? Result.Success)?.data
            if (opts?.get("open_invoice") is Map<*, *>) onChoose(opts) else convert(id, onDone)
        }
    }
    fun convertMode(id: String, mode: String, invoiceId: String, onDone: (String) -> Unit) {
        viewModelScope.launch {
            when (val r = repo.convertEstimateToInvoiceWith(id, mode, invoiceId)) {
                is Result.Success -> { val inv = (r.data["invoice"] as? Map<*, *>)?.get("id") as? String ?: invoiceId; _msg.value = if (mode == "replace") "Invoice replaced" else "Added to the invoice"; onDone(inv) }
                is Result.Error -> _msg.value = r.message
            }
        }
    }
    fun saveDepositSettings(estimateId: String, depositRequired: Boolean, depositAmount: Double, depositType: String, onDone: () -> Unit) {
        viewModelScope.launch {
            when (val r = repo.updateDepositSettings(estimateId, depositRequired, depositAmount, depositType)) {
                is Result.Success -> { _sel.value = r.data; onDone() }
                is Result.Error   -> _msg.value = r.message
            }
        }
    }
    fun collectDeposit(estimateId: String, amount: Double, method: String, collectedBy: String? = null, onDone: (remaining: Double) -> Unit) {
        viewModelScope.launch {
            when (val r = repo.collectDeposit(estimateId, amount, method, collectedBy)) {
                is Result.Success -> {
                    val remaining = r.data["remaining_balance"].asDouble() ?: 0.0
                    loadEst(estimateId)
                    onDone(remaining)
                }
                is Result.Error -> _msg.value = r.message
            }
        }
    }
    // P2.38: estimate deposit via ScanPay.
    fun createDepositScanPayQr(estimateId: String) {
        viewModelScope.launch {
            _depLoading.value = true
            when (val r = repo.createDepositScanPayQr(estimateId)) {
                is Result.Success -> _depQr.value = r.data
                is Result.Error   -> _msg.value = r.message
            }
            _depLoading.value = false
        }
    }
    fun createDepositScanPayLink(estimateId: String, method: String = "sms") {
        viewModelScope.launch {
            _depLoading.value = true
            when (val r = repo.createDepositScanPayLink(estimateId, method)) {
                is Result.Success -> _depLink.value = r.data
                is Result.Error   -> _msg.value = r.message
            }
            _depLoading.value = false
        }
    }
    fun pollDepositStatus(estimateId: String) {
        viewModelScope.launch {
            when (val r = repo.getDepositStatus(estimateId)) {
                is Result.Success -> _depStatus.value = r.data
                is Result.Error   -> {}
            }
        }
    }
    fun clearDepositScanPay() { _depQr.value = null; _depLink.value = null; _depStatus.value = null }
    fun selectTierAndSign(estimateId: String, tierId: String, onDone: () -> Unit) {
        viewModelScope.launch {
            when (val r = repo.selectEstimateTier(estimateId, tierId)) {
                is Result.Success -> { loadEst(estimateId); onDone() }
                is Result.Error   -> _msg.value = r.message
            }
        }
    }

    fun addContact(customerId: String, type: String, value: String, onDone: () -> Unit) {
        viewModelScope.launch {
            when (val r = repo.addCustomerContact(customerId, type, value)) {
                is Result.Success -> { loadCustomer(customerId); onDone() }
                is Result.Error   -> _msg.value = r.message
            }
        }
    }
    fun deleteEstimate(estimateId: String, onDone: () -> Unit) {
        viewModelScope.launch {
            when (val r = repo.deleteEstimate(estimateId)) {
                is Result.Success -> { _msg.value = "Estimate deleted"; onDone() }
                is Result.Error   -> _msg.value = r.message
            }
        }
    }
    fun clearMsg() { _msg.value = null }
}

// ─── Customer Picker ─────────────────────────────────────────────────────────
@HiltViewModel
class CustomerPickerViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _customers = MutableStateFlow<List<Customer>>(emptyList())
    val customers = _customers.asStateFlow()
    private val _creating = MutableStateFlow(false)
    val creating = _creating.asStateFlow()

    fun search(query: String) {
        viewModelScope.launch {
            val r = repo.getCustomers(search = query.ifBlank { null })
            if (r is Result.Success) _customers.value = r.data.customers
        }
    }

    fun createCustomer(firstName: String, lastName: String, phone: String, email: String, onDone: (Customer) -> Unit) {
        viewModelScope.launch {
            _creating.value = true
            val data = buildMap<String, Any?> {
                put("first_name", firstName)
                if (lastName.isNotBlank()) put("last_name", lastName)
                if (phone.isNotBlank()) put("phone", phone)
                if (email.isNotBlank()) put("email", email)
            }
            when (val r = repo.createCustomer(data)) {
                is Result.Success -> { _creating.value = false; onDone(r.data) }
                is Result.Error   -> { _creating.value = false }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomerPickerSheet(
    onPick: (Customer) -> Unit,
    onDismiss: () -> Unit,
    vm: CustomerPickerViewModel = hiltViewModel()
) {
    val customers by vm.customers.collectAsState()
    val creating  by vm.creating.collectAsState()
    var query        by remember { mutableStateOf("") }
    var showNewForm  by remember { mutableStateOf(false) }
    var newFirst     by remember { mutableStateOf("") }
    var newLast      by remember { mutableStateOf("") }
    var newPhone     by remember { mutableStateOf("") }
    var newEmail     by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { vm.search("") }
    LaunchedEffect(query) { vm.search(query) }

    // QA#150: a sheet is its own window, so the app-wide keyboard padding does not reach it; pad here
    // (same as the network split sheets) so + New Customer's fields stay above the keyboard.
    // Open fully: half-open, the padded bottom sat off screen and the form stayed under the keyboard.
    ModalBottomSheet(onDismissRequest = onDismiss, windowInsets = WindowInsets(0),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
      Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding()) {
        SheetHandle()
        Text("Select Customer", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        SearchField(query, { query = it }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        Spacer(Modifier.height(4.dp))
        // QA#150: the new-customer form scrolls with the list, so a focused field can move above the keyboard.
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 40.dp)) {
          item(key = "new-customer") {
            ListItem(
                headlineContent = { Text("+ New Customer", fontWeight = FontWeight.SemiBold, color = AppColors.Blue) },
                leadingContent = { Icon(Icons.Default.PersonAdd, null, tint = AppColors.Blue) },
                modifier = Modifier.clickable { showNewForm = !showNewForm }
            )
            if (showNewForm) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(newFirst, { newFirst = it }, label = { Text("First Name*") },
                            singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp))
                        OutlinedTextField(newLast, { newLast = it }, label = { Text("Last Name") },
                            singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp))
                    }
                    OutlinedTextField(newPhone, { newPhone = it }, label = { Text("Phone") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                    OutlinedTextField(newEmail, { newEmail = it }, label = { Text("Email") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    AppButton(
                        onClick = {
                            vm.createCustomer(newFirst, newLast, newPhone, newEmail) { cust -> onPick(cust) }
                        },
                        label = "Create & Select",
                        modifier = Modifier.fillMaxWidth(),
                        enabled = newFirst.isNotBlank() && !creating,
                        loading = creating
                    )
                }
            }
            HorizontalDivider()
          }
            items(customers, key = { it.id }) { cust ->
                ListItem(
                    headlineContent = { Text(cust.fullName, fontWeight = FontWeight.SemiBold) },
                    supportingContent = { cust.phone?.let { Text(it) } },
                    leadingContent = {
                        Box(Modifier.size(36.dp).background(AppColors.Blue.copy(alpha = 0.1f), CircleShape),
                            contentAlignment = Alignment.Center) {
                            Text(cust.initials, color = AppColors.Blue, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        }
                    },
                    modifier = Modifier.clickable { onPick(cust) }
                )
                HorizontalDivider()
            }
        }
      }
    }
}

// ─── SCREEN: Estimate List ────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EstimateListScreen(
    onEstimate: (String) -> Unit,
    onBack: () -> Unit,
    onNewEstimate: (String) -> Unit = {},
    vm: EstimateViewModel = hiltViewModel()
) {
    val estimates by vm.estimates.collectAsState(); val loading by vm.loading.collectAsState()
    var showPicker by remember { mutableStateOf(false) }
    Scaffold(
        topBar = { Column { TopAppBar(title = { Text("Estimates", fontWeight = FontWeight.Bold) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } }); ShineHairline() } },
        floatingActionButton = {
            AppButton(
                onClick = { showPicker = true },
                label = "New Estimate",
                leadingIcon = Icons.Default.Add
            )
        }
    ) { padding ->
        when {
            loading && estimates.isEmpty() -> LoadingView()
            estimates.isEmpty() -> EmptyView("No estimates yet", Icons.Default.Description)
            else -> LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(estimates, key = { it.id }) { est ->
                    EstimateRow(est) { onEstimate(est.id) }
                }
                item { Spacer(Modifier.height(80.dp)) }
            }
        }
    }
    if (showPicker) {
        CustomerPickerSheet(
            onPick    = { cust -> showPicker = false; onNewEstimate(cust.id) },
            onDismiss = { showPicker = false }
        )
    }
}

// ─── Reusable row (list screen + Customer Detail Estimates tab) ───────────
@Composable
fun EstimateRow(est: Estimate, onClick: () -> Unit) {
    val sc = when (est.status) { "approved" -> AppColors.Green; "sent" -> AppColors.Blue; "declined" -> AppColors.Red; else -> AppColors.Slate }
    Card(onClick = onClick, Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
        // Good/Better/Best totals are long: they get their own line under the name, so the number
        // and customer never get squeezed out (one total stays on the right as before).
        val totalText = estimateTotalText(est)
        val optionLine = totalText.contains(" · ")
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(est.estimate_number, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(est.customerName, fontWeight = FontWeight.SemiBold)
                    est.valid_until?.let { Text("Valid: ${formatDateOnly(it)}", style = MaterialTheme.typography.bodySmall) }
                    if (est.isSigned) Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Default.Draw, null, tint = AppColors.Green, modifier = Modifier.size(12.dp)); Spacer(Modifier.width(4.dp)); Text("Signed", style = MaterialTheme.typography.labelSmall, color = AppColors.Green) }
                }
                Column(horizontalAlignment = Alignment.End) {
                    if (!optionLine) { Text(totalText, fontWeight = FontWeight.Bold); Spacer(Modifier.height(4.dp)) }
                    StatusBadge(est.status.replaceFirstChar { it.uppercase() }, sc, small = true)
                }
            }
            if (optionLine) Text(totalText, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

// ─── SCREEN: Estimate Detail ──────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EstimateDetailScreen(
    id: String, onBack: () -> Unit,
    onSign: (String) -> Unit = {}, onSend: (String) -> Unit = {},
    onPresent: (String) -> Unit = {},
    onConvertToInvoice: (String) -> Unit = {}, onEdit: (String) -> Unit = {},
    onCollectDeposit: (String) -> Unit = {},
    vm: EstimateViewModel = hiltViewModel()
) {
    val est by vm.selected.collectAsState(); val msg by vm.message.collectAsState()
    val snack = remember { SnackbarHostState() }
    var showEditConfirm by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var converting by remember { mutableStateOf(false) }
    var showApprovedBanner by remember { mutableStateOf(false) }
    var prevStatus by remember { mutableStateOf<String?>(null) }
    var showDepositDialog by remember { mutableStateOf(false) }
    var convertChoice by remember { mutableStateOf<Map<String, Any?>?>(null) }   // David's 75
    convertChoice?.let { o -> ConvertChoiceDialog(o, onCancel = { convertChoice = null },
        onPick = { mode, invId -> convertChoice = null; converting = true; vm.convertMode(id, mode, invId) { onConvertToInvoice(it) } }) }
    LaunchedEffect(id) { vm.loadEst(id) }
    // Reload when returning from sign/edit screens so signature/changes appear immediately
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, id) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            vm.loadEst(id)
        }
    }
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.clearMsg(); converting = false } }
    // Poll every 10 s while waiting for remote signature; detect approved transition
    LaunchedEffect(est?.status) {
        val status = est?.status
        if (status == "approved" && (prevStatus == "sent" || prevStatus == "pending")) {
            showApprovedBanner = true
        }
        prevStatus = status
        if (status == "sent" || status == "pending") {
            while (true) {
                delay(10_000L)
                vm.loadEst(id)
            }
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = {
        Column {
        TopAppBar(title = { Text(est?.estimate_number ?: "Estimate", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } },
            actions = {
                est?.let { e ->
                    IconButton(onClick = { if (e.isSigned) showEditConfirm = true else onEdit(e.id) }) {
                        Icon(Icons.Default.Edit, null)
                    }
                    if (!e.isSigned) {
                        IconButton(onClick = { showDeleteConfirm = true }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = AppColors.Red)
                        }
                    }
                }
            })
        ShineHairline()
        }
    }) { padding ->
        est?.let { e ->
            // Decode signature bitmap once
            val sigBitmap = remember(e.customer_signature) {
                e.customer_signature?.let { sig ->
                    try {
                        val b64 = if (sig.contains(",")) sig.substringAfter(",") else sig
                        val bytes = Base64.decode(b64, Base64.DEFAULT)
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    } catch (_: Exception) { null }
                }
            }

            LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (showApprovedBanner) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                                .background(AppColors.Green.copy(alpha = 0.15f), RoundedCornerShape(10.dp))
                                .border(1.dp, AppColors.Green, RoundedCornerShape(10.dp))
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.CheckCircle, null, tint = AppColors.Green, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(10.dp))
                            Text("Customer signed remotely!", color = AppColors.Green, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                item {
                    CRMCard {
                        InfoRow(Icons.Default.Person, "Customer", e.customerName)
                        e.cust_email?.let { InfoRow(Icons.Default.Email, "Email", it) }
                        e.cust_phone?.let { InfoRow(Icons.Default.Phone, "Phone", it) }
                        InfoRow(Icons.Default.Info, "Status", e.status.replaceFirstChar { it.uppercase() })
                        e.valid_until?.let { InfoRow(Icons.Default.CalendarToday, "Valid Until", formatDateOnly(it)) }
                    }
                }
                // Deposit status card
                item {
                    val depositDollarAmt = if (e.deposit_type == "percentage")
                        e.total * e.deposit_amount / 100.0 else e.deposit_amount
                    CRMCard {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            SectionLabel("DEPOSIT")
                            if (!e.isSigned && e.status in listOf("draft", "sent")) {
                                AppButton(onClick = { showDepositDialog = true }, label = "Edit")
                            }
                        }
                        when {
                            e.deposit_collected -> {
                                Surface(shape = RoundedCornerShape(6.dp), color = AppColors.Green.copy(alpha = 0.12f), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.CheckCircle, null, tint = AppColors.Green, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Column {
                                            Text("Deposit Paid: ${formatMoney(e.deposit_collected_amount ?: depositDollarAmt)} ✓", color = AppColors.Green, fontWeight = FontWeight.SemiBold)
                                            if (e.deposit_type == "percentage") Text("${pctText(e.deposit_amount)}% of total" + (if (kotlin.math.abs(depositDollarAmt - (e.deposit_collected_amount ?: depositDollarAmt)) > 0.009) " (now ${formatMoney(depositDollarAmt)})" else ""), style = MaterialTheme.typography.labelSmall, color = AppColors.Green)
                                            e.deposit_collected_at?.let { Text("Collected on ${com.ultimatepro.util.formatLocalInstant(it)}", style = MaterialTheme.typography.labelSmall, color = AppColors.Green) }
                                        }
                                    }
                                }
                            }
                            e.deposit_required -> {
                                Surface(shape = RoundedCornerShape(6.dp), color = AppColors.Orange.copy(alpha = 0.12f), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.Warning, null, tint = AppColors.Orange, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Column {
                                            Text("Deposit Required: ${formatMoney(depositDollarAmt)}", color = AppColors.Orange, fontWeight = FontWeight.SemiBold)
                                            if (e.deposit_type == "percentage") Text("${pctText(e.deposit_amount)}% of total", style = MaterialTheme.typography.labelSmall, color = AppColors.Orange)
                                        }
                                    }
                                }
                            }
                            else -> Text("No deposit required", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                // Signature display
                if (e.isSigned) {
                    item {
                        CRMCard {
                            SectionLabel("CUSTOMER SIGNATURE")
                            sigBitmap?.let { bm ->
                                Image(
                                    bitmap = bm.asImageBitmap(),
                                    contentDescription = "Customer Signature",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxWidth().height(120.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(androidx.compose.ui.graphics.Color.White)
                                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.CheckCircle, null, tint = AppColors.Green, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Signed on ${com.ultimatepro.util.formatLocalInstant(e.customer_signature_date)}",
                                    style = MaterialTheme.typography.bodySmall, color = AppColors.Green,
                                    fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
                if (e.isGbb && !e.tiers.isNullOrEmpty()) {
                    // GBB: show tier cards
                    item {
                        CRMCard {
                            SectionLabel("PRICING OPTIONS")
                            Spacer(Modifier.height(4.dp))
                            Text("Customer selects one of the options below.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    items(e.tiers.orEmpty(), key = { it.id }) { tier ->
                        val isSelected = tier.id == e.selectedTierId
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(12.dp),
                            border = if (isSelected) androidx.compose.foundation.BorderStroke(2.dp, AppColors.Blue) else null,
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected)
                                    AppColors.Blue.copy(alpha = 0.08f)
                                else MaterialTheme.colorScheme.surface
                            )
                        ) {
                            Column(Modifier.padding(14.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(tier.tierLabel, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                    if (isSelected) {
                                        Surface(shape = RoundedCornerShape(4.dp), color = AppColors.Blue) {
                                            Text("Selected", color = androidx.compose.ui.graphics.Color.White,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                                tier.description?.takeIf { it.isNotBlank() }?.let {
                                    Spacer(Modifier.height(4.dp))
                                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Spacer(Modifier.height(8.dp))
                                val tierSvcs = tier.lineItems.filter { it.item_type in listOf("service","labor") }
                                val tierMats = tier.lineItems.filter { it.item_type == "material" }
                                val tierDisc = tier.lineItems.filter { it.item_type == "discount" }
                                if (tierSvcs.isNotEmpty()) {
                                    Text("Labor", style = MaterialTheme.typography.labelSmall, color = AppColors.Blue, fontWeight = FontWeight.Bold)
                                    tierSvcs.forEach { li -> TierDetailItemRow(li) }
                                }
                                if (tierMats.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text("Materials", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                                    tierMats.forEach { li -> TierDetailItemRow(li) }
                                }
                                if (tierDisc.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text("Discounts", style = MaterialTheme.typography.labelSmall, color = AppColors.Orange, fontWeight = FontWeight.Bold)
                                    tierDisc.forEach { li -> TierDetailItemRow(li, isDiscount = true) }
                                }
                                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Subtotal", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(formatMoney(tier.subtotal), style = MaterialTheme.typography.bodyMedium)
                                }
                                if (tier.discountTotal > 0.0) {
                                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Discount", style = MaterialTheme.typography.bodyMedium, color = AppColors.Orange)
                                        Text("-${formatMoney(tier.discountTotal)}", style = MaterialTheme.typography.bodyMedium, color = AppColors.Orange)
                                    }
                                }
                                if (tier.taxTotal > 0.0) {
                                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Tax", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(formatMoney(tier.taxTotal), style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Total", fontWeight = FontWeight.Bold)
                                    Text(formatMoney(tier.total), fontWeight = FontWeight.Bold, color = AppColors.Blue, style = MaterialTheme.typography.titleSmall)
                                }
                            }
                        }
                    }
                } else {
                    val items = e.line_items.orEmpty()
                    val svcs = items.filter { it.item_type in listOf("service","labor") }
                    val mats = items.filter { it.item_type == "material" }
                    val disc = items.filter { it.item_type == "discount" }
                    if (svcs.isNotEmpty()) item { LineItemsCard("LABOR", svcs) }
                    if (mats.isNotEmpty()) item { LineItemsCard("MATERIALS", mats) }
                    if (disc.isNotEmpty()) item { CRMCard { SectionLabel("DISCOUNTS"); disc.forEach { li -> Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text(li.name, fontWeight = FontWeight.Medium); Text("-${formatMoney(li.quantity * li.unit_price)}", color = AppColors.Orange, fontWeight = FontWeight.SemiBold) } } } }
                    item { TotalsCard(e.subtotal, e.tax_total, e.discount_total, e.total) }
                }
                // David's 80/81f: estimate notes editable at any time (signed too), autosave + top toast, mic on top.
                item { CRMCard { SectionLabel("NOTES")
                    com.ultimatepro.ui.common.AutoSaveField("", e.notes.orEmpty(), { v -> vm.saveNotes(e.id, v) }, Modifier.fillMaxWidth(),
                        toastLabel = "Notes", multiline = true, mic = true, placeholder = "Add notes…") } }
                // For GBB with a selected tier, show the selected totals
                if (e.isGbb && e.selectedTierId != null) {
                    item { TotalsCard(e.subtotal, e.tax_total, e.discount_total, e.total) }
                }
                item {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Present in Person button for GBB unsigned estimates
                        if (e.isGbb && !e.isSigned) {
                            AppButton(
                                onClick = { onPresent(e.id) },
                                label = "Present to Customer",
                                modifier = Modifier.fillMaxWidth(),
                                leadingIcon = Icons.Default.Slideshow
                            )
                        }
                        if (e.isSigned) {
                            // Signed state: Convert to Invoice is the primary action
                            AppButton(
                                onClick = { converting = true; vm.convertChecked(e.id, { o -> converting = false; convertChoice = o }) { onConvertToInvoice(it) } },
                                label = "Convert to Invoice",
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !converting,
                                loading = converting,
                                leadingIcon = Icons.Default.Receipt
                            )
                            if (e.deposit_required && !e.deposit_collected) {
                                AppButton(
                                    onClick = { onCollectDeposit(e.id) },
                                    label = "Collect Deposit",
                                    modifier = Modifier.fillMaxWidth(),
                                    leadingIcon = Icons.Default.Payment
                                )
                            }
                            AppButton(onClick = { onSend(e.id) }, label = "Send for Signature", modifier = Modifier.fillMaxWidth(), leadingIcon = Icons.Default.Draw)
                        } else if (!e.isGbb) {
                            AppButton(onClick = { onSign(e.id) }, label = "Get Signature", modifier = Modifier.fillMaxWidth(), leadingIcon = Icons.Default.Draw)
                            // QA#63 (David 2026-12-05): no Convert to Invoice until signed (same as web).
                            AppButton(onClick = { onSend(e.id) }, label = "Send for Signature", modifier = Modifier.fillMaxWidth(), leadingIcon = Icons.Default.Draw)
                        } else {
                            // GBB unsigned — additional send for signature option
                            AppButton(onClick = { onSend(e.id) }, label = "Send for Remote Signature", modifier = Modifier.fillMaxWidth(), leadingIcon = Icons.Default.Draw)
                        }
                    }
                }
            }
        } ?: LoadingView()
    }

    // Deposit settings dialog
    if (showDepositDialog) {
        est?.let { e ->
            DepositSettingsDialog(
                estimate  = e,
                onDismiss = { showDepositDialog = false },
                onSave    = { req, amt, type ->
                    vm.saveDepositSettings(e.id, req, amt, type) { showDepositDialog = false }
                }
            )
        }
    }

    // Edit confirmation dialog (shown when estimate is signed)
    if (showEditConfirm) {
        AlertDialog(
            onDismissRequest = { showEditConfirm = false },
            title = { Text("Edit Estimate") },
            text  = { Text("Editing will require a new signature. Continue?") },
            confirmButton = {
                AppButton(onClick = { showEditConfirm = false; est?.let { onEdit(it.id) } }, label = "Continue")
            },
            dismissButton = { AppButton(onClick = { showEditConfirm = false }, label = "Cancel") }
        )
    }

    // Delete confirmation dialog
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { if (!deleting) showDeleteConfirm = false },
            title = { Text("Delete Estimate") },
            text  = { Text("Are you sure? This cannot be undone.") },
            confirmButton = {
                AppButton(enabled = !deleting, onClick = {
                        deleting = true
                        est?.let { e ->
                            vm.deleteEstimate(e.id) {
                                deleting = false
                                showDeleteConfirm = false
                                onBack()
                            }
                        }
                    }, label = if (deleting) "Deleting..." else "Delete", labelColor = AppColors.Red)
            },
            dismissButton = { AppButton(enabled = !deleting, onClick = { showDeleteConfirm = false }, label = "Cancel") }
        )
    }
}

@Composable
private fun LineItemsCard(label: String, items: List<LineItem>) {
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
                Text(formatMoney(li.total), fontWeight = FontWeight.SemiBold)
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun TotalsCard(subtotal: Double, taxTotal: Double, discountTotal: Double, total: Double) {
    CRMCard {
        SectionLabel("TOTALS")
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Subtotal"); Text(formatMoney(subtotal)) }
        if (discountTotal > 0) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Potential Savings", color = AppColors.Orange); Text("-${formatMoney(discountTotal)}", color = AppColors.Orange) }
        if (taxTotal > 0) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Tax"); Text(formatMoney(taxTotal)) }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Total", fontWeight = FontWeight.Bold); Text(formatMoney(total), fontWeight = FontWeight.Bold, color = AppColors.Blue) }
    }
}

// ─── SCREEN: Estimate Build ───────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EstimateBuildScreen(
    jobId: String, estimateId: String? = null, customerId: String? = null,
    onBack: () -> Unit, onSign: (String) -> Unit, onSend: (String) -> Unit,
    onAddFromPricebook: (String) -> Unit,
    pickerVm: PricebookPickerViewModel,
    vm: EstimateBuildViewModel = hiltViewModel()
) {
    val st     by vm.state.collectAsState()
    val picked by pickerVm.picked.collectAsState()
    // QA#149: the picker's Taxable switch starts at this estimate's tax rule
    SideEffect { pickerVm.laborTaxed = st.taxLabor ?: st.taxSettings.laborTaxable }
    // P2.24: DO NOT clear picks on mount. On the EDIT path loadExisting's async
    // recompositions delayed this mount-time clearPicked() so it fired AFTER the user
    // returned from the picker, wiping the just-added item (CREATE has no loadExisting, so
    // it worked). Stale picks are now cleared at NAVIGATION time (onAddFromPricebook in
    // Navigation.kt) instead, so a returned pick is always consumed by LaunchedEffect(picked).
    var showDiscount by remember { mutableStateOf(false) }
    var showVoice by remember { mutableStateOf(false) }
    var voiceAsk by remember { mutableStateOf<Pair<String, Double?>?>(null) }
    // A spoken discount that needs an amount waits here (shown in DISCOUNTS with "Add it") while a
    // line still has no price, so a percent is worked out on the real subtotal.
    // Every spoken discount is kept (two discounts = two rows here, added one by one).
    val pendingAsks = remember { mutableStateListOf<Pair<String, Double?>>() }
    val pendingRow: @Composable () -> Unit = {
        pendingAsks.toList().forEach { p ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Spoken: ${p.first}${p.second?.let { " " + it.toBigDecimal().stripTrailingZeros().toPlainString() + "%" } ?: ""}. Price every line, then add it.",
                    color = AppColors.Orange, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                AppButton(onClick = { voiceAsk = p; pendingAsks.remove(p) }, label = "Add it")
            }
        }
    }
    val canSpeak = com.ultimatepro.ui.common.speechAvailable()
    var showTaxPicker by remember { mutableStateOf(false) }   // QA#57
    var depositAmtText by remember { mutableStateOf("") }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val isGbb = st.presentationMode == "gbb"

    // Sync deposit amount text when loading an existing estimate
    LaunchedEffect(st.depositAmount) {
        if (st.depositAmount > 0 && depositAmtText.isBlank())
            depositAmtText = "%.2f".format(st.depositAmount)
    }

    LaunchedEffect(jobId, customerId) {
        if (jobId.isNotBlank()) vm.loadJob(jobId)
        else if (!customerId.isNullOrBlank()) vm.loadCustomer(customerId)
        if (estimateId != null) vm.loadExisting(estimateId)
        else vm.loadTaxDefault(jobId, customerId)
    }
    LaunchedEffect(picked) {
        if (picked.isNotEmpty()) {
            if (isGbb) vm.addFromPricebookToTier(st.selectedGbbTab, picked.values)
            else vm.addFromPricebook(picked.values)
            pickerVm.clearPicked()
        }
    }
    LaunchedEffect(st.error) { st.error?.let { snack.showSnackbar(it); vm.clearError() } }

    // David's 81f: warn before leaving with unsaved changes (Back or the top arrow).
    val contentKey = listOf(st.lineItems, st.tiers, st.notes, st.terms, st.depositAmount)
    var baseline by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(st.loading) { if (!st.loading && baseline == null) baseline = contentKey }
    var justSaved by remember { mutableStateOf(false) }
    val dirty = baseline != null && contentKey != baseline && !justSaved
    var askLeave by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = dirty) { askLeave = true }
    if (askLeave) AlertDialog(
        onDismissRequest = { askLeave = false },
        title = { Text("Leave without saving?") },
        text = { Text("You have changes that are not saved.") },
        confirmButton = { AppButton(onClick = { askLeave = false; onBack() }, label = "Leave", labelColor = AppColors.Red) },
        dismissButton = { AppButton(onClick = { askLeave = false }, label = "Stay") },
    )

    Scaffold(snackbarHost = { SnackbarHost(snack) },
        topBar = {
            Column {
            TopAppBar(title = { Text(if (estimateId == null) "Create Estimate" else "Edit Estimate", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = { if (dirty) askLeave = true else onBack() }) { Icon(Icons.Default.ArrowBack, null) } },
                actions = { if (st.saving) CircularProgressIndicator(Modifier.size(20.dp).padding(end = 8.dp), strokeWidth = 2.dp) })
            ShineHairline()
            }
        },
        bottomBar = {
            val hasItems = if (isGbb) st.tiers.any { it.lineItems.isNotEmpty() } else st.lineItems.isNotEmpty()
            Surface(tonalElevation = 8.dp) {
                // Two rows so "Get Signature" / "Send for Sig" are never cut off on a phone (were "Get" / "Send").
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton(onClick = { vm.save(jobId, estimateId) { onSign(it) } }, label = "Get Signature", modifier = Modifier.weight(1f), enabled = hasItems && !st.saving, leadingIcon = Icons.Default.Draw)
                        AppButton(onClick = { vm.save(jobId, estimateId) { onSend(it) } }, label = "Send for Sig", modifier = Modifier.weight(1f), enabled = hasItems && !st.saving, leadingIcon = Icons.Default.Draw)
                    }
                    AppButton(onClick = { vm.save(jobId, estimateId) { justSaved = true; com.ultimatepro.ui.common.SaveToasts.show(true, "Estimate"); scope.launch { delay(700); onBack() } } }, label = "Save", modifier = Modifier.fillMaxWidth(), enabled = !st.saving)
                }
            }
        }
    ) { padding ->
        if (st.loading) { LoadingView(); return@Scaffold }
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            // Customer info
            st.job?.let { job ->
                CRMCard {
                    SectionLabel("CUSTOMER")
                    InfoRow(Icons.Default.Person, "Name", job.customerName)
                    job.cust_phone?.let { InfoRow(Icons.Default.Phone, "Phone", it) }
                    job.custFullAddress.takeIf { it.isNotBlank() }?.let { InfoRow(Icons.Default.LocationOn, "Address", it) }
                    job.techName?.let { InfoRow(Icons.Default.Engineering, "Technician", it) }
                }
            }
            // Presentation mode toggle
            CRMCard {
                SectionLabel("PRESENTATION MODE")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !isGbb, onClick = { vm.setPresentationMode("standard") },
                        label = { Text("Standard") }, modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = isGbb, onClick = { vm.setPresentationMode("gbb") },
                        label = { Text("Good / Better / Best") }, modifier = Modifier.weight(1f)
                    )
                }
                if (isGbb) {
                    Spacer(Modifier.height(4.dp))
                    Text("Build separate line items per tier. Customer selects one before signing.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            if (isGbb) {
                // GBB tier tab row
                val tierLabels = st.tiers.map { it.label.ifBlank { "Tier ${st.tiers.indexOf(it) + 1}" } }
                ScrollableTabRow(selectedTabIndex = st.selectedGbbTab, edgePadding = 16.dp) {
                    tierLabels.forEachIndexed { idx, label ->
                        Tab(
                            selected = st.selectedGbbTab == idx,
                            onClick = { vm.setGbbTab(idx) },
                            text = { Text(label, fontWeight = FontWeight.SemiBold) }
                        )
                    }
                    if (st.tiers.size < MAX_TIERS) {
                        Tab(
                            selected = false,
                            onClick = { vm.addTier() },
                            text = { Text("+ Add Option", color = AppColors.Blue, fontWeight = FontWeight.SemiBold) }
                        )
                    }
                }
                val tier = st.tiers[st.selectedGbbTab]
                val tIdx = st.selectedGbbTab
                var showRemoveTierConfirm by remember { mutableStateOf(false) }
                // Tier label and description
                CRMCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionLabel("TIER NAME & DESCRIPTION")
                        Row {
                            if (st.tiers.size < MAX_TIERS) {
                                IconButton(
                                    onClick = { vm.duplicateTier(tIdx) },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(Icons.Default.ContentCopy, "Duplicate this option",
                                        Modifier.size(18.dp), tint = AppColors.Blue)
                                }
                            }
                            if (st.tiers.size > MIN_TIERS) {
                                IconButton(
                                    onClick = { showRemoveTierConfirm = true },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(Icons.Default.Delete, "Remove this option",
                                        Modifier.size(18.dp), tint = AppColors.Red)
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = tier.label, onValueChange = { vm.updateTierLabel(tIdx, it) },
                        label = { Text("Tier Name (e.g. Good, Better, Best)") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = tier.description, onValueChange = { vm.updateTierDescription(tIdx, it) },
                        label = { Text("Description (optional)") },
                        minLines = 2, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)
                    )
                }
                if (showRemoveTierConfirm) {
                    AlertDialog(
                        onDismissRequest = { showRemoveTierConfirm = false },
                        title = { Text("Remove this option?") },
                        text = { Text("\"${tier.label.ifBlank { "Tier ${tIdx + 1}" }}\" and all its line items will be removed. You can undo by tapping Cancel before saving.") },
                        confirmButton = {
                            AppButton(onClick = {
                                vm.removeTier(tIdx)
                                showRemoveTierConfirm = false
                            }, label = "Remove", labelColor = AppColors.Red)
                        },
                        dismissButton = {
                            AppButton(onClick = { showRemoveTierConfirm = false }, label = "Cancel")
                        }
                    )
                }
                val tierServices  = tier.lineItems.filter { it.item_type in listOf("service","labor") }
                val tierMaterials = tier.lineItems.filter { it.item_type == "material" }
                val tierDiscounts = tier.lineItems.filter { it.item_type == "discount" }
                if (canSpeak) AppButton(onClick = { showVoice = true }, label = "Speak items", leadingIcon = Icons.Default.Mic, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
                LineItemSection("LABOR", tierServices,   // P2.22: Services→Labor
                    onAdd = { onAddFromPricebook("labor") },
                    onRemove = { vm.removeTierLineItem(tIdx, it) },
                    onUpdate = { vm.updateTierLineItem(tIdx, it) },
                    onAddBlank = { vm.addTierLineItem(tIdx, EditableLineItem(item_type = "labor")) },
                    onMove = { id, up -> vm.moveTierLineItem(tIdx, id, up) })
                LineItemSection("MATERIALS", tierMaterials,
                    onAdd = { onAddFromPricebook("material") },
                    onRemove = { vm.removeTierLineItem(tIdx, it) },
                    onUpdate = { vm.updateTierLineItem(tIdx, it) },
                    onAddBlank = { vm.addTierLineItem(tIdx, EditableLineItem(item_type = "material")) },
                    onMove = { id, up -> vm.moveTierLineItem(tIdx, id, up) })
                CRMCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        SectionLabel("DISCOUNTS")
                        AppButton(onClick = { showDiscount = true }, label = "Add Discount")
                    }
                    pendingRow()
                    tierDiscounts.forEach { li ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column(Modifier.weight(1f)) { Text(li.name, fontWeight = FontWeight.Medium); Text("-${formatMoney(li.quantity * li.unit_price)}", color = AppColors.Orange) }
                            IconButton(onClick = { vm.removeTierLineItem(tIdx, li.id) }, Modifier.size(32.dp)) { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) }
                        }
                    }
                }
                // Tier total summary
                CRMCard {
                    SectionLabel("TIER TOTAL")
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Subtotal"); Text(formatMoney(tier.subtotal)) }
                    if (tier.discountTotal > 0) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Discounts", color = AppColors.Orange); Text("-${formatMoney(tier.discountTotal)}", color = AppColors.Orange) }
                    if (tier.taxTotal > 0) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Tax"); Text(formatMoney(tier.taxTotal)) }
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${tier.label.ifBlank { "Tier" }} Total", fontWeight = FontWeight.Bold)
                        Text(formatMoney(tier.total), fontWeight = FontWeight.Bold, color = AppColors.Blue, style = MaterialTheme.typography.titleMedium)
                    }
                }
            } else {
                // Standard mode
                if (canSpeak) AppButton(onClick = { showVoice = true }, label = "Speak items", leadingIcon = Icons.Default.Mic, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
                // Services
                LineItemSection("LABOR", vm.services, onAdd = { onAddFromPricebook("labor") }, onRemove = { vm.removeLineItem(it) }, onUpdate = { vm.updateLineItem(it) },
                    onAddBlank = { vm.addLineItem(EditableLineItem(item_type = "labor")) }, onMove = { id, up -> vm.moveLineItem(id, up) })  // P2.22: Services→Labor
                // Materials
                LineItemSection("MATERIALS", vm.materials, onAdd = { onAddFromPricebook("material") }, onRemove = { vm.removeLineItem(it) }, onUpdate = { vm.updateLineItem(it) },
                    onAddBlank = { vm.addLineItem(EditableLineItem(item_type = "material")) }, onMove = { id, up -> vm.moveLineItem(id, up) })
                // Discounts
                CRMCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) { SectionLabel("DISCOUNTS"); AppButton(onClick = { showDiscount = true }, label = "Add Discount") }
                    pendingRow()
                    vm.discounts.forEach { li -> Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) { Column(Modifier.weight(1f)) { Text(li.name, fontWeight = FontWeight.Medium); Text("-${formatMoney(li.quantity * li.unit_price)}", color = AppColors.Orange) }; IconButton(onClick = { vm.removeLineItem(li.id) }, Modifier.size(32.dp)) { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) } } }
                }
            } // end if/else isGbb

            // Notes & Terms
            CRMCard { SectionLabel("NOTES"); OutlinedTextField(st.notes, { vm.setNotes(it) }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) }
            CRMCard { SectionLabel("TERMS"); OutlinedTextField(st.terms, { vm.setTerms(it) }, label = { Text("Terms & Conditions") }, minLines = 3, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) }
            // QA#57: Add tax (company rules), same as web.
            // David 2026-12-19: a tech who charges through the company sees no tax card; the company's tax applies.
            val canTax by vm.canTax.collectAsState()
            if (canTax) CRMCard {
                SectionLabel("TAX")
                val labor = st.taxLabor ?: st.taxSettings.laborTaxable
                // name by rate only for estimates taxed before areas (taxLabor null); a one-off rate has no area name
                val rateName = st.taxAreaName ?: if (st.taxLabor == null) st.taxSettings.rates.firstOrNull { it.rate == st.appliedTax }?.name else null
                Text(if (st.appliedTax == null) "No tax on this estimate"
                     else "${rateName?.let { "$it " } ?: ""}${com.ultimatepro.ui.settings.fmtRate(st.appliedTax ?: 0.0)}% on materials${if (labor) " and labor" else ""}",
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (st.appliedTax != null) AppButton(onClick = { vm.removeTax() }, label = "Remove", modifier = Modifier.weight(1f))
                    if (st.appliedTax == null) AppButton(onClick = { vm.addTax() }, label = "Add tax", loading = st.taxBusy, modifier = Modifier.weight(1f))
                    else AppButton(onClick = { showTaxPicker = true }, label = "Change", modifier = Modifier.weight(1f))
                }
            }
            if (showTaxPicker) AlertDialog(
                onDismissRequest = { showTaxPicker = false },
                title = { Text("Change tax area") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (st.taxSettings.rates.isEmpty()) Text("No tax areas set up yet. Add them in Settings, Tax Rules.")
                        st.taxSettings.rates.forEach { r ->
                            AppButton(onClick = { vm.setTaxArea(r.name, r.rate, r.laborTaxable); showTaxPicker = false },
                                label = "${r.name}${if (r.id == st.taxSettings.defaultRateId) " (default)" else ""}  ${com.ultimatepro.ui.settings.fmtRate(r.rate)}%",
                                modifier = Modifier.fillMaxWidth())
                        }
                        if (st.taxSettings.rates.isNotEmpty()) Text("Materials are always taxed. Each area sets whether labor is taxed (Settings, Tax Rules).",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                confirmButton = { AppButton(onClick = { showTaxPicker = false }, label = "Close") },
            )
            // David's 77: the job's city is in no tax area
            st.taxLookupCity?.let { city ->
                var rateText by remember(city) { mutableStateOf("") }
                AlertDialog(
                    onDismissRequest = { vm.dismissTaxLookup() },
                    title = { Text("Set tax rate") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (city.isBlank()) "This job has no city, so no tax area matches."
                                 else "${city}${st.taxLookupState?.takeIf { it.isNotBlank() }?.let { ", $it" } ?: ""} is outside your tax areas.")
                            if (city.isNotBlank()) {
                                OutlinedTextField(rateText, { rateText = it }, label = { Text("Tax rate for this city (%)") }, singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                                Text("It applies to this job and is added to Settings, Tax Rules.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    },
                    confirmButton = { if (city.isNotBlank()) AppButton(onClick = { rateText.toDoubleOrNull()?.let { vm.setRateForCity(it) } },
                        label = "Set tax rate", enabled = rateText.toDoubleOrNull()?.let { it in 0.0..100.0 } == true, loading = st.taxBusy)
                        else Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            // no city: pick an existing area, or a rate for this estimate only
                            st.taxSettings.rates.forEach { r -> AppButton(onClick = { vm.setTaxArea(r.name, r.rate, r.laborTaxable); vm.dismissTaxLookup() },
                                label = "${r.name}  ${com.ultimatepro.ui.settings.fmtRate(r.rate)}%", modifier = Modifier.fillMaxWidth()) }
                            OutlinedTextField(rateText, { rateText = it }, label = { Text("Or a rate for this estimate only (%)") }, singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                            AppButton(onClick = { rateText.toDoubleOrNull()?.let { vm.setTaxArea(null, it, st.taxSettings.laborTaxable); vm.dismissTaxLookup() } },
                                label = "Use this rate", enabled = rateText.toDoubleOrNull()?.let { it in 0.0..100.0 } == true, modifier = Modifier.fillMaxWidth())
                        } },
                    dismissButton = { AppButton(onClick = { vm.dismissTaxLookup() }, label = "Cancel") },
                )
            }
            // Totals (standard mode only)
            if (!isGbb) {
                CRMCard {
                    SectionLabel("SUMMARY")
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Subtotal"); Text(formatMoney(vm.subtotal)) }
                    if (vm.discountTotal > 0) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Potential Savings", color = AppColors.Orange); Text("-${formatMoney(vm.discountTotal)}", color = AppColors.Orange) }
                    if (vm.taxTotal > 0) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text(if (st.taxAreaName != null && st.appliedTax != null) "Tax, ${st.taxAreaName} ${com.ultimatepro.ui.settings.fmtRate(st.appliedTax ?: 0.0)}%" else "Tax" + (st.appliedTax?.let { " (${com.ultimatepro.ui.settings.fmtRate(it)}%)" } ?: "")); Text(formatMoney(vm.taxTotal)) }
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Grand Total", fontWeight = FontWeight.Bold); Text(formatMoney(vm.grandTotal), fontWeight = FontWeight.Bold, color = AppColors.Blue, style = MaterialTheme.typography.titleMedium) }
                }
            }
            // Deposit
            CRMCard {
                SectionLabel("DEPOSIT")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Require Deposit", Modifier.weight(1f))
                    AppSwitch(checked = st.depositRequired, onCheckedChange = { vm.setDepositRequired(it) })
                }
                if (st.depositRequired) {
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = st.depositType == "fixed",
                            onClick = { vm.setDepositType("fixed") },
                            label = { Text("Fixed \$") },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = st.depositType == "percentage",
                            onClick = { vm.setDepositType("percentage") },
                            label = { Text("Percentage %") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = depositAmtText,
                        onValueChange = { depositAmtText = it; vm.setDepositAmount(it.toDoubleOrNull() ?: 0.0) },
                        label = { Text(if (st.depositType == "fixed") "Deposit Amount" else "Deposit Percentage") },
                        prefix = if (st.depositType == "fixed") { { Text("$") } } else null,
                        suffix = if (st.depositType == "percentage") { { Text("%") } } else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )
                    // David's 103d: a % deposit stays a percent; its dollars follow the total, live.
                    if (st.depositType == "percentage") Text("${pctText(st.depositAmount)}% of ${formatMoney(vm.grandTotal)} = ${formatMoney(vm.grandTotal * st.depositAmount / 100.0)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (showDiscount || voiceAsk != null) {
        val discSubtotal = if (isGbb) st.tiers.getOrNull(st.selectedGbbTab)?.subtotal ?: 0.0 else vm.subtotal
        val ask = voiceAsk
        DiscountDialog(subtotal = discSubtotal, initialName = ask?.first ?: "", initialPercent = ask?.second,
            onDismiss = { showDiscount = false; voiceAsk = null }, onAdd = { li ->
            if (isGbb) vm.addTierLineItem(st.selectedGbbTab, li) else vm.addLineItem(li)
            showDiscount = false; voiceAsk = null
        })
    }
    if (showVoice) com.ultimatepro.ui.common.VoiceLinesDialog(docType = "estimate", onDismiss = { showVoice = false }, onDraft = { d ->
        showVoice = false
        val asks = vm.applyVoice(d)
        val s2 = vm.state.value
        val active = if (s2.presentationMode == "gbb") s2.tiers.getOrNull(s2.selectedGbbTab)?.lineItems.orEmpty() else s2.lineItems
        // All priced: the first opens the Add Discount dialog now, the rest wait with "Add it".
        if (asks.isNotEmpty()) {
            if (active.any { it.check && it.unit_price == 0.0 }) pendingAsks.addAll(asks)
            else { voiceAsk = asks.first(); pendingAsks.addAll(asks.drop(1)) }
        }
    })
}

// Detail-screen tier line item row. Mirrors web TierCard fidelity:
// thumbnail (left), name + description + SKU + qty x unit_price (middle),
// line total (right). Read-only. The build/edit screen uses
// EditableLineItemRow with QtyStepperRow + edit fields and is unrelated.
@Composable
private fun TierDetailItemRow(li: LineItem, isDiscount: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top
    ) {
        if (!li.image_url.isNullOrBlank()) {
            AsyncImage(
                model = li.image_url,
                contentDescription = null,
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)),
                contentScale = ContentScale.Crop
            )
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(li.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            li.description?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            li.sku?.takeIf { it.isNotBlank() }?.let {
                Text("SKU: $it", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(
                "${formatQty(li.quantity)} × ${formatMoney(li.unit_price)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        // Prefer the persisted total when present; fall back to qty x price.
        val displayTotal = if (li.total > 0.0) li.total else li.quantity * li.unit_price
        Text(
            (if (isDiscount) "-" else "") + formatMoney(displayTotal),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (isDiscount) AppColors.Orange else androidx.compose.ui.graphics.Color.Unspecified
        )
    }
}

@Composable
private fun LineItemSection(
    label: String, items: List<EditableLineItem>, onAdd: () -> Unit, onRemove: (String) -> Unit, onUpdate: (EditableLineItem) -> Unit,
    onAddBlank: () -> Unit = {}, onMove: (String, Boolean) -> Unit = { _, _ -> }
) {
    CRMCard {
        SectionLabel(label)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            // QA#149 (David 2026-12-16): quick blank row for an item that is not in the price book (web + Add).
            AppButton(onClick = onAddBlank, label = "Add", leadingIcon = Icons.Default.Add, ghost = true)
            AppButton(onClick = onAdd, label = "Add from Price Book", leadingIcon = Icons.Default.Add)
        }
        if (items.isEmpty()) Text("No items added", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
        items.forEachIndexed { i, li ->
            // keyed by line id so a moved line keeps its own edit state
            key(li.id) { EditableLineItemRow(li, i == 0, i == items.lastIndex, onRemove, onUpdate, onMove) }
            HorizontalDivider()
        }
        if (items.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) { Text("Subtotal", fontWeight = FontWeight.SemiBold); Text(formatMoney(items.sumOf { it.total }), fontWeight = FontWeight.SemiBold) }
    }
}

@Composable
private fun EditableLineItemRow(
    li: EditableLineItem, isFirst: Boolean, isLast: Boolean,
    onRemove: (String) -> Unit, onUpdate: (EditableLineItem) -> Unit, onMove: (String, Boolean) -> Unit
) {
    // A new blank row opens ready to type.
    var editing   by remember { mutableStateOf(li.name.isBlank()) }
    var priceText by remember(li.id) { mutableStateOf(if (li.name.isBlank() && li.unit_price == 0.0) "" else "%.2f".format(li.unit_price)) }
    var qtyInt    by remember(li.id) { mutableIntStateOf(li.quantity.toInt().coerceAtLeast(1)) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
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
                    Text(li.name.ifBlank { "New item" }, fontWeight = FontWeight.Medium, maxLines = 1,
                        color = if (li.name.isBlank()) muted else androidx.compose.ui.graphics.Color.Unspecified,
                        modifier = Modifier.weight(1f, fill = false))
                    if (li.check) { Spacer(Modifier.width(6.dp)); com.ultimatepro.ui.common.CheckThisChip() }
                    if (li.price_overridden) { Spacer(Modifier.width(4.dp)); Icon(Icons.Default.Warning, null, tint = AppColors.Orange, modifier = Modifier.size(12.dp)) }
                }
                if (!editing) {
                    // QA#149 (David 2026-12-16): show the description and SKU on each line.
                    li.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = muted) }
                    li.sku?.takeIf { it.isNotBlank() }?.let { Text("SKU: $it", style = MaterialTheme.typography.labelSmall, color = muted) }
                    Text("${formatQty(li.quantity)} × ${formatMoney(li.unit_price)}", style = MaterialTheme.typography.bodySmall, color = muted)
                }
            }
            Text(formatMoney(li.total), fontWeight = FontWeight.SemiBold)
            // QA#149: move the line up or down within its section (web ▲▼).
            Column {
                IconButton(onClick = { onMove(li.id, true) }, enabled = !isFirst, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.KeyboardArrowUp, "Move up", Modifier.size(18.dp), tint = if (isFirst) muted.copy(alpha = 0.3f) else muted)
                }
                IconButton(onClick = { onMove(li.id, false) }, enabled = !isLast, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Default.KeyboardArrowDown, "Move down", Modifier.size(18.dp), tint = if (isLast) muted.copy(alpha = 0.3f) else muted)
                }
            }
            IconButton(onClick = {
                if (editing) {
                    val p = priceText.toDoubleOrNull() ?: li.unit_price
                    onUpdate(li.copy(unit_price = p, quantity = qtyInt.toDouble(), price_overridden = (li.pricebook_id != null && p != li.unit_price) || li.price_overridden))
                }
                editing = !editing
            }, modifier = Modifier.size(32.dp)) { Icon(if (editing) Icons.Default.Check else Icons.Default.Edit, if (editing) "Done" else "Edit", Modifier.size(16.dp), tint = if (editing) AppColors.Green else muted) }
            IconButton(onClick = { onRemove(li.id) }, modifier = Modifier.size(32.dp)) { Icon(Icons.Default.Close, "Remove", Modifier.size(16.dp), tint = AppColors.Red) }
        }
        if (editing) {
            // QA#149 (David 2026-12-16): edit in place: name, description, quantity and price.
            Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(li.name, { v -> onUpdate(li.copy(name = v)) }, label = { Text("Item name") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))
                OutlinedTextField(li.description ?: "", { v -> onUpdate(li.copy(description = v.ifBlank { null })) }, label = { Text("Description") },
                    maxLines = 4, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))
                li.sku?.takeIf { it.isNotBlank() }?.let { Text("SKU: $it", style = MaterialTheme.typography.labelSmall, color = muted) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    QtyStepperRow(qty = qtyInt,
                        onDecrement = { qtyInt = (qtyInt - 1).coerceAtLeast(1); onUpdate(li.copy(quantity = qtyInt.toDouble())) },
                        onIncrement = { qtyInt++; onUpdate(li.copy(quantity = qtyInt.toDouble())) }, minQty = 1)
                    // Same rule as web: a typed price counts at once (no need to tap the check
                    // first) and clears "Check this", so Save is never blocked by a priced line.
                    OutlinedTextField(priceText, { v -> priceText = v; v.toDoubleOrNull()?.let { p -> onUpdate(li.copy(unit_price = p, price_overridden = li.pricebook_id != null || li.price_overridden, check = false)) } }, label = { Text("Price") }, prefix = { Text("$") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.width(120.dp), shape = RoundedCornerShape(8.dp))
                }
            }
        }
    }
}

@Composable
internal fun DiscountDialog(subtotal: Double, onDismiss: () -> Unit, onAdd: (EditableLineItem) -> Unit,
                            initialName: String = "", initialPercent: Double? = null) {
    // initialName / initialPercent: a spoken discount (voice to estimate) that still needs an amount.
    var name      by remember { mutableStateOf(initialName) }
    var amount    by remember { mutableStateOf(initialPercent?.toBigDecimal()?.stripTrailingZeros()?.toPlainString() ?: "") }
    var isPercent by remember { mutableStateOf(initialPercent != null) }

    val dollarAmount = if (isPercent) {
        amount.toDoubleOrNull()?.let { pct -> subtotal * pct / 100.0 }
    } else {
        amount.toDoubleOrNull()
    }

    AlertDialog(onDismissRequest = onDismiss, title = { Text("Add Discount") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Type toggle
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !isPercent, onClick = { isPercent = false; amount = "" },
                    label = { Text("Fixed \$") }, modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = isPercent, onClick = { isPercent = true; amount = "" },
                    label = { Text("Percentage %") }, modifier = Modifier.weight(1f)
                )
            }
            OutlinedTextField(name, { name = it }, label = { Text("Description") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
            OutlinedTextField(
                value = amount, onValueChange = { amount = it },
                label = { Text(if (isPercent) "Percentage" else "Amount") },
                prefix = if (!isPercent) { { Text("$") } } else null,
                suffix = if (isPercent)  { { Text("%") } } else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)
            )
            if (isPercent && dollarAmount != null && dollarAmount > 0) {
                Text("= -\$${String.format("%.2f", dollarAmount)} discount",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }, confirmButton = {
        AppButton(onClick = {
                val v = dollarAmount ?: return@AppButton
                val label = if (isPercent) {
                    // QA#4: trimEnd('0') on "10" gave "1" (10% showed as 1% to the customer).
                    // Strip only zeros after a decimal point: 10 → 10, 12.50 → 12.5.
                    val pctText = amount.trim().toBigDecimalOrNull()?.stripTrailingZeros()?.toPlainString() ?: amount.trim()
                    "${name.ifBlank { "Discount" }} ($pctText%)"
                } else {
                    name.ifBlank { "Discount" }
                }
                onAdd(EditableLineItem(name = label, quantity = 1.0, unit_price = v, item_type = "discount",
                    discount_percent = if (isPercent) amount.trim().toDoubleOrNull() else 0.0))
            }, enabled = dollarAmount != null && dollarAmount > 0, label = "Add")
    }, dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") })
}

// ─── SCREEN: Present Tiers (GBB in-person) ───────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PresentTiersScreen(
    estimateId: String,
    onBack: () -> Unit,
    onTierSelected: (tierId: String, estimateId: String) -> Unit,
    vm: EstimateViewModel = hiltViewModel()
) {
    val est by vm.selected.collectAsState()
    val msg by vm.message.collectAsState()
    val snack = remember { SnackbarHostState() }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var selecting by remember { mutableStateOf(false) }

    LaunchedEffect(estimateId) { vm.loadEst(estimateId) }
    LaunchedEffect(est) { est?.selectedTierId?.let { if (it.isNotBlank()) selectedId = it } }
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.clearMsg() } }

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = {
        Column {
        TopAppBar(
            title = { Text("Choose Your Option", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } }
        )
        ShineHairline()
        }
    }, bottomBar = {
        Surface(tonalElevation = 8.dp) {
            AppButton(
                onClick = {
                    val tid = selectedId ?: return@AppButton
                    selecting = true
                    vm.selectTierAndSign(estimateId, tid) { onTierSelected(tid, estimateId) }
                },
                label = "Confirm Selection & Sign",
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp).height(52.dp),
                enabled = selectedId != null && !selecting,
                loading = selecting,
                leadingIcon = Icons.Default.Check
            )
        }
    }) { padding ->
        est?.let { e ->
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Text("Show the customer their pricing options. They tap to select the one they prefer.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(e.tiers.orEmpty(), key = { it.id }) { tier ->
                    val isSelected = tier.id == selectedId
                    Card(
                        onClick = { selectedId = tier.id },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        border = if (isSelected) androidx.compose.foundation.BorderStroke(2.dp, AppColors.Blue) else null,
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected)
                                AppColors.Blue.copy(alpha = 0.1f)
                            else MaterialTheme.colorScheme.surface
                        )
                    ) {
                        Column(Modifier.padding(18.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(tier.tierLabel, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                if (isSelected) {
                                    Icon(Icons.Default.CheckCircle, null, tint = AppColors.Blue, modifier = Modifier.size(24.dp))
                                } else {
                                    Box(Modifier.size(24.dp).border(2.dp, MaterialTheme.colorScheme.outline, CircleShape))
                                }
                            }
                            tier.description?.takeIf { it.isNotBlank() }?.let {
                                Spacer(Modifier.height(6.dp))
                                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.height(12.dp))
                            val svcs = tier.lineItems.filter { it.item_type in listOf("service","labor") }
                            val mats = tier.lineItems.filter { it.item_type == "material" }
                            val all  = svcs + mats
                            all.forEach { li ->
                                // P2.17 PART 1 — show item image + description + SKU on the
                                // in-person present screen (reuse the detail GBB row), not just name+price.
                                TierDetailItemRow(li)
                                HorizontalDivider()
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Total", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                Text(formatMoney(tier.total), fontWeight = FontWeight.Bold, color = AppColors.Blue, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        } ?: LoadingView()
    }
}

// ─── SCREEN: Estimate Signature ───────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EstimateSignScreen(
    estimateId: String, onBack: () -> Unit, onSigned: (jobId: String?, needsDeposit: Boolean) -> Unit,
    vm: EstimateViewModel = hiltViewModel()
) {
    val est    by vm.selected.collectAsState()
    val msg    by vm.message.collectAsState()
    val snack  = remember { SnackbarHostState() }
    var agreed by remember { mutableStateOf(false) }
    var signing by remember { mutableStateOf(false) }
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var currentStroke = remember { mutableStateListOf<Offset>() }
    var pendingSignedJobId by remember { mutableStateOf<String?>(null) }
    var pendingNeedsDeposit by remember { mutableStateOf(false) }
    var showAddToInvoiceDialog by remember { mutableStateOf(false) }
    var showKeepReplaceDialog by remember { mutableStateOf(false) }
    var pendingChoice by remember { mutableStateOf<Map<String, Any?>?>(null) }

    LaunchedEffect(estimateId) { vm.loadEst(estimateId) }
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.clearMsg() } }

    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = {
        Column {
        TopAppBar(title = { Text("Customer Signature", fontWeight = FontWeight.Bold) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } })
        ShineHairline()
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            // Summary
            est?.let { e ->
                Card(shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(e.estimate_number, fontWeight = FontWeight.Bold, color = AppColors.Blue)
                        Text(e.customerName)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text("Total", fontWeight = FontWeight.SemiBold); Text(formatMoney(e.total), fontWeight = FontWeight.Bold, color = AppColors.Blue) }
                    }
                }
                if (!e.terms.isNullOrBlank()) {
                    Card(shape = RoundedCornerShape(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.padding(16.dp)) { Text("Terms & Conditions", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium); Spacer(Modifier.height(6.dp)); Text(e.terms, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = agreed, onCheckedChange = { agreed = it }); Text("I agree to the terms above") }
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
                vm.sign(estimateId, b64, est?.customerName) { jobId, needsDeposit ->
                    signing = false
                    pendingSignedJobId = jobId
                    pendingNeedsDeposit = needsDeposit
                    showAddToInvoiceDialog = true
                }
            }, label = "Confirm & Sign", modifier = Modifier.fillMaxWidth().height(52.dp), enabled = agreed && strokes.isNotEmpty() && !signing, loading = signing, leadingIcon = Icons.Default.Check)
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showAddToInvoiceDialog) {
        AlertDialog(
            onDismissRequest = { showAddToInvoiceDialog = false; onSigned(pendingSignedJobId, pendingNeedsDeposit) },
            title = { Text("Add to Invoice?") },
            text = { Text("Signature captured! Would you like to convert this estimate to an invoice now?") },
            confirmButton = {
                AppButton(onClick = {
                    showAddToInvoiceDialog = false
                    val jobId = pendingSignedJobId
                    if (jobId != null) {
                        vm.convertChecked(estimateId, { o -> pendingChoice = o; showKeepReplaceDialog = true }) { onSigned(pendingSignedJobId, pendingNeedsDeposit) }
                    } else {
                        vm.convert(estimateId) { onSigned(pendingSignedJobId, pendingNeedsDeposit) }
                    }
                }, label = "Yes")
            },
            dismissButton = {
                AppButton(onClick = { showAddToInvoiceDialog = false; onSigned(pendingSignedJobId, pendingNeedsDeposit) }, label = "No")
            }
        )
    }

    if (showKeepReplaceDialog) pendingChoice?.let { o ->
        ConvertChoiceDialog(o, onCancel = { showKeepReplaceDialog = false; onSigned(pendingSignedJobId, pendingNeedsDeposit) },
            onPick = { mode, invId -> showKeepReplaceDialog = false; vm.convertMode(estimateId, mode, invId) { onSigned(pendingSignedJobId, pendingNeedsDeposit) } })
    }
}

/** David's 75: the job already has an unpaid invoice. Same text and choices as web.
 *  David's 103: an estimate edited after it went onto an invoice gets that invoice back (own_invoice):
 *  Replace only (swaps just its old lines), since Keep & Add would bill the same items twice. */
@Composable
private fun ConvertChoiceDialog(o: Map<String, Any?>, onCancel: () -> Unit, onPick: (mode: String, invoiceId: String) -> Unit) {
    val inv = o["open_invoice"] as? Map<*, *> ?: return
    val invId = inv["id"].toString()
    val canReplace = o["can_replace"] == true
    val own = o["own_invoice"] == true
    val canKeepAdd = o["can_keep_add"] != false
    val closed = inv["status"]?.toString() in listOf("void", "cancelled")
    val paidInFull = o["paid_in_full"] == true
    val alreadyPaid = (inv["amount_paid"] as? Number)?.toDouble() ?: inv["amount_paid"]?.toString()?.toDoubleOrNull() ?: 0.0
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (own) "This estimate is already an invoice" else "This job already has an unpaid invoice") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val n = (inv["items"] as? Number)?.toInt() ?: 0
            if (own) {
                Text("${inv["invoice_number"] ?: "The invoice"} still has this estimate's old items.")
                Text("Replace swaps them for the edited items. Anything else on the invoice stays. Keep & Add isn't offered here: it would bill the same items twice.", style = MaterialTheme.typography.bodySmall)
                // David's Q3: a deposit or partial payment stays; the balance is worked out again.
                if (canReplace && alreadyPaid > 0) Text("${formatMoney(alreadyPaid)} already paid stays on the invoice. The balance is worked out again. If the payments come to more than the new total, the invoice shows a customer credit to refund.", style = MaterialTheme.typography.bodySmall)
            } else {
                Text("${inv["invoice_number"] ?: "The invoice"} has $n item${if (n == 1) "" else "s"} and is not paid yet.")
                Text("Keep & Add adds this estimate's items to it. Replace swaps its items for this estimate's items.", style = MaterialTheme.typography.bodySmall)
            }
            if (!canReplace) Text(if (closed) "That invoice is closed, so its items can't be replaced." else if (paidInFull) "That invoice is paid in full, so its items can't be replaced. Put the extra work on a new invoice." else "Money was already collected on it, so its items can't be replaced.", style = MaterialTheme.typography.bodySmall, color = AppColors.Orange)
        } },
        confirmButton = { Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (canKeepAdd) AppButton(onClick = { onPick("keep_add", invId) }, label = "Keep & Add", labelColor = AppColors.Blue)
            AppButton(onClick = { onPick("replace", invId) }, label = "Replace", enabled = canReplace)
            AppButton(onClick = onCancel, label = "Cancel")
        } },
    )
}

// ─── SCREEN: Deposit Collection ───────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DepositCollectionScreen(
    estimateId: String,
    onBack: () -> Unit,
    onDone: (jobId: String?) -> Unit,
    vm: EstimateViewModel = hiltViewModel()
) {
    val est by vm.selected.collectAsState()
    val msg by vm.message.collectAsState()
    val depQr by vm.depositQr.collectAsState()
    val depLink by vm.depositLink.collectAsState()
    val depLoading by vm.depositLoading.collectAsState()
    val snack = remember { SnackbarHostState() }

    var method by remember { mutableStateOf("cash") }
    var collectedBy by remember { mutableStateOf("") }   // David's 90
    val pmVm: com.ultimatepro.ui.payments.PaymentMethodsViewModel = androidx.hilt.navigation.compose.hiltViewModel()
    val pmList by pmVm.methods.collectAsState()
    val depCardReady by pmVm.cardReady.collectAsState()
    var amountText by remember { mutableStateOf("") }
    var collecting by remember { mutableStateOf(false) }
    var success by remember { mutableStateOf(false) }
    var remainingBalance by remember { mutableStateOf(0.0) }
    var collectedAmount by remember { mutableStateOf(0.0) }

    LaunchedEffect(estimateId) { vm.loadEst(estimateId) }
    LaunchedEffect(est) {
        est?.let { e ->
            if (amountText.isBlank()) {
                val depositAmt = if (e.deposit_type == "percentage") e.total * e.deposit_amount / 100.0 else e.deposit_amount
                if (depositAmt > 0) amountText = "%.2f".format(depositAmt)
            }
        }
    }
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.clearMsg(); collecting = false } }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            Column {
            TopAppBar(
                title = { Text("Collect Deposit", fontWeight = FontWeight.Bold) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } }
            )
            ShineHairline()
            }
        }
    ) { padding ->
        if (success) {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Default.CheckCircle, null, tint = AppColors.Green, modifier = Modifier.size(72.dp))
                Spacer(Modifier.height(16.dp))
                Text("Deposit Collected!", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineSmall, color = AppColors.Green)
                Spacer(Modifier.height(8.dp))
                Text(formatMoney(collectedAmount) + " received", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Payment method: ${method.replaceFirstChar { it.uppercase() }}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Date: ${java.time.LocalDate.now()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (remainingBalance > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text("Remaining balance: ${formatMoney(remainingBalance)} due upon completion",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(32.dp))
                AppButton(onClick = { onDone(est?.job_id) }, label = "Done", modifier = Modifier.fillMaxWidth())
            }
        } else {
            est?.let { e ->
                val depositDollarAmt = if (e.deposit_type == "percentage")
                    e.total * e.deposit_amount / 100.0 else e.deposit_amount

                Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                    Spacer(Modifier.height(8.dp))
                    // Summary card
                    CRMCard {
                        SectionLabel("DEPOSIT SUMMARY")
                        InfoRow(Icons.Default.Description, "Estimate", e.estimate_number)
                        InfoRow(Icons.Default.Person, "Customer", e.customerName)
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Estimate Total"); Text(formatMoney(e.total), fontWeight = FontWeight.SemiBold)
                        }
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Deposit Required", fontWeight = FontWeight.Bold, color = AppColors.Orange)
                            Column(horizontalAlignment = Alignment.End) {
                                Text(formatMoney(depositDollarAmt), fontWeight = FontWeight.Bold, color = AppColors.Orange)
                                if (e.deposit_type == "percentage") Text("${e.deposit_amount.toInt()}% of total", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    // Payment method
                    CRMCard {
                        SectionLabel("PAYMENT METHOD")
                        // David's 91: the in-app card (ScanPay) + the methods the owner switched on.
                        if (!depCardReady) Text(com.ultimatepro.ui.payments.NO_CARD_TEXT, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ((if (depCardReady && pmVm.inAppCardOn()) listOf("scanpay" to "Card in the app (ScanPay)") else emptyList()) +
                            pmList.filter { it.enabled && it.key != "payment_link" }.map { it.key to it.label }).forEach { (value, label) ->
                            Row(Modifier.fillMaxWidth().clickable { method = value }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = method == value, onClick = { method = value })
                                Spacer(Modifier.width(8.dp))
                                Text(label)
                            }
                        }
                    }
                    if (method != "scanpay") CRMCard { com.ultimatepro.ui.payments.CollectedByPicker(collectedBy, method, { collectedBy = it }) }
                    // Amount
                    CRMCard {
                        SectionLabel("DEPOSIT AMOUNT")
                        OutlinedTextField(
                            value = amountText,
                            onValueChange = { amountText = it },
                            label = { Text("Amount") },
                            prefix = { Text("$") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        )
                    }
                    // Buttons
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (method == "scanpay") {
                            // P2.38: real ScanPay — QR on-screen (customer present) + send a payment link.
                            // The webhook marks the deposit collected; we poll deposit-status in the dialogs.
                            AppButton(
                                onClick = { vm.createDepositScanPayQr(estimateId) },
                                label = "Show QR to Customer",
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                enabled = !depLoading,
                                loading = depLoading,
                                leadingIcon = Icons.Default.QrCode
                            )
                            AppButton(
                                onClick = { vm.createDepositScanPayLink(estimateId, "both") },
                                label = "Send Payment Link",
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                enabled = !depLoading,
                                leadingIcon = Icons.Default.Link
                            )
                        } else {
                            AppButton(
                                onClick = {
                                    val amt = amountText.toDoubleOrNull() ?: return@AppButton
                                    if (amt <= 0) return@AppButton
                                    collecting = true
                                    vm.collectDeposit(estimateId, amt, method, collectedBy.ifBlank { null }) { remaining ->
                                        collecting = false
                                        collectedAmount = amt
                                        remainingBalance = remaining
                                        success = true
                                    }
                                },
                                label = "Collect Deposit",
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                enabled = amountText.toDoubleOrNull() != null && !collecting,
                                loading = collecting,
                                leadingIcon = Icons.Default.Payment
                            )
                        }
                        AppButton(onClick = { onDone(e.job_id) }, modifier = Modifier.fillMaxWidth(), label = "Skip for Now", labelColor = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(24.dp))
                }
            } ?: LoadingView()
        }
    }

    // P2.38: ScanPay deposit dialogs (poll deposit-status → success when paid).
    val depAmt = est?.let { if (it.deposit_type == "percentage") it.total * it.deposit_amount / 100.0 else it.deposit_amount } ?: 0.0
    val markPaid = { collectedAmount = depAmt; remainingBalance = (est?.total ?: depAmt) - depAmt; success = true; vm.clearDepositScanPay() }
    depQr?.let { qr ->
        DepositScanPayDialog("Scan to Pay Deposit", qr.qr_data_url, qr.payment_url, depAmt, estimateId, vm,
            onPaid = markPaid, onDismiss = { vm.clearDepositScanPay() })
    }
    depLink?.let { lk ->
        DepositScanPayDialog("Deposit Link Sent", null, lk.payment_url, depAmt, estimateId, vm,
            smsSent = lk.sms_sent, phoneUsed = lk.phone_used, onPaid = markPaid, onDismiss = { vm.clearDepositScanPay() })
    }
}

// P2.38: one dialog serves both the on-screen QR (qrDataUrl set) and the sent-link
// (qrDataUrl null) cases. Polls the estimate deposit-status every 3s; onPaid fires when
// the webhook has flipped deposit_collected true.
@Composable
private fun DepositScanPayDialog(
    title: String,
    qrDataUrl: String?,
    paymentUrl: String,
    amount: Double,
    estimateId: String,
    vm: EstimateViewModel,
    smsSent: Boolean = false,
    phoneUsed: String? = null,
    onPaid: () -> Unit,
    onDismiss: () -> Unit
) {
    val status by vm.depositStatus.collectAsState()
    val clipboard = LocalClipboardManager.current
    val qrBitmap = remember(qrDataUrl) {
        qrDataUrl?.let { runCatching {
            val bytes = Base64.decode(it.substringAfter("base64,"), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull() }
    }
    LaunchedEffect(estimateId) { while (true) { delay(3000); vm.pollDepositStatus(estimateId) } }
    LaunchedEffect(status) { if (status?.deposit_collected == true) onPaid() }

    Dialog(onDismissRequest = onDismiss) {
        Card(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(formatMoney(amount), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = AppColors.Green)
                if (qrBitmap != null) {
                    Image(bitmap = qrBitmap.asImageBitmap(), contentDescription = "Deposit QR", modifier = Modifier.size(240.dp).clip(RoundedCornerShape(8.dp)))
                }
                if (smsSent && phoneUsed != null) {
                    Text("Sent to $phoneUsed", style = MaterialTheme.typography.bodySmall, color = AppColors.Green)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("Waiting for payment…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AppButton(onClick = { clipboard.setText(AnnotatedString(paymentUrl)) }, label = "Copy Link", modifier = Modifier.fillMaxWidth(), leadingIcon = Icons.Default.ContentCopy)
                AppButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth(), label = "Cancel")
            }
        }
    }
}

// ─── Deposit Settings Dialog ──────────────────────────────────────────────
@Composable
private fun DepositSettingsDialog(
    estimate: Estimate,
    onDismiss: () -> Unit,
    onSave: (depositRequired: Boolean, depositAmount: Double, depositType: String) -> Unit
) {
    var depositRequired by remember { mutableStateOf(estimate.deposit_required) }
    var depositType by remember { mutableStateOf(estimate.deposit_type.ifBlank { "fixed" }) }
    var amountText by remember { mutableStateOf(if (estimate.deposit_amount > 0) "%.0f".format(estimate.deposit_amount) else "") }

    val depositDollarPreview = if (depositType == "percentage")
        amountText.toDoubleOrNull()?.let { pct -> estimate.total * pct / 100.0 } else null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Deposit Settings") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Require Deposit", fontWeight = FontWeight.Medium)
                    AppSwitch(checked = depositRequired, onCheckedChange = { depositRequired = it })
                }
                if (depositRequired) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = depositType == "fixed", onClick = { depositType = "fixed"; amountText = "" }, label = { Text("Fixed \$") }, modifier = Modifier.weight(1f))
                        FilterChip(selected = depositType == "percentage", onClick = { depositType = "percentage"; amountText = "" }, label = { Text("Percentage %") }, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(
                        value = amountText,
                        onValueChange = { amountText = it },
                        label = { Text(if (depositType == "fixed") "Amount" else "Percentage") },
                        prefix = if (depositType == "fixed") { { Text("$") } } else null,
                        suffix = if (depositType == "percentage") { { Text("%") } } else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)
                    )
                    if (depositType == "percentage" && depositDollarPreview != null && depositDollarPreview > 0) {
                        Text("= ${formatMoney(depositDollarPreview)} deposit", style = MaterialTheme.typography.bodySmall, color = AppColors.Blue)
                    }
                    Text("Customer will be prompted to pay this deposit when signing",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            AppButton(onClick = {
                    val amount = if (!depositRequired) 0.0 else amountText.toDoubleOrNull() ?: 0.0
                    onSave(depositRequired, amount, depositType)
                }, enabled = !depositRequired || amountText.toDoubleOrNull() != null, label = "Save")
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") }
    )
}

@Composable
fun SignatureCanvas(strokes: MutableList<List<Offset>>, currentStroke: MutableList<Offset>) {
    Box(Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)).background(androidx.compose.ui.graphics.Color.White).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))) {
        Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { offset -> currentStroke.clear(); currentStroke.add(offset) },
                onDrag      = { change, _ -> currentStroke.add(change.position) },
                onDragEnd   = { if (currentStroke.size > 1) { strokes.add(currentStroke.toList()) }; currentStroke.clear() }
            )
        }) {
            strokes.forEach { stroke ->
                val path = Path(); stroke.forEachIndexed { i, pt -> if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y) }
                drawPath(path, androidx.compose.ui.graphics.Color.Black, style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            if (currentStroke.size > 1) {
                val path = Path(); currentStroke.forEachIndexed { i, pt -> if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y) }
                drawPath(path, androidx.compose.ui.graphics.Color.Black, style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            drawLine(androidx.compose.ui.graphics.Color.LightGray, Offset(20f, size.height * 0.8f), Offset(size.width - 20f, size.height * 0.8f), strokeWidth = 1f)
        }
        if (strokes.isEmpty() && currentStroke.isEmpty()) Text("Sign here", color = androidx.compose.ui.graphics.Color.LightGray, modifier = Modifier.align(Alignment.Center))
        AppButton(onClick = { strokes.clear(); currentStroke.clear() }, label = "Clear", modifier = Modifier.align(Alignment.TopEnd), ghost = true, labelColor = AppColors.Red)
    }
}

// ─── SCREEN: Estimate Send ────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EstimateSendScreen(
    estimateId: String, onBack: () -> Unit, onSent: () -> Unit,
    vm: EstimateViewModel = hiltViewModel()
) {
    val est      by vm.selected.collectAsState()
    val customer by vm.customer.collectAsState()
    val msg      by vm.message.collectAsState()
    val snack    = remember { SnackbarHostState() }
    var sending  by remember { mutableStateOf(false) }
    var saveToProfile by remember { mutableStateOf(true) }

    // Contact selection state — (value, checked, isEditing, editText)
    data class ContactEntry(val value: String, var checked: Boolean = true, var editText: String = value)

    // Build contact lists from customer data.
    // Use a stable list that is populated once when data first arrives, never rebuilt
    // (rebuilding on every customer/est update would reset user checkbox choices).
    val emailEntries = remember { mutableStateListOf<ContactEntry>() }
    val phoneEntries = remember { mutableStateListOf<ContactEntry>() }

    // Populate once when est+customer load — merge without wiping existing user edits
    LaunchedEffect(customer, est) {
        val emailPrimary = est?.cust_email
        val emailExtras  = customer?.emails ?: emptyList()
        val allEmails = buildList {
            emailPrimary?.let { add(it) }
            emailExtras.filter { it != emailPrimary }.forEach { add(it) }
        }
        // Add any addresses not already in the list (preserve existing checked state)
        val existingEmailValues = emailEntries.map { it.value }.toSet()
        allEmails.filter { it !in existingEmailValues }.forEach {
            emailEntries.add(ContactEntry(it, true))
        }

        val phonePrimary = est?.cust_phone
        val phoneExtras  = customer?.phones ?: emptyList()
        val allPhones = buildList {
            phonePrimary?.let { add(it) }
            phoneExtras.filter { it != phonePrimary }.forEach { add(it) }
        }
        val existingPhoneValues = phoneEntries.map { it.value }.toSet()
        allPhones.filter { it !in existingPhoneValues }.forEach {
            phoneEntries.add(ContactEntry(it, true))
        }
    }
    var showAddEmail by remember { mutableStateOf(false) }
    var showAddPhone by remember { mutableStateOf(false) }
    var newEmail by remember { mutableStateOf("") }
    var newPhone by remember { mutableStateOf("") }

    LaunchedEffect(estimateId) { vm.loadEst(estimateId) }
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
        TopAppBar(title = { Text("Send for Signature", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } })
        ShineHairline()
        }
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Summary card
            est?.let { e ->
                Card(shape = RoundedCornerShape(12.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(e.estimate_number, fontWeight = FontWeight.Bold)
                        Text(e.customerName)
                        Text(formatMoney(e.total), fontWeight = FontWeight.Bold, color = AppColors.Blue)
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
                                if (saveToProfile) est?.customer_id?.let { cid -> vm.addContact(cid, "email", newEmail.trim()) {} }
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
                                if (saveToProfile) est?.customer_id?.let { cid -> vm.addContact(cid, "phone", newPhone.trim()) {} }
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
                    val sendEmail      = emailEntries.any { it.checked }
                    val sendSms        = phoneEntries.any { it.checked }
                    val checkedEmails  = emailEntries.filter { it.checked }.map { it.value }
                    val checkedPhones  = phoneEntries.filter  { it.checked }.map { it.value }
                    android.util.Log.d("SendEstimate", "emailEntries size=${emailEntries.size} all=${emailEntries.map { "${it.value}:checked=${it.checked}" }}")
                    android.util.Log.d("SendEstimate", "sending with emails: $checkedEmails phones: $checkedPhones")
                    vm.send(estimateId, sendSms, sendEmail, checkedEmails, checkedPhones)
                },
                label = "Send for Signature",
                modifier = Modifier.fillMaxWidth().height(52.dp),
                enabled = hasRecipient && !sending,
                loading = sending,
                leadingIcon = Icons.Default.Draw
            )
        }
    }
}


/** David's 63: an unpicked Good/Better/Best estimate shows each option's own total, never one combined total. */
fun estimateTotalText(e: Estimate): String {
    val tiers = e.tier_totals.orEmpty()
    // The server fills tier_totals only for option (GBB) estimates; staging also has presentation_mode "tiers".
    return if (e.selectedTierId == null && tiers.isNotEmpty() && (e.isGbb || e.presentationMode in listOf("tiers", "good_better_best") || tiers.size > 1))
        tiers.joinToString(" · ") { "${it.label} ${formatMoney(it.total)}" }
    else formatMoney(e.total)
}

/** David's 103d: 50.0 -> "50", 12.5 -> "12.5". */
internal fun pctText(v: Double): String = if (v % 1.0 == 0.0) v.toLong().toString() else "%.2f".format(v).trimEnd('0').trimEnd('.')
