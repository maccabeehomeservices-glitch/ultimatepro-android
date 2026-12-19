package com.ultimatepro.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.AppSwitch

// Permissions build (David, 2026-12-13): one role package shown as 10 sections with a short
// summary; tap a section to adjust its access level and its on/off switches. Same as the web
// (web/src/components/PermissionPackage.jsx). The model comes from GET /users/permission-schema.
//
// A package is held as a FLAT map: section -> level, plus "toggle:<key>" -> "true"/"false".

data class ToggleDef(val key: String, val section: String, val label: String,
    // David 2026-12-19: for a Team technician the tax switch shows as "Charges through the company" (inverted).
    val techLabel: String? = null, val techInvert: Boolean = false,
    val techHintOn: String? = null, val techHintOff: String? = null, val techHintW2: String? = null)
data class CustomRole(val id: String, val name: String, val baseRole: String, val permissions: Map<String, String>)

data class PermSchema(
    val sections: List<String> = emptyList(),
    val uiSections: List<String> = emptyList(),
    val levels: List<String> = emptyList(),
    val toggles: List<ToggleDef> = emptyList(),
    val roleLabels: Map<String, String> = emptyMap(),
    val roleTemplates: Map<String, Map<String, String>> = emptyMap(),   // flat
    val customRoles: List<CustomRole> = emptyList(),
)

val SECTION_LABELS = mapOf(
    "jobs" to "Jobs", "customers" to "Customers", "estimates_invoices" to "Estimates and invoices",
    "payments_refunds" to "Payments and refunds", "pricebook" to "Price book",
    "accounting_earnings" to "Accounting and pay", "reports" to "Reports",
    "job_sources_commissions" to "Job sources", "team_settings" to "Team and settings", "partners" to "Partners",
)
val LEVEL_LABELS = mapOf("none" to "None", "view" to "View", "edit_self" to "Own only", "full" to "All")
val FALLBACK_ROLE_LABELS = mapOf(
    "owner" to "Owner", "admin" to "Admin", "manager" to "Office manager", "dispatcher" to "Dispatcher",
    "billing" to "Billing", "technician" to "Team technician",
)
val TEAM_ROLES = listOf("admin", "manager", "dispatcher", "billing", "technician")
val MAP_COLORS = listOf("#1565C0", "#2E7D32", "#C62828", "#6A1B9A", "#EF6C00", "#00838F", "#AD1457", "#5D4037")

/** Server package object ({ jobs: "full", toggles: { refunds: true } }) -> flat map. */
fun flatPackage(raw: Map<*, *>?): Map<String, String> = com.ultimatepro.domain.model.flattenPerms(raw)

@Suppress("UNCHECKED_CAST")
fun parsePermSchema(d: Map<String, Any?>): PermSchema {
    val strList = { k: String -> (d[k] as? List<*>)?.map { it.toString() } ?: emptyList() }
    val toggles = (d["toggles"] as? List<*>)?.mapNotNull { t ->
        (t as? Map<*, *>)?.let { ToggleDef(it["key"].toString(), it["section"].toString(), it["label"].toString(),
            it["tech_label"]?.toString(), it["tech_invert"] == true, it["tech_hint_on"]?.toString(), it["tech_hint_off"]?.toString(), it["tech_hint_w2"]?.toString()) }
    } ?: emptyList()
    val tpl = (d["role_templates"] as? Map<*, *>)?.entries?.associate { (k, v) -> k.toString() to flatPackage(v as? Map<*, *>) } ?: emptyMap()
    val labels = (d["role_labels"] as? Map<*, *>)?.entries?.associate { (k, v) -> k.toString() to v.toString() } ?: emptyMap()
    val custom = (d["custom_roles"] as? List<*>)?.mapNotNull { c ->
        (c as? Map<*, *>)?.let { CustomRole(it["id"].toString(), it["name"].toString(), it["base_role"].toString(), flatPackage(it["permissions"] as? Map<*, *>)) }
    } ?: emptyList()
    val sections = strList("sections")
    return PermSchema(sections, strList("ui_sections").ifEmpty { sections + "partners" }, strList("levels"), toggles, labels, tpl, custom)
}

