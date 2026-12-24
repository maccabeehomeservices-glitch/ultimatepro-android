package com.ultimatepro.ui.company

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.messaging.FirebaseMessaging
import com.ultimatepro.data.local.SessionPlace
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.data.session.SessionManager
import com.ultimatepro.data.socket.SocketManager
import com.ultimatepro.domain.model.CompanyRef
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import javax.inject.Inject

// One login, several companies (David 2026-12-24): the company's logo and name at the top of every
// screen. With two or more accepted companies a tap opens the picker; with one it is only the name.

@HiltViewModel
class CompanyViewModel @Inject constructor(
    private val repo: CrmRepository, private val sessions: SessionManager, private val socket: SocketManager,
) : ViewModel() {
    init {
        // Live updates are per company: another person or company (or signed out) needs a new connection.
        viewModelScope.launch { repo.place.map { it?.userId }.distinctUntilChanged().drop(1).collect { socket.disconnect() } }
    }
    /** Who is signed in where; null when signed out (or still reading). */
    val place: StateFlow<SessionPlace?> = repo.place.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** Removed from the company the app was in: the repository already moved to another one. */
    val moved: StateFlow<CompanyRef?> = sessions.moved
    private val _busy = MutableStateFlow<String?>(null); val busy = _busy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null); val error = _error.asStateFlow()

    fun switchTo(id: String, onDone: (CompanyRef) -> Unit) = viewModelScope.launch {
        if (_busy.value != null) return@launch
        _busy.value = id; _error.value = null
        when (val r = repo.switchCompany(id)) {
            is Result.Success -> { socket.disconnect(); onDone(CompanyRef(r.data.company.id, r.data.company.name, r.data.company.logo_url)) }
            is Result.Error -> { _busy.value = null; _error.value = if (r.code == 404) "You are not signed in to that company" else r.message }
        }
    }
    fun clearError() { _error.value = null }
    fun movedDone() = sessions.movedDone()

    /** This phone gets the alerts of the person signed in now (every app start, sign-in and switch). */
    fun registerDevice() = viewModelScope.launch {
        try { repo.registerFcmToken(FirebaseMessaging.getInstance().token.await()) } catch (e: Exception) { /* best effort */ }
    }
}

@Composable
fun CompanyBar(place: SessionPlace, onOpen: () -> Unit) {
    val several = place.companies.size > 1 || place.moreLocked
    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 40.dp)
                    .then(if (several) Modifier.clickable(onClickLabel = "Switch company", onClick = onOpen).testTag("company-switcher") else Modifier.testTag("company-name"))
                    .padding(horizontal = 16.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CompanyLogo(place.companyName, place.logoUrl, 28.dp)
                Text(place.companyName, Modifier.weight(1f, fill = false), fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (several) Icon(Icons.Default.UnfoldMore, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
fun CompanyList(companies: List<CompanyRef>, currentId: String?, busyId: String?, onPick: (CompanyRef) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        companies.forEach { c ->
            Surface(
                onClick = { onPick(c) }, enabled = busyId == null, shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CompanyLogo(c.name, c.logo_url, 36.dp)
                    Text(c.name, Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    if (busyId == c.id) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else if (c.id == currentId) Icon(Icons.Default.Check, "Open now", tint = AppColors.Blue)
                }
            }
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun CompanyPickerDialog(place: SessionPlace, busyId: String?, error: String?, onPick: (CompanyRef) -> Unit, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = { if (busyId == null) onDismiss() },
        title = { Text("Your companies") },
        text = {
            Column(Modifier.semantics { testTagsAsResourceId = true }.verticalScroll(rememberScrollState())) {
                error?.let { Text(it, color = AppColors.Red, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp)) }
                CompanyList(place.companies, place.companyId, busyId, onPick)
                if (place.moreLocked) AppButton(onClick = onConfirm, label = "Open another company", wrap = true, enabled = busyId == null, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
            }
        },
        confirmButton = { AppButton(onClick = onDismiss, label = "Close", enabled = busyId == null) },
    )
}

@Composable
fun UnsavedDialog(text: String, action: String, onStay: () -> Unit, onGo: () -> Unit) {
    AlertDialog(
        onDismissRequest = onStay,
        title = { Text("Unsaved changes") },
        text = { Text(text) },
        confirmButton = { AppButton(onClick = onGo, label = action) },
        dismissButton = { AppButton(onClick = onStay, label = "Stay here") },
    )
}

/** The short "Switched to X" line. */
@Composable
fun SwitchedLine(c: CompanyRef, modifier: Modifier = Modifier) {
    Surface(modifier.padding(16.dp).semantics { contentDescription = "Switched to ${c.name}" }, shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 6.dp) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CompanyLogo(c.name, c.logo_url, 26.dp)
            Text("Switched to ${c.name}", color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
    }
}
