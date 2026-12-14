package com.ultimatepro.ui.dashboard

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.ui.common.AppColors
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

// David's 84 (2026-12-13): job offers made to you (team member) or to your company (partner office)
// by auto dispatch. Accept or Reject right here, polled every 30 s. Same as web MyOffersBanner.jsx.

@HiltViewModel
class MyOffersViewModel @Inject constructor(private val repo: CrmRepository) : ViewModel() {
    private val _offers = MutableStateFlow<List<Map<String, Any?>>>(emptyList()); val offers = _offers.asStateFlow()
    private val _busy = MutableStateFlow<String?>(null); val busy = _busy.asStateFlow()
    private val _msg = MutableStateFlow<String?>(null); val msg = _msg.asStateFlow()
    init { viewModelScope.launch { while (true) { load(); delay(30_000) } } }
    suspend fun load() { (repo.getMyOffers() as? Result.Success)?.data?.let { _offers.value = it } }
    fun answer(id: String, action: String) = viewModelScope.launch {
        _busy.value = id
        when (val r = repo.respondOffer(id, action)) {
            is Result.Success -> _msg.value = if (action == "accept") "Job accepted" else "Job rejected"
            is Result.Error -> _msg.value = r.message
        }
        _busy.value = null; load()
    }
    fun clearMsg() { _msg.value = null }
}

private fun offerTime(iso: String?): String = try {
    if (iso.isNullOrBlank()) "" else java.time.OffsetDateTime.parse(iso).atZoneSameInstant(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("EEE MMM d, h:mm a"))
} catch (e: Exception) { "" }

@Composable
fun MyOffersCard(vm: MyOffersViewModel = hiltViewModel()) {
    val offers by vm.offers.collectAsState()
    val busy by vm.busy.collectAsState()
    val msg by vm.msg.collectAsState()
    if (offers.isEmpty() && msg == null) return
    Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Job offers for you", fontWeight = FontWeight.Bold)
            msg?.let { Text(it, color = AppColors.Blue, style = MaterialTheme.typography.labelSmall); LaunchedEffect(it) { delay(3000); vm.clearMsg() } }
            offers.forEach { o ->
                val id = o["id"].toString()
                val left = o["expires_at"]?.toString()?.let { e -> runCatching {
                    maxOf(0L, (java.time.OffsetDateTime.parse(e).toInstant().toEpochMilli() - System.currentTimeMillis() + 59_999) / 60_000) }.getOrNull() }
                Surface(shape = RoundedCornerShape(12.dp), border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                    Column(Modifier.fillMaxWidth().padding(10.dp)) {
                        Text("${o["company_name"] ?: ""}: ${o["title"] ?: "Job"}" + (o["zip"]?.let { " · $it" } ?: ""), fontWeight = FontWeight.Medium)
                        Text(listOfNotNull(o["job_number"]?.toString(), offerTime(o["scheduled_start"]?.toString()).ifBlank { null },
                            left?.let { "$it min to answer" }).joinToString(" · "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                            AppButton(onClick = { vm.answer(id, "accept") }, label = "Accept", enabled = busy != id, labelColor = AppColors.Green, modifier = Modifier.weight(1f))
                            AppButton(onClick = { vm.answer(id, "reject") }, label = "Reject", enabled = busy != id, labelColor = AppColors.Red, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}