/** Full package for a role with overrides applied (flat). */
fun resolvePackage(schema: PermSchema?, role: String, overrides: Map<String, String> = emptyMap()): Map<String, String> {
    if (schema == null) return emptyMap()
    val tpl = schema.roleTemplates[role] ?: emptyMap()
    val out = mutableMapOf<String, String>()
    schema.sections.forEach { s -> out[s] = overrides[s] ?: tpl[s] ?: "none" }
    schema.toggles.forEach { t -> val k = "toggle:${t.key}"; out[k] = overrides[k] ?: tpl[k] ?: "false" }
    return out
}

/** What differs from the role package, as the server stores it; null when nothing differs. */
fun diffPackage(schema: PermSchema?, role: String, pkg: Map<String, String>): Map<String, Any>? {
    if (schema == null) return null
    val tpl = schema.roleTemplates[role] ?: emptyMap()
    val out = mutableMapOf<String, Any>()
    schema.sections.forEach { s -> val v = pkg[s]; if (v != null && v != tpl[s]) out[s] = v }
    val t = mutableMapOf<String, Boolean>()
    schema.toggles.forEach { d ->
        val k = "toggle:${d.key}"; val v = pkg[k] == "true"
        if (pkg.containsKey(k) && v != (tpl[k] == "true")) t[d.key] = v
    }
    if (t.isNotEmpty()) out["toggles"] = t
    return out.ifEmpty { null }
}

@Composable
fun PermissionPackageEditor(schema: PermSchema, value: Map<String, String>, role: String? = null, workerType: String? = null,
                            onChange: (Map<String, String>) -> Unit) {
    var open by remember { mutableStateOf<String?>(null) }
    Surface(shape = RoundedCornerShape(12.dp), border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column {
            schema.uiSections.forEachIndexed { i, s ->
                val ts = schema.toggles.filter { it.section == s }
                // "Charges through the company" counts as on when shown on (inverted for a Team technician).
                val on = ts.filter { t -> if (t.techInvert && role == "technician")
                    (!workerType.isNullOrBlank() && workerType != "subcontractor") || value["toggle:${t.key}"] != "true"
                    else value["toggle:${t.key}"] == "true" }
                val summary = if (s == "partners") {
                    if (on.isEmpty()) "Off" else on.joinToString(", ") { it.label.substringBefore(' ') }
                } else {
                    val lvl = LEVEL_LABELS[value[s]] ?: (value[s] ?: "")
                    if (ts.isEmpty()) lvl else "$lvl · ${on.size} of ${ts.size} on"
                }
                if (i > 0) HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { open = if (open == s) null else s }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(SECTION_LABELS[s] ?: s, Modifier.weight(1f), fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                    Text(summary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(if (open == s) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowRight, null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (open == s) {
                    Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (s != "partners") {
                            // 2 x 2 so each level label fits inside a dialog on a phone.
                            schema.levels.chunked(2).forEach { pair ->
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    pair.forEach { level ->
                                        val active = value[s] == level
                                        AppButton(
                                            onClick = { onChange(value + (s to level)) },
                                            label = (if (active) "✓ " else "") + (LEVEL_LABELS[level] ?: level),
                                            labelColor = if (active) AppColors.Blue else Color(0xFF1D1C18),
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                        }
                        ts.forEach { t ->
                            val k = "toggle:${t.key}"
                            if (t.techInvert && role == "technician") {
                                // "Charges through the company": on = the tax switch off. A W2 always charges through the company.
                                val w2 = !workerType.isNullOrBlank() && workerType != "subcontractor"
                                val through = w2 || value[k] != "true"
                                Column {
                                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(t.techLabel ?: t.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                        AppSwitch(checked = through, onCheckedChange = { on -> if (!w2) onChange(value + (k to (!on).toString())) })
                                    }
                                    (if (w2) t.techHintW2 else if (through) t.techHintOn else t.techHintOff)?.let {
                                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            } else Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(t.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                AppSwitch(checked = value[k] == "true", onCheckedChange = { onChange(value + (k to it.toString())) })
                            }
                        }
                    }
                }
            }
        }
    }
}
