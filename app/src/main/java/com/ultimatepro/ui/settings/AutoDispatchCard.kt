package com.ultimatepro.ui.settings

import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.AppSwitch
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

// David's 84 (2026-12-13): Ailot "Auto dispatch" card, same as web (components/AutoDispatchCard.jsx).
// On/off, which jobs, who gets offered (one ordered list of team members, roster techs and partner
// companies, each with an optional service area), how to offer, minutes each, optional skip-busy,
// and a plain one-line summary at the top. Saved by PUT /company/auto-dispatch.

data class AdPerson(val type: String, val id: String, val area: Map<String, Any?>? = null)
data class AdSettings(
    val enabled: Boolean = false, val whichJobs: String = "all", val sourceIds: List<String> = emptyList(),
    val people: List<AdPerson> = emptyList(), val mode: String = "in_order", val waitMinutes: Int = 5, val skipBusy: Int? = null,
)

private val TAG = mapOf("team" to "Team member", "roster" to "Roster tech", "partner" to "Partner")
private val ORDER = mapOf("team" to 0, "roster" to 1, "partner" to 2)
private val MODES = listOf("in_order" to "In order", "closest" to "Closest first", "everyone" to "Everyone at once")

private fun numI(v: Any?): Int? = when (v) { is Number -> v.toInt(); is String -> v.toDoubleOrNull()?.toInt(); else -> null }

@HiltViewModel
class AutoDispatchViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _s = MutableStateFlow<AdSettings?>(null); val s = _s.asStateFlow()
    private val _names = MutableStateFlow<Map<String, String>>(emptyMap()); val names = _names.asStateFlow()
    private val _sources = MutableStateFlow<List<Pair<String, String>>>(emptyList()); val sources = _sources.asStateFlow()
    private val _addable = MutableStateFlow<List<AdPerson>>(emptyList()); val addable = _addable.asStateFlow()
    private val _saving = MutableStateFlow(false); val saving = _saving.asStateFlow()
    private val _msg = MutableStateFlow<String?>(null); val msg = _msg.asStateFlow()
    private var all: List<AdPerson> = emptyList()

    init { load() }

    @Suppress("UNCHECKED_CAST")
    private fun parse(d: Map<String, Any?>) = AdSettings(
        enabled = d["enabled"] == true, whichJobs = d["which_jobs"]?.toString() ?: "all",
        sourceIds = (d["source_ids"] as? List<*>)?.map { it.toString() } ?: emptyList(),
        people = (d["people"] as? List<Map<String, Any?>>)?.map { AdPerson(it["type"].toString(), it["id"].toString(), it["area"] as? Map<String, Any?>) } ?: emptyList(),
        mode = d["mode"]?.toString() ?: "in_order", waitMinutes = numI(d["wait_minutes"]) ?: 5, skipBusy = numI(d["skip_busy"]),
    )

    fun load() = viewModelScope.launch {
        _s.value = (repo.getAutoDispatch() as? Result.Success)?.data?.let { parse(it) } ?: AdSettings()
        val m = mutableMapOf<String, String>(); val list = mutableListOf<AdPerson>()
        (repo.getUsers() as? Result.Success)?.data?.filter { it.is_active && it.on_team }?.forEach { m["team" + it.id] = it.fullName; list += AdPerson("team", it.id) }
        (repo.getRosterTechs() as? Result.Success)?.data?.forEach { m["roster" + it.id] = it.name; list += AdPerson("roster", it.id) }
        (repo.getActiveConnectionsSimple() as? Result.Success)?.data?.forEach { m["partner" + it.partnerId] = it.partnerName; list += AdPerson("partner", it.partnerId) }
        _names.value = m; all = list; refreshAddable()
        _sources.value = (repo.getSourceContacts() as? Result.Success)?.data?.map { it.id to it.name } ?: emptyList()
    }
    private fun refreshAddable() {
        val inList = _s.value?.people?.map { it.type + it.id }?.toSet() ?: emptySet()
        _addable.value = all.filter { (it.type + it.id) !in inList && _names.value.containsKey(it.type + it.id) }
    }
    fun set(next: AdSettings) { _s.value = next; refreshAddable() }

    fun save() = viewModelScope.launch {
        val s = _s.value ?: return@launch
        _saving.value = true
        val body = mapOf(
            "enabled" to s.enabled, "which_jobs" to s.whichJobs, "source_ids" to s.sourceIds,
            "people" to s.people.map { mapOf("type" to it.type, "id" to it.id, "area" to it.area) },
            "mode" to s.mode, "wait_minutes" to s.waitMinutes, "skip_busy" to s.skipBusy,
        )
        when (val r = repo.putAutoDispatch(body)) {
            is Result.Success -> { _s.value = parse(r.data); refreshAddable(); _msg.value = "Auto dispatch saved" }
            is Result.Error -> _msg.value = r.message
        }
        _saving.value = false
    }
    fun clearMsg() { _msg.value = null }
}

