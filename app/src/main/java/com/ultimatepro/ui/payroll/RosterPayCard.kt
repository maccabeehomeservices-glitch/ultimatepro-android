package com.ultimatepro.ui.payroll

// David 2026-12-18: on a roster tech's report the office (1) gets the tech's own report link to
// send (Share / Copy, in addition to Export and Send), and (2) sees the tech's "I paid with Zelle"
// claims. A claim stays Pending until someone who can approve payouts matches it to the bank and
// taps Confirm (that period's jobs are marked paid) or Reject (they stay unpaid).
// Same on web (components/RosterPayPanel.jsx). Backend: routes/roster-pay.js.
// David 2026-12-18 (2): also 1099 team members (kind = "team", the team-link routes).
import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import com.ultimatepro.ui.common.formatMoney
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class RosterPayViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _url = MutableStateFlow<String?>(null)
    val url = _url.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    // kind "roster" = a roster tech (link/:rosterId), "team" = a 1099 team member (team-link/:userId).
    fun loadLink(rosterId: String, kind: String = "roster", onError: (String) -> Unit) = viewModelScope.launch {
        _busy.value = true
        when (val r = if (kind == "team") repo.getTeamPayLink(rosterId) else repo.getRosterPayLink(rosterId)) {
            is Result.Success -> _url.value = r.data["url"]?.toString()
            is Result.Error -> onError(r.message ?: "Could not get the link")
            else -> {}
        }
        _busy.value = false
    }
    fun newLink(rosterId: String, kind: String = "roster", onDone: (String) -> Unit) = viewModelScope.launch {
        _busy.value = true
        when (val r = if (kind == "team") repo.newTeamPayLink(rosterId) else repo.newRosterPayLink(rosterId)) {
            is Result.Success -> { _url.value = r.data["url"]?.toString(); onDone("New link made. The old link no longer works.") }
            is Result.Error -> onDone(r.message ?: "Could not make a new link")
            else -> {}
        }
        _busy.value = false
    }
    fun decide(claimId: String, confirm: Boolean, reason: String, onDone: (String) -> Unit) = viewModelScope.launch {
        _busy.value = true
        when (val r = repo.decideRosterClaim(claimId, confirm, reason)) {
            is Result.Success -> onDone(if (confirm) "Confirmed. ${(r.data["jobs_marked_paid"] as? Number)?.toInt() ?: 0} jobs marked paid." else "Rejected. The jobs stay unpaid.")
            is Result.Error -> onDone(r.message ?: "Could not update")
            else -> {}
        }
        _busy.value = false
    }
}

private fun rpNum(v: Any?): Double = when (v) { is Number -> v.toDouble(); is String -> v.toDoubleOrNull() ?: 0.0; else -> 0.0 }

private fun niceDay(d: Any?): String = try {
    java.time.LocalDate.parse(d.toString().take(10)).format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy"))
} catch (_: Exception) { d?.toString().orEmpty() }

@Composable
fun RosterLinkButton(rosterId: String, name: String, onMessage: (String) -> Unit, kind: String = "roster", vm: RosterPayViewModel = hiltViewModel()) {
    var open by remember { mutableStateOf(false) }
    var askNew by remember { mutableStateOf(false) }
    val url by vm.url.collectAsState()
    val busy by vm.busy.collectAsState()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    AppButton(onClick = { open = true; vm.loadLink(rosterId, kind) { onMessage(it); open = false } }, label = "Report link", fillMaxWidth = true)
    if (open) AlertDialog(
        onDismissRequest = { open = false; askNew = false },
        title = { Text("Report link") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Send this to $name. It shows only their jobs, any period they pick, what is paid and unpaid, and your Zelle details so they can pay you.",
                    style = MaterialTheme.typography.bodySmall)
                Text(url ?: "Loading...", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                if (!askNew) TextButton(onClick = { askNew = true }, enabled = !busy) { Text("Make a new link") }
                else {
                    Text("Make a new link? The old link stops working.", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton(onClick = { askNew = false }, label = "Cancel")
                        AppButton(onClick = { vm.newLink(rosterId, kind) { m -> onMessage(m); askNew = false } }, label = "Make new link", labelColor = AppColors.Red, loading = busy)
                    }
                }
            }
        },
        confirmButton = {
            AppButton(onClick = {
                url?.let {
                    val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "$name, here is your report. You can check it any time and pay with Zelle: $it") }
                    context.startActivity(Intent.createChooser(send, "Send report link"))
                }
            }, label = "Share", enabled = url != null)
        },
        dismissButton = {
            AppButton(onClick = { url?.let { clipboard.setText(AnnotatedString(it)); onMessage("Link copied") } }, label = "Copy link", enabled = url != null)
        },
    )
}

@Composable
fun PendingZelleCards(claims: List<Map<String, Any?>>, canDecide: Boolean, onChanged: () -> Unit, onMessage: (String) -> Unit,
                      vm: RosterPayViewModel = hiltViewModel()) {
    val pending = claims.filter { it["status"] == "pending" }
    if (pending.isEmpty()) return
    val busy by vm.busy.collectAsState()
    var rejecting by remember { mutableStateOf<Map<String, Any?>?>(null) }
    var reason by remember { mutableStateOf("") }
    val done: (String) -> Unit = { m -> onMessage(m); rejecting = null; reason = ""; onChanged() }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        pending.forEach { c ->
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = AppColors.Orange.copy(alpha = 0.08f))) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Zelle payment pending: ${formatMoney(rpNum(c["amount"]))}", fontWeight = FontWeight.Bold)
                    @Suppress("UNCHECKED_CAST")
                    val n = (c["job_numbers"] as? List<Any?>)?.size ?: 0
                    Text("For ${niceDay(c["period_from"])} to ${niceDay(c["period_to"])}, $n jobs.", style = MaterialTheme.typography.bodySmall)
                    c["note"]?.toString()?.takeIf { it.isNotBlank() }?.let { Text("Note: $it", style = MaterialTheme.typography.bodySmall) }
                    Text("Check your bank for this Zelle payment before you confirm. Confirm marks these jobs paid.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (canDecide) Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton(onClick = { rejecting = c; reason = "" }, label = "Reject", labelColor = AppColors.Red, modifier = Modifier.weight(1f), enabled = !busy)
                        AppButton(onClick = { vm.decide(c["id"].toString(), true, "", done) }, label = "Confirm", labelColor = AppColors.Green,
                            modifier = Modifier.weight(1f), enabled = !busy, loading = busy && rejecting == null)
                    } else Text("Someone who can approve payouts confirms this.", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    rejecting?.let { c ->
        AlertDialog(
            onDismissRequest = { if (!busy) rejecting = null },
            title = { Text("Reject this Zelle payment?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The jobs go back to unpaid. The tech sees it as Rejected.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(reason, { reason = it.take(200) }, label = { Text("Reason (the tech sees it)") },
                        placeholder = { Text("For example: not in our bank") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { AppButton(onClick = { vm.decide(c["id"].toString(), false, reason.trim(), done) }, label = "Reject", labelColor = AppColors.Red, loading = busy) },
            dismissButton = { AppButton(onClick = { rejecting = null }, label = "Back", enabled = !busy) },
        )
    }
}
