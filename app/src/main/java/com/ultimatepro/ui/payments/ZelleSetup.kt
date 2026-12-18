package com.ultimatepro.ui.payments

// David 2026-12-18: the company's own Zelle, shown on each roster tech's report link so the tech
// can pay the company. The QR is the one from the company's bank app (a photo or screenshot of it).
// Same card on web (settings/PaymentMethods.jsx ZelleSetupCard). Backend: GET/PUT /company/zelle,
// POST/DELETE /company/zelle/qr.
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil.compose.AsyncImage
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class ZelleDetails(val name: String = "", val handle: String = "", val qrUrl: String = "")

@HiltViewModel
class ZelleSetupViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _z = MutableStateFlow<ZelleDetails?>(null)
    val z = _z.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _msg = MutableStateFlow<String?>(null)
    val msg = _msg.asStateFlow()

    private fun parse(m: Map<String, Any?>) = ZelleDetails(m["name"]?.toString().orEmpty(), m["handle"]?.toString().orEmpty(), m["qr_url"]?.toString().orEmpty())
    private fun take(r: Result<Map<String, Any?>>, ok: String?) {
        when (r) {
            is Result.Success -> { _z.value = parse(r.data); ok?.let { _msg.value = it } }
            is Result.Error -> _msg.value = r.message ?: "Could not save"
            else -> {}
        }
    }
    fun load() = viewModelScope.launch { (repo.getZelle() as? Result.Success)?.let { _z.value = parse(it.data) } ?: run { if (_z.value == null) _z.value = ZelleDetails() } }
    fun save(name: String, handle: String) = viewModelScope.launch { _busy.value = true; take(repo.saveZelle(name.trim(), handle.trim()), "Zelle details saved"); _busy.value = false }
    fun upload(file: File) = viewModelScope.launch { _busy.value = true; take(repo.uploadZelleQr(file), "QR code saved"); file.delete(); _busy.value = false }
    fun removeQr() = viewModelScope.launch { _busy.value = true; take(repo.deleteZelleQr(), null); _busy.value = false }
    fun clearMsg() { _msg.value = null }
}

@Composable
fun ZelleSetupCard(canEdit: Boolean, onMessage: (String) -> Unit, vm: ZelleSetupViewModel = hiltViewModel()) {
    val z by vm.z.collectAsState()
    val busy by vm.busy.collectAsState()
    val msg by vm.msg.collectAsState()
    var name by remember { mutableStateOf("") }
    var handle by remember { mutableStateOf("") }
    LaunchedEffect(Unit) { vm.load() }
    LaunchedEffect(z) { z?.let { name = it.name; handle = it.handle } }
    LaunchedEffect(msg) { msg?.let { onMessage(it); vm.clearMsg() } }
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            try {
                val input = context.contentResolver.openInputStream(it) ?: return@let
                val f = File.createTempFile("zelle_qr_", ".jpg", context.cacheDir)
                f.outputStream().use { out -> input.use { i -> i.copyTo(out) } }
                vm.upload(f)
            } catch (_: Exception) { onMessage("Could not read that picture") }
        }
    }

    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Zelle (roster tech report link)", fontWeight = FontWeight.Bold)
            Text("Roster techs see these on their report link and pay you with Zelle. Their payment stays Pending until you confirm it on their report.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val cur = z
            if (cur == null) CircularProgressIndicator() else ZelleFields(cur, canEdit, busy, name, handle, { name = it }, { handle = it },
                onSave = { vm.save(name, handle) }, onRemoveQr = { vm.removeQr() }, onPick = { picker.launch("image/*") })
        }
    }
}

@Composable
private fun ZelleFields(cur: ZelleDetails, canEdit: Boolean, busy: Boolean, name: String, handle: String,
                        onName: (String) -> Unit, onHandle: (String) -> Unit, onSave: () -> Unit, onRemoveQr: () -> Unit, onPick: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(name, onName, label = { Text("Name on Zelle") }, placeholder = { Text("Your business name") }, enabled = canEdit,
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
            OutlinedTextField(handle, onHandle, label = { Text("Zelle email or phone") }, placeholder = { Text("pay@yourcompany.com") }, enabled = canEdit,
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
            if (canEdit) AppButton(onClick = onSave, label = "Save Zelle details", fillMaxWidth = true, loading = busy, enabled = !busy)
            Text("Zelle QR code", fontWeight = FontWeight.Medium)
            if (cur.qrUrl.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AsyncImage(model = cur.qrUrl, contentDescription = "Zelle QR code", modifier = Modifier.size(96.dp))
                if (canEdit) AppButton(onClick = onRemoveQr, label = "Remove", labelColor = AppColors.Red, enabled = !busy)
            } else Text("No QR code yet. In your bank app open Zelle, show your QR code, take a screenshot and add it here.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (canEdit) AppButton(onClick = onPick, label = if (cur.qrUrl.isBlank()) "Add QR code" else "Replace QR code", enabled = !busy)
    }
}