private fun joinNames(a: List<String>) = if (a.size <= 1) a.joinToString("") else a.dropLast(1).joinToString(", ") + " and " + a.last()

fun autoDispatchSummary(s: AdSettings, names: Map<String, String>, companyName: String = ""): String {
    if (!s.enabled) return "Auto dispatch is off. New jobs wait on the board for you."
    val list = s.people.mapNotNull { names[it.type + it.id] }
    if (list.isEmpty()) return "Add the people who should get offers."
    val who = when (s.mode) {
        "everyone" -> "go to ${joinNames(list)} at once (first to accept wins)"
        "closest" -> "go to the closest of ${joinNames(list)}, then the next closest"
        else -> "go to ${list.joinToString(", then ")}"
    }
    val co = if (companyName.isNotBlank()) "$companyName " else ""
    val which = if (s.whichJobs == "sources") "New ${co}jobs from the chosen sources" else "New ${co}jobs"
    return "$which $who, ${s.waitMinutes} minutes each. If nobody takes it, you get a text."
}

private fun areaLabel(a: Map<String, Any?>?): String = when {
    a == null -> "Everywhere"
    a["cities"] is List<*> -> (a["cities"] as List<*>).joinToString(", ").ifBlank { "No cities yet" }
    else -> "${a["zip"] ?: ""} + ${numI(a["radius_miles"]) ?: 0} mi"
}

