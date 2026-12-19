package com.ultimatepro.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.AutocompletePrediction
import com.google.android.libraries.places.api.net.FindAutocompletePredictionsRequest
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.AppSwitch
import com.ultimatepro.ui.common.CRMCard
import com.ultimatepro.ui.common.ShineHairline
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

// David 2026-12-05 / 2026-12-11 (his 77): TAX AREAS. Each area = name + the cities it covers
// (Google city suggestions) + rate + its own Tax labor switch (the old company-wide switch moved
// into each area). The job's city picks the area when tax is added. Parts and materials are always
// taxed; 0% is allowed. Visible Edit and Delete per area. Same as web settings/TaxSettings.jsx,
// same server route GET/PUT /company/tax-settings.
data class TaxCity(val city: String, val state: String = "") {
    val key get() = city.trim().lowercase() + "|" + state.uppercase()
    val label get() = if (state.isBlank()) city else "$city, $state"
}
data class TaxRateOpt(val id: String, val name: String, val rate: Double,
                      val laborTaxable: Boolean = false, val cities: List<TaxCity> = emptyList())

data class TaxSettings(
    val laborTaxable: Boolean = false,
    val rates: List<TaxRateOpt> = emptyList(),
    val defaultRateId: String? = null,
    // David's item 97: take the collected tax off before the split (company choice; a tech's profile can override).
    val splitTaxOff: Boolean = false,
    // David 2026-12-19: "Add tax automatically" for jobs whose money goes to the company.
    val autoApply: Boolean = false,
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "labor_taxable" to laborTaxable,
        "rates" to rates.map { mapOf("id" to it.id, "name" to it.name, "rate" to it.rate, "labor_taxable" to it.laborTaxable,
            "cities" to it.cities.map { c -> mapOf("city" to c.city, "state" to c.state) }) },
        "default_rate_id" to defaultRateId,
        "split_tax_off" to splitTaxOff,
        "auto_apply" to autoApply,
    )
    companion object {
        fun fromMap(m: Map<String, Any>?): TaxSettings {
            if (m == null) return TaxSettings()
            val global = m["labor_taxable"] == true
            val rates = (m["rates"] as? List<*>).orEmpty().mapNotNull { r ->
                val x = r as? Map<*, *> ?: return@mapNotNull null
                TaxRateOpt(x["id"]?.toString() ?: return@mapNotNull null, x["name"]?.toString() ?: "",
                    (x["rate"] as? Number)?.toDouble() ?: x["rate"]?.toString()?.toDoubleOrNull() ?: 0.0,
                    (x["labor_taxable"] as? Boolean) ?: global,
                    (x["cities"] as? List<*>).orEmpty().mapNotNull { c ->
                        val cm = c as? Map<*, *> ?: return@mapNotNull null
                        val city = cm["city"]?.toString()?.trim().orEmpty()
                        if (city.isBlank()) null else TaxCity(city, cm["state"]?.toString().orEmpty())
                    })
            }
            return TaxSettings(global, rates, m["default_rate_id"]?.toString(), m["split_tax_off"] == true, m["auto_apply"] == true)
        }
    }
}

/** "12.5" for 12.5, "7" for 7.0 */
fun fmtRate(r: Double): String = if (r % 1.0 == 0.0) r.toLong().toString() else r.toString()

data class TaxSettingsState(val loading: Boolean = true, val saving: Boolean = false,
                            val tax: TaxSettings = TaxSettings(), val error: String? = null)

@HiltViewModel
class TaxSettingsViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _s = MutableStateFlow(TaxSettingsState()); val state = _s.asStateFlow()
    init { load() }
    private fun load() = viewModelScope.launch {
        when (val r = repo.getTaxSettings()) {
            is Result.Success -> _s.update { it.copy(loading = false, tax = r.data) }
            is Result.Error -> _s.update { it.copy(loading = false, error = r.message) }
        }
    }
    fun save(next: TaxSettings, onDone: () -> Unit = {}) = viewModelScope.launch {
        _s.update { it.copy(saving = true, error = null) }
        when (val r = repo.updateTaxSettings(next)) {
            is Result.Success -> { _s.update { it.copy(saving = false, tax = r.data) }; onDone() }
            is Result.Error -> _s.update { it.copy(saving = false, error = r.message) }
        }
    }
}

/** City field with Google city suggestions (Places, cities only). Typing "City, ST" + Add also works. */
@Composable
internal fun CityPicker(onPick: (TaxCity) -> Unit) {   // also used by the Ailot auto dispatch service areas
    val context = LocalContext.current
    val client = remember { runCatching { Places.createClient(context) }.getOrNull() }
    var text by remember { mutableStateOf("") }
    var preds by remember { mutableStateOf<List<AutocompletePrediction>>(emptyList()) }
    LaunchedEffect(text) {
        if (client == null || text.trim().length < 2) { preds = emptyList(); return@LaunchedEffect }
        delay(300)
        val req = FindAutocompletePredictionsRequest.builder().setQuery(text)
            .setTypesFilter(listOf("(cities)")).setCountries(listOf("US")).build()
        client.findAutocompletePredictions(req)
            .addOnSuccessListener { preds = it.autocompletePredictions.take(5) }
            .addOnFailureListener { preds = emptyList() }
    }
    fun addTyped() {
        val parts = text.split(",").map { it.trim() }
        if (parts.firstOrNull().orEmpty().isNotBlank()) { onPick(TaxCity(parts[0], parts.getOrNull(1).orEmpty().uppercase().take(2))); text = ""; preds = emptyList() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(text, { text = it }, label = { Text("Add a city") }, placeholder = { Text("Norfolk, VA") },
                singleLine = true, modifier = Modifier.weight(1f))
            AppButton(onClick = { addTyped() }, label = "Add", enabled = text.isNotBlank())
        }
        preds.forEach { p ->
            val city = p.getPrimaryText(null).toString()
            val state = p.getSecondaryText(null).toString().split(",").firstOrNull()?.trim().orEmpty().take(2).uppercase()
            Text("$city${if (state.isNotBlank()) ", $state" else ""}",
                modifier = Modifier.fillMaxWidth().clickable { onPick(TaxCity(city, state)); text = ""; preds = emptyList() }.padding(vertical = 10.dp, horizontal = 4.dp),
                color = AppColors.Blue)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TaxSettingsScreen(onBack: () -> Unit, vm: TaxSettingsViewModel = hiltViewModel()) {
    val s by vm.state.collectAsState()
    val context = LocalContext.current
    var editing by remember { mutableStateOf<TaxRateOpt?>(null) }   // id "" = new
    var name by remember { mutableStateOf("") }
    var rate by remember { mutableStateOf("") }
    var labor by remember { mutableStateOf(false) }
    var cities by remember { mutableStateOf<List<TaxCity>>(emptyList()) }
    var toDelete by remember { mutableStateOf<TaxRateOpt?>(null) }

    fun open(r: TaxRateOpt) { editing = r; name = r.name; rate = if (r.id.isEmpty()) "" else fmtRate(r.rate); labor = r.laborTaxable; cities = r.cities }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Tax Rules", fontWeight = FontWeight.Bold) },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Back") } },
                )
                ShineHairline()
            }
        },
        floatingActionButton = {
            if (!s.loading) AppButton(onClick = { open(TaxRateOpt("", "", 0.0)) }, label = "Add Area", leadingIcon = Icons.Default.Add)
        }
    ) { pad ->
        if (s.loading) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            CRMCard {
                Text("Parts and materials are always taxed. Each area decides whether labor is taxed. A city in no area gets no tax rate until you set one on the job.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            CRMCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Add tax automatically", fontWeight = FontWeight.SemiBold)
                        Text((if (s.tax.autoApply) "On: new estimates, invoices and manual closings get the job city's tax area when the money goes to the company."
                              else "Off: no tax is added unless someone taps Add tax.") + " Techs who charge on their own set their own tax.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AppSwitch(checked = s.tax.autoApply, onCheckedChange = { vm.save(s.tax.copy(autoApply = it)) })
                }
            }
            CRMCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Take tax off before the split", fontWeight = FontWeight.SemiBold)
                        Text(if (s.tax.splitTaxOff) "On: the tax collected comes off before techs, sources and the company split the job. A tech's profile can override this."
                             else "Off: the tax collected stays in the money that is split. A tech's profile can override this.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AppSwitch(checked = s.tax.splitTaxOff, onCheckedChange = { vm.save(s.tax.copy(splitTaxOff = it)) })
                }
            }
            if (s.tax.rates.isEmpty()) {
                CRMCard { Text("No tax areas yet. Tap Add Area to create one.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            s.tax.rates.forEach { r ->
                CRMCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(r.name, fontWeight = FontWeight.SemiBold)
                            Text("${fmtRate(r.rate)}% · Labor ${if (r.laborTaxable) "taxed" else "not taxed"}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        AppButton(onClick = { open(r) }, label = "Edit", enabled = !s.saving)
                        Spacer(Modifier.width(6.dp))
                        AppButton(onClick = { toDelete = r }, label = "Delete", labelColor = MaterialTheme.colorScheme.error, enabled = !s.saving)
                    }
                    Text(if (r.cities.isEmpty()) "No cities yet" else r.cities.joinToString(" · ") { it.label },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp))
                }
            }
            Spacer(Modifier.height(72.dp))
        }
    }

    editing?.let { ed ->
        val n = rate.toDoubleOrNull()
        val ok = name.isNotBlank() && n != null && n in 0.0..100.0 && !s.saving
        AlertDialog(
            onDismissRequest = { if (!s.saving) editing = null },
            title = { Text(if (ed.id.isEmpty()) "New Tax Area" else "Edit Tax Area") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Area name (e.g. Hampton Roads)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(rate, { rate = it }, label = { Text("Rate (%)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Tax labor", fontWeight = FontWeight.Medium)
                            Text("Parts and materials are always taxed.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        AppSwitch(checked = labor, onCheckedChange = { labor = it })
                    }
                    Text("Cities in this area", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (cities.isEmpty()) Text("No cities yet", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        cities.forEach { c ->
                            InputChip(selected = false, onClick = { cities = cities.filter { it.key != c.key } }, label = { Text(c.label) },
                                trailingIcon = { Icon(Icons.Default.Close, "Remove ${c.city}") })
                        }
                    }
                    CityPicker { c ->
                        val owner = s.tax.rates.firstOrNull { it.id != ed.id && it.cities.any { x -> x.key == c.key } }
                        if (owner != null) android.widget.Toast.makeText(context, "${c.city} is already in ${owner.name}", android.widget.Toast.LENGTH_SHORT).show()
                        else if (cities.none { it.key == c.key }) cities = cities + c
                    }
                }
            },
            confirmButton = {
                AppButton(onClick = {
                    val area = TaxRateOpt(if (ed.id.isEmpty()) "r${System.currentTimeMillis()}" else ed.id, name.trim(), n!!, labor, cities)
                    val rates = if (ed.id.isEmpty()) s.tax.rates + area else s.tax.rates.map { if (it.id == ed.id) area else it }
                    vm.save(s.tax.copy(rates = rates)) { editing = null }
                }, label = "Save", enabled = ok, loading = s.saving)
            },
            dismissButton = { AppButton(onClick = { editing = null }, label = "Cancel", enabled = !s.saving) },
        )
    }
    toDelete?.let { r ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Delete this tax area?") },
            text = { Text("\"${r.name}\" will be removed. Estimates and invoices that already have tax keep their amounts.") },
            confirmButton = {
                AppButton(onClick = {
                    toDelete = null
                    vm.save(s.tax.copy(rates = s.tax.rates.filter { it.id != r.id },
                        defaultRateId = if (s.tax.defaultRateId == r.id) null else s.tax.defaultRateId))
                }, label = "Delete", labelColor = MaterialTheme.colorScheme.error)
            },
            dismissButton = { AppButton(onClick = { toDelete = null }, label = "Cancel") },
        )
    }
}