@Composable
fun AutoDispatchCard(companyName: String = "", vm: AutoDispatchViewModel = hiltViewModel()) {
    val s0 by vm.s.collectAsState()
    val names by vm.names.collectAsState()
    val sources by vm.sources.collectAsState()
    val addable by vm.addable.collectAsState()
    val saving by vm.saving.collectAsState()
    val msg by vm.msg.collectAsState()
    var areaFor by remember { mutableStateOf<Int?>(null) }
    var addOpen by remember { mutableStateOf(false) }
    val s = s0 ?: return
    val ink = Color(0xFF1D1C18)
    fun sel(on: Boolean) = if (on) AppColors.Blue else ink

    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text("Auto dispatch", fontWeight = FontWeight.Bold)
                    Text(autoDispatchSummary(s, names, companyName), style = MaterialTheme.typography.bodySmall)
                }
                AppSwitch(checked = s.enabled, onCheckedChange = { vm.set(s.copy(enabled = it)) })
            }
            msg?.let { Text(it, color = AppColors.Blue, style = MaterialTheme.typography.labelSmall); LaunchedEffect(it) { kotlinx.coroutines.delay(3000); vm.clearMsg() } }

            Text("Which jobs", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("all" to "All new jobs", "sources" to "Only chosen sources").forEach { (v, l) ->
                    AppButton(onClick = { vm.set(s.copy(whichJobs = v)) }, label = (if (s.whichJobs == v) "✓ " else "") + l, modifier = Modifier.weight(1f), labelColor = sel(s.whichJobs == v))
                }
            }
            if (s.whichJobs == "sources") sources.forEach { (id, name) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f))
                    AppSwitch(checked = id in s.sourceIds, onCheckedChange = { on -> vm.set(s.copy(sourceIds = if (on) s.sourceIds + id else s.sourceIds - id)) })
                }
            }
            Text("Spam and test sources are always skipped. Hand-made jobs use \"Auto dispatch\" in the tech picker.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Who gets offered, in this order", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AppButton(onClick = { vm.set(s.copy(people = s.people.sortedBy { (names[it.type + it.id] ?: "").lowercase() })) }, label = "Sort by name")
            }
            if (s.people.isEmpty()) Text("Nobody yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.people.forEachIndexed { i, p ->
                fun move(to: Int) { if (to in s.people.indices) vm.set(s.copy(people = s.people.toMutableList().also { l -> val it2 = l.removeAt(i); l.add(to, it2) })) }
                Surface(shape = RoundedCornerShape(10.dp), border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                    Column(Modifier.fillMaxWidth().padding(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}", Modifier.width(22.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Column(Modifier.weight(1f)) {
                                Text(names[p.type + p.id] ?: "Removed", fontWeight = FontWeight.Medium)
                                Text("${TAG[p.type]} · ${areaLabel(p.area)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                            AppButton(onClick = { areaFor = i }, label = "Area", modifier = Modifier.weight(1f))
                            AppButton(onClick = { move(i - 1) }, label = "Up", leadingIcon = Icons.Default.ArrowUpward, modifier = Modifier.weight(1f))
                            AppButton(onClick = { move(i + 1) }, label = "Down", leadingIcon = Icons.Default.ArrowDownward, modifier = Modifier.weight(1f))
                            AppButton(onClick = { vm.set(s.copy(people = s.people.filterIndexed { k, _ -> k != i })) }, label = "Remove", labelColor = AppColors.Red, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
            if (addable.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.weight(1f)) {
                    AppButton(onClick = { addOpen = true }, label = "Add someone", fillMaxWidth = true)
                    DropdownMenu(expanded = addOpen, onDismissRequest = { addOpen = false }) {
                        addable.forEach { a -> DropdownMenuItem(text = { Text("${names[a.type + a.id]} (${TAG[a.type]})") },
                            onClick = { vm.set(s.copy(people = s.people + a)); addOpen = false }) }
                    }
                }
                // Default order: team members, then roster techs, then partners.
                AppButton(onClick = { vm.set(s.copy(people = (s.people + addable).sortedBy { ORDER[it.type] ?: 3 })) }, label = "Add everyone")
            }

            Text("How to offer", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            MODES.forEach { (v, l) -> AppButton(onClick = { vm.set(s.copy(mode = v)) }, label = (if (s.mode == v) "✓ " else "") + l, fillMaxWidth = true, labelColor = sel(s.mode == v)) }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(s.waitMinutes.toString(), { v -> vm.set(s.copy(waitMinutes = v.filter { it.isDigit() }.toIntOrNull() ?: 5)) },
                    label = { Text("Minutes to answer (each)") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(s.skipBusy?.toString() ?: "", { v -> vm.set(s.copy(skipBusy = v.filter { it.isDigit() }.toIntOrNull())) },
                    label = { Text("Skip people with this many open jobs today (optional)") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(10.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            Text("A reject moves on at once. Gives up after ${(if (s.waitMinutes > 0) s.waitMinutes else 5) * maxOf(1, s.people.size)} minutes, then you get a text and the job stays on the board marked \"Nobody accepted\".",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AppButton(onClick = { vm.save() }, label = "Save", fillMaxWidth = true, loading = saving, enabled = !saving, labelColor = AppColors.Blue)
        }
    }

    areaFor?.let { idx ->
        val p = s.people.getOrNull(idx) ?: return@let
        fun setArea(a: Map<String, Any?>?) = vm.set(s.copy(people = s.people.mapIndexed { k, x -> if (k == idx) x.copy(area = a) else x }))
        val a = p.area
        val isCities = a?.get("cities") is List<*>
        AlertDialog(
            onDismissRequest = { areaFor = null },
            title = { Text("Service area: ${names[p.type + p.id] ?: ""}", fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton(onClick = { setArea(null) }, label = (if (a == null) "✓ " else "") + "Everywhere", fillMaxWidth = true, labelColor = sel(a == null))
                    AppButton(onClick = { setArea(mapOf("cities" to ((a?.get("cities") as? List<*>) ?: emptyList<String>()))) }, label = (if (isCities) "✓ " else "") + "Cities", fillMaxWidth = true, labelColor = sel(isCities))
                    AppButton(onClick = { setArea(mapOf("zip" to (a?.get("zip") ?: ""), "radius_miles" to (numI(a?.get("radius_miles")) ?: 15))) },
                        label = (if (a != null && !isCities) "✓ " else "") + "Zip + miles", fillMaxWidth = true, labelColor = sel(a != null && !isCities))
                    if (isCities) {
                        val cities = (a!!["cities"] as List<*>).map { it.toString() }
                        CityPicker { c -> setArea(mapOf("cities" to (cities + c.city).distinct())) }
                        cities.forEach { c -> AppButton(onClick = { setArea(mapOf("cities" to cities - c)) }, label = "$c  ✕", fillMaxWidth = true) }
                    } else if (a != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(a["zip"]?.toString() ?: "", { v -> setArea(a + mapOf("zip" to v.filter { it.isDigit() }.take(5), "lat" to null, "lng" to null)) },
                                label = { Text("Zip code") }, singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                            OutlinedTextField(numI(a["radius_miles"])?.toString() ?: "", { v -> setArea(a + mapOf("radius_miles" to (v.filter { it.isDigit() }.toIntOrNull() ?: 0))) },
                                label = { Text("Miles around it") }, singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        }
                    }
                }
            },
            confirmButton = { AppButton(onClick = { areaFor = null }, label = "Done", labelColor = AppColors.Blue) },
        )
    }
}
