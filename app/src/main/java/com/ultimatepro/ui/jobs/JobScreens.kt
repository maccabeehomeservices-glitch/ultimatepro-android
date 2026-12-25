package com.ultimatepro.ui.jobs

import com.ultimatepro.ui.common.AppButton
import com.ultimatepro.util.formatPhone

import com.ultimatepro.util.asInt

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.animation.AnimatedVisibility
import androidx.core.content.FileProvider
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import com.google.android.libraries.places.api.Places
import com.google.android.libraries.places.api.model.AutocompletePrediction
import com.google.android.libraries.places.api.model.Place
import com.google.android.libraries.places.api.net.FetchPlaceRequest
import com.google.android.libraries.places.api.net.FindAutocompletePredictionsRequest
import com.ultimatepro.util.formatJobInstant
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.ContentValues
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.data.repository.Result
import coil.compose.AsyncImage
import com.ultimatepro.domain.model.ContractorConnection
import com.ultimatepro.domain.model.JobOffer
import com.ultimatepro.domain.model.JobLinkInfo
import com.ultimatepro.domain.model.JobDispatch
import com.ultimatepro.domain.model.CustomerHistory
import com.ultimatepro.domain.model.DuplicateCustomerInfo
import com.ultimatepro.domain.model.EstimateSummary
import com.ultimatepro.domain.model.HistoryNote
import com.ultimatepro.domain.model.HistoryPhoto
import com.ultimatepro.domain.model.InvoiceSummary
import com.ultimatepro.domain.model.JobCompletionDetails
import com.ultimatepro.domain.model.JobSummary
import com.ultimatepro.domain.model.Estimate
import com.ultimatepro.domain.model.Invoice
import com.ultimatepro.domain.model.Job
import com.ultimatepro.domain.model.JobPart
import com.ultimatepro.domain.model.JobPhoto
import com.ultimatepro.domain.model.ParsedTicket
import com.ultimatepro.domain.model.RecentJobSummary
import com.ultimatepro.domain.model.User
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import com.ultimatepro.ui.common.*
import com.ultimatepro.ui.phone.PhoneViewModel
import com.ultimatepro.ui.phone.SmsMessagesList
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject

// ── Send-to recipient (unified technician + partner) ──────────────────────
data class SendToRecipient(
    val id:    String,
    val name:  String,
    val type:  String,          // "roster_tech" | "app_user" | "partner"
    val phone: String? = null,
    val email: String? = null
)

// ── ViewModel state ────────────────────────────────────────────────────────
data class JobsState(
    val loading:            Boolean         = true,
    val jobs:               List<Job>       = emptyList(),
    val jobsPage:           Int             = 1,     // QA#70 paging
    val jobsPages:          Int             = 1,
    val jobsTotal:          Int             = 0,
    val loadingMore:        Boolean         = false,
    val selected:           Job?            = null,
    val error:              String?         = null,
    val saved:              Boolean         = false,
    val isParsing:          Boolean         = false,
    val parsedTicket:       ParsedTicket?   = null,
    val parsedSuccess:      Boolean         = false,
    val originalTicketText: String          = "",
    val techs:              List<User>      = emptyList(),
    val rosterTechs:        List<com.ultimatepro.domain.model.RosterTech> = emptyList(),
    val jobTypes:           List<Pair<String, String>> = listOf("service" to "Service", "installation" to "Installation", "maintenance" to "Maintenance", "inspection" to "Inspection", "repair" to "Repair", "emergency" to "Emergency"),  // P3.8 (key to label); replaced by GET /company/job-types
    val jobEstimates:       List<Estimate>  = emptyList(),
    val jobInvoice:         Invoice?        = null,
    val beforePhotos:       List<JobPhoto>  = emptyList(),
    val afterPhotos:        List<JobPhoto>  = emptyList(),
    val pendingBeforeUri:   Uri?            = null,
    val pendingAfterUri:    Uri?            = null,
    val duplicateCustomer:  DuplicateCustomerInfo? = null,
    val duplicateCheckDone: Boolean         = false,
    val activeConnections:  List<ContractorConnection> = emptyList(),
    val partnerActionMsg:   String?         = null,
    val reminderMsg:        String?         = null,
    val dispatchMsg:        String?         = null,
    val dispatching:        Boolean         = false,
    val completion:         JobCompletionDetails? = null,
    val customerHistory:    CustomerHistory? = null,
    val historyLoading:     Boolean         = false,
    val currentUserRole:    String?         = null,
    val perms:              Map<String, String> = emptyMap(),   // permissions build (flat, incl. toggle:*)
    val jobEvents:          List<Map<String, Any?>>? = null,
    val sendToRecipients:   List<SendToRecipient> = emptyList(),
    val sendToLoading:      Boolean         = false,
    val sendToMsg:          String?         = null,
    val parts:              List<JobPart>   = emptyList(),
    val partChoices:        List<String>    = listOf("company", "tech"),   // David's 102 items 21/22 (from the server)
    val currentUser:        User?           = null,
    val jobsPermission:     String?         = null,   // resolved jobs level (Option B)
    val newInvoiceId:       String?         = null
)

@HiltViewModel
class JobViewModel @Inject constructor(
    private val repo: CrmRepository,
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {
    private val _s = MutableStateFlow(JobsState())
    val state = _s.asStateFlow()
    private val _deleteSuccess = MutableStateFlow(false)
    val deleteSuccess = _deleteSuccess.asStateFlow()
    init {
        load()
        savedStateHandle.get<String>("ticket")?.takeIf { it.isNotBlank() }?.let { parseTicket(it) }
    }
    fun load(
        statuses: List<String>? = null,
        types: List<String>? = null,
        techIds: List<String>? = null,
        from: String? = null,
        to: String? = null,
        activityFrom: String? = null,
        activityTo: String? = null,
        partnerView: Boolean = false,
        search: String? = null,
        sort: String = "upcoming",
        page: Int = 1
    ) {
        // QA#70: remember the query so Load more fetches the next page of the SAME list.
        lastLoad = { p -> load(statuses, types, techIds, from, to, activityFrom, activityTo, partnerView, search, sort, p) }
        viewModelScope.launch {
            _s.update { if (page == 1) it.copy(loading = true) else it.copy(loadingMore = true) }
            // QA#97: "Received from partners" no longer drops the other filters; the server ANDs
            // partner_view with status/type/tech/dates, same as web.
            val r = run {
                repo.getJobs(
                    partnerView  = partnerView,
                    status       = statuses?.takeIf { it.isNotEmpty() }?.joinToString(","),
                    type         = types?.takeIf { it.isNotEmpty() }?.joinToString(","),
                    // QA#20: roster techs are keyed "r:<id>" in the same selection set (matches web).
                    techId       = techIds?.filterNot { it.startsWith("r:") }?.takeIf { it.isNotEmpty() }?.joinToString(","),
                    rosterTechId = techIds?.filter { it.startsWith("r:") }?.map { it.removePrefix("r:") }?.takeIf { it.isNotEmpty() }?.joinToString(","),
                    from         = from,
                    to           = to,
                    activityFrom = activityFrom,
                    activityTo   = activityTo,
                    search       = search,
                    sort         = sort,
                    page         = page,
                    includeAllStatuses = statuses?.contains("deleted") == true
                )
            }
            val data = (r as? Result.Success)?.data
            _s.update { st -> st.copy(
                loading = false, loadingMore = false,
                jobs = if (page == 1) data?.jobs ?: emptyList() else (st.jobs + (data?.jobs ?: emptyList())).distinctBy { it.id },
                jobsPage = data?.page ?: page, jobsPages = data?.pages ?: 1, jobsTotal = data?.total ?: 0,
                error = (r as? Result.Error)?.message) }
        }
    }
    private var lastLoad: ((Int) -> Unit)? = null
    fun loadMore() {
        val st = _s.value
        if (st.loading || st.loadingMore || st.jobsPage >= st.jobsPages) return
        lastLoad?.invoke(st.jobsPage + 1)
    }
    fun deleteJob(id: String) {
        viewModelScope.launch {
            when (val r = repo.deleteJob(id)) {
                is Result.Success -> { load(); _deleteSuccess.value = true }
                // QA#104: a refused archive (e.g. 403 for a tech) is shown, not swallowed.
                is Result.Error   -> _s.update { it.copy(dispatchMsg = r.message) }
            }
        }
    }
    fun clearDeleteSuccess() { _deleteSuccess.value = false }
    fun restoreJob(id: String) {
        viewModelScope.launch {
            repo.updateJobStatus(id, "unscheduled")
            load(statuses = listOf("deleted"))
        }
    }
    fun loadJob(id: String) {
        viewModelScope.launch {
            val r = repo.getJob(id)
            val user = repo.getCurrentUser()
            val perms = repo.getMyPermissions().ifEmpty { repo.getStoredPermissions() }
            _s.update { it.copy(
                // David 2026-12-22: the screen reloads the job each time it comes back (from the camera too);
                // with no signal that reload fails, and it used to blank the whole screen. Keep what is shown.
                selected        = (r as? Result.Success)?.data ?: it.selected?.takeIf { s -> s.id == id },
                perms           = perms,
                jobEvents       = null,
                currentUserRole = user?.role,
                currentUser     = user,
                // Reset history when loading a new job
                customerHistory = null
            ) }
            loadJobDocuments(id)
            loadPhotos(id)
            loadCompletion(id)
            loadParts(id)
        }
    }

    // Permissions build: refresh only the job (offer status) without resetting the screen.
    fun refreshJob(id: String) {
        viewModelScope.launch {
            val r = repo.getJob(id)
            if (r is Result.Success) _s.update { it.copy(selected = r.data) }
        }
    }
    fun loadJobEvents(id: String) {
        viewModelScope.launch {
            val r = repo.getJobEvents(id)
            _s.update { it.copy(jobEvents = (r as? Result.Success)?.data ?: emptyList()) }
        }
    }
    // David's 81a: in-place saves. Return true when the server accepted it; the job is refreshed.
    suspend fun saveJobField(id: String, data: Map<String, Any?>): Boolean {
        val r = repo.updateJob(id, data)
        if (r is Result.Success) refreshJob(id)
        return r is Result.Success
    }
    suspend fun saveCustomerField(customerId: String, jobId: String, data: Map<String, Any?>): Boolean {
        val r = repo.updateCustomer(customerId, data + ("job_id" to jobId))
        if (r is Result.Success) refreshJob(jobId)
        return r is Result.Success
    }

    // Item 84: stop / run again the auto dispatch on this job.
    fun dispatchAction(id: String, start: Boolean) {
        viewModelScope.launch {
            when (val r = if (start) repo.startDispatch(id) else repo.stopDispatch(id)) {
                is Result.Success -> { _s.update { it.copy(dispatchMsg = if (start) "Auto dispatch started" else "Auto dispatch stopped") }; refreshJob(id) }
                is Result.Error -> _s.update { it.copy(error = r.message) }
            }
        }
    }
    fun resendJobLink(id: String) {
        viewModelScope.launch {
            when (val r = repo.resendJobLink(id)) {
                is Result.Success -> { _s.update { it.copy(dispatchMsg = "Sent again") }; refreshJob(id) }
                is Result.Error -> _s.update { it.copy(error = r.message) }
            }
        }
    }
    fun restoreJobLink(id: String) {   // David's 104
        viewModelScope.launch {
            when (val r = repo.restoreJobLink(id)) {
                is Result.Success -> { _s.update { it.copy(dispatchMsg = "Job link turned on") }; refreshJob(id) }
                is Result.Error -> _s.update { it.copy(error = r.message) }
            }
        }
    }

    fun revokeJobLink(id: String) {
        viewModelScope.launch {
            when (val r = repo.revokeJobLink(id)) {
                is Result.Success -> { _s.update { it.copy(dispatchMsg = "Job link turned off") }; refreshJob(id) }
                is Result.Error -> _s.update { it.copy(error = r.message) }
            }
        }
    }

    fun loadCompletion(jobId: String) {
        viewModelScope.launch {
            val r = repo.getJobCompletion(jobId)
            if (r is Result.Success) _s.update { it.copy(completion = r.data) }
        }
    }

    fun confirmJobCompletion(jobId: String) {
        viewModelScope.launch {
            when (val r = repo.confirmJobCompletion(jobId)) {
                is Result.Success -> { loadCompletion(jobId); _s.update { it.copy(partnerActionMsg = "Completion confirmed") } }
                is Result.Error   -> _s.update { it.copy(error = r.message) }
            }
        }
    }
    fun loadJobDocuments(jobId: String) {
        viewModelScope.launch {
            val estimates = repo.getEstimates(jobId = jobId)
            val invoices  = repo.getInvoices(jobId = jobId)
            _s.update { it.copy(
                jobEstimates = (estimates as? Result.Success)?.data?.estimates ?: emptyList(),
                jobInvoice   = (invoices  as? Result.Success)?.data?.invoices?.firstOrNull()
            ) }
        }
    }
    private suspend fun fetchPhotos(jobId: String) {
        val before = repo.getUploads("job", jobId, "before_photo")
        val after  = repo.getUploads("job", jobId, "after_photo")
        // David 2026-12-22: a reload that fails (bad signal) keeps the photos on screen; it used to clear them.
        if (before !is Result.Success || after !is Result.Success) return
        _s.update { it.copy(
            beforePhotos = (before as? Result.Success)?.data?.map { m ->
                JobPhoto(
                    id       = m["id"].asInt() ?: 0,
                    filename = m["filename"] as? String ?: "",
                    url      = m["url"] as? String ?: "",
                    purpose  = m["purpose"] as? String ?: ""
                )
            } ?: emptyList(),
            afterPhotos = (after as? Result.Success)?.data?.map { m ->
                JobPhoto(
                    id       = m["id"].asInt() ?: 0,
                    filename = m["filename"] as? String ?: "",
                    url      = m["url"] as? String ?: "",
                    purpose  = m["purpose"] as? String ?: ""
                )
            } ?: emptyList(),
            pendingBeforeUri = null,
            pendingAfterUri  = null
        ) }
    }
    fun loadPhotos(jobId: String) { viewModelScope.launch { fetchPhotos(jobId) } }
    fun updateNotes(jobId: String, notes: String) {
        // QA#71: send "" (not null) when cleared; the server COALESCEs null back to the old notes.
        viewModelScope.launch { repo.updateJob(jobId, mapOf("notes" to notes)) }
    }
    suspend fun fetchCustomer(id: String): com.ultimatepro.domain.model.Customer? = (repo.getCustomer(id) as? Result.Success)?.data
    fun togglePortalPhoto(jobId: String, url: String, hidden: Boolean) {
        viewModelScope.launch {
            if (repo.setPortalPhoto(jobId, url, hidden) is Result.Success)
                (repo.getJob(jobId) as? Result.Success)?.data?.let { j -> _s.update { it.copy(selected = j) } }
        }
    }
    fun deletePhoto(jobId: String, filename: String) {
        viewModelScope.launch { repo.deleteUpload(filename); loadPhotos(jobId) }
    }
    fun loadTechs() {
        viewModelScope.launch {
            val r = repo.getTechnicians()
            if (r is Result.Success) _s.update { it.copy(techs = r.data) }
        }
    }
    fun loadRosterTechs() {
        viewModelScope.launch {
            val r = repo.getRosterTechs()
            if (r is Result.Success) _s.update { it.copy(rosterTechs = r.data) }
        }
    }
    // P3.8: the company's editable job-type set for the new-job chips.
    fun loadJobTypes() {
        viewModelScope.launch {
            val list = repo.getJobTypes()
            if (list.isNotEmpty()) _s.update { it.copy(jobTypes = list) }
        }
    }
    fun updateStatus(id: String, status: String, notes: String? = null, reason: String? = null) {
        viewModelScope.launch {
            val r = repo.updateJobStatus(id, status, notes, reason)
            if (r is Result.Error) _s.update { it.copy(dispatchMsg = r.message) }
            loadJob(id)
        }
    }
    fun createJob(data: Map<String, Any?>, onDone: (String) -> Unit) {
        viewModelScope.launch {
            when (val r = repo.createJob(data)) { is Result.Success -> { load(); onDone(r.data.id) }; is Result.Error -> _s.update { it.copy(error = r.message) } }
        }
    }
    fun updateJob(id: String, data: Map<String, Any?>, onDone: () -> Unit) {
        viewModelScope.launch {
            when (val r = repo.updateJob(id, data)) { is Result.Success -> { loadJob(id); onDone() }; is Result.Error -> _s.update { it.copy(error = r.message) } }
        }
    }
    fun parseTicket(text: String) {
        viewModelScope.launch {
            _s.update { it.copy(isParsing = true, error = null, originalTicketText = text) }
            when (val r = repo.parseTicket(text)) {
                is Result.Success -> {
                    val m = r.data
                    val rawPhones = (m["phone_numbers"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
                    val existingCustId = m["existing_customer_id"] as? String
                    // P2.1l Part B: 'phone' → auto-attach; 'name' (even name+address) → surface
                    // the choice without pre-attaching (default Create New). null → no match.
                    val matchType = m["match_type"] as? String
                    val ticket = ParsedTicket(
                        ticketRef          = m["ticket_ref"] as? String,
                        customerName       = m["customer_name"] as? String,
                        companyName        = m["company_name"] as? String,
                        phone              = rawPhones.firstOrNull() ?: m["phone"] as? String,
                        phoneNumbers       = rawPhones,
                        email              = m["email"] as? String,
                        address            = m["address"] as? String,
                        city               = m["city"] as? String,
                        state              = m["state"] as? String,
                        zip                = m["zip"] as? String,
                        jobTitle           = m["job_title"] as? String,
                        jobDescription     = m["job_description"] as? String,
                        scheduledDate      = m["scheduled_date"] as? String,
                        scheduledTime      = m["scheduled_time"] as? String,
                        scheduledEndTime   = m["scheduled_end_time"] as? String,
                        source             = m["source"] as? String,
                        sourceReviewLink   = m["source_review_link"] as? String,
                        existingCustomerId = existingCustId,
                        matchType          = matchType,
                        leftoverNotes      = (m["leftover_notes"] as? String)?.takeIf { it.isNotBlank() }
                    )
                    // Build duplicate customer info if an existing customer was found
                    val dupInfo = if (existingCustId != null) {
                        val cMap = m["existing_customer"] as? Map<*, *>
                        val first = cMap?.get("first_name") as? String ?: ""
                        val last  = cMap?.get("last_name")  as? String
                        val addr  = listOfNotNull(
                            cMap?.get("address") as? String,
                            cMap?.get("city")    as? String,
                            cMap?.get("state")   as? String
                        ).joinToString(", ").ifBlank { null }
                        val recentJobs = (m["existing_jobs"] as? List<*>)?.mapNotNull { j ->
                            (j as? Map<*, *>)?.let { jm ->
                                RecentJobSummary(
                                    id            = jm["id"]             as? String ?: return@mapNotNull null,
                                    jobNumber     = jm["job_number"]     as? String ?: "",
                                    title         = jm["title"]          as? String ?: "",
                                    status        = jm["status"]         as? String ?: "",
                                    scheduledStart = jm["scheduled_start"] as? String
                                )
                            }
                        } ?: emptyList()
                        DuplicateCustomerInfo(
                            customerId   = existingCustId,
                            customerName = "$first ${last ?: ""}".trim(),
                            phone        = cMap?.get("phone") as? String,
                            address      = addr,
                            recentJobs   = recentJobs
                        )
                    } else null
                    _s.update { it.copy(isParsing = false, parsedTicket = ticket, parsedSuccess = true, duplicateCustomer = dupInfo) }
                }
                is Result.Error -> _s.update { it.copy(isParsing = false, error = r.message) }
            }
        }
    }
    fun clearParsedSuccess() { _s.update { it.copy(parsedSuccess = false) } }
    fun clearError()         { _s.update { it.copy(error = null) } }
    fun clearPartnerMsg()    { _s.update { it.copy(partnerActionMsg = null) } }
    fun clearReminderMsg()   { _s.update { it.copy(reminderMsg = null) } }
    fun clearDispatchMsg()   { _s.update { it.copy(dispatchMsg = null) } }

    @SuppressLint("MissingPermission")
    fun dispatchJob(jobId: String, context: android.content.Context) {
        viewModelScope.launch {
            _s.update { it.copy(dispatching = true) }
            try {
                val fusedClient = com.google.android.gms.location.LocationServices
                    .getFusedLocationProviderClient(context)
                val deferred = CompletableDeferred<android.location.Location?>()
                fusedClient.lastLocation
                    .addOnSuccessListener { deferred.complete(it) }
                    .addOnFailureListener { deferred.complete(null) }
                val loc = deferred.await()
                val lat = loc?.latitude ?: 0.0
                val lng = loc?.longitude ?: 0.0

                when (val r = repo.dispatchJob(jobId, lat, lng)) {
                    is Result.Success -> {
                        val eta = r.data["eta"] as? String
                        // QA#143: say so when the customer text did not go out (the job is still En Route).
                        val msg = if (r.data["sms_sent"] == false)
                            "Job status updated to En Route. Customer was not texted: " +
                                ((r.data["sms_error"] as? String) ?: "the text could not be sent.")
                        else "Customer notified. Job status updated to En Route." +
                            if (eta != null && eta != "shortly") " ETA: $eta." else ""
                        _s.update { it.copy(
                            dispatching = false,
                            dispatchMsg = msg,
                            selected    = it.selected?.copy(status = "en_route")
                        ) }
                    }
                    is Result.Error -> _s.update { it.copy(dispatching = false, error = r.message) }
                }
            } catch (e: Exception) {
                _s.update { it.copy(dispatching = false, error = e.message ?: "Dispatch failed") }
            }
        }
    }

    fun loadCurrentUser() {
        viewModelScope.launch {
            val user = repo.getCurrentUser()
            if (user != null) _s.update { it.copy(currentUser = user, currentUserRole = user.role) }
            val p = repo.getMyPermissions().ifEmpty { repo.getStoredPermissions() }
            _s.update { it.copy(jobsPermission = p["jobs"], perms = if (it.perms.isEmpty()) p else it.perms) }
        }
    }

    fun arrivedJob(jobId: String) {
        viewModelScope.launch {
            when (val r = repo.arrivedJob(jobId)) {
                is Result.Success -> _s.update { it.copy(
                    // QA#143: say so when the customer text did not go out.
                    dispatchMsg = if (r.data["sms_sent"] == false)
                        "Marked arrived. Customer was not texted: " + ((r.data["sms_error"] as? String) ?: "the text could not be sent.")
                        else "Customer notified that you have arrived.",
                    selected    = it.selected?.copy(status = "in_progress")
                ) }
                is Result.Error -> _s.update { it.copy(error = r.message) }
            }
        }
    }

    fun loadParts(jobId: String) {
        viewModelScope.launch {
            val r = repo.getJobParts(jobId)
            if (r is Result.Success) _s.update { it.copy(parts = r.data) }
        }
    }

    fun loadPartChoices(jobId: String) {
        viewModelScope.launch {
            val r = repo.getPartOptions(jobId)
            if (r is Result.Success) (r.data["providers"] as? List<*>)?.mapNotNull { it as? String }?.takeIf { it.isNotEmpty() }
                ?.let { l -> _s.update { it.copy(partChoices = l) } }
        }
    }

    fun savePart(jobId: String, name: String, cost: Double, provider: String) {
        viewModelScope.launch {
            val r = repo.addJobPart(jobId, mapOf("name" to name, "cost" to cost, "provider" to provider))
            when (r) {
                is Result.Success -> loadParts(jobId)
                is Result.Error   -> _s.update { it.copy(error = r.message) }
            }
        }
    }

    fun deletePart(jobId: String, partId: String) {
        viewModelScope.launch { repo.deleteJobPart(jobId, partId); loadParts(jobId) }
    }

    // QA#73: inline Add Charge on Job Detail (web parity): append one line to the job's invoice.
    fun addChargeToJobInvoice(jobId: String, invoiceId: String, name: String, qty: Double, unitPrice: Double, onDone: () -> Unit) {
        viewModelScope.launch {
            when (val cur = repo.getInvoice(invoiceId)) {
                is Result.Success -> {
                    val existing = cur.data.line_items.map { li ->
                        mapOf("name" to li.name, "description" to li.description,
                            "quantity" to li.quantity, "unit_price" to li.unit_price,
                            "item_type" to li.item_type, "taxable" to li.taxable,
                            "tax_rate" to li.tax_rate, "image_url" to li.image_url,
                            "pricebook_id" to li.pricebook_id, "price_overridden" to li.price_overridden,
                            "total" to li.total)
                    }
                    val added = mapOf("name" to name, "quantity" to qty, "unit_price" to unitPrice,
                        "item_type" to "service", "total" to qty * unitPrice)
                    when (val r = repo.updateInvoice(invoiceId, mapOf("line_items" to existing + listOf(added)))) {
                        is Result.Success -> { _s.update { it.copy(jobInvoice = r.data, sendToMsg = "Charge added") }; onDone() }
                        is Result.Error   -> _s.update { it.copy(error = r.message) }
                    }
                }
                is Result.Error -> _s.update { it.copy(error = cur.message) }
            }
        }
    }

    // QA#73: Profit Allocation edit (web parity), office roles only.
    fun saveProfitAllocation(jobId: String, body: Map<String, Any?>, onDone: () -> Unit) {
        viewModelScope.launch {
            when (val r = repo.updateJob(jobId, body)) {
                is Result.Success -> { loadJob(jobId); _s.update { it.copy(sendToMsg = "Profit allocation saved") }; onDone() }
                is Result.Error   -> _s.update { it.copy(error = r.message) }
            }
        }
    }

    // David's 102 item 24: preview the split with the server's math (same as payroll).
    fun previewSplit(jobId: String, body: Map<String, Any?>, cb: (Map<String, Any?>?) -> Unit) {
        viewModelScope.launch {
            when (val r = repo.simulateProfit(body + ("job_id" to jobId))) {
                is Result.Success -> cb(@Suppress("UNCHECKED_CAST") (r.data["breakdown"] as? Map<String, Any?>))
                is Result.Error   -> { _s.update { it.copy(error = r.message) }; cb(null) }
            }
        }
    }

    fun createJobInvoice(jobId: String, customerId: String) {
        viewModelScope.launch {
            val r = repo.createInvoice(mapOf(
                "job_id"     to jobId,
                "customer_id" to customerId,
                "line_items"  to emptyList<Any>()
            ))
            when (r) {
                is Result.Success -> _s.update { it.copy(jobInvoice = r.data, newInvoiceId = r.data.id) }
                is Result.Error   -> _s.update { it.copy(error = r.message) }
            }
        }
    }

    fun clearNewInvoiceId() { _s.update { it.copy(newInvoiceId = null) } }

    fun updateReminderMethod(jobId: String, method: String) {
        viewModelScope.launch {
            when (repo.updateJobReminderMethod(jobId, method)) {
                is Result.Success -> _s.update { it.copy(reminderMsg = "Notifications updated", selected = it.selected?.let { j -> if (j.id == jobId) j.copy(reminder_method = method) else j }) }
                is Result.Error   -> _s.update { it.copy(reminderMsg = "Failed to change notifications") }
            }
        }
    }
    fun clearDuplicateCustomer() { _s.update { it.copy(duplicateCustomer = null, duplicateCheckDone = false, error = null) } }

    fun loadCustomerHistory(customerId: String, excludeJobId: String) {
        if (_s.value.historyLoading) return
        viewModelScope.launch {
            _s.update { it.copy(historyLoading = true) }
            when (val r = repo.getCustomerHistory(customerId, excludeJobId)) {
                is Result.Success -> _s.update { it.copy(customerHistory = r.data, historyLoading = false) }
                is Result.Error   -> _s.update { it.copy(historyLoading = false, error = r.message) }
            }
        }
    }
    fun resetDuplicateCheck()    { _s.update { it.copy(duplicateCheckDone = false) } }

    fun loadActiveConnections() {
        viewModelScope.launch {
            val r = repo.getConnections()
            if (r is Result.Success) {
                val connections = (r.data as? List<*>)?.mapNotNull { item ->
                    (item as? Map<*, *>)?.let { m ->
                        val status = m["status"] as? String ?: return@mapNotNull null
                        if (status != "active") return@mapNotNull null
                        val agreementMap = m["latest_agreement"] as? Map<*, *>
                        val hasActiveAgreement = agreementMap?.get("status") == "active"
                        if (!hasActiveAgreement) return@mapNotNull null
                        ContractorConnection(
                            id = m["id"] as? String ?: return@mapNotNull null,
                            partnerCompanyId   = m["partner_company_id"] as? String ?: "",
                            partnerCompanyName = m["partner_company_name"] as? String ?: "",
                            status             = status
                        )
                    }
                } ?: emptyList()
                _s.update { it.copy(activeConnections = connections) }
            }
        }
    }

    fun sendJobToPartner(jobId: String, partnerCompanyId: String, techPermissions: Map<String, Boolean>) {
        viewModelScope.launch {
            val body: Map<String, Any?> = mapOf(
                "partner_company_id" to partnerCompanyId,
                "tech_permissions"   to techPermissions
            )
            when (val r = repo.sendJobToPartner(jobId, body)) {
                is Result.Success -> { loadJob(jobId); _s.update { it.copy(partnerActionMsg = "Job sent to partner") } }
                is Result.Error   -> _s.update { it.copy(error = r.message) }
            }
        }
    }

    fun confirmPartnerStatus(jobId: String, action: String) {
        viewModelScope.launch {
            when (val r = repo.confirmPartnerStatus(jobId, action)) {
                is Result.Success -> { loadJob(jobId); _s.update { it.copy(partnerActionMsg = if (action == "confirm") "Status confirmed" else "Status disputed") }  }
                is Result.Error   -> _s.update { it.copy(error = r.message) }
            }
        }
    }

    // Release held (pending-review) earnings. Backend guards via canApproveEarnings.
    fun approveEarnings(jobId: String) {
        viewModelScope.launch {
            when (val r = repo.approveEarnings(jobId)) {
                is Result.Success -> { loadJob(jobId); _s.update { it.copy(partnerActionMsg = "Earnings approved") } }
                is Result.Error   -> _s.update { it.copy(error = r.message) }
            }
        }
    }

    fun loadSendToRecipients(job: Job) {
        viewModelScope.launch {
            _s.update { it.copy(sendToLoading = true, sendToRecipients = emptyList()) }
            val recipients = mutableListOf<SendToRecipient>()
            val selfId = _s.value.currentUser?.id

            // P2.36: list ALL assignable recipients — self, every team app user,
            // every roster tech, and active network partners (not just the one
            // already assigned to this job).

            // 1. Self
            _s.value.currentUser?.let { u ->
                recipients.add(SendToRecipient(u.id, "${u.fullName} (You)", "app_user", u.phone, u.email))
            }

            // 2. All team app users
            val techs = _s.value.techs.ifEmpty {
                (repo.getTechnicians() as? Result.Success)?.data?.also { list -> _s.update { s -> s.copy(techs = list) } } ?: emptyList()
            }
            techs.filter { it.id != selfId }.forEach {
                recipients.add(SendToRecipient(it.id, it.fullName, "app_user", it.phone, it.email))
            }

            // 3. All roster techs
            val roster = _s.value.rosterTechs.ifEmpty {
                (repo.getRosterTechs() as? Result.Success)?.data?.also { list -> _s.update { s -> s.copy(rosterTechs = list) } } ?: emptyList()
            }
            roster.forEach { recipients.add(SendToRecipient(it.id, it.name, "roster_tech", it.phone, it.email)) }

            // 4. Active network partners (permissions build: only with the "Send jobs to partners" switch;
            //    a 403 from the server just leaves partners out).
            val connR = if (com.ultimatepro.domain.model.canDo(_s.value.perms, "partners_send")) repo.getActiveConnectionsSimple() else null
            if (connR is Result.Success) {
                connR.data.forEach { conn -> recipients.add(SendToRecipient(conn.partnerId, conn.partnerName, "partner")) }
            }

            _s.update { it.copy(sendToLoading = false, sendToRecipients = recipients) }
        }
    }

    // P2.36: send job details to the PICKED tech (roster OR app user) via the
    // backend notify-tech route, which carries the P3.6 content contract. The
    // backend now handles method 'both' directly, so no client-side fan-out.
    fun notifyTech(jobId: String, techId: String, techType: String, method: String, techName: String) {
        // QA#67: NonCancellable so the send still completes when Save & Send closes the form right after.
        viewModelScope.launch(kotlinx.coroutines.NonCancellable) {
            when (val r = repo.notifyTech(jobId, techId, techType, method)) {
                is Result.Success -> _s.update { it.copy(sendToMsg = "Job details sent to $techName") }
                is Result.Error   -> _s.update { it.copy(error = r.message) }
            }
        }
    }

    fun clearSendToMsg() { _s.update { it.copy(sendToMsg = null) } }
    fun say(msg: String) { _s.update { it.copy(sendToMsg = msg) } }
    // David 2026-12-23: change a closed job's close date (Can reopen jobs). PATCH /jobs/:id/close-date.
    fun setCloseDate(jobId: String, date: String, done: (Boolean) -> Unit) {
        viewModelScope.launch {
            when (val r = repo.setCloseDate(jobId, date)) {
                is Result.Success -> { say("Close date changed"); loadJob(jobId); done(true) }
                is Result.Error   -> { say(r.message ?: "Could not change the close date"); done(false) }
            }
        }
    }

    fun loadPartnerJobs() {
        viewModelScope.launch {
            _s.update { it.copy(loading = true) }
            val r = repo.getPartnerJobs()
            _s.update { it.copy(loading = false, jobs = (r as? Result.Success)?.data?.jobs ?: emptyList(), error = (r as? Result.Error)?.message) }
        }
    }

    /** Phone-based duplicate detection for manual form saves (no paste ticket).
     *  Sets duplicateCustomer if found, then sets duplicateCheckDone = true either way. */
    fun checkDuplicateByPhone(phone: String) {
        viewModelScope.launch {
            val r = repo.getCustomers(search = phone)
            val match = (r as? Result.Success)?.data?.customers?.firstOrNull { c ->
                c.phone == phone || c.phone2 == phone
            }
            if (match != null) {
                val jobs = repo.getJobs(custId = match.id)
                val recentJobs = (jobs as? Result.Success)?.data?.jobs?.take(3)?.map { j ->
                    RecentJobSummary(j.id, j.job_number, j.title, j.status, j.scheduled_start)
                } ?: emptyList()
                _s.update { it.copy(
                    duplicateCustomer  = DuplicateCustomerInfo(match.id, match.fullName, match.phone, match.fullAddress.ifBlank { null }, recentJobs),
                    duplicateCheckDone = true
                ) }
            } else {
                _s.update { it.copy(duplicateCheckDone = true) }
            }
        }
    }

    fun createJobWithCustomer(jobData: Map<String, Any?>, customerData: Map<String, Any?>?, extraPhones: List<String> = emptyList(), extraEmails: List<String> = emptyList(), onDone: (String) -> Unit) {
        viewModelScope.launch {
            var cid = jobData["customer_id"] as? String
            if (cid == null && customerData != null) {
                when (val r = repo.createCustomer(customerData)) {
                    is Result.Success -> cid = r.data.id
                    is Result.Error -> { _s.update { it.copy(error = r.message) }; return@launch }
                }
            }
            if (cid == null) { _s.update { it.copy(error = "Customer name is required") }; return@launch }
            when (val r = repo.createJob(jobData + mapOf("customer_id" to cid))) {
                is Result.Success -> {
                    val customerId = cid!!
                    extraPhones.filter { it.isNotBlank() }.forEach { ph ->
                        repo.addCustomerContact(customerId, "phone", ph, "mobile")
                    }
                    extraEmails.filter { it.isNotBlank() }.forEach { em ->
                        repo.addCustomerContact(customerId, "email", em, "personal")
                    }
                    load()
                    onDone(r.data.id)
                }
                is Result.Error -> _s.update { it.copy(error = r.message) }
            }
        }
    }
}

// ── Smart helpers for the Jobs dashboard ───────────────────────────────────
// Date helpers return ISO 8601 (local-naive) strings so the backend's TIMESTAMPTZ
// comparison treats them as the device's local wall clock.

private fun isoDate(cal: Calendar): String =
    "%04d-%02d-%02d".format(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))

/** Returns (from, to) ISO 8601 bounds for a named range. Monday-Sunday week boundary. */
internal fun dateBoundsFor(
    range: String,
    customFrom: String? = null,
    customTo: String? = null
): Pair<String?, String?> {
    val cal = Calendar.getInstance()
    return when (range) {
        "today" -> {
            val d = isoDate(cal)
            "${d}T00:00:00" to "${d}T23:59:59"
        }
        "yesterday" -> {
            cal.add(Calendar.DATE, -1)
            val d = isoDate(cal)
            "${d}T00:00:00" to "${d}T23:59:59"
        }
        "this_week" -> {
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            val daysToMon = (dow - Calendar.MONDAY + 7) % 7
            cal.add(Calendar.DATE, -daysToMon)
            val from = isoDate(cal)
            cal.add(Calendar.DATE, 6)
            val to = isoDate(cal)
            "${from}T00:00:00" to "${to}T23:59:59"
        }
        "last_week" -> {
            val dow = cal.get(Calendar.DAY_OF_WEEK)
            val daysToMon = (dow - Calendar.MONDAY + 7) % 7
            cal.add(Calendar.DATE, -daysToMon - 7)
            val from = isoDate(cal)
            cal.add(Calendar.DATE, 6)
            val to = isoDate(cal)
            "${from}T00:00:00" to "${to}T23:59:59"
        }
        "this_month" -> {
            val y = cal.get(Calendar.YEAR); val m = cal.get(Calendar.MONTH) + 1
            val last = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
            "%04d-%02d-01T00:00:00".format(y, m) to "%04d-%02d-%02dT23:59:59".format(y, m, last)
        }
        "last_30d" -> {
            val nowD = isoDate(cal)
            cal.add(Calendar.DATE, -30)
            val fromD = isoDate(cal)
            "${fromD}T00:00:00" to "${nowD}T23:59:59"
        }
        "custom" -> {
            (customFrom?.let { "${it}T00:00:00" }) to (customTo?.let { "${it}T23:59:59" })
        }
        else -> null to null  // "all"
    }
}

private fun todayIso(): String = isoDate(Calendar.getInstance())

/** Pick "upcoming" (next-task-first) for forward windows, "recent" for past-only windows. */
private fun sortFor(dateRange: String, customTo: String?): String = when (dateRange) {
    "yesterday", "last_week" -> "recent"
    "custom" -> if (customTo != null && customTo < todayIso()) "recent" else "upcoming"
    else -> "upcoming"
}

/** Humanize an ISO datetime: null → "Unscheduled", today → "Today, 2:00 PM", etc. */
@SuppressLint("SimpleDateFormat")
private fun humanizeScheduled(iso: String?): String {
    if (iso.isNullOrBlank()) return "Unscheduled"
    val date = try { java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX").parse(iso) }
        catch (_: Exception) { try { java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss").parse(iso) } catch (_: Exception) { null } }
        ?: return "Unscheduled"
    val tdy = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    val schedDay = Calendar.getInstance().apply {
        time = date
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }
    val daysDiff = ((schedDay.timeInMillis - tdy.timeInMillis) / (1000L * 60 * 60 * 24)).toInt()
    val timeFmt = java.text.SimpleDateFormat("h:mm a").format(date)
    return when {
        daysDiff == 0 -> "Today, $timeFmt"
        daysDiff == 1 -> "Tomorrow, $timeFmt"
        daysDiff in -6..6 -> "${java.text.SimpleDateFormat("EEE, MMM d").format(date)} · $timeFmt"
        else -> "${java.text.SimpleDateFormat("MMM d, yyyy").format(date)} · $timeFmt"
    }
}

// ── Job List ───────────────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JobListScreen(onJob: (String) -> Unit, onNewJob: () -> Unit, vm: JobViewModel = hiltViewModel()) {
    val state by vm.state.collectAsState()
    // "Can create new jobs" switch: no New Job entry without it (the server refuses it too).
    val authVm: com.ultimatepro.ui.auth.AuthViewModel = hiltViewModel()
    val listPerms by authVm.permissions.collectAsState()
    val canCreateJob = com.ultimatepro.domain.model.canDo(listPerms, "create_jobs")
    var search       by remember { mutableStateOf("") }
    var dateRange    by remember { mutableStateOf("today") }
    var customFrom   by remember { mutableStateOf<String?>(null) }
    var customTo     by remember { mutableStateOf<String?>(null) }
    var selectedStatuses by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedTechIds  by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedTypes    by remember { mutableStateOf<Set<String>>(emptySet()) } // P3.8: job-type filter
    var partnerView      by remember { mutableStateOf(false) }
    var showFilterDialog by remember { mutableStateOf(false) }
    var showCustomDateDialog by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }
    var resumeKey by remember { mutableIntStateOf(0) }

    val dateChips = listOf(
        "today" to "Today",
        "yesterday" to "Yesterday",
        "this_week" to "This Week",
        "last_week" to "Last Week",
        "this_month" to "This Month",
        "last_30d" to "Last 30d",
        "custom" to "Custom",
        "all" to "All"
    )
    val activeFilterCount = selectedStatuses.size + selectedTechIds.size + selectedTypes.size + (if (partnerView) 1 else 0)

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeKey++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) { vm.loadTechs(); vm.loadRosterTechs(); vm.loadJobTypes(); vm.loadCurrentUser() } // P3.8: job-type filter options; QA#20 roster techs; QA#40 my company

    val pullState = rememberPullToRefreshState()

    val doLoad: () -> Unit = {
        val (from, to) = dateBoundsFor(dateRange, customFrom, customTo)
        vm.load(
            statuses     = selectedStatuses.toList().takeIf { it.isNotEmpty() },
            types        = selectedTypes.toList().takeIf { it.isNotEmpty() },
            techIds      = selectedTechIds.toList().takeIf { it.isNotEmpty() },
            activityFrom = from,
            activityTo   = to,
            partnerView  = partnerView,
            search       = search.trim().takeIf { it.isNotEmpty() },   // QA#70: server search (all pages)
            sort         = sortFor(dateRange, customTo)
        )
    }
    // QA#70: debounce typing, then search on the server instead of filtering the first 50 only.
    var searchKey by remember { mutableStateOf("") }
    LaunchedEffect(search) { kotlinx.coroutines.delay(400); searchKey = search.trim() }
    LaunchedEffect(dateRange, customFrom, customTo, selectedStatuses, selectedTechIds, selectedTypes, partnerView, resumeKey, searchKey) { doLoad() }
    if (pullState.isRefreshing) { LaunchedEffect(Unit) { doLoad() } }
    LaunchedEffect(state.loading) { if (!state.loading && pullState.isRefreshing) pullState.endRefresh() }

    // QA#70: the server already applied the search (all pages), so show what it returned.
    val displayedJobs = state.jobs

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            Column {
                TopAppBar(
                    title   = { Text("Jobs", fontWeight = FontWeight.Bold) },
                    actions = { if (canCreateJob) IconButton(onClick = onNewJob) { Icon(Icons.Default.Add, null) } }
                )

                // Date chip row + filter dropdown trigger
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    androidx.compose.foundation.lazy.LazyRow(
                        Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(dateChips) { (key, label) ->
                            val displayLabel = if (key == "custom" && customFrom != null && customTo != null)
                                "$customFrom → $customTo" else label
                            FilterChip(
                                selected = dateRange == key,
                                onClick  = {
                                    if (key == "custom") {
                                        showCustomDateDialog = true
                                    } else {
                                        dateRange = key
                                        customFrom = null; customTo = null
                                    }
                                },
                                label    = { Text(displayLabel) },
                                colors   = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = AppColors.Blue,
                                    selectedLabelColor     = Color.White
                                )
                            )
                        }
                    }
                    Box {
                        IconButton(onClick = { showFilterDialog = true }) {
                            Icon(Icons.Default.FilterList, contentDescription = "Filters")
                        }
                        if (activeFilterCount > 0) {
                            Surface(
                                color = AppColors.Blue,
                                shape = CircleShape,
                                modifier = Modifier.align(Alignment.TopEnd).offset(x = (-2).dp, y = 4.dp).size(16.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        activeFilterCount.toString(),
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                SearchField(
                    value    = search,
                    onValueChange = { search = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp)
                )

                ShineHairline()
            }
        },
        floatingActionButton = {
            if (canCreateJob) AppButton(onClick = onNewJob, label = "New Job", leadingIcon = Icons.Default.Add)
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).nestedScroll(pullState.nestedScrollConnection)) {
            when {
                state.loading -> LoadingView()
                state.error != null -> ErrorView(state.error!!, onRetry = { doLoad() })
                displayedJobs.isEmpty() -> Column(
                    Modifier.fillMaxSize().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(Icons.Default.WorkOutline, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f))
                    Spacer(Modifier.height(16.dp))
                    Text("No jobs found", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text("Try a different filter or date range", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(displayedJobs, key = { it.id }) { job ->
                        JobListCard(
                            myCompanyId = state.currentUser?.company_id.orEmpty(),
                            job       = job,
                            onClick   = { if (job.status != "deleted") onJob(job.id) },
                            onRestore = { vm.restoreJob(job.id) }
                        )
                    }
                    if (state.jobsPage < state.jobsPages) item {
                        AppButton(onClick = { vm.loadMore() }, label = "Load more (${state.jobs.size} of ${state.jobsTotal})",
                            loading = state.loadingMore, fillMaxWidth = true)
                    }
                    item { Spacer(Modifier.height(80.dp)) }
                }
            }
            PullToRefreshContainer(state = pullState, modifier = Modifier.align(Alignment.TopCenter))
        }
    }

    if (showCustomDateDialog) {
        CustomDateRangeDialog(
            initialFrom = customFrom,
            initialTo   = customTo,
            onApply     = { f, t ->
                customFrom = f; customTo = t; dateRange = "custom"
                showCustomDateDialog = false
            },
            onDismiss   = { showCustomDateDialog = false }
        )
    }
    if (showFilterDialog) {
        StatusTechFilterDialog(
            techs            = state.techs,
            rosterTechs      = state.rosterTechs,
            jobTypes         = state.jobTypes,
            initialStatuses  = selectedStatuses,
            initialTechIds   = selectedTechIds,
            initialTypes     = selectedTypes,
            initialPartnerView = partnerView,
            showTechs        = com.ultimatepro.domain.model.seesAllJobs(listPerms),
            onApply = { ss, st, ty, pv ->
                selectedStatuses = ss; selectedTechIds = st; selectedTypes = ty; partnerView = pv
                showFilterDialog = false
            },
            onClear = {
                selectedStatuses = emptySet(); selectedTechIds = emptySet(); selectedTypes = emptySet(); partnerView = false
                showFilterDialog = false
            },
            onDismiss = { showFilterDialog = false }
        )
    }
}

@Composable
private fun JobListCard(job: Job, onClick: () -> Unit, onRestore: () -> Unit, myCompanyId: String = "") {
    // QA#40: same sender/receiver test as Job Detail (sent_by is the SENDER itself on the server).
    val isPartnerReceiver = job.sent_to_company_id != null && job.sent_to_company_id == myCompanyId
    val isPartnerSender   = job.sent_to_company_id != null && myCompanyId.isNotEmpty() && job.sent_to_company_id != myCompanyId
    val isDeleted = job.status == "deleted"
    val sc = if (isDeleted) AppColors.Red else AppColors.jobStatus(job.status)
    Card(
        onClick   = { if (!isDeleted) onClick() },
        modifier  = Modifier.fillMaxWidth(),
        shape     = RoundedCornerShape(14.dp),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Row(Modifier.fillMaxWidth()) {
            AccentBar(sc)
            Column(Modifier.padding(14.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (isPartnerReceiver) {
                    Surface(color = AppColors.Green.copy(alpha = 0.12f), shape = RoundedCornerShape(8.dp)) {
                        Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Inbox, null, Modifier.size(12.dp), tint = AppColors.Green)
                            Spacer(Modifier.width(4.dp))
                            Text("From ${job.sent_by_company_name}", style = MaterialTheme.typography.labelSmall, color = AppColors.Green, fontWeight = FontWeight.Medium)
                        }
                    }
                } else if (isPartnerSender) {
                    Surface(color = AppColors.Blue.copy(alpha = 0.10f), shape = RoundedCornerShape(8.dp)) {
                        Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Sent to ${job.sent_to_company_name}", style = MaterialTheme.typography.labelSmall, color = AppColors.Blue, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                // Row 1: number + type chip + (priority/archived right)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(job.job_number, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    Surface(color = AppColors.Blue.copy(alpha = 0.10f), shape = RoundedCornerShape(6.dp)) {
                        Text(
                            job.type.replaceFirstChar { it.uppercase() },
                            style = MaterialTheme.typography.labelSmall,
                            color = AppColors.Blue,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    when {
                        isDeleted -> StatusBadge("Archived", AppColors.Red, small = true)
                        job.priority == "urgent" || job.priority == "high" -> PriorityBadge(job.priority)
                    }
                }

                // Row 2: customer name + member badge
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        job.customerName,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.sp,
                        modifier = Modifier.weight(1f, fill = false),
                        maxLines = 1
                    )
                    if (job.membership_id != null) {
                        Spacer(Modifier.width(6.dp))
                        Surface(color = AppColors.Gold.copy(alpha = 0.18f), shape = RoundedCornerShape(8.dp)) {
                            Text(
                                "⭐ Member",
                                style = MaterialTheme.typography.labelSmall,
                                color = AppColors.Gold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                // Row 3: address (only if present)
                val addrParts = listOfNotNull(
                    job.address?.takeIf { it.isNotBlank() },
                    job.city?.takeIf { it.isNotBlank() }
                )
                if (addrParts.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.LocationOn, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(4.dp))
                        Text(
                            addrParts.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }

                // Row 4: scheduled / status / tech (or Restore if deleted)
                if (isDeleted) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        AppButton(onClick = onRestore, label = "Restore", ghost = true, labelColor = Color(0xFFD97706))
                    }
                } else {
                    // Large phone text: "Created Dec 25" does not fit beside the status and tech, so it gets its own line.
                    val createdAlone = job.scheduled_start.isNullOrBlank() && job.created_at != null &&
                        androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.15f
                    if (createdAlone) Text(
                        "Created ${formatJobInstant(job.created_at, job.effective_timezone, "MMM d")}",
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (!createdAlone) Icon(Icons.Default.CalendarMonth, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!createdAlone) Spacer(Modifier.width(4.dp))
                        // TZ display fix: render the list time in the job's zone (same helper as
                        // Calendar + Job Detail), not the old SimpleDateFormat device-local path.
                        // David 2026-12-25: with no scheduled date the card shows the day the job was made
                        // (the status is already on the right).
                        val schedText = if (job.scheduled_start.isNullOrBlank())
                            job.created_at?.let { "Created " + formatJobInstant(it, job.effective_timezone, "MMM d") } ?: "Unscheduled"
                            else job.scheduled_end?.takeIf { it != job.scheduled_start }?.let { end ->  // P2.19 window
                                "${formatJobInstant(job.scheduled_start, job.effective_timezone, "MMM d · h:mm a")} – ${formatJobInstant(end, job.effective_timezone, "h:mm a zzz")}"
                            } ?: formatJobInstant(job.scheduled_start, job.effective_timezone, "MMM d · h:mm a zzz")
                        // David 2026-12-23 (larger phone text): the date took all the room first and the
                        // status was left a sliver, so "Unscheduled" broke letter by letter. Now the status
                        // and tech keep their one line and the date fits the space that is left.
                        if (createdAlone) Spacer(Modifier.weight(1f)) else com.ultimatepro.ui.common.FitText(
                            schedText,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (job.scheduled_start.isNullOrBlank())
                                MaterialTheme.colorScheme.onSurfaceVariant
                            else MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.size(8.dp).clip(CircleShape).background(sc))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            job.statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = sc,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false
                        )
                        (job.techName ?: job.roster_tech_name)?.let {   // QA#99: roster techs too
                            Spacer(Modifier.width(8.dp))
                            com.ultimatepro.ui.common.FitText(
                                it,
                                modifier = Modifier.widthIn(max = 120.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomDateRangeDialog(
    initialFrom: String?,
    initialTo: String?,
    onApply: (String?, String?) -> Unit,
    onDismiss: () -> Unit
) {
    var fromDate by remember { mutableStateOf(initialFrom) }
    var toDate   by remember { mutableStateOf(initialTo) }
    var pickerTarget by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom Date Range") },
        text = {
            Column {
                AppButton(onClick = { pickerTarget = "from" }, label = "From: ${fromDate ?: "Pick start date"}", modifier = Modifier.fillMaxWidth(), leadingIcon = Icons.Default.CalendarMonth)
                Spacer(Modifier.height(8.dp))
                AppButton(onClick = { pickerTarget = "to" }, label = "To: ${toDate ?: "Pick end date"}", modifier = Modifier.fillMaxWidth(), leadingIcon = Icons.Default.CalendarMonth)
            }
        },
        confirmButton = {
            AppButton(onClick = { if (fromDate != null && toDate != null) onApply(fromDate, toDate) }, enabled = fromDate != null && toDate != null, label = "Apply")
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") }
    )

    if (pickerTarget != null) {
        val state = rememberMondayDatePickerState()
        DatePickerDialog(
            onDismissRequest = { pickerTarget = null },
            confirmButton = {
                AppButton(onClick = {
                    state.selectedDateMillis?.let { millis ->
                        val cal = Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { timeInMillis = millis }
                        val iso = "%04d-%02d-%02d".format(
                            cal.get(Calendar.YEAR),
                            cal.get(Calendar.MONTH) + 1,
                            cal.get(Calendar.DAY_OF_MONTH)
                        )
                        if (pickerTarget == "from") fromDate = iso else toDate = iso
                    }
                    pickerTarget = null
                }, label = "OK")
            },
            dismissButton = { AppButton(onClick = { pickerTarget = null }, label = "Cancel") }
        ) { MondayDatePicker(state = state) }
    }
}

@Composable
private fun StatusTechFilterDialog(
    techs: List<User>,
    rosterTechs: List<com.ultimatepro.domain.model.RosterTech> = emptyList(),
    jobTypes: List<Pair<String, String>>,
    initialStatuses: Set<String>,
    initialTechIds: Set<String>,
    initialTypes: Set<String>,
    initialPartnerView: Boolean,
    showTechs: Boolean = true,   // own-jobs people: no company-wide technician filter
    onApply: (Set<String>, Set<String>, Set<String>, Boolean) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    var ss by remember { mutableStateOf(initialStatuses) }
    var st by remember { mutableStateOf(initialTechIds) }
    var ty by remember { mutableStateOf(initialTypes) }
    var pv by remember { mutableStateOf(initialPartnerView) }

    // QA#19: Unscheduled added first, matching web STATUS_OPTIONS (lib/dateRanges.js).
    val statusOptions = listOf(
        "unscheduled" to "Unscheduled",
        "scheduled" to "Scheduled",
        "en_route" to "En Route",
        "in_progress" to "In Progress",
        "holding" to "Holding",
        "follow_up" to "Follow-up",
        "completed" to "Completed",
        "cancelled" to "Cancelled",
        "deleted" to "Deleted"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Filters") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                SectionLabel("STATUS")
                statusOptions.forEach { (key, label) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { ss = if (ss.contains(key)) ss - key else ss + key },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = ss.contains(key), onCheckedChange = { c -> ss = if (c) ss + key else ss - key })
                        val sc = if (key == "deleted") AppColors.Red else AppColors.jobStatus(key)
                        Box(Modifier.size(8.dp).clip(CircleShape).background(sc))
                        Spacer(Modifier.width(6.dp))
                        Text(label)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clickable { pv = !pv },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(checked = pv, onCheckedChange = { pv = it })
                    Icon(Icons.Default.Inbox, null, Modifier.size(14.dp), tint = AppColors.Green)
                    Spacer(Modifier.width(6.dp))
                    Text("Received (from partners)")
                }
                if (showTechs) {
                Spacer(Modifier.height(12.dp))
                SectionLabel("TECHNICIAN")
                if (techs.isEmpty() && rosterTechs.isEmpty()) {
                    Text(
                        "No technicians",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 4.dp)
                    )
                } else {
                    techs.forEach { t ->
                        val name = "${t.first_name} ${t.last_name}".trim().ifBlank { t.email.ifBlank { t.id.take(8) } }
                        Row(
                            Modifier.fillMaxWidth().clickable { st = if (st.contains(t.id)) st - t.id else st + t.id },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = st.contains(t.id), onCheckedChange = { c -> st = if (c) st + t.id else st - t.id })
                            Text(name)
                        }
                    }
                    // QA#20: roster techs (no app login) are filterable too, keyed "r:<id>".
                    rosterTechs.forEach { rt ->
                        val key = "r:${rt.id}"
                        Row(
                            Modifier.fillMaxWidth().clickable { st = if (st.contains(key)) st - key else st + key },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = st.contains(key), onCheckedChange = { c -> st = if (c) st + key else st - key })
                            Text(rt.name.ifBlank { rt.id.take(8) })
                        }
                    }
                }
                }
                if (jobTypes.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    SectionLabel("JOB TYPE")
                    jobTypes.forEach { (key, label) ->
                        Row(
                            Modifier.fillMaxWidth().clickable { ty = if (ty.contains(key)) ty - key else ty + key },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = ty.contains(key), onCheckedChange = { c -> ty = if (c) ty + key else ty - key })
                            Text(label)
                        }
                    }
                }
            }
        },
        confirmButton = { AppButton(onClick = { onApply(ss, st, ty, pv) }, label = "Apply") },
        dismissButton = {
            Row {
                AppButton(onClick = onClear, label = "Clear All")
                Spacer(Modifier.width(4.dp))
                AppButton(onClick = onDismiss, label = "Cancel")
            }
        }
    )
}

// ── Job Detail ─────────────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class, ExperimentalPermissionsApi::class)
@Composable
fun JobDetailScreen(
    jobId:            String,
    onBack:           () -> Unit,
    onCustomer:       (String) -> Unit,
    onInvoice:        (String) -> Unit,
    onEdit:           () -> Unit,
    onComplete:       () -> Unit = {},
    onPayment:        (String) -> Unit = {},
    onCreateEstimate: () -> Unit = {},
    onViewEstimate:   (String) -> Unit = {},
    onViewInvoice:    (String) -> Unit = {},
    onLinkedJob:      (String) -> Unit = {},
    onSmsThread:      (String) -> Unit = {},
    vm: JobViewModel = hiltViewModel(),
    smsVm: PhoneViewModel = hiltViewModel()
) {
    val state         by vm.state.collectAsState()
    val deleteSuccess by vm.deleteSuccess.collectAsState()
    val ctx = LocalContext.current
    var photoToDelete       by remember { mutableStateOf<String?>(null) }   // QA#72
    var showAddCharge       by remember { mutableStateOf(false) }           // QA#73
    var showProfitEdit      by remember { mutableStateOf(false) }           // QA#73
    var selectedTab         by remember { mutableStateOf(0) }
    var showStatus          by remember { mutableStateOf(false) }
    var showCancelJob       by remember { mutableStateOf(false) }   // David's 102
    var showPaymentPrompt   by remember { mutableStateOf(false) }
    var showDeleteConfirm   by remember { mutableStateOf(false) }
    var showSendToDialog    by remember { mutableStateOf(false) }
    var showTechPerms       by remember { mutableStateOf(false) }
    var showCompletionSheet   by remember { mutableStateOf(false) }
    var showDispatchConfirm   by remember { mutableStateOf(false) }
    var showArrivedConfirm    by remember { mutableStateOf(false) }
    var showAddPartDialog     by remember { mutableStateOf(false) }
    var showManualClose       by remember { mutableStateOf(false) }   // David 2026-12-18 (2)
    var closeDateEdit         by remember { mutableStateOf<String?>(null) }   // David 2026-12-23
    var savingCloseDate       by remember { mutableStateOf(false) }
    var historyViewerUrl      by remember { mutableStateOf<String?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(jobId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.loadJob(jobId) }
    }
    LaunchedEffect(deleteSuccess) {
        if (deleteSuccess) { vm.clearDeleteSuccess(); onBack() }
    }
    val job             = state.selected
    // QA#40: who is the partner SENDER vs RECEIVER. The server sets sent_by_company_id to the
    // sending company itself (jobs.js send-to-partner), so the old "sender = sent_by == null"
    // test made the sender see "Received from <self>" and lose Confirm/Dispute + Confirm
    // Completion. Correct test (same as web): receiver = sent_to is MY company; sender = the
    // job went to a partner and I'm not that partner.
    LaunchedEffect(Unit) { vm.loadCurrentUser() }
    val myCompanyId       = state.currentUser?.company_id.orEmpty()
    val isPartnerReceiver = job?.sent_to_company_id != null && job.sent_to_company_id == myCompanyId
    val isPartnerSender   = job?.sent_to_company_id != null && myCompanyId.isNotEmpty() && job.sent_to_company_id != myCompanyId
    val jobEstimates    = state.jobEstimates
    val jobInvoice      = state.jobInvoice
    val beforePhotos    = state.beforePhotos
    val afterPhotos     = state.afterPhotos
    val queued by com.ultimatepro.data.photos.PhotoUploadQueue.items.collectAsState()
    val jobQueued = queued.filter { it.jobId == jobId }
    LaunchedEffect(Unit) { com.ultimatepro.data.photos.PhotoUploadQueue.refresh(ctx) }
    var lastQueued by remember { mutableStateOf(jobQueued.size) }
    LaunchedEffect(jobQueued.size) { if (jobQueued.size < lastQueued) vm.loadPhotos(jobId); lastQueued = jobQueued.size }
    val completion       = state.completion

    // TASK 2A: notes editing
    var notesText  by remember(job?.notes) { mutableStateOf(job?.notes ?: "") }
    var savedNotes by remember(job?.notes) { mutableStateOf(job?.notes ?: "") }

    // TASK 2D: camera/gallery pickers
    val scope  = rememberCoroutineScope()
    val snack  = remember { SnackbarHostState() }
    val partnerActionMsg = state.partnerActionMsg
    LaunchedEffect(partnerActionMsg) {
        if (partnerActionMsg != null) { snack.showSnackbar(partnerActionMsg); vm.clearPartnerMsg() }
    }
    val reminderMsg = state.reminderMsg
    LaunchedEffect(reminderMsg) {
        if (reminderMsg != null) { snack.showSnackbar(reminderMsg); vm.clearReminderMsg() }
    }
    val dispatchMsg = state.dispatchMsg
    LaunchedEffect(dispatchMsg) {
        if (dispatchMsg != null) { snack.showSnackbar(dispatchMsg); vm.clearDispatchMsg() }
    }
    val sendToMsg = state.sendToMsg
    LaunchedEffect(sendToMsg) {
        if (sendToMsg != null) { snack.showSnackbar(sendToMsg); vm.clearSendToMsg() }
    }
    val newInvoiceId = state.newInvoiceId
    LaunchedEffect(newInvoiceId) {
        if (newInvoiceId != null) { vm.clearNewInvoiceId(); onViewInvoice(newInvoiceId) }
    }
    var photoTarget  by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("before_photo") }
    var cameraUri    by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Uri?>(null) }
    var viewerPhoto  by remember { mutableStateOf<JobPhoto?>(null) }
    // Save uploaded photo to device gallery (Pictures/UltimatePro)
    val saveToGallery: (ByteArray, String, String) -> Unit = { bytes, jId, purpose ->
        try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "job_${jId}_${purpose}_${System.currentTimeMillis()}.jpg")
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/UltimatePro")
            }
            val imgUri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            imgUri?.let { ctx.contentResolver.openOutputStream(it)?.use { stream -> stream.write(bytes) } }
        } catch (_: Exception) { /* gallery save is best-effort */ }
    }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success) {
            cameraUri?.let { u ->
                val target = photoTarget
                com.ultimatepro.data.photos.PhotoUploadQueue.add(ctx, jobId, target, u) { bytes -> saveToGallery(bytes, jobId, target) }
            }
        }
    }
    val cameraPermState = rememberPermissionState(android.Manifest.permission.CAMERA) { granted ->
        if (granted) {
            val dir  = File(ctx.cacheDir, "photos").also { it.mkdirs() }
            val file = File.createTempFile("photo_", ".jpg", dir)
            cameraUri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            cameraUri?.let { cameraLauncher.launch(it) }
        } else {
            scope.launch { snack.showSnackbar("Camera permission required") }
        }
    }
    val launchCamera: () -> Unit = {
        if (cameraPermState.status.isGranted) {
            val dir  = File(ctx.cacheDir, "photos").also { it.mkdirs() }
            val file = File.createTempFile("photo_", ".jpg", dir)
            cameraUri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            cameraUri?.let { cameraLauncher.launch(it) }
        } else {
            cameraPermState.launchPermissionRequest()
        }
    }

    // FIX 2: PickVisualMedia requires API 33+; fall back to GetContent on older devices
    val galleryLauncherNew = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { u -> com.ultimatepro.data.photos.PhotoUploadQueue.add(ctx, jobId, photoTarget, u) }   // already on the phone: no second gallery copy
    }
    val galleryLauncherOld = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { u -> com.ultimatepro.data.photos.PhotoUploadQueue.add(ctx, jobId, photoTarget, u) }   // already on the phone: no second gallery copy
    }
    val launchGallery: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            galleryLauncherNew.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } else {
            galleryLauncherOld.launch("image/*")
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
        Column {
        TopAppBar(
            title = { Text(job?.job_number ?: "Job Detail", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } },
            actions = { job?.let {
                // P2.1b item 3: Dispatch icon mirrors web (JobDetail.jsx) — shown for
                // unscheduled/scheduled, no cust_phone gate. Same POST /jobs/:id/dispatch
                // (geolocation-or-omit via FusedLocation in dispatchJob).
                if (job.status in listOf("unscheduled", "scheduled")) {
                    IconButton(onClick = { showDispatchConfirm = true }) {
                        Icon(Icons.Default.Navigation, "Dispatch", tint = MaterialTheme.colorScheme.primary)
                    }
                }
                if (job.status == "en_route") {
                    IconButton(onClick = { showArrivedConfirm = true }) {
                        Icon(Icons.Default.LocationOn, "Arrived", tint = AppColors.Green)
                    }
                }
                if (job.status != "deleted" && (state.jobsPermission ?: "full") == "full")   // QA#104: same gate as web
                    IconButton(onClick = { showDeleteConfirm = true }) { Icon(Icons.Default.Delete, "Archive job", tint = AppColors.Red) }
                IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit job") }
                // P2.1b item 2: removed the duplicate top-bar status (Update) icon —
                // the inline status control (tap the status pill below) is the single way.
            } }
        )
        ShineHairline()
        }
    }) { padding ->
        if (job == null) { LoadingView(); return@Scaffold }
        val sc = AppColors.jobStatus(job.status)

        // History gate (permissions build; mirrors web JobDetail.jsx): by the person's switches, not
        // the role name. Own-jobs people also honour the per-job view_history switch.
        val currentRole    = state.currentUserRole ?: "technician"
        val perms          = state.perms
        val isTech         = !com.ultimatepro.domain.model.canPermission(perms, "jobs", "full")
        val jobHistOk      = !isTech || job.tech_permissions["view_history"] != false
        val canCustHistory = com.ultimatepro.domain.model.canDo(perms, "customer_history") && jobHistOk
        val canJobHistory  = com.ultimatepro.domain.model.canDo(perms, "job_history") && jobHistOk
        val canViewHistory = canCustHistory || canJobHistory
        // While a roster tech offer waits for an answer, refresh every 10 s (Accepted / Rejected shows on its own).
        LaunchedEffect(job.latest_offer?.status, job.dispatch?.status) {
            while (job.latest_offer?.status == "sent" || job.dispatch?.status == "running") { kotlinx.coroutines.delay(10_000); vm.refreshJob(jobId) }
        }

        val smsState by smsVm.state.collectAsState()

        // Trigger history/messages load when tab changes
        LaunchedEffect(selectedTab) {
            when (selectedTab) {
                1 -> {
                    if (canCustHistory && state.customerHistory == null && !state.historyLoading) vm.loadCustomerHistory(job.customer_id, jobId)
                    if (canJobHistory && state.jobEvents == null) vm.loadJobEvents(jobId)
                }
                2 -> smsVm.loadJobMessages(jobId)
            }
        }

        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor   = MaterialTheme.colorScheme.surface,
                contentColor     = MaterialTheme.colorScheme.primary
            ) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { com.ultimatepro.ui.common.FitText("Details") })
                if (canViewHistory) {
                    Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { com.ultimatepro.ui.common.FitText("History") })
                }
                Tab(
                    selected = selectedTab == 2,
                    onClick  = { selectedTab = 2 },
                    text     = { com.ultimatepro.ui.common.FitText("Messages") }
                )
            }

            when (selectedTab) {
                1 -> if (canViewHistory) Column {
                    if (canJobHistory) JobEventsCard(state.jobEvents)
                    if (canCustHistory) CustomerHistoryTab(
                        history    = state.customerHistory,
                        loading    = state.historyLoading,
                        onJob      = onLinkedJob,
                        onEstimate = onViewEstimate,
                        onInvoice  = onViewInvoice,
                        onPhoto    = { url -> historyViewerUrl = url },
                        zone       = job?.effective_timezone
                    )
                }
                2 -> {
                    val convId = smsState.jobMessages.firstOrNull()?.conversationId
                    SmsMessagesList(
                        messages       = smsState.jobMessages,
                        conversationId = convId,
                        onOpenThread   = if (convId != null) onSmsThread else null
                    )
                }
                else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            // TASK 2B: status chip — tappable shortcut to status sheet
            item {
                Box(Modifier.fillMaxWidth().padding(14.dp).clickable { showStatus = true }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Circle, null, tint = sc, modifier = Modifier.size(10.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(com.ultimatepro.domain.model.jobStatusText(job.status), fontWeight = FontWeight.SemiBold, color = sc)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Default.KeyboardArrowDown, null, tint = sc, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        PriorityBadge(job.priority)
                    }
                }
            }
            // Earnings pending-review banner (gate). Approvers (owner/admin) get the
            // release button; everyone else sees it as informational.
            if (job.review_status == "pending_review") {
                item {
                    val canApproveEarnings = com.ultimatepro.domain.model.canPermission(perms, "accounting_earnings", "full") &&
                        com.ultimatepro.domain.model.canDo(perms, "approve_payout")
                    Surface(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        color = AppColors.Orange.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.HourglassEmpty, null, tint = AppColors.Orange, modifier = Modifier.size(18.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Earnings pending review", fontWeight = FontWeight.SemiBold, color = AppColors.Orange)
                                Text("Completed by a team member. Earnings are held until an owner or admin approves them.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (canApproveEarnings) {
                                AppButton(onClick = { vm.approveEarnings(jobId) }, label = "Approve", modifier = Modifier.heightIn(min = 44.dp), ghost = true, labelColor = AppColors.Green)
                            }
                        }
                    }
                }
            }
            // David 2026-12-23: the close date (reports and pay count the job on it).
            val closedOn = job.closed_on?.take(10)
            if (closedOn != null && job.status in listOf("completed", "holding")) {
                item {
                    val shown = runCatching { java.time.LocalDate.parse(closedOn).format(java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy")) }.getOrDefault(closedOn)
                    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("closed-on"),
                        shape = RoundedCornerShape(10.dp), border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Closed on ", style = MaterialTheme.typography.bodyMedium)
                            Text(shown, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            if (com.ultimatepro.domain.model.canDo(perms, "reopen_jobs") && !isPartnerReceiver)
                                AppButton(onClick = { closeDateEdit = closedOn }, label = "Change", modifier = Modifier.testTag("closed-on-change"))
                        }
                    }
                }
            }
            // Partner banner
            if (isPartnerReceiver) {
                item {
                    Surface(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        color = AppColors.Green.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Inbox, null, tint = AppColors.Green, modifier = Modifier.size(18.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Received from ${job.sent_by_company_name}", fontWeight = FontWeight.SemiBold, color = AppColors.Green)
                                Text("This job was sent by a network partner", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        // David's 87: both sides approve a partner closing and any change.
                        PartnerClosingCard(jobId, canAct = com.ultimatepro.domain.model.canPermission(state.perms, "jobs", "full"), onChanged = { vm.refreshJob(jobId) })
                        }
                    }
                }
            } else if (isPartnerSender) {
                item {
                    Surface(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        color = AppColors.Blue.copy(alpha = 0.10f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.Share, null, tint = AppColors.Blue, modifier = Modifier.size(18.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Sent to ${job.sent_to_company_name}", fontWeight = FontWeight.SemiBold, color = AppColors.Blue)
                                Text("This job was forwarded to a network partner", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        // David's 87: replaces Confirm / Dispute; both sides approve the closing and any change.
                        PartnerClosingCard(jobId, canAct = com.ultimatepro.domain.model.canPermission(state.perms, "jobs", "full"), onChanged = { vm.refreshJob(jobId) })
                        }
                    }
                }
            }
            // Source badge
            if (job.source_type != null && com.ultimatepro.domain.model.canDo(perms, "see_job_source")) {
                item {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val (icon, label) = when (job.source_type) {
                            "network"          -> Icons.Default.Handshake to "Network · ${job.sent_by_company_name ?: "Partner"}"
                            "external_contact" -> Icons.Default.Person to "${job.job_source_name ?: "Source contact"}"
                            "own_company"      -> Icons.Default.Campaign to "${job.ad_channel_name ?: job.ad_channel_custom ?: "Own Company"}"
                            else               -> Icons.Default.Campaign to "Source"
                        }
                        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        // David's 89: the old "Commission: N% (source rule)" (a tech %) is gone; the Source
                        // cell below shows the source's own rate, like web.
                    }
                }
            }
            // Membership banner
            if (job.membership_id != null) {
                item {
                    Surface(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        color = AppColors.Purple.copy(alpha = 0.10f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Autorenew, null, tint = AppColors.Purple, modifier = Modifier.size(18.dp))
                            Text("Recurring Membership Job", fontWeight = FontWeight.SemiBold, color = AppColors.Purple)
                        }
                    }
                }
            }
            // No "Completion pending review" card (David 2026-12-14): a closed job is closed. Anyone with
            // the reopen permission reopens it to edit the closing. Partners approve closings in their own section.

            item { CRMCard {
                Text("Job Details", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                // Row 1: Reminder (left) + Scheduled date/time (right)
                // David 2026-12-24: the bell stays until the job is completed; None also stops the review request.
                val bellShown = job.status !in listOf("completed", "cancelled", "deleted")
                if (job.scheduled_start != null || bellShown) {
                    var reminderDropdownExpanded by remember { mutableStateOf(false) }
                    val reminderOptions = listOf("default" to "Default", "email" to "Email", "sms" to "SMS", "both" to "Both", "none" to "None")
                    val selectedReminder = job.reminder_method   // changes when the save goes through
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        if (bellShown) {
                            Box {
                                OutlinedButton(
                                    onClick = { reminderDropdownExpanded = true },
                                    enabled = com.ultimatepro.domain.model.canDo(perms, "customer_alerts"),   // David 2026-12-17
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                ) {
                                    Icon(if (selectedReminder == "none") Icons.Default.NotificationsOff else Icons.Default.NotificationsActive, "Customer notifications", modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(reminderOptions.first { it.first == selectedReminder }.second, style = MaterialTheme.typography.bodySmall)
                                    Icon(Icons.Default.ArrowDropDown, null, modifier = Modifier.size(16.dp))
                                }
                                DropdownMenu(
                                    expanded = reminderDropdownExpanded,
                                    onDismissRequest = { reminderDropdownExpanded = false }
                                ) {
                                    reminderOptions.forEach { (value, label) ->
                                        DropdownMenuItem(
                                            text = { Text(label) },
                                            onClick = {
                                                reminderDropdownExpanded = false
                                                vm.updateReminderMethod(job.id, value)
                                            },
                                            leadingIcon = if (value == selectedReminder) {{
                                                Icon(Icons.Default.Check, null, modifier = Modifier.size(16.dp))
                                            }} else null
                                        )
                                    }
                                }
                            }
                        } else if (job.reminder_sent_at != null && selectedReminder != "none") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.NotificationsActive, null, modifier = Modifier.size(14.dp), tint = AppColors.Green)
                                Spacer(Modifier.width(4.dp))
                                Text("Reminder Sent", style = MaterialTheme.typography.bodySmall, color = AppColors.Green)
                            }
                        }
                        else Spacer(Modifier.width(1.dp))
                        if (job.scheduled_start == null) Column(horizontalAlignment = Alignment.End) {
                            Text("Not scheduled", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            // David 2026-12-25: "The creation date still shows on the job".
                            job.created_at?.let { Text("Created ${formatJobInstant(it, job.effective_timezone, "MMM d, yyyy")}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        else Column(horizontalAlignment = Alignment.End) {
                            Text(formatJobInstant(job.scheduled_start, job.effective_timezone, "MMM d, yyyy"), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            // P2.19: arrival window when a distinct end exists.
                            val jobTimeText = job.scheduled_end?.takeIf { it != job.scheduled_start }?.let { end ->
                                "${formatJobInstant(job.scheduled_start, job.effective_timezone, "h:mm a")} – ${formatJobInstant(end, job.effective_timezone, "h:mm a zzz")}"
                            } ?: formatJobInstant(job.scheduled_start, job.effective_timezone, "h:mm a zzz")
                            Text(jobTimeText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (bellShown && (selectedReminder == "none" || job.reminder_sent_at != null)) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (selectedReminder == "none") "No appointment reminder and no review request for this job."
                            else "Appointment reminder sent. Choose None to skip the review request.",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                }
                // Row 2: Source | Type | Assigned (three-column)
                // P2.1b: mirror web (JobDetail.jsx) — show the assigned user (tech_first/last)
                // XOR the roster tech (flat roster_tech_name from the GET /jobs/:id JOIN);
                // no dependency on state.rosterTechs being loaded.
                val techDisplayName = job.techName ?: job.roster_tech_name
                Row(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.weight(1f).clickable(onClick = onEdit).padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("Source", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            // P2.1c: mirror web (JobDetail.jsx) — own-company jobs have no
                            // job_source_name/ad_channel_name; show "My Company", never blank.
                            // David's 102: techs and partner companies see "My Company" (the server strips the source too).
                            (if (com.ultimatepro.domain.model.canDo(perms, "see_job_source")) job.job_source_name ?: job.ad_channel_name else null) ?: job.job_company_name ?: "My Company", // David 2026-12-17: real company name
                            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        // David's 89: the SOURCE's own rate (or its override), only with See job source.
                        if (com.ultimatepro.domain.model.canDo(state.perms, "see_job_source") && job.source_rate_pct != null) {
                            Text("Source rate: ${fmtPctNum(job.source_rate_pct)}%" + if (job.source_rate_overridden) " (overridden)" else "",
                                style = MaterialTheme.typography.labelSmall, color = AppColors.Purple, maxLines = 1)
                        }
                    }
                    Box(Modifier.width(1.dp).height(36.dp).align(Alignment.CenterVertically).background(MaterialTheme.colorScheme.outlineVariant))
                    Column(
                        Modifier.weight(1f).clickable(onClick = onEdit).padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("Type", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            job.type?.replaceFirstChar { it.uppercase() } ?: "—",
                            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }
                    Box(Modifier.width(1.dp).height(36.dp).align(Alignment.CenterVertically).background(MaterialTheme.colorScheme.outlineVariant))
                    Column(
                        Modifier.weight(1f).clickable(onClick = onEdit).padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("Assigned", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            techDisplayName ?: "Unassigned",   // mirror web; blank only if both null
                            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                    }
                }
                job.dispatch?.let { d ->
                    DispatchLine(d, canManage = com.ultimatepro.domain.model.canPermission(state.perms, "jobs", "full") && com.ultimatepro.domain.model.canDo(state.perms, "assign_techs"),
                        onStart = { vm.dispatchAction(jobId, start = true) }, onStop = { vm.dispatchAction(jobId, start = false) })
                }
                job.latest_offer?.let { offer ->
                    OfferLine(offer, job.job_link, canManage = com.ultimatepro.domain.model.canPermission(state.perms, "jobs", "full"),
                        onResend = { vm.resendJobLink(jobId) }, onRevoke = { vm.revokeJobLink(jobId) }, onRestore = { vm.restoreJobLink(jobId) })
                }
            } }
            // David's 102: manual messages to the outside source (closing, cancel, ...). The server
            // answers only our own company's source jobs, so a partner never gets the card.
            if (job.job_source_id != null && com.ultimatepro.domain.model.canDo(perms, "see_source_rates")) {
                item { SourceNoticeCard(jobId, job.status) }
            }
            if (job.status == "cancelled" && !job.cancel_reason.isNullOrBlank()) {
                item { CRMCard {
                    Text("CANCEL REASON", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                    Text(job.cancel_reason, style = MaterialTheme.typography.bodyMedium)
                } }
            }
            // Send To: unified (roster tech, app user, partner). David 2026-12-19: sits above the customer card (web parity).
            if (job.status !in listOf("deleted", "cancelled")) {
                item {
                    AppButton(
                        onClick = { vm.loadSendToRecipients(job); showSendToDialog = true },
                        label = "Send To",
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        leadingIcon = Icons.Default.Share
                    )
                }
            }
            item { CRMCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Customer", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    AppButton(onClick = { onCustomer(job.customer_id) }, label = "View")
                }
                // David's 81a: edit in place; each field saves when you leave it (top toast; History logs it).
                if (com.ultimatepro.domain.model.canPermission(state.perms, "customers", "full") && !isPartnerReceiver) {
                    CustomerInPlaceFields(job) { data -> vm.saveCustomerField(job.customer_id, jobId, data) }
                    Spacer(Modifier.height(8.dp))
                }
                InfoRow(Icons.Default.Person, "Name", job.customerName)
                job.cust_phone?.let { ph ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Phone, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(formatPhone(ph), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$ph"))) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Phone, null, tint = AppColors.Blue, modifier = Modifier.size(17.dp))
                        }
                    }
                }
                // P2.35: second customer phone (e.g. a pasted alternate contact)
                job.cust_phone2?.takeIf { it.isNotBlank() }?.let { ph2 ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Phone, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(ph2, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$ph2"))) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Phone, null, tint = AppColors.Blue, modifier = Modifier.size(17.dp))
                        }
                    }
                }
                job.cust_email?.let { em ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Email, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(em, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { ctx.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$em"))) }, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Default.Email, null, tint = AppColors.Blue, modifier = Modifier.size(17.dp))
                        }
                    }
                }
                if (job.cust_type == "commercial") job.cust_contact_name?.takeIf { it.isNotBlank() }?.let { InfoRow(Icons.Default.Person, "Contact", it) }
                job.custFullAddress.takeIf { it.isNotBlank() }?.let { InfoRow(Icons.Default.LocationOn, if (job.cust_type == "commercial") "Billing" else "Address", it) }
            } }
            // David's 81a/e: job details in place (address, schedule, follow-up); completed-job line.
            if (com.ultimatepro.domain.model.canPermission(state.perms, "jobs", "edit_self") && !isPartnerReceiver) {
                item { JobDetailsInPlaceCard(job) { data -> vm.saveJobField(jobId, data) } }
            }
            // Linked job card (go-back / follow-up reference)
            if (job.linked_job_id != null) {
                item { CRMCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Linked Job", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        AppButton(onClick = { onLinkedJob(job.linked_job_id) }, label = "View")
                    }
                    job.linked_job_number?.let { InfoRow(Icons.Default.ConfirmationNumber, "Job #", it) }
                    job.linked_job_title?.let  { InfoRow(Icons.Default.Work,               "Title", it) }
                } }
            }
            job.fullAddress.takeIf { it.isNotBlank() }?.let { addr ->
                item { CRMCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Job Site" + (job.service_location_name?.let { " · $it" } ?: ""), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        IconButton(onClick = {
                            val encoded = Uri.encode(addr)
                            val navIntent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$encoded"))
                            navIntent.setPackage("com.google.android.apps.maps")
                            if (navIntent.resolveActivity(ctx.packageManager) != null) ctx.startActivity(navIntent)
                            else ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$encoded")))
                        }) { Icon(Icons.Default.Navigation, null, tint = AppColors.Blue) }
                    }
                    InfoRow(Icons.Default.LocationOn, "Address", addr)
                    job.service_location_note?.takeIf { it.isNotBlank() }?.let { InfoRow(Icons.Default.Info, "Note", it) }
                } }
            }
            if (job.line_items.isNotEmpty()) {
                item { CRMCard {
                    Text("Line Items", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(10.dp))
                    job.line_items.filter { li -> li.name.isNotBlank() }.forEach { li ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(li.name, fontWeight = FontWeight.Medium)
                                Text("${formatQty(li.quantity)} x ${formatMoney(li.unit_price)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(formatMoney(li.total), fontWeight = FontWeight.SemiBold)
                        }
                        HorizontalDivider()
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Total", fontWeight = FontWeight.Bold)
                        Text(formatMoney(job.subtotal ?: job.line_items.sumOf { it.total }), fontWeight = FontWeight.Bold, color = AppColors.Blue)   // QA#73: detail has no subtotal
                    }
                } }
            }
            // TASK 2A: Editable notes field, auto-save on focus lost
            item { CRMCard {
                Text("Notes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                // David's 80/81 + QA#71: saves on leaving the field, Back or the app going to the background
                // ("" clears the note); top toast; the mic puts spoken text on top.
                com.ultimatepro.ui.common.AutoSaveField("", job.notes.orEmpty(), { v -> vm.saveJobField(jobId, mapOf("notes" to v)) },
                    Modifier.fillMaxWidth(), toastLabel = "Notes", multiline = true, mic = true, placeholder = "Add notes…")
            } }
            // Tech Permissions card (only show when this is a received job)
            if (isPartnerReceiver && job.tech_permissions.isNotEmpty()) {
                item { CRMCard {
                    Text("Your Permissions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    val permLabels = mapOf(
                        "collect_payments" to "Collect Payments",
                        "add_notes"        to "Add Notes",
                        "take_photos"      to "Take Photos",
                        "edit_details"     to "Edit Job Details",
                        "cancel_job"       to "Cancel Job",
                        "view_history"     to "View Job History"
                    )
                    permLabels.forEach { (key, label) ->
                        val allowed = job.tech_permissions[key] == true
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (allowed) Icons.Default.CheckCircle else Icons.Default.Cancel,
                                null,
                                tint = if (allowed) AppColors.Green else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(label, style = MaterialTheme.typography.bodySmall, color = if (allowed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                        }
                    }
                } }
            }

            // Actions
            item {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (jobEstimates.isEmpty()) {
                        // No estimates yet — single create button
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AppButton(onClick = onCreateEstimate, label = "Create Estimate", modifier = Modifier.weight(1f), leadingIcon = Icons.Default.Description)
                            if (jobInvoice != null) {
                                AppButton(onClick = { onViewInvoice(jobInvoice.id) }, label = "View Invoice", modifier = Modifier.weight(1f), leadingIcon = Icons.Default.Receipt)
                            }
                        }
                    } else {
                        // One or more estimates — show cards + add-another button
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            jobEstimates.forEach { est ->
                                val estStatusColor = when (est.status) {
                                    "approved" -> AppColors.Green
                                    "sent"     -> AppColors.Blue
                                    "declined" -> AppColors.Red
                                    else       -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                OutlinedCard(
                                    onClick  = { onViewEstimate(est.id) },
                                    shape    = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment     = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Icon(Icons.Default.Description, null, Modifier.size(15.dp), tint = AppColors.Blue)
                                            Text(est.estimate_number, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                        }
                                        // weight(fill=false): long Good/Better/Best totals wrap instead of pushing the number out
                                        Row(Modifier.weight(1f, fill = false).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(com.ultimatepro.ui.estimates.estimateTotalText(est), fontWeight = FontWeight.SemiBold, color = AppColors.Blue, style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f, fill = false))
                                            Surface(shape = RoundedCornerShape(4.dp), color = estStatusColor.copy(alpha = 0.12f)) {
                                                Text(
                                                    est.status.replaceFirstChar { it.uppercase() },
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    style    = MaterialTheme.typography.labelSmall,
                                                    color    = estStatusColor,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            // + Add Estimate (left) paired with View Invoice (right) on one row.
                            // When there is no invoice, Add Estimate fills the full width.
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AppButton(onClick = onCreateEstimate, label = "+ Add Estimate", modifier = Modifier.weight(1f))
                                if (jobInvoice != null) {
                                    AppButton(onClick = { onViewInvoice(jobInvoice.id) }, label = "View Invoice", modifier = Modifier.weight(1f), leadingIcon = Icons.Default.Receipt)
                                }
                            }
                            // QA#73: inline Add Charge to the job's invoice (web parity)
                            if (jobInvoice != null && jobInvoice.status !in listOf("paid", "void", "voided") && job.status !in listOf("deleted", "cancelled")) {
                                AppButton(onClick = { showAddCharge = true }, label = "+ Add Charge", modifier = Modifier.fillMaxWidth(), leadingIcon = Icons.Default.Add)
                            }
                        }
                    }
                    // Add to Invoice button
                    if (job.status !in listOf("deleted", "cancelled")) {
                        if (jobInvoice == null) {
                            AppButton(
                                onClick = { vm.createJobInvoice(jobId, job.customer_id) },
                                label = "Add to Invoice",
                                modifier = Modifier.fillMaxWidth(),
                                leadingIcon = Icons.Default.Receipt
                            )
                        }
                    }
                }
            }
            // Before/After photos — side by side
            item { CRMCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Before column
                    Column(Modifier.weight(1f)) {
                        Text("Before", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            beforePhotos.forEach { photo ->
                                Box(Modifier.fillMaxWidth().aspectRatio(1f).clickable { viewerPhoto = photo }) {
                                    AsyncImage(model = photo.url, contentDescription = null,
                                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                                        contentScale = ContentScale.Crop)
                                    run {   // David's 111: shows on the customer portal unless hidden
                                        val hid = state.selected?.portal_hidden_photos?.contains(photo.url) == true
                                        Box(Modifier.align(Alignment.BottomStart).padding(4.dp)
                                            .background(if (hid) AppColors.Red.copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                            .clickable { vm.togglePortalPhoto(jobId, photo.url, !hid) }
                                            .padding(horizontal = 8.dp, vertical = 3.dp)) {
                                            Text(if (hid) "Hidden" else "Portal", color = Color.White, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    IconButton(onClick = { photoToDelete = photo.filename },  // QA#72: confirm first
                                        modifier = Modifier.size(24.dp).align(Alignment.TopEnd)
                                            .background(Color.Black.copy(alpha = 0.4f), CircleShape)) {
                                        Icon(Icons.Default.Close, null, tint = Color.White, modifier = Modifier.size(12.dp))
                                    }
                                }
                            }
                            jobQueued.filter { it.purpose == "before_photo" }.forEach { p -> QueuedPhotoTile(p) }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                IconButton(onClick = { photoTarget = "before_photo"; launchCamera() },
                                    modifier = Modifier.weight(1f).height(44.dp).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))) {
                                    Icon(Icons.Default.PhotoCamera, "Camera", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { photoTarget = "before_photo"; launchGallery() },
                                    modifier = Modifier.weight(1f).height(44.dp).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))) {
                                    Icon(Icons.Default.Photo, "Gallery", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    // After column
                    Column(Modifier.weight(1f)) {
                        Text("After", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            afterPhotos.forEach { photo ->
                                Box(Modifier.fillMaxWidth().aspectRatio(1f).clickable { viewerPhoto = photo }) {
                                    AsyncImage(model = photo.url, contentDescription = null,
                                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                                        contentScale = ContentScale.Crop)
                                    run {   // David's 111: shows on the customer portal unless hidden
                                        val hid = state.selected?.portal_hidden_photos?.contains(photo.url) == true
                                        Box(Modifier.align(Alignment.BottomStart).padding(4.dp)
                                            .background(if (hid) AppColors.Red.copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                            .clickable { vm.togglePortalPhoto(jobId, photo.url, !hid) }
                                            .padding(horizontal = 8.dp, vertical = 3.dp)) {
                                            Text(if (hid) "Hidden" else "Portal", color = Color.White, style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    IconButton(onClick = { photoToDelete = photo.filename },  // QA#72: confirm first
                                        modifier = Modifier.size(24.dp).align(Alignment.TopEnd)
                                            .background(Color.Black.copy(alpha = 0.4f), CircleShape)) {
                                        Icon(Icons.Default.Close, null, tint = Color.White, modifier = Modifier.size(12.dp))
                                    }
                                }
                            }
                            jobQueued.filter { it.purpose == "after_photo" }.forEach { p -> QueuedPhotoTile(p) }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                IconButton(onClick = { photoTarget = "after_photo"; launchCamera() },
                                    modifier = Modifier.weight(1f).height(44.dp).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))) {
                                    Icon(Icons.Default.PhotoCamera, "Camera", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { photoTarget = "after_photo"; launchGallery() },
                                    modifier = Modifier.weight(1f).height(44.dp).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))) {
                                    Icon(Icons.Default.Photo, "Gallery", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            } }
            // David 2026-12-18 (2): close by hand (office: Jobs full + Payments full + "Mark completed"; not partner jobs)
            val openJob = job.status !in listOf("deleted", "cancelled", "completed")
            val canManualClose = openJob && job.sent_to_company_id == null &&
                com.ultimatepro.domain.model.canPermission(perms, "jobs", "full") &&
                com.ultimatepro.domain.model.canPermission(perms, "payments_refunds", "full") &&
                com.ultimatepro.domain.model.canDo(perms, "mark_completed")
            // Tech Permissions management (sender / owner of the job). David 2026-12-19: under the photos, same spot as web.
            if (isPartnerSender) {
                item { CRMCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Partner Permissions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        AppButton(onClick = { showTechPerms = true }, label = "Edit")
                    }
                    val permLabels = mapOf(
                        "collect_payments" to "Collect Payments",
                        "add_notes"        to "Add Notes",
                        "take_photos"      to "Take Photos",
                        "edit_details"     to "Edit Job Details",
                        "cancel_job"       to "Cancel Job",
                        "view_history"     to "View Job History"
                    )
                    permLabels.forEach { (key, label) ->
                        val allowed = job.tech_permissions[key] == true
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                if (allowed) Icons.Default.CheckCircle else Icons.Default.Cancel,
                                null,
                                tint = if (allowed) AppColors.Green else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(label, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                } }
            }

            // QA#73: Profit Allocation (web parity). Money field: owner / admin / manager only.
            if (!isTech) item { CRMCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Profit Allocation", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        val src = job.override_source_pct; val tech = job.override_tech_pct
                        fun m(d: Double) = formatMoney(d)
                        val dollarParts = if (job.profit_override == true) listOfNotNull(
                            job.override_source_amount?.let { "Source ${m(it)}" } ?: src?.let { "Source ${if (it % 1.0 == 0.0) it.toInt() else it}%" },
                            job.override_tech_amount?.let { "Tech ${m(it)}" } ?: tech?.let { "Tech ${if (it % 1.0 == 0.0) it.toInt() else it}%" },
                            job.override_parts?.let { "Parts ${m(it)}" }, job.override_fees?.let { "Card fee ${m(it)}" },
                            job.override_custom_fee?.let { "${job.override_custom_fee_label ?: "Other fee"} ${m(it)}" }) else emptyList()
                        val hasDollar = job.profit_override == true && listOf(job.override_tech_amount, job.override_source_amount, job.override_parts, job.override_fees, job.override_custom_fee).any { it != null }
                        val line = if (hasDollar) "Custom split: ${dollarParts.joinToString(" · ")} · Company keeps the rest"
                        else if (job.profit_override == true && src != null && tech != null) {
                            val sum = src + tech
                            fun f(d: Double) = if (d % 1.0 == 0.0) d.toInt().toString() else "%.2f".format(d)
                            if (sum > 100) "Source ${f(src)}% + Tech ${f(tech)}% = ${f(sum)}% (exceeds 100%). Adjust before completing."
                            else "Custom split: Source ${f(src)}% · Tech ${f(tech)}% · Company ${f(100 - sum)}%"
                        } else "Default split: from source + tech defaults"
                        Text(line, style = MaterialTheme.typography.bodySmall,
                            color = if (line.contains("exceeds")) AppColors.Red else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AppButton(onClick = { showProfitEdit = true }, label = "Edit")
                }
                // David 2026-12-18 (2): what was posted when the job closed (hidden on 403 / not posted)
                if (job.status == "completed") JobSplitBlock(jobId, refreshKey = job.status)
            } }
            // Parts + Charge Payment row
            if (job.status !in listOf("deleted", "cancelled")) {
                item {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton(
                            onClick = { vm.loadPartChoices(jobId); showAddPartDialog = true },
                            label = "Add Part",
                            modifier = Modifier.weight(1f),
                            leadingIcon = Icons.Default.Add
                        )
                        if (jobInvoice != null && jobInvoice.status != "paid") {
                            AppButton(
                                onClick = { onPayment(jobInvoice.id) },
                                label = "Charge Payment",
                                modifier = Modifier.weight(1f).testTag("charge-payment-btn"),
                                leadingIcon = Icons.Default.Payment
                            )
                        } else if (canManualClose) {
                            // No invoice (or it is paid): Charge Payment closes the job by hand.
                            AppButton(
                                onClick = { vm.loadPartChoices(jobId); showManualClose = true },
                                label = "Charge Payment",
                                modifier = Modifier.weight(1f).testTag("charge-payment-btn"),
                                leadingIcon = Icons.Default.Payment
                            )
                        }
                    }
                }
            }
            // Parts list: only when the job has parts, right under Add Part / Charge Payment (web parity)
            if (state.parts.isNotEmpty()) {
                item { CRMCard {
                    state.parts.forEach { part ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(part.name, fontWeight = FontWeight.Medium)
                                Text(
                                    "${formatMoney(part.cost)} · ${when (part.provider) { "tech" -> "Tech pays"; "source" -> "Job source paid (paid back)"; else -> "Company pays" }}",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { vm.deletePart(jobId, part.id) }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Default.Close, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                            }
                        }
                        HorizontalDivider()
                    }
                } }
            }
            // Bottom action row
            if (job.status !in listOf("deleted", "cancelled", "completed")) {
                item { Column {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppButton(
                            onClick = { jobInvoice?.let { onViewInvoice(it.id) } },
                            label = "Send",   // David 2026-12-24: the receipt with a $ says what is sent
                            leadingIcon = com.ultimatepro.ui.common.ReceiptDollarIcon,
                            modifier = Modifier.weight(0.95f).fillMaxHeight().semantics { contentDescription = "Send receipt" },
                            enabled = jobInvoice != null, tight = true
                        )
                        AppButton(
                            onClick = { showCancelJob = true },   // David's 102: asks why first
                            label = "Cancel Job",
                            modifier = Modifier.weight(0.95f).fillMaxHeight(),
                            labelColor = AppColors.Red, tight = true, wrap = true
                        )
                        AppButton(
                            onClick = onComplete,
                            label = "Completed",
                            modifier = Modifier.weight(1.1f).fillMaxHeight(),
                            labelColor = AppColors.Green, tight = true
                        )
                    }
                    // David 2026-12-19: no separate Close by hand button; Charge Payment opens Manual closing.
                } }
            }
            }   // end else -> LazyColumn (Details tab)
        }   // end when (selectedTab)
        }   // end Column
    }   // end Scaffold content
    // History photo viewer
    historyViewerUrl?.let { url ->
        Dialog(
            onDismissRequest = { historyViewerUrl = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                AsyncImage(model = url, contentDescription = null,
                    modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                IconButton(
                    onClick  = { historyViewerUrl = null },
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 16.dp)
                        .size(40.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape)
                ) { Icon(Icons.Default.Close, "Close", tint = Color.White) }
            }
        }
    }
    // Arrived confirmation dialog
    if (showArrivedConfirm && job != null) {
        AlertDialog(
            onDismissRequest = { showArrivedConfirm = false },
            title = { Text("Mark as Arrived?") },
            text  = { Text("This will notify ${job.customerName} that you have arrived and update the job status to In Progress.") },
            confirmButton = {
                AppButton(onClick = {
                    showArrivedConfirm = false
                    vm.arrivedJob(jobId)
                }, label = "Arrived", labelColor = AppColors.Green)
            },
            dismissButton = {
                AppButton(onClick = { showArrivedConfirm = false }, label = "Cancel")
            }
        )
    }
    // David 2026-12-18 (2): Close job by hand
    closeDateEdit?.let { cd ->
        AlertDialog(
            onDismissRequest = { closeDateEdit = null },
            title = { Text("Change close date") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Reports and pay count this job on this day. Paid or unpaid does not change.", style = MaterialTheme.typography.bodySmall)
                com.ultimatepro.ui.common.CloseDateField(cd, { closeDateEdit = it })
            } },
            confirmButton = { AppButton(onClick = {
                savingCloseDate = true
                vm.setCloseDate(jobId, cd) { ok -> savingCloseDate = false; if (ok) closeDateEdit = null }
            }, label = "Save", loading = savingCloseDate, modifier = Modifier.testTag("close-date-save")) },
            dismissButton = { AppButton(onClick = { closeDateEdit = null }, label = "Cancel") },
        )
    }
    if (showManualClose && job != null) {
        ManualCloseDialog(jobId = jobId, partChoices = state.partChoices, closedOn = job.closed_on, onDismiss = { showManualClose = false },
            onClosed = { msg -> showManualClose = false; vm.loadJob(jobId); vm.say(msg) })
    }
    // Add Part dialog
    if (showAddPartDialog && job != null) {
        var partName     by remember { mutableStateOf("") }
        var partCost     by remember { mutableStateOf("") }
        var partProvider by remember { mutableStateOf(state.partChoices.firstOrNull() ?: "company") }
        LaunchedEffect(state.partChoices) { if (partProvider !in state.partChoices) partProvider = state.partChoices.firstOrNull() ?: "company" }
        AlertDialog(
            onDismissRequest = { showAddPartDialog = false },
            title = { Text("Add Part", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(partName, { partName = it }, label = { Text("Part Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
                    OutlinedTextField(
                        partCost, { partCost = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Cost (\$)") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("company" to "Company", "tech" to "Tech", "source" to "Job source").filter { it.first in state.partChoices }.forEach { (val_, label) ->
                            FilterChip(
                                selected = partProvider == val_,
                                onClick  = { partProvider = val_ },
                                label    = { Text(label) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                AppButton(onClick = {
                        if (partName.isNotBlank()) {
                            vm.savePart(jobId, partName, partCost.toDoubleOrNull() ?: 0.0, partProvider)
                            showAddPartDialog = false
                        }
                    }, enabled = partName.isNotBlank(), label = "Add")
            },
            dismissButton = { AppButton(onClick = { showAddPartDialog = false }, label = "Cancel") }
        )
    }
    // Dispatch confirmation dialog
    if (showDispatchConfirm && job != null) {
        AlertDialog(
            onDismissRequest = { showDispatchConfirm = false },
            title = { Text("Dispatch to ${job.customerName}?") },
            text  = { Text("This will notify the customer you're on your way and update the job status to En Route.") },
            confirmButton = {
                AppButton(onClick = {
                        showDispatchConfirm = false
                        vm.dispatchJob(jobId, ctx)
                    }, label = "Dispatch")
            },
            dismissButton = {
                AppButton(onClick = { showDispatchConfirm = false }, label = "Cancel")
            }
        )
    }
    // David's 102: cancel asks for the reason; saved on the job and sent with the cancel to the source.
    if (showCancelJob) {
        var reason by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCancelJob = false },
            title = { Text("Cancel job?", fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(value = reason, onValueChange = { reason = it }, label = { Text("Reason (optional)") },
                    placeholder = { Text("e.g. Customer called off, fixed it themselves") }, minLines = 3,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp))
            },
            confirmButton = { AppButton(onClick = { showCancelJob = false; vm.updateStatus(jobId, "cancelled", reason = reason.trim()) }, label = "Cancel job", labelColor = AppColors.Red) },
            dismissButton = { AppButton(onClick = { showCancelJob = false }, label = "Keep job") }
        )
    }
    // Status bottom sheet
    if (showStatus && job != null) {
        val statuses = listOf("unscheduled", "scheduled", "en_route", "in_progress", "holding", "follow_up", "completed", "cancelled")
        // David 2026-12-24: opens fully, so every status shows without dragging.
        ModalBottomSheet(onDismissRequest = { showStatus = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
          Column(Modifier.verticalScroll(rememberScrollState())) {
            SheetHandle()
            Text("Update Status", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            statuses.forEach { s ->
                val c = AppColors.jobStatus(s)
                ListItem(
                    headlineContent = { Text(com.ultimatepro.domain.model.jobStatusText(s), fontWeight = if (s == job.status) FontWeight.Bold else FontWeight.Normal) },
                    leadingContent = { Icon(Icons.Default.Circle, null, tint = c, modifier = Modifier.size(10.dp)) },
                    trailingContent = { if (s == job.status) Icon(Icons.Default.Check, null, tint = AppColors.Green) },
                    modifier = Modifier.clickable {
                        showStatus = false
                        if (s == "completed") {
                            // Navigate to the complete job flow
                            onComplete()
                        } else if (s == "cancelled") {
                            showCancelJob = true   // David's 102: asks why first
                        } else {
                            vm.updateStatus(jobId, s)
                        }
                    }
                )
            }
            Spacer(Modifier.height(32.dp))
          }
        }
    }
    // TASK 2B: Process payment prompt when job is marked completed
    // QA#73: Add Charge dialog (AlertDialog per house rule; quantity via QtyStepperRow)
    if (showAddCharge && jobInvoice != null) {
        var chName by remember { mutableStateOf("") }
        var chQty by remember { mutableStateOf(1) }
        var chPrice by remember { mutableStateOf("") }
        var chSaving by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { if (!chSaving) showAddCharge = false },
            title = { Text("Add Charge") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(chName, { chName = it }, label = { Text("Item") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    QtyStepperRow(qty = chQty, onDecrement = { if (chQty > 1) chQty-- }, onIncrement = { chQty++ }, minQty = 1)
                    OutlinedTextField(chPrice, { chPrice = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Unit price") },
                        prefix = { Text("$") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal))
                }
            },
            confirmButton = { AppButton(enabled = chName.isNotBlank() && !chSaving, onClick = {
                chSaving = true
                vm.addChargeToJobInvoice(jobId, jobInvoice.id, chName.trim(), chQty.toDouble(), chPrice.toDoubleOrNull() ?: 0.0) { showAddCharge = false }
            }, label = "Add") },
            dismissButton = { AppButton(onClick = { showAddCharge = false }, label = "Cancel") }
        )
    }
    // QA#73 + David's 102 item 24: Profit Allocation editor. % or $ per side, per-job parts / card
    // fee / other fee overrides, a server preview (same math as payroll). Company keeps the rest.
    if (showProfitEdit) {
        val jb = state.selected
        fun t(d: Double?) = d?.let { if (it % 1.0 == 0.0) it.toInt().toString() else it.toString() } ?: ""
        var on by remember { mutableStateOf(jb?.profit_override == true) }
        var srcAmt by remember { mutableStateOf(jb?.override_source_amount != null) }
        var techAmt by remember { mutableStateOf(jb?.override_tech_amount != null) }
        var srcT by remember { mutableStateOf(if (jb?.override_source_amount != null) t(jb.override_source_amount) else t(jb?.override_source_pct)) }
        var techT by remember { mutableStateOf(if (jb?.override_tech_amount != null) t(jb.override_tech_amount) else t(jb?.override_tech_pct)) }
        var partsT by remember { mutableStateOf(t(jb?.override_parts)) }
        var feesT by remember { mutableStateOf(t(jb?.override_fees)) }
        var customT by remember { mutableStateOf(t(jb?.override_custom_fee)) }
        var customL by remember { mutableStateOf(jb?.override_custom_fee_label ?: "") }
        var preview by remember { mutableStateOf<Map<String, Any?>?>(null) }
        val sum = (if (srcAmt) 0.0 else srcT.toDoubleOrNull() ?: 0.0) + (if (techAmt) 0.0 else techT.toDoubleOrNull() ?: 0.0)
        val over = on && !srcAmt && !techAmt && sum > 100
        // Gson drops nulls, so a cleared field is sent as "" (the server reads "" as clear).
        fun body(): Map<String, Any?> = mapOf(
            "override_source_pct" to ((if (srcAmt) null else srcT.toDoubleOrNull()) ?: ""),
            "override_source_amount" to ((if (srcAmt) srcT.toDoubleOrNull() else null) ?: ""),
            "override_tech_pct" to ((if (techAmt) null else techT.toDoubleOrNull()) ?: ""),
            "override_tech_amount" to ((if (techAmt) techT.toDoubleOrNull() else null) ?: ""),
            "override_parts" to (partsT.toDoubleOrNull() ?: ""), "override_fees" to (feesT.toDoubleOrNull() ?: ""),
            "override_custom_fee" to (customT.toDoubleOrNull() ?: ""), "override_custom_fee_label" to customL.trim())
        val empty = on && body().filterKeys { it != "override_custom_fee_label" }.values.all { it == "" }
        val dec = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal)
        AlertDialog(
            onDismissRequest = { showProfitEdit = false },
            title = { Text("Profit Allocation") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Custom split for this job")
                        AppSwitch(checked = on, onCheckedChange = { on = it })
                    }
                    if (on) {
                        @Composable fun side(label: String, v: String, onV: (String) -> Unit, amt: Boolean, onAmt: (Boolean) -> Unit) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(v, { onV(it.filter { c -> c.isDigit() || c == '.' }) }, label = { Text("$label ${if (amt) "$" else "%"}") },
                                    placeholder = { Text(if (amt) "0.00" else "normal rate") }, singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = dec)
                                FilterChip(selected = !amt, onClick = { onAmt(false) }, label = { Text("%") })
                                FilterChip(selected = amt, onClick = { onAmt(true) }, label = { Text("$") })
                            }
                        }
                        side("Source", srcT, { srcT = it; preview = null }, srcAmt) { srcAmt = it; preview = null }
                        side("Tech", techT, { techT = it; preview = null }, techAmt) { techAmt = it; preview = null }
                        Text("Override totals for this job (blank = from the job)", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(partsT, { partsT = it.filter { c -> c.isDigit() || c == '.' }; preview = null }, label = { Text("Parts $") }, singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = dec)
                            OutlinedTextField(feesT, { feesT = it.filter { c -> c.isDigit() || c == '.' }; preview = null }, label = { Text("Card fee $") }, singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = dec)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(customL, { customL = it }, label = { Text("Other fee name") }, singleLine = true, modifier = Modifier.weight(1f))
                            OutlinedTextField(customT, { customT = it.filter { c -> c.isDigit() || c == '.' }; preview = null }, label = { Text("Other fee $") }, singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = dec)
                        }
                        Text("Card fees come off first, then parts, then the split. Parts \$ and Card fee \$ are the amounts used; whoever bought the parts or paid the fee gets it back on top (when more than one side did, each gets back what they reported and the company takes any difference). A fixed tech \$ gets commission or hourly pay on top unless the tech's profile turns that off.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (over) Text("Source + Tech = ${"%.2f".format(sum)}% (over 100%)", style = MaterialTheme.typography.bodySmall, color = AppColors.Red)
                        AppButton(onClick = { vm.previewSplit(jobId, body()) { preview = it } }, label = "Preview the split", fillMaxWidth = true)
                        preview?.let { b ->
                            fun d(k: String) = (b[k] as? Number)?.toDouble() ?: 0.0
                            Column(Modifier.fillMaxWidth().background(Color(0xFFEFF6FF), RoundedCornerShape(10.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                @Composable fun row(l: String, v: String, bold: Boolean = false) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(l, style = MaterialTheme.typography.bodySmall, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
                                    Text(v, style = MaterialTheme.typography.bodySmall, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal) }
                                row("Collected", formatMoney(d("gross_job_total")))
                                row("- Parts", formatMoney(d("material_cost")))
                                row("- Card fee", formatMoney(d("fees")))
                                if (d("custom_fee") > 0) row("- ${customL.trim().ifBlank { "Other fee" }}", formatMoney(d("custom_fee")))
                                row("Net", formatMoney(d("net_profit")), bold = true)
                                if (b.containsKey("source_cost")) row("Source", formatMoney(d("source_cost")) + if (d("source_reimbursement") > 0) " + ${formatMoney(d("source_reimbursement"))} back" else "")
                                row("Tech" + if (b["tech_amount_fixed"] == true) " (fixed ${formatMoney(d("tech_fixed_amount"))}" + (if (d("tech_profit") > d("tech_fixed_amount")) " + pay on top)" else ")") else "",
                                    formatMoney(d("tech_profit")) + if (d("tech_reimbursement") > 0) " + ${formatMoney(d("tech_reimbursement"))} back" else "")
                                row("Company keeps", formatMoney(d("company_profit")), bold = true)
                            }
                        }
                    } else {
                        Text("Uses the source and tech default rates.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = { AppButton(enabled = !over && !empty, onClick = {
                vm.saveProfitAllocation(jobId, mapOf("profit_override" to on) + (if (on) body() else emptyMap())) { showProfitEdit = false }
            }, label = "Save") },
            dismissButton = { AppButton(onClick = { showProfitEdit = false }, label = "Cancel") }
        )
    }
    // QA#72: confirm before deleting a Before/After photo (web asks too).
    photoToDelete?.let { fn ->
        AlertDialog(
            onDismissRequest = { photoToDelete = null },
            title = { Text("Delete photo?") },
            text = { Text("This removes the photo from the job. This cannot be undone.") },
            confirmButton = { AppButton(onClick = { vm.deletePhoto(jobId, fn); photoToDelete = null }, label = "Delete", labelColor = AppColors.Red) },
            dismissButton = { AppButton(onClick = { photoToDelete = null }, label = "Cancel") }
        )
    }
    if (showPaymentPrompt && jobInvoice != null) {
        AlertDialog(
            onDismissRequest = { showPaymentPrompt = false },
            title = { Text("Process Payment?") },
            text = { Text("Job marked as completed. Would you like to charge payment now?") },
            confirmButton = {
                Button(onClick = { showPaymentPrompt = false; onPayment(jobInvoice.id) }) {
                    Text("Process Payment")
                }
            },
            dismissButton = {
                AppButton(onClick = { showPaymentPrompt = false }, label = "Later")
            }
        )
    }
    // Archive confirmation dialog
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Archive this job?") },
            text  = { Text("The job will be moved to deleted jobs and can be retrieved from job search. Estimates and invoices will be kept.") },
            confirmButton = {
                AppButton(onClick = {
                        showDeleteConfirm = false
                        vm.deleteJob(jobId)
                    }, label = "Archive", labelColor = AppColors.Red)
            },
            dismissButton = { AppButton(onClick = { showDeleteConfirm = false }, label = "Cancel") }
        )
    }

    // Send To dialog (unified: roster tech, app user, partner)
    if (showSendToDialog && job != null) {
        SendToDialog(
            recipients  = state.sendToRecipients,
            loading     = state.sendToLoading,
            onNotifyTech = { recipientId, techType, method, name ->
                vm.notifyTech(jobId, recipientId, techType, method, name)
                showSendToDialog = false
            },
            onSendToPartner = { partnerId ->
                // QA#41 (David 2026-12-05: match web): the server now applies this partner's
                // setup-screen toggles; send the same conservative set web sends.
                val perms = mapOf(
                    "collect_payments" to true, "add_notes" to true, "take_photos" to true, "add_parts" to false,
                    "edit_details" to false, "cancel_job" to false, "view_history" to true
                )
                vm.sendJobToPartner(jobId, partnerId, perms)
                showSendToDialog = false
            },
            onDismiss = { showSendToDialog = false }
        )
    }

    // Tech Permissions editor (owner only)
    if (showTechPerms && job != null) {
        TechPermissionsSheet(
            current   = job.tech_permissions,
            onSave    = { perms ->
                vm.updateJob(jobId, mapOf("tech_permissions" to perms)) {}
                showTechPerms = false
            },
            onDismiss = { showTechPerms = false }
        )
    }

    // Completion details / confirm sheet
    if (showCompletionSheet && completion != null && job != null) {
        CompletionDetailsSheet(
            completion = completion,
            isSender   = isPartnerSender, // QA#40
            isPartnerJob = job.agreement_id != null,
            onConfirm  = { vm.confirmJobCompletion(jobId); showCompletionSheet = false },
            onDismiss  = { showCompletionSheet = false }
        )
    }

    // Full-screen photo viewer — tap any thumbnail to open
    viewerPhoto?.let { photo ->
        Dialog(
            onDismissRequest = { viewerPhoto = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.Black)
            ) {
                AsyncImage(
                    model = photo.url,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit
                )
                IconButton(
                    onClick = { viewerPhoto = null },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 16.dp, end = 16.dp)
                        .size(40.dp)
                        .background(Color.Black.copy(alpha = 0.6f), CircleShape)
                ) {
                    Icon(Icons.Default.Close, "Close", tint = Color.White)
                }
            }
        }
    }
}

// ── Customer History Tab ───────────────────────────────────────────────────

@Composable
private fun CustomerHistoryTab(
    history:    CustomerHistory?,
    loading:    Boolean,
    onJob:      (String) -> Unit,
    onEstimate: (String) -> Unit,
    onInvoice:  (String) -> Unit,
    onPhoto:    (String) -> Unit,
    zone:       String? = null   // QA#106: history dates in the job's time zone, same as web
) {
    if (loading && history == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }
    val h = history ?: com.ultimatepro.domain.model.CustomerHistory()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // ── Previous Jobs ──────────────────────────────────────────────────
        item {
            HistorySection("Previous Jobs", Icons.Default.Work, h.jobs.size) {
                if (h.jobs.isEmpty()) {
                    Text("None on record", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp))
                } else {
                    h.jobs.forEach { job ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onJob(job.id) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("${job.jobNumber}  ${job.title}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold)
                                job.address?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                job.scheduledStart?.let { formatJobInstant(it, zone, "MMM d, yyyy") }?.let {
                                    Text(it, style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            val sc = AppColors.jobStatus(job.status)
                            Surface(shape = RoundedCornerShape(20.dp), color = sc.copy(alpha = 0.13f)) {
                                Text(com.ultimatepro.domain.model.jobStatusText(job.status),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = sc, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (job != h.jobs.last()) HorizontalDivider()
                    }
                }
            }
        }

        // ── Previous Estimates ─────────────────────────────────────────────
        item {
            HistorySection("Previous Estimates", Icons.Default.Description, h.estimates.size) {
                if (h.estimates.isEmpty()) {
                    Text("None on record", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp))
                } else {
                    h.estimates.forEach { est ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onEstimate(est.id) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(est.estimateNumber, style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold)
                                est.createdAt?.let { formatJobInstant(it, zone, "MMM d, yyyy") }?.let {
                                    Text(it, style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            val estColor = AppColors.invoiceStatus(est.status)
                            Surface(shape = RoundedCornerShape(4.dp), color = estColor.copy(alpha = 0.13f)) {
                                Text(est.status.replaceFirstChar { it.uppercase() },
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = estColor, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(formatMoney(est.total), style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold, color = AppColors.Blue)
                        }
                        if (est != h.estimates.last()) HorizontalDivider()
                    }
                }
            }
        }

        // ── Previous Invoices ──────────────────────────────────────────────
        item {
            HistorySection("Previous Invoices", Icons.Default.Receipt, h.invoices.size) {
                if (h.invoices.isEmpty()) {
                    Text("None on record", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp))
                } else {
                    h.invoices.forEach { inv ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onInvoice(inv.id) }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(inv.invoiceNumber, style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold)
                                inv.createdAt?.let { formatJobInstant(it, zone, "MMM d, yyyy") }?.let {
                                    Text(it, style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            val invColor = AppColors.invoiceStatus(inv.status)
                            Surface(shape = RoundedCornerShape(4.dp), color = invColor.copy(alpha = 0.13f)) {
                                Text(inv.status.replaceFirstChar { it.uppercase() },
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = invColor, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(formatMoney(inv.total), style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold, color = AppColors.Blue)
                        }
                        if (inv != h.invoices.last()) HorizontalDivider()
                    }
                }
            }
        }

        // ── Notes from past jobs ───────────────────────────────────────────
        item {
            HistorySection("Notes from Past Jobs", Icons.Default.Notes, h.notes.size) {
                if (h.notes.isEmpty()) {
                    Text("None on record", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp))
                } else {
                    h.notes.forEach { note ->
                        var expanded by remember { mutableStateOf(false) }
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 6.dp)
                                .clickable { expanded = !expanded }
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                note.jobNumber?.let {
                                    Text(it, style = MaterialTheme.typography.labelSmall,
                                        color = AppColors.Blue, fontWeight = FontWeight.SemiBold)
                                }
                                note.createdAt?.let { formatJobInstant(it, zone, "MMM d, yyyy") }?.let {
                                    Text(it, style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Text(
                                text     = note.content,
                                style    = MaterialTheme.typography.bodySmall,
                                maxLines = if (expanded) Int.MAX_VALUE else 3,
                                overflow = if (expanded) androidx.compose.ui.text.style.TextOverflow.Clip
                                           else androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                        if (note != h.notes.last()) HorizontalDivider()
                    }
                }
            }
        }

        // ── Photos from past jobs ──────────────────────────────────────────
        item {
            HistorySection("Photos from Past Jobs", Icons.Default.PhotoLibrary, h.photos.size) {
                if (h.photos.isEmpty()) {
                    Text("None on record", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp))
                } else {
                    val rows = h.photos.chunked(3)
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        rows.forEach { rowPhotos ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                rowPhotos.forEach { photo ->
                                    AsyncImage(
                                        model              = photo.url,
                                        contentDescription = null,
                                        modifier           = Modifier.weight(1f).aspectRatio(1f)
                                            .clip(RoundedCornerShape(6.dp)).clickable { onPhoto(photo.url) },
                                        contentScale = ContentScale.Crop
                                    )
                                }
                                repeat(3 - rowPhotos.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistorySection(
    title:   String,
    icon:    androidx.compose.ui.graphics.vector.ImageVector,
    count:   Int,
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    CRMCard {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(icon, null, tint = AppColors.Blue, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Surface(shape = RoundedCornerShape(20.dp), color = AppColors.Blue.copy(alpha = 0.12f)) {
                    Text("$count",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = AppColors.Blue, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(4.dp))
                Icon(
                    if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    null, modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    content = content
                )
            }
        }
    }
}

// ── Send To Dialog (unified: roster tech, app user, partner) ──────────────
@Composable
private fun SendToDialog(
    recipients:      List<SendToRecipient>,
    loading:         Boolean,
    onNotifyTech:    (id: String, type: String, method: String, name: String) -> Unit,
    onSendToPartner: (partnerId: String) -> Unit,
    onDismiss:       () -> Unit
) {
    var selected by remember { mutableStateOf<SendToRecipient?>(null) }
    var method   by remember { mutableStateOf("sms") }
    // P2.36: default the method to SMS (or email if no phone) for any tech.
    fun defaultMethod(r: SendToRecipient) = if (r.phone != null) "sms" else "email"

    val techRecipients    = recipients.filter { it.type in listOf("roster_tech", "app_user") }
    val partnerRecipients = recipients.filter { it.type == "partner" }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Send To") },
        text = {
            if (loading) {
                Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (recipients.isEmpty()) {
                Text(
                    "No recipients available. Assign a technician or connect with a partner first.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (techRecipients.isNotEmpty()) {
                        Text(
                            "TECHNICIANS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                        techRecipients.forEach { r ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        selected = r
                                        method = defaultMethod(r)
                                    }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selected?.id == r.id,
                                    onClick  = {
                                        selected = r
                                        method = defaultMethod(r)
                                    }
                                )
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(r.name, fontWeight = FontWeight.Medium)
                                    Text(
                                        if (r.type == "roster_tech") "Roster Tech" else "App User",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    if (partnerRecipients.isNotEmpty()) {
                        if (techRecipients.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        Text(
                            "NETWORK PARTNERS",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                        partnerRecipients.forEach { r ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable { selected = r; method = "push" }
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selected?.id == r.id,
                                    onClick  = { selected = r; method = "push" }
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(r.name, fontWeight = FontWeight.Medium)
                            }
                        }
                    }

                    // Notification method for selected recipient
                    selected?.let { sel ->
                        if (sel.type == "roster_tech" || sel.type == "app_user") {
                            HorizontalDivider(Modifier.padding(vertical = 8.dp))
                            Text(
                                "Notify via",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(bottom = 6.dp)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (sel.phone != null) {
                                    FilterChip(
                                        selected = method == "sms",
                                        onClick  = { method = "sms" },
                                        label    = { Text("SMS") }
                                    )
                                }
                                if (sel.email != null) {
                                    FilterChip(
                                        selected = method == "email",
                                        onClick  = { method = "email" },
                                        label    = { Text("Email") }
                                    )
                                }
                                if (sel.phone != null && sel.email != null) {
                                    FilterChip(
                                        selected = method == "both",
                                        onClick  = { method = "both" },
                                        label    = { Text("Both") }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val sel = selected ?: return@Button
                    when (sel.type) {
                        "roster_tech", "app_user" -> onNotifyTech(sel.id, sel.type, method, sel.name)
                        "partner"                 -> onSendToPartner(sel.id)
                    }
                },
                enabled = selected != null
            ) { Text("Send") }
        },
        dismissButton = { AppButton(onClick = onDismiss, label = "Cancel") }
    )
}

// ── Tech Permissions Sheet (owner edits) ───────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TechPermissionsSheet(
    current:  Map<String, Boolean>,
    onSave:   (Map<String, Boolean>) -> Unit,
    onDismiss: () -> Unit
) {
    val permKeys = listOf("collect_payments", "add_notes", "take_photos", "edit_details", "cancel_job", "view_history")
    val permLabels = mapOf(
        "collect_payments" to "Collect Payments",
        "add_notes"        to "Add Notes",
        "take_photos"      to "Take Photos",
        "edit_details"     to "Edit Job Details",
        "cancel_job"       to "Cancel Job",
        "view_history"     to "View Job History"
    )
    val perms = remember { mutableStateMapOf<String, Boolean>().also { m -> permKeys.forEach { m[it] = if (it == "view_history") current[it] != false else current[it] == true } } }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        SheetHandle()
        Text("Partner Permissions", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        Text("Control what the partner company can do with this job.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
        Spacer(Modifier.height(8.dp))
        permKeys.forEach { key ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(permLabels[key] ?: key, Modifier.weight(1f))
                AppSwitch(checked = perms[key] == true, onCheckedChange = { perms[key] = it })
            }
        }
        Spacer(Modifier.height(12.dp))
        AppButton(
            onClick  = { onSave(perms.toMap()) },
            label = "Save Permissions",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)
        )
        Spacer(Modifier.height(32.dp))
    }
}

// ── Completion Details Sheet ───────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompletionDetailsSheet(
    completion:   JobCompletionDetails,
    isSender:     Boolean,
    isPartnerJob: Boolean,
    onConfirm:    () -> Unit,
    onDismiss:    () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        SheetHandle()
        Text("Completion Details", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        Column(Modifier.padding(horizontal = 20.dp).verticalScroll(rememberScrollState())) {
            if (isPartnerJob) {
                Spacer(Modifier.height(8.dp))
                Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(10.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        @Composable fun row(label: String, value: String) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(value, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            }
                        }
                        if (completion.parts_amount > 0) {
                            row("Parts (${completion.parts_paid_by ?: "—"})", "-${formatMoney(completion.parts_amount)}")
                        }
                        if (completion.cc_fee_amount > 0) {
                            row("CC Fee (" + (if ((completion.fee_sender ?: 0.0) > 0) "sending company, paid back" else if ((completion.fee_receiver ?: 0.0) > 0) "partner, paid back" else (completion.cc_fee_paid_by ?: "-")) + ")", "-${formatMoney(completion.cc_fee_amount)}")
                        }
                        HorizontalDivider()
                        row("Net after deductions", formatMoney(completion.net_after_deductions))
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Sender earns", fontWeight = FontWeight.SemiBold)
                            Text(formatMoney(completion.sender_earns), fontWeight = FontWeight.SemiBold, color = AppColors.Blue)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Receiver earns", fontWeight = FontWeight.SemiBold)
                            Text(formatMoney(completion.receiver_earns), fontWeight = FontWeight.SemiBold, color = AppColors.Green)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                completion.submitterName?.let {
                    Text("Submitted by: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                completion.confirmerName?.let {
                    Text("Confirmed by: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            completion.notes?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(8.dp))
                Text("Notes: $it", style = MaterialTheme.typography.bodySmall)
            }
            if (completion.status == "pending" && isSender && isPartnerJob) {
                Spacer(Modifier.height(16.dp))
                AppButton(onClick = onConfirm, label = "Confirm Completion", modifier = Modifier.fillMaxWidth(), leadingIcon = Icons.Default.CheckCircle)
            }
            Spacer(Modifier.height(32.dp))
        }
    }
}

// ── Complete Job Screen ────────────────────────────────────────────────────
data class CompleteJobState(
    val loading:  Boolean = true,
    val saving:   Boolean = false,
    val job:      Job?    = null,
    val invoice:  com.ultimatepro.domain.model.Invoice? = null,
    val error:    String? = null,
    val saved:    Boolean = false,
    val partnerParts: Map<String, Any?>? = null   // David's 102 item 23
)

@HiltViewModel
class CompleteJobViewModel @Inject constructor(
    private val repo: CrmRepository,
    private val savedStateHandle: SavedStateHandle
) : ViewModel() {
    private val _s = MutableStateFlow(CompleteJobState())
    val state = _s.asStateFlow()

    fun load(jobId: String) {
        viewModelScope.launch {
            _s.update { it.copy(loading = true) }
            val job = repo.getJob(jobId)
            val invoices = repo.getInvoices(jobId = jobId)
            _s.update { it.copy(
                loading = false,
                job     = (job as? Result.Success)?.data,
                invoice = (invoices as? Result.Success)?.data?.invoices?.firstOrNull()
            ) }
            val jb = (job as? Result.Success)?.data
            if (jb?.agreement_id != null) (repo.getPartnerParts(jobId) as? Result.Success)?.data?.let { pp -> _s.update { it.copy(partnerParts = pp) } }
        }
    }

    fun complete(jobId: String, body: Map<String, Any?>, onDone: (String?) -> Unit) {
        viewModelScope.launch {
            _s.update { it.copy(saving = true, error = null) }
            when (val r = repo.completeJob(jobId, body)) {
                is Result.Success -> {
                    _s.update { it.copy(saving = false, saved = true) }
                    // QA#105: pass the server's message on ("Job marked complete, awaiting full
                    // payment" when it was held), same as web.
                    onDone((r.data as? Map<*, *>)?.get("message")?.toString())
                }
                is Result.Error   -> _s.update { it.copy(saving = false, error = r.message) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompleteJobScreen(
    jobId:  String,
    onBack: () -> Unit,
    vm:     CompleteJobViewModel = hiltViewModel()
) {
    val state by vm.state.collectAsState()
    LaunchedEffect(jobId) { vm.load(jobId) }
    val ctxComplete = androidx.compose.ui.platform.LocalContext.current

    val job     = state.job
    val invoice = state.invoice
    val invoiceTotal = invoice?.total ?: 0.0
    val isPartnerJob = job?.agreement_id != null

    // Form state — partner fields
    var partsPaidBy        by remember { mutableStateOf("none") }        // sender|receiver|none
    var partsAmount        by remember { mutableStateOf("") }
    var paymentCollectedBy by remember { mutableStateOf("sender") }      // sender|receiver
    var hasCcFee           by remember { mutableStateOf(false) }
    var ccFeeAmount        by remember { mutableStateOf("") }
    var completionNotes    by remember { mutableStateOf("") }
    // David 2026-12-23: close date. First close opens on today; a re-close opens on the original date.
    var closeDate          by remember(job?.closed_on) { mutableStateOf(job?.closed_on?.take(10) ?: com.ultimatepro.ui.common.todayIso()) }

    // Live calculation
    // QA#66: "No Parts" means 0 parts, even if an amount was typed before switching (same as web).
    // David's 102 item 23: same math as the server (partnerSplit): parts come from the job's parts
    // list per company, go back in full to the side that bought them, the rest splits by the %.
    val pp = state.partnerParts
    val listParts = pp?.get("has_parts") == true
    fun ppd(k: String) = (pp?.get(k) as? Number)?.toDouble() ?: 0.0
    val typedParts = if (partsPaidBy == "none") 0.0 else (partsAmount.toDoubleOrNull() ?: 0.0)
    val partsS = if (listParts) ppd("parts_sender") else if (partsPaidBy == "sender") typedParts else 0.0
    val partsR = if (listParts) ppd("parts_receiver") else if (partsPaidBy == "receiver") typedParts else 0.0
    val partsAmt  = if (listParts) partsS + partsR else typedParts
    val ccAmt     = if (hasCcFee) ccFeeAmount.toDoubleOrNull() ?: 0.0 else 0.0
    val net       = invoiceTotal - partsAmt - ccAmt
    val senderPct = job?.sender_keeps_pct   ?: 0.0
    val receiverPct = job?.receiver_keeps_pct ?: 0.0
    // David's split rule (2026-12-16), same as the server: card fee off first, then parts, then the %;
    // parts go back to the side that bought them, the card fee to the side that collected (made the charge).
    val base = invoiceTotal - ccAmt - partsAmt
    val feeS = if (paymentCollectedBy == "sender") ccAmt else 0.0
    val feeR = ccAmt - feeS
    val senderEarns   = base * (senderPct   / 100) + partsS + feeS
    val receiverEarns = base * (receiverPct / 100) + partsR + feeR

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text("Complete Job", fontWeight = FontWeight.Bold) },
                    navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } }
                )
                ShineHairline()
            }
        }
    ) { padding ->
        if (state.loading) { LoadingView(); return@Scaffold }
        if (job == null) { ErrorView("Job not found", onRetry = { vm.load(jobId) }); return@Scaffold }

        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            // Job summary card
            CRMCard {
                Text("Job Summary", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                InfoRow(Icons.Default.ConfirmationNumber, "Job #", job.job_number)
                InfoRow(Icons.Default.Person, "Customer", job.customerName)
                job.fullAddress.takeIf { it.isNotBlank() }?.let { InfoRow(Icons.Default.LocationOn, "Address", it) }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Invoice Total", fontWeight = FontWeight.Medium)
                    if (invoice != null)
                        Text(formatMoney(invoiceTotal), fontWeight = FontWeight.Bold, color = AppColors.Blue)
                    else
                        Text("No invoice found", color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall)
                }
            }

            if (isPartnerJob) {
                // ── PARTS ────────────────────────────────────────────────
                CRMCard {
                    Text("Parts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    if (listParts) {
                        Text("From the job's parts list. Each side gets its parts back before the split.", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        (pp?.get("items") as? List<*>)?.forEach { any ->
                            val it2 = any as? Map<*, *> ?: return@forEach
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${it2["name"]} (${if (it2["side"] == "sender") "sending company" else "partner"})", style = MaterialTheme.typography.bodySmall)
                                Text(formatMoney((it2["cost"] as? Number)?.toDouble() ?: 0.0), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    } else {
                    Text("Who provided parts?", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("sender" to "Company", "receiver" to "Technician", "none" to "No Parts").forEach { (key, label) ->
                            FilterChip(selected = partsPaidBy == key, onClick = { partsPaidBy = key }, label = { Text(label) })
                        }
                    }
                    AnimatedVisibility(partsPaidBy != "none") {
                        OutlinedTextField(
                            value = partsAmount,
                            onValueChange = { partsAmount = it.filter { c -> c.isDigit() || c == '.' } },
                            label = { Text("Parts Amount") },
                            prefix = { Text("$") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            shape = RoundedCornerShape(10.dp)
                        )
                    }
                    }
                }

                // ── PAYMENT ───────────────────────────────────────────────
                CRMCard {
                    Text("Payment Collection", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text("Who collected payment?", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("sender" to "Sender", "receiver" to "Receiver").forEach { (key, label) ->
                            FilterChip(selected = paymentCollectedBy == key, onClick = { paymentCollectedBy = key }, label = { Text(label) })
                        }
                    }
                }

                // ── CC FEE ────────────────────────────────────────────────
                CRMCard {
                    Text("Credit Card Fee", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("CC processing fee?", Modifier.weight(1f))
                        AppSwitch(checked = hasCcFee, onCheckedChange = { hasCcFee = it })
                    }
                    AnimatedVisibility(hasCcFee) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = ccFeeAmount,
                                onValueChange = { ccFeeAmount = it.filter { c -> c.isDigit() || c == '.' } },
                                label = { Text("CC Fee Amount") },
                                prefix = { Text("$") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp)
                            )
                            Text("The fee comes off the total first and goes back to the side that collected the payment (made the card charge).", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }

                // ── LIVE CALCULATION ──────────────────────────────────────
                Card(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = AppColors.Blue.copy(alpha = 0.07f))
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Live Calculation", style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold, color = AppColors.Blue)
                        Spacer(Modifier.height(4.dp))
                        @Composable fun calcRow(label: String, value: String, bold: Boolean = false) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(label, style = if (bold) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                                    fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (bold) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(value, style = if (bold) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
                                    fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
                            }
                        }
                        calcRow("Job Total", formatMoney(invoiceTotal))
                        if (ccAmt > 0) calcRow("- Card fee (" + (if (paymentCollectedBy == "sender") "sending company" else "partner") + ", paid back)", "-${formatMoney(ccAmt)}")
                        if (partsS > 0) calcRow("- Parts (sending company, paid back)", "-${formatMoney(partsS)}")
                        if (partsR > 0) calcRow("- Parts (partner, paid back)", "-${formatMoney(partsR)}")
                        if (partsAmt > 0 && partsS + partsR == 0.0) calcRow("- Parts", "-${formatMoney(partsAmt)}")
                        HorizontalDivider()
                        calcRow("Net", formatMoney(net), bold = true)
                        Spacer(Modifier.height(4.dp))
                        if (senderPct > 0) calcRow("Your share (${senderPct.toInt()}%)", formatMoney(senderEarns), bold = true)
                        if (receiverPct > 0) calcRow("Partner share (${receiverPct.toInt()}%)", formatMoney(receiverEarns), bold = true)
                    }
                }
            }

            // ── CLOSE DATE ────────────────────────────────────────────────
            CRMCard { com.ultimatepro.ui.common.CloseDateField(closeDate, { closeDate = it }) }

            // ── NOTES ─────────────────────────────────────────────────────
            CRMCard {
                Text("Completion Notes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = completionNotes,
                    onValueChange = { completionNotes = it },
                    placeholder = { Text("Completion notes…", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    shape = RoundedCornerShape(10.dp)
                )
            }

            // ── SUBMIT ────────────────────────────────────────────────────
            state.error?.let {
                Text(it, color = AppColors.Red, modifier = Modifier.padding(horizontal = 20.dp),
                    style = MaterialTheme.typography.bodySmall)
            }
            AppButton(
                onClick = {
                    val body = buildMap<String, Any?> {
                        if (isPartnerJob) {
                            put("parts_paid_by", partsPaidBy)
                            put("parts_amount", partsAmt)
                            put("payment_collected_by", paymentCollectedBy)
                            put("cc_fee_amount", ccAmt)
                            put("cc_fee_paid_by", paymentCollectedBy)   // the card fee goes back to the side that charged
                        }
                        if (completionNotes.isNotBlank()) put("notes", completionNotes)
                        put("close_date", closeDate)
                    }
                    vm.complete(jobId, body) { msg ->
                        android.widget.Toast.makeText(ctxComplete, msg ?: "Job completed", android.widget.Toast.LENGTH_LONG).show()
                        onBack()
                    }
                },
                label = if (isPartnerJob) "Complete Job & Submit Split" else "Mark as Complete",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                enabled  = !state.saving,
                loading  = state.saving
            )
            Spacer(Modifier.height(32.dp))
        }
    }
}

// ── Job Form ───────────────────────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JobFormScreen(onBack: () -> Unit, onSaved: () -> Unit, editJobId: String? = null, prefillCustomerId: String? = null, vm: JobViewModel = hiltViewModel(), sourceVm: com.ultimatepro.ui.settings.JobSourceViewModel = hiltViewModel()) {
    val state     by vm.state.collectAsState()
    val clipboard =  LocalClipboardManager.current

    // ── Core fields ────────────────────────────────────────────────────────
    var notes      by remember { mutableStateOf("") }
    var address    by remember { mutableStateOf("") }
    var city       by remember { mutableStateOf("") }
    var stateCode  by remember { mutableStateOf("") }
    var zip        by remember { mutableStateOf("") }
    var lat        by remember { mutableStateOf<Double?>(null) }
    var lng        by remember { mutableStateOf<Double?>(null) }
    var type       by remember { mutableStateOf("service") }
    var custName      by remember { mutableStateOf("") }
    var custPhone     by remember { mutableStateOf("") }
    var custEmail     by remember { mutableStateOf("") }
    var customerId    by remember { mutableStateOf<String?>(null) }
    var ticketNum     by remember { mutableStateOf("") }
    // David's 112: Private (person) or Company (business account with service locations)
    var custMode      by remember { mutableStateOf("private") }
    var contactName   by remember { mutableStateOf("") }
    var taxId         by remember { mutableStateOf("") }
    var serviceLocId  by remember { mutableStateOf("") }
    var origLocId     by remember { mutableStateOf("") }
    val locVm: com.ultimatepro.ui.customers.CompanyLocationsViewModel = hiltViewModel()
    LaunchedEffect(customerId, custMode) {
        val cid = customerId
        if (custMode == "company" && cid != null) locVm.load(cid) else locVm.clear()
    }
    fun pickLocation(l: com.ultimatepro.domain.model.CustomerLocation) {
        serviceLocId = l.id
        address = l.address ?: ""; city = l.city ?: ""; stateCode = l.state ?: ""; zip = l.zip ?: ""
        lat = null; lng = null
    }
    fun pickCompany(c: com.ultimatepro.domain.model.Customer) {
        customerId = c.id; custName = c.first_name; custPhone = c.phone ?: ""; custEmail = c.email ?: ""
        contactName = c.contact_name ?: ""; taxId = c.tax_id ?: ""
        if (address.isBlank() || address == (c.address ?: "")) {
            address = c.address ?: ""; city = c.city ?: ""; stateCode = c.state ?: ""; zip = c.zip ?: ""
            serviceLocId = "hq"
        } else serviceLocId = ""
    }
    fun clearCompany() {
        customerId = null; custName = ""; custPhone = ""; custEmail = ""; contactName = ""; taxId = ""; serviceLocId = ""
    }
    val extraCustPhones = remember { mutableStateListOf<String>() }
    val extraCustEmails = remember { mutableStateListOf<String>() }

    // ── Schedule ───────────────────────────────────────────────────────────
    var schedDate  by remember { mutableStateOf("") }
    var schedTime  by remember { mutableStateOf("") }
    var schedEndTime by remember { mutableStateOf("") }   // P2.19: optional arrival-window "to"
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf(false) }
    var showEndTimePicker by remember { mutableStateOf(false) }
    val datePickerState = rememberMondayDatePickerState()
    val schedCtx = androidx.compose.ui.platform.LocalContext.current

    // ── Assignment ─────────────────────────────────────────────────────────
    var assignCat             by remember { mutableStateOf("self") }
    var fromPaste             by remember { mutableStateOf(false) }   // David's 84: created from Paste Ticket
    var showVoiceJob          by remember { mutableStateOf(false) }   // Voice to job (2026-12-14)
    val canSpeak = com.ultimatepro.ui.common.speechAvailable()
    if (showVoiceJob) com.ultimatepro.ui.common.VoiceJobDialog(onDismiss = { showVoiceJob = false },
        onFill = { words -> showVoiceJob = false; vm.parseTicket(words) })
    var assignedTo            by remember { mutableStateOf<String?>(null) }
    var assignedRosterTechId  by remember { mutableStateOf<String?>(null) }
    var showAssignDialog      by remember { mutableStateOf(false) }
    var linkedJobId           by remember { mutableStateOf<String?>(null) }
    var showDuplicateSheet by remember { mutableStateOf(false) }
    var autoSavePending    by remember { mutableStateOf(false) }

    // ── Notification toggles ───────────────────────────────────────────────
    var notifySms   by remember { mutableStateOf(true) }
    var notifyEmail by remember { mutableStateOf(false) }
    var notifyPush  by remember { mutableStateOf(false) }

    // ── Source ─────────────────────────────────────────────────────────────
    var selectedSourceKey  by remember { mutableStateOf("my_company") }
    var selectedSourceName by remember { mutableStateOf("My Company") }
    var sourceDropOpen by remember { mutableStateOf(false) }

    // Structured source tracking (resolved from unified dropdown)
    var sourceType       by remember { mutableStateOf<String?>("own_company") }
    var jobSourceId      by remember { mutableStateOf<String?>(null) }
    var adChannelId      by remember { mutableStateOf<String?>(null) }

    val contacts by sourceVm.contacts.collectAsState()
    val channels by sourceVm.channels.collectAsState()

    val types = state.jobTypes  // P3.8: (key to label) from GET /company/job-types

    // ── Load technicians + current user + source data once when form opens ──
    LaunchedEffect(Unit) { vm.loadTechs(); vm.loadRosterTechs(); vm.loadCurrentUser(); vm.loadJobTypes(); sourceVm.loadContacts(); sourceVm.loadChannels() }

    // ── Auto-set assignedTo when currentUser loads and category is "self" ──
    val currentUser = state.currentUser
    LaunchedEffect(currentUser?.id) {
        if (currentUser != null && assignCat == "self") {
            assignedTo = currentUser.id
        }
    }

    // ── Edit mode: reuse this redesigned form for editing (unified like web). Load the
    //    job once and prefill; the save path branches to updateJob. ──────────────────
    val isEdit = editJobId != null
    var initialized by remember { mutableStateOf(false) }
    LaunchedEffect(editJobId) { if (editJobId != null) vm.loadJob(editJobId) }
    // Opened from a customer's screen: start with that customer (same as web's customer "+" button).
    LaunchedEffect(prefillCustomerId) {
        if (!isEdit && !prefillCustomerId.isNullOrBlank() && customerId == null) {
            vm.fetchCustomer(prefillCustomerId)?.let { c ->
                if (c.isCompany) { custMode = "company"; pickCompany(c) } else {
                customerId = c.id; custName = c.fullName; custPhone = c.phone ?: ""; custEmail = c.email ?: ""
                if (address.isBlank()) { address = c.address ?: ""; city = c.city ?: ""; stateCode = c.state ?: ""; zip = c.zip ?: "" }
                }
            }
        }
    }
    LaunchedEffect(state.selected, currentUser?.id) {
        if (isEdit && !initialized) {
            state.selected?.let { job ->
                if (job.id == editJobId) {
                    initialized = true
                    notes      = job.notes ?: ""
                    address    = job.address ?: ""; city = job.city ?: ""; stateCode = job.state ?: ""; zip = job.zip ?: ""
                    lat        = job.lat; lng = job.lng
                    type       = job.type
                    custName   = job.customerName; customerId = job.customer_id; custPhone = job.cust_phone ?: ""
                    if (job.cust_type == "commercial") { custMode = "company"; serviceLocId = job.service_location_id ?: ""; origLocId = serviceLocId }
                    assignedTo = job.assigned_to; assignedRosterTechId = job.assigned_roster_tech_id
                    assignCat  = when {
                        job.assigned_roster_tech_id != null -> "roster"
                        job.assigned_to != null && job.assigned_to == currentUser?.id -> "self"
                        job.assigned_to != null -> "team"
                        else -> "self"
                    }
                    job.scheduled_start?.let { start ->
                        schedDate = formatJobInstant(start, job.effective_timezone, "yyyy-MM-dd")
                        schedTime = formatJobInstant(start, job.effective_timezone, "HH:mm")
                        // P2.19: prefill the window "to" time when a distinct end exists.
                        job.scheduled_end?.takeIf { it != start }?.let { end ->
                            schedEndTime = formatJobInstant(end, job.effective_timezone, "HH:mm")
                        }
                    }
                    sourceType = job.source_type; jobSourceId = job.job_source_id; adChannelId = job.ad_channel_id
                    // P2.16 F2: resolve the dropdown label from the real source fields (job.source
                    // is null for ad-channel/contact jobs → it used to wrongly show "My Company").
                    // Mirrors the JobDetail source pill: job_source_name → ad_channel_name → My Company.
                    selectedSourceName = job.job_source_name ?: job.ad_channel_name ?: job.ad_channel_custom ?: "My Company"
                }
            }
        }
    }

    // ── Auto-fill all fields when ticket is parsed ─────────────────────────
    LaunchedEffect(state.parsedTicket) {
        if (state.parsedTicket != null) fromPaste = true
        state.parsedTicket?.let { t ->
            t.address?.let          { address   = it }
            t.city?.let             { city      = it }
            t.state?.let            { stateCode = it }
            t.zip?.let              { zip       = it }
            t.customerName?.let     { custName  = it }
            t.email?.let            { custEmail = it }
            t.ticketRef?.let        { ticketNum = it }
            t.scheduledDate?.let    { schedDate = it }
            t.scheduledTime?.let    { schedTime = it }
            t.scheduledEndTime?.let { schedEndTime = it }
            t.source?.let           { selectedSourceName = it }
            // P2.1l Part B: only a PHONE match auto-attaches. A name-only match leaves
            // customerId null so dismissing the sheet defaults to Create New (the parsed
            // name/phone below still populate the form → a new customer is created on save).
            if (t.matchType == "phone") customerId = t.existingCustomerId

            // Multi-phone: primary goes in custPhone, extras collected for post-save
            val allPhones = t.phoneNumbers.ifEmpty { listOfNotNull(t.phone) }
            allPhones.firstOrNull()?.let { custPhone = it }
            extraCustPhones.clear()
            allPhones.drop(1).forEach { extraCustPhones.add(it) }

            // Notes = job description + any leftover info not captured by other fields
            notes = buildString {
                t.jobDescription?.takeIf { it.isNotBlank() }?.let { append(it) }
                t.leftoverNotes?.takeIf { it.isNotBlank() }?.let {
                    if (isNotBlank()) append("\n\n")
                    append(it)
                }
            }
        }
    }
    // ── Auto-dismiss success banner ────────────────────────────────────────
    LaunchedEffect(state.parsedSuccess) {
        if (state.parsedSuccess) { delay(3000L); vm.clearParsedSuccess() }
    }

    // ── Show duplicate sheet whenever VM detects a duplicate ───────────────
    LaunchedEffect(state.duplicateCustomer) {
        if (state.duplicateCustomer != null) {
            Log.d("DuplicateSheet", "showing sheet: ${state.duplicateCustomer?.customerName}")
            showDuplicateSheet = true
            autoSavePending    = false
        }
    }

    // ── Actual save — calls VM directly, customerId must already be resolved ─
    // QA#67: Save & Send must notify the picked tech in every path, same as web: a roster tech OR
    // a team member, in edit mode too, and also on the save that runs after the duplicate-phone
    // check (the flag is remembered across that async hop).
    var pendingSendToTech by remember { mutableStateOf(false) }
    fun notifyAssignedTech(jobId: String) {
        if (assignCat == "self" || !(notifySms || notifyEmail)) return
        val method = when { notifySms && notifyEmail -> "both"; notifySms -> "sms"; else -> "email" }
        val rosterId = assignedRosterTechId
        val userId = assignedTo
        when {
            rosterId != null -> vm.notifyTech(jobId, rosterId, "roster_tech", method, state.rosterTechs.find { it.id == rosterId }?.name ?: "Tech")
            userId != null   -> vm.notifyTech(jobId, userId, "app_user", method, state.techs.find { it.id == userId }?.fullName ?: "Tech")
        }
    }
    fun doSaveNow(forceCustomerId: String? = null, sendToTechArg: Boolean = false, forceNewCustomer: Boolean = false) {
        val sendToTech = sendToTechArg || pendingSendToTech
        pendingSendToTech = false
        // forceNewCustomer (P2.21 "Create New") → resolve to null so a brand-new customer is
        // created from the parsed fields, never the matched duplicate (avoids state-timing).
        val resolvedCustomerId = if (forceNewCustomer) null else (forceCustomerId ?: customerId)
        Log.d("DuplicateSheet", "doSaveNow called with customerId: $resolvedCustomerId (forced=$forceCustomerId)")
        vm.clearError()
        // ── Edit mode: update the existing job. title/priority/line_items are intentionally
        //    OMITTED — the backend PUT COALESCEs missing columns (title/priority preserved) and
        //    only rewrites job_line_items when line_items is present (so parts are untouched).
        //    Assignment + schedule + source ARE sent so reassign/reschedule work. ──────────
        if (isEdit && editJobId != null) {
            val scheduledEdit = when {
                schedDate.isBlank() -> null
                else                -> "${schedDate}T${schedTime.ifBlank { "12:00" }}"
            }
            // P2.19: arrival-window end — only when date + start + end all set.
            val scheduledEndEdit = if (schedDate.isNotBlank() && schedTime.isNotBlank() && schedEndTime.isNotBlank())
                "${schedDate}T${schedEndTime}" else if (schedDate.isNotBlank()) "" else null   // "" clears an old end (Gson drops nulls)
            vm.updateJob(editJobId, mapOf(
                "type"                    to type,
                "address"                 to address.ifBlank { null },
                "city"                    to city.ifBlank { null },
                "state"                   to stateCode.ifBlank { null },
                "zip"                     to zip.ifBlank { null },
                "notes"                   to notes.ifBlank { null },
                "scheduled_local"         to scheduledEdit,
                "scheduled_end_local"     to scheduledEndEdit,
                "lat"                     to lat,
                "lng"                     to lng,
                "assigned_to"             to assignedTo,
                "assigned_roster_tech_id" to assignedRosterTechId,
                "auto_dispatch"           to (assignCat == "auto"),   // David's 84
                "source_type"             to sourceType,
                "job_source_id"           to jobSourceId,
                "ad_channel_id"           to adChannelId
            ) + (if (serviceLocId != origLocId) mapOf("service_location_id" to serviceLocId) else emptyMap())   // "" = unlink (Gson drops nulls)
            ) { if (sendToTech) notifyAssignedTech(editJobId); onSaved() }
            return
        }
        val nameParts = custName.trim().split(" ", limit = 2)
        // TZ 3/3: send a naive wall-clock (YYYY-MM-DDTHH:mm) as scheduled_local + coords;
        // the backend resolves the address zone and converts to a UTC instant (Path B).
        // Date-only defaults to noon (mirrors web); blank date -> null (F2 preserved).
        val scheduled = when {
            schedDate.isBlank() -> null
            else                -> "${schedDate}T${schedTime.ifBlank { "12:00" }}"
        }
        // P2.19: arrival-window end — only when date + start + end all set.
        val scheduledEnd = if (schedDate.isNotBlank() && schedTime.isNotBlank() && schedEndTime.isNotBlank())
            "${schedDate}T${schedEndTime}" else null
        val isNonSelf = assignCat != "self" && (assignedTo != null || assignedRosterTechId != null)
        val localRosterTechId = assignedRosterTechId
        vm.createJobWithCustomer(
            jobData = mapOf(
                "type"                 to type,
                "address"              to address.ifBlank { null },
                "city"                 to city.ifBlank { null },
                "state"                to stateCode.ifBlank { null },
                "zip"                  to zip.ifBlank { null },
                "notes"                    to notes.ifBlank { null },
                "scheduled_local"          to scheduled,
                "scheduled_end_local"      to scheduledEnd,
                "lat"                      to lat,
                "lng"                      to lng,
                "assigned_to"              to assignedTo,
                "assigned_roster_tech_id"  to assignedRosterTechId,
                "auto_dispatch"            to (assignCat == "auto"),   // David's 84: Save starts the offers
                "from_paste"               to fromPaste,
                "source_type"          to sourceType,
                "job_source_id"        to jobSourceId,
                "ad_channel_id"        to adChannelId,
                "customer_id"          to resolvedCustomerId,
                "linked_job_id"        to linkedJobId,
                "notify_sms"           to if (isNonSelf) notifySms else false,
                "notify_email"         to if (isNonSelf) notifyEmail else false,
                "notify_push"          to if (isNonSelf) notifyPush else false,
                "skip_duplicate_check" to true
            ) + (if (custMode == "company" && serviceLocId.isNotBlank()) mapOf("service_location_id" to serviceLocId) else emptyMap()),
            customerData = if (resolvedCustomerId == null && custName.isNotBlank()) mapOf(
                "first_name" to (if (custMode == "company") custName.trim() else (nameParts.getOrNull(0) ?: "")),
                "last_name"  to (if (custMode == "company") "" else (nameParts.getOrNull(1) ?: "")),
                "phone"      to custPhone.ifBlank { null },
                // P2.35: a pasted 2nd phone lands in the dedicated phone2 column so it
                // shows in the job's phone section (not notes); 3rd+ go to contacts below.
                "phone2"     to extraCustPhones.firstOrNull()?.takeIf { it.isNotBlank() },
                "email"      to custEmail.ifBlank { null },
                "address"    to address.ifBlank { null },
                "city"       to city.ifBlank { null },
                "state"      to stateCode.ifBlank { null },
                "zip"        to zip.ifBlank { null }
            ) + (if (custMode == "company") mapOf("type" to "commercial",
                "contact_name" to contactName.trim().ifBlank { null }, "tax_id" to taxId.trim().ifBlank { null }) else emptyMap())
            else null,
            // New customer: #2 went to phone2, so only #3+ become customer_contacts.
            // Existing customer (no customerData): keep all extras as contacts.
            extraPhones = if (resolvedCustomerId == null && custName.isNotBlank()) extraCustPhones.drop(1) else extraCustPhones.toList(),
            extraEmails = extraCustEmails.toList()
        ) { newJobId ->
            if (sendToTech) notifyAssignedTech(newJobId)
            onSaved()
        }
    }

    // ── Save entry point — checks for duplicate first if needed ───────────
    fun doSave(sendToTech: Boolean = false) {
        // David 2026-12-22: the arrival window ends after it starts.
        if (schedTime.isNotBlank() && schedEndTime.isNotBlank() && (com.ultimatepro.ui.common.quarterMinutes(schedEndTime) ?: 0) <= (com.ultimatepro.ui.common.quarterMinutes(schedTime) ?: 0)) {
            android.widget.Toast.makeText(schedCtx, "The arrival window end must be after the start time.", android.widget.Toast.LENGTH_LONG).show(); return
        }
        // Edit mode has a fixed customer — skip the create-only duplicate flow.
        if (isEdit) { doSaveNow(sendToTechArg = sendToTech); return }
        // If duplicate sheet is already showing, re-show it instead of saving
        if (state.duplicateCustomer != null) { showDuplicateSheet = true; return }
        // Already have a customer ID (from paste ticket or prior sheet selection) → save
        if (customerId != null) { doSaveNow(sendToTechArg = sendToTech); return }
        // Manual entry with phone → check for duplicate first
        if (custPhone.isNotBlank()) {
            autoSavePending = true
            pendingSendToTech = sendToTech
            vm.checkDuplicateByPhone(custPhone)
            return
        }
        // No phone, no existing customer → just save (new customer with name only)
        doSaveNow(sendToTechArg = sendToTech)
    }

    // ── When phone-check returns no duplicate, proceed with auto-save ─────
    LaunchedEffect(state.duplicateCheckDone) {
        if (state.duplicateCheckDone && autoSavePending) {
            autoSavePending = false
            vm.resetDuplicateCheck()
            if (state.duplicateCustomer == null) {
                doSaveNow()   // no duplicate → proceed
            }
            // if duplicateCustomer != null, the other LaunchedEffect shows the sheet
        }
    }

    // ══════════════════════════════════════════════════════════════════════
    Scaffold(topBar = {
        Column {
        TopAppBar(
            title = { Text(if (isEdit) "Edit Job" else "New Job", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, null) } },
            actions = {
                if (!isEdit) {
                    if (state.isParsing) {
                        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = AppColors.Blue)
                        }
                    } else {
                        // Voice to job: mic next to Paste Ticket; the words go through the same parse.
                        if (canSpeak) AppButton(onClick = { showVoiceJob = true }, label = "", leadingIcon = Icons.Default.Mic)
                        AppButton(onClick = { clipboard.getText()?.text?.takeIf { it.isNotBlank() }?.let { vm.parseTicket(it) } }, label = "Paste Ticket", leadingIcon = Icons.Default.ContentPaste)
                    }
                }
                AppButton(onClick = { doSave() }, enabled = !state.isParsing, label = "Save")
            }
        )
        ShineHairline()
        }
    }) { padding ->
        // KEY FIX: imePadding() before verticalScroll so keyboard shifts content up
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {

            // ── Paste Ticket banners ───────────────────────────────────────
            AnimatedVisibility(visible = state.parsedSuccess) {
                Card(colors = CardDefaults.cardColors(containerColor = AppColors.Green.copy(.12f)), shape = RoundedCornerShape(10.dp)) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CheckCircle, null, tint = AppColors.Green, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("Ticket parsed!", fontWeight = FontWeight.SemiBold, color = AppColors.Green)
                            if (ticketNum.isNotBlank()) Text("Ticket #$ticketNum", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (!isEdit && customerId != null && custName.isNotBlank()) {
                Card(colors = CardDefaults.cardColors(containerColor = AppColors.Blue.copy(.12f)), shape = RoundedCornerShape(10.dp)) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Person, null, tint = AppColors.Blue, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Existing customer found — $custName", fontWeight = FontWeight.SemiBold, color = AppColors.Blue)
                    }
                }
            }
            if (customerId == null && custName.isNotBlank() && state.parsedTicket != null) {
                Card(colors = CardDefaults.cardColors(containerColor = AppColors.Purple.copy(.12f)), shape = RoundedCornerShape(10.dp)) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.PersonAdd, null, tint = AppColors.Purple, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("New customer will be created — $custName", fontWeight = FontWeight.SemiBold, color = AppColors.Purple)
                    }
                }
            }

            // ── SOURCE (Option B: hidden for non-full job creators; admin sets it later) ──
            if ((state.jobsPermission ?: "full") == "full") {
            SectionLabel("SOURCE")
            ExposedDropdownMenuBox(expanded = sourceDropOpen, onExpandedChange = { sourceDropOpen = it }) {
                OutlinedTextField(
                    value = selectedSourceName,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Job Source") },
                    leadingIcon = { Icon(Icons.Default.Campaign, null) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = sourceDropOpen) },
                    modifier = Modifier.fillMaxWidth().menuAnchor(),
                    shape = RoundedCornerShape(12.dp)
                )
                ExposedDropdownMenu(expanded = sourceDropOpen, onDismissRequest = { sourceDropOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("My Company", fontWeight = FontWeight.SemiBold) },
                        onClick = {
                            selectedSourceKey = "my_company"; selectedSourceName = "My Company"
                            sourceType = "own_company"; jobSourceId = null; adChannelId = null
                            sourceDropOpen = false
                        },
                        leadingIcon = { Icon(Icons.Default.Business, null) }
                    )
                    if (contacts.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text("CONTACTS", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                            onClick = {}, enabled = false
                        )
                        contacts.filter { it.isActive }.forEach { c ->
                            DropdownMenuItem(
                                text = { Text(c.name) },
                                onClick = {
                                    selectedSourceKey = "contact_${c.id}"; selectedSourceName = c.name
                                    sourceType = "external_contact"; jobSourceId = c.id; adChannelId = null
                                    sourceDropOpen = false
                                },
                                leadingIcon = { Icon(Icons.Default.Person, null) }
                            )
                        }
                    }
                    if (channels.isNotEmpty()) {
                        DropdownMenuItem(
                            text = { Text("AD CHANNELS", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                            onClick = {}, enabled = false
                        )
                        channels.filter { it.isActive }.forEach { ch ->
                            DropdownMenuItem(
                                text = { Text(ch.name) },
                                onClick = {
                                    selectedSourceKey = "channel_${ch.id}"; selectedSourceName = ch.name
                                    sourceType = "own_company"; adChannelId = ch.id; jobSourceId = null
                                    sourceDropOpen = false
                                },
                                leadingIcon = { Icon(Icons.Default.Tv, null) }
                            )
                        }
                    }
                }
            }
            }

            // ── JOB TYPE ──────────────────────────────────────────────────
            SectionLabel("JOB TYPE")
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(types) { (k, label) -> FilterChip(selected = type == k, onClick = { type = k }, label = { Text(label) }) }
            }

            // ── ASSIGN TECHNICIAN ─────────────────────────────────────────
            SectionLabel("ASSIGN TECHNICIAN")
            val assignmentLabel = when {
                assignCat == "self" -> "Self — ${state.currentUser?.fullName ?: "Me"}"
                assignCat == "auto" -> "Auto dispatch"
                assignedRosterTechId != null -> state.rosterTechs.find { it.id == assignedRosterTechId }?.name ?: "Roster Tech"
                assignedTo != null -> state.techs.find { it.id == assignedTo }?.fullName ?: "Team Member"
                else -> "Unassigned — tap to assign"
            }
            // David 2026-12-17: picking the tech is the "Can assign techs" switch (server enforced).
            val canAssign = com.ultimatepro.domain.model.canDo(state.perms, "assign_techs")
            OutlinedButton(
                onClick = { showAssignDialog = true },
                enabled = canAssign,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Person, "Change assignment", Modifier.size(16.dp))  // P2.1b: test anchor (distinct from the "ASSIGN TECHNICIAN" label)
                Spacer(Modifier.width(8.dp))
                Text(assignmentLabel, modifier = Modifier.weight(1f))
                Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp))
            }

            // ── NOTIFICATION METHOD (visible when non-self tech assigned) ──
            val isNonSelf = assignCat != "self" && (assignedTo != null || assignedRosterTechId != null)
            if (isNonSelf && !isEdit) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "SEND VIA",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    modifier = Modifier.padding(start = 4.dp)
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppSwitch(checked = notifySms, onCheckedChange = { notifySms = it })
                        Spacer(Modifier.width(4.dp))
                        Text("SMS", fontSize = 14.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppSwitch(checked = notifyEmail, onCheckedChange = { notifyEmail = it })
                        Spacer(Modifier.width(4.dp))
                        Text("Email", fontSize = 14.sp)
                    }
                    if (assignCat == "team") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AppSwitch(checked = notifyPush, onCheckedChange = { notifyPush = it })
                            Spacer(Modifier.width(4.dp))
                            Text("Push", fontSize = 14.sp)
                        }
                    }
                }
            }

            // ── CUSTOMER ──────────────────────────────────────────────────
            SectionLabel("CUSTOMER")
            if (isEdit) {
                // Edit mode: the job's customer is fixed — show it read-only (the update
                // path does not change the customer link, matching web edit).
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), shape = RoundedCornerShape(12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Person, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(custName.ifBlank { "Customer" }, fontWeight = FontWeight.SemiBold)
                            if (custPhone.isNotBlank()) Text(custPhone, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                val eid = customerId
                if (custMode == "company" && eid != null)
                    com.ultimatepro.ui.customers.ServiceLocationPicker(eid, serviceLocId, onPick = { pickLocation(it) }, vm = locVm)
            } else {
            com.ultimatepro.ui.customers.CustomerModePicker(custMode) { m ->
                if (m != custMode) {
                    custMode = m
                    // a picked customer of the other kind no longer fits: start the customer part over
                    if (customerId != null) clearCompany()
                    locVm.clearResults()
                }
            }
            if (custMode == "company") {
                val cid = customerId
                if (cid != null) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), shape = RoundedCornerShape(12.dp)) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Business, null, tint = AppColors.Blue, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(custName.ifBlank { "Company" }, fontWeight = FontWeight.SemiBold)
                                val sub = listOf(contactName, custPhone).filter { it.isNotBlank() }.joinToString(" · ")
                                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { clearCompany() }, modifier = Modifier.size(44.dp)) { Icon(Icons.Default.Close, "Clear") }
                        }
                    }
                    com.ultimatepro.ui.customers.LateBalanceWarning(customerId)
                    com.ultimatepro.ui.customers.ServiceLocationPicker(cid, serviceLocId, onPick = { pickLocation(it) }, vm = locVm)
                } else {
                    com.ultimatepro.ui.customers.CompanySearchField(custName, { custName = it }, onPick = { pickCompany(it) }, vm = locVm)
                    OutlinedTextField(contactName, { contactName = it }, label = { Text("Contact person") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
                    OutlinedTextField(custPhone, { custPhone = it }, label = { Text("Phone") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                    OutlinedTextField(custEmail, { custEmail = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    OutlinedTextField(taxId, { taxId = it }, label = { Text("Tax ID") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
                    Text("The address below becomes the company's HQ / billing address.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
            if (customerId != null) {
                OutlinedTextField(custName, { custName = it; customerId = null }, label = { Text("Customer Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), trailingIcon = { Icon(Icons.Default.CheckCircle, null, tint = AppColors.Green) })
            } else {
                OutlinedTextField(custName, { custName = it }, label = { Text("Customer Name") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
            }
            com.ultimatepro.ui.customers.LateBalanceWarning(customerId)   // David's 110
            OutlinedTextField(custPhone, { custPhone = it }, label = { Text("Phone") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
            extraCustPhones.forEachIndexed { idx, ph ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(ph, { extraCustPhones[idx] = it }, label = { Text("Phone ${idx + 2}") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                    IconButton(onClick = { extraCustPhones.removeAt(idx) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
            AppButton(onClick = { extraCustPhones.add("") }, label = "+ Add phone number", ghost = true)
            OutlinedTextField(custEmail, { custEmail = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            extraCustEmails.forEachIndexed { idx, em ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(em, { extraCustEmails[idx] = it }, label = { Text("Email ${idx + 2}") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                    IconButton(onClick = { extraCustEmails.removeAt(idx) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
            AppButton(onClick = { extraCustEmails.add("") }, label = "+ Add email", ghost = true)
            } // end else — Private mode inputs
            } // end else — create-mode editable customer inputs

            // ── ADDRESS ───────────────────────────────────────────────────
            SectionLabel("ADDRESS")
            PlacesAddressField(
                value = address,
                // David's 112: an address typed by hand is not the picked site any more
                onValueChange = { address = it; serviceLocId = ""; lat = null; lng = null },
                onPlaceSelected = { street, c, s, z, la, ln -> address = street; city = c; stateCode = s; zip = z; lat = la; lng = ln; serviceLocId = "" },
                modifier = Modifier.fillMaxWidth()
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(city, { city = it; serviceLocId = ""; lat = null; lng = null }, label = { Text("City") }, singleLine = true, modifier = Modifier.weight(2f), shape = RoundedCornerShape(12.dp))
                OutlinedTextField(stateCode, { stateCode = it; serviceLocId = ""; lat = null; lng = null }, label = { Text("State") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp))
                OutlinedTextField(zip, { zip = it; serviceLocId = ""; lat = null; lng = null }, label = { Text("ZIP") }, singleLine = true, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }

            // ── JOB NOTES ─────────────────────────────────────────────────
            SectionLabel("JOB NOTES")
            // David's 80: speak a note; the words go on top of what is already there.
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes for technician") }, minLines = 3, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp))
                com.ultimatepro.ui.common.MicButton(onText = { spoken -> notes = com.ultimatepro.ui.common.addOnTop(notes, spoken) })
            }

            // ── SCHEDULE ──────────────────────────────────────────────────
            SectionLabel("SCHEDULE")
            OutlinedTextField(
                value = if (schedDate.isNotBlank()) formatDisplayDate(schedDate) else "",
                onValueChange = {},
                label = { Text("Scheduled Date") },
                placeholder = { Text("Tap to select date") },
                readOnly = true,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().clickable { showDatePicker = true },
                shape = RoundedCornerShape(12.dp),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (schedDate.isNotBlank()) {
                            IconButton(onClick = { schedDate = "" }, modifier = Modifier.size(20.dp)) {
                                Icon(Icons.Default.Clear, null, modifier = Modifier.size(16.dp))
                            }
                        }
                        Icon(Icons.Default.CalendarMonth, null)
                    }
                },
                enabled = false,
                colors = OutlinedTextFieldDefaults.colors(
                    disabledTextColor        = MaterialTheme.colorScheme.onSurface,
                    disabledBorderColor      = MaterialTheme.colorScheme.outline,
                    disabledLabelColor       = MaterialTheme.colorScheme.onSurfaceVariant,
                    disabledLeadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    disabledTrailingIconColor= MaterialTheme.colorScheme.onSurfaceVariant,
                    disabledPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
            OutlinedTextField(
                value = if (schedTime.isNotBlank()) formatDisplayTime(schedTime) else "",
                onValueChange = {},
                label = { Text("Scheduled Time") },
                placeholder = { Text("Tap to select time") },
                readOnly = true,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().clickable { showTimePicker = true },
                shape = RoundedCornerShape(12.dp),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (schedTime.isNotBlank()) {
                            IconButton(onClick = { schedTime = "" }, modifier = Modifier.size(20.dp)) {
                                Icon(Icons.Default.Clear, null, modifier = Modifier.size(16.dp))
                            }
                        }
                        Icon(Icons.Default.Schedule, null)
                    }
                },
                enabled = false,
                colors = OutlinedTextFieldDefaults.colors(
                    disabledTextColor        = MaterialTheme.colorScheme.onSurface,
                    disabledBorderColor      = MaterialTheme.colorScheme.outline,
                    disabledLabelColor       = MaterialTheme.colorScheme.onSurfaceVariant,
                    disabledTrailingIconColor= MaterialTheme.colorScheme.onSurfaceVariant,
                    disabledPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
            // P2.19: optional arrival-window "to" time (enabled once a start time is set)
            OutlinedTextField(
                value = if (schedEndTime.isNotBlank()) formatDisplayTime(schedEndTime) else "",
                onValueChange = {},
                label = { Text("Arrival Window End (optional)") },
                placeholder = { Text(if (schedTime.isBlank()) "Set a time first" else "Tap to select end time") },
                readOnly = true,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().clickable(enabled = schedTime.isNotBlank()) { showEndTimePicker = true },
                shape = RoundedCornerShape(12.dp),
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (schedEndTime.isNotBlank()) {
                            IconButton(onClick = { schedEndTime = "" }, modifier = Modifier.size(20.dp)) {
                                Icon(Icons.Default.Clear, null, modifier = Modifier.size(16.dp))
                            }
                        }
                        Icon(Icons.Default.Schedule, null)
                    }
                },
                enabled = false,
                colors = OutlinedTextFieldDefaults.colors(
                    disabledTextColor        = MaterialTheme.colorScheme.onSurface,
                    disabledBorderColor      = MaterialTheme.colorScheme.outline,
                    disabledLabelColor       = MaterialTheme.colorScheme.onSurfaceVariant,
                    disabledTrailingIconColor= MaterialTheme.colorScheme.onSurfaceVariant,
                    disabledPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
            if (schedDate.isNotBlank() || schedTime.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Event, null, tint = AppColors.Blue, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    val display = buildString {
                        if (schedDate.isNotBlank()) append(formatDisplayDate(schedDate))
                        if (schedTime.isNotBlank()) {
                            if (isNotBlank()) append(" at "); append(formatDisplayTime(schedTime))
                            if (schedEndTime.isNotBlank()) append(" – ${formatDisplayTime(schedEndTime)}")  // P2.19 window
                        }
                    }
                    Text(display, style = MaterialTheme.typography.bodySmall, color = AppColors.Blue, fontWeight = FontWeight.Medium)
                }
            }

            // ── Error ─────────────────────────────────────────────────────
            state.error?.let {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), shape = RoundedCornerShape(8.dp)) {
                    Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                }
            }

            // ── Action Buttons ────────────────────────────────────────────
            if (isEdit) {
                AppButton(
                    onClick = { doSave() },
                    label = "Save Changes",
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    enabled = !state.isParsing
                )
            } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppButton(
                    onClick = { doSave() },
                    label = "Save Job",
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                    enabled = !state.isParsing
                )
                if (isNonSelf) {
                    AppButton(
                        onClick = { doSave(sendToTech = true) },
                        label = "Save & Send",
                        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                        enabled = !state.isParsing
                    )
                }
            }
            }
            Spacer(Modifier.height(40.dp))
        }
    }

    // ── Date Picker Dialog ─────────────────────────────────────────────────
    if (showDatePicker) {
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                AppButton(onClick = {
                    datePickerState.selectedDateMillis?.let { millis ->
                        val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC"))
                        cal.timeInMillis = millis
                        schedDate = "%04d-%02d-%02d".format(
                            cal.get(java.util.Calendar.YEAR),
                            cal.get(java.util.Calendar.MONTH) + 1,
                            cal.get(java.util.Calendar.DAY_OF_MONTH)
                        )
                    }
                    showDatePicker = false
                }, label = "OK")
            },
            dismissButton = { AppButton(onClick = { showDatePicker = false }, label = "Cancel") }
        ) {
            MondayDatePicker(state = datePickerState)
        }
    }

    // ── Time pickers: 15-minute steps (David 2026-12-22) ───────────────────
    if (showTimePicker) {
        com.ultimatepro.ui.common.QuarterTimeDialog(
            title = "Select Time", selected = schedTime,
            onDismiss = { showTimePicker = false },
            onPick = { t -> schedTime = t; showTimePicker = false },
        )
    }

    // P2.19: arrival-window "to" time
    if (showEndTimePicker) {
        com.ultimatepro.ui.common.QuarterTimeDialog(
            title = "Arrival Window End", selected = schedEndTime, noneLabel = "No end time",
            scrollTo = com.ultimatepro.ui.common.QUARTER_TIMES.firstOrNull { (com.ultimatepro.ui.common.quarterMinutes(it) ?: 0) >= (com.ultimatepro.ui.common.quarterMinutes(schedTime) ?: 480) + 120 } ?: "10:00",
            onDismiss = { showEndTimePicker = false },
            onPick = { t -> schedEndTime = t; showEndTimePicker = false },
        )
    }

    // ── Duplicate Customer Sheet ───────────────────────────────────────────
    if (showDuplicateSheet && state.duplicateCustomer != null) {
        val dupInfo = state.duplicateCustomer!!
        DuplicateCustomerSheet(
            info = dupInfo,
            onReturningCustomer = {
                showDuplicateSheet = false
                customerId = dupInfo.customerId  // keep UI state in sync
                notes = if (notes.isBlank()) "⭐ RETURNING CUSTOMER" else "⭐ RETURNING CUSTOMER\n\n$notes"
                vm.clearDuplicateCustomer()
                doSaveNow(forceCustomerId = dupInfo.customerId)  // pass explicitly — never rely on state timing
            },
            onGoBack = { jobId ->
                showDuplicateSheet = false
                customerId  = dupInfo.customerId
                linkedJobId = jobId
                notes = if (notes.isBlank()) "🔄 GO-BACK (WARRANTY)" else "🔄 GO-BACK (WARRANTY)\n\n$notes"
                vm.clearDuplicateCustomer()
                doSaveNow(forceCustomerId = dupInfo.customerId)
            },
            onFollowUp = { jobId ->
                showDuplicateSheet = false
                customerId  = dupInfo.customerId
                linkedJobId = jobId
                notes = if (notes.isBlank()) "📋 FOLLOW-UP" else "📋 FOLLOW-UP\n\n$notes"
                vm.clearDuplicateCustomer()
                doSaveNow(forceCustomerId = dupInfo.customerId)
            },
            onCreateNew = {
                // P2.21: explicit "Create New" — make a brand-new customer from the PARSED
                // name/phone (not the matched duplicate) and save the job immediately, mirroring
                // web's primary modal action. Keeps the parsed fields (unlike Cancel).
                showDuplicateSheet = false
                customerId = null
                vm.clearDuplicateCustomer()
                doSaveNow(forceNewCustomer = true)
            },
            onCancel = {
                pendingSendToTech = false
                showDuplicateSheet = false
                vm.clearDuplicateCustomer()
                notes = ""; address = ""; city = ""; stateCode = ""; zip = ""
                custName = ""; custPhone = ""; custEmail = ""; customerId = null
                ticketNum = ""; schedDate = ""; schedTime = ""
                sourceType = null; jobSourceId = null; adChannelId = null
                extraCustPhones.clear(); extraCustEmails.clear()
                linkedJobId = null
            },
            onDismiss = { showDuplicateSheet = false; vm.clearError() }  // swipe away — don't clear fields
        )
    }

    // ── Assign Technician Dialog ──────────────────────────────────────────────
    if (showAssignDialog) {
        var dialogCat by remember { mutableStateOf(assignCat) }
        AlertDialog(
            onDismissRequest = { showAssignDialog = false },
            title = { Text("Assign Technician", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("self" to "Self", "team" to "Team", "roster" to "Roster", "partner" to "Partner", "auto" to "Auto").forEach { (cat, label) ->
                            FilterChip(selected = dialogCat == cat, onClick = { dialogCat = cat },
                                label = { Text(label, fontSize = 11.sp) }, modifier = Modifier.weight(1f))
                        }
                    }
                    when (dialogCat) {
                        "auto" -> {
                            ListItem(
                                headlineContent = { Text("Auto dispatch") },
                                supportingContent = { Text("Save offers this job to the people on your Ailot Auto dispatch list, in its order. You can watch it on the job.") },
                                leadingContent = { Icon(Icons.Default.FlashOn, null, tint = AppColors.Blue) },
                                trailingContent = { if (assignCat == "auto") Icon(Icons.Default.Check, null, tint = AppColors.Green) },
                                modifier = Modifier.clickable { assignCat = "auto"; assignedTo = null; assignedRosterTechId = null; showAssignDialog = false }
                            )
                        }
                        "self" -> {
                            ListItem(
                                headlineContent = { Text(state.currentUser?.fullName ?: "Me") },
                                supportingContent = { Text("Assign to yourself") },
                                leadingContent = { Icon(Icons.Default.Person, null, tint = AppColors.Blue) },
                                trailingContent = { if (assignCat == "self") Icon(Icons.Default.Check, null, tint = AppColors.Green) },
                                modifier = Modifier.clickable {
                                    assignCat = "self"; assignedTo = state.currentUser?.id
                                    assignedRosterTechId = null; showAssignDialog = false
                                }
                            )
                        }
                        "team" -> {
                            if (state.techs.isEmpty()) {
                                Text("No team members found.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                ListItem(
                                    headlineContent = { Text("Unassigned", color = MaterialTheme.colorScheme.onSurfaceVariant) },
                                    leadingContent = { Icon(Icons.Default.PersonOutline, null) },
                                    modifier = Modifier.clickable { assignCat = "team"; assignedTo = null; assignedRosterTechId = null; showAssignDialog = false }
                                )
                                state.techs.forEach { tech ->
                                    val techColor = try { Color(android.graphics.Color.parseColor(tech.color ?: "#1565C0")) } catch (e: Exception) { AppColors.Blue }
                                    ListItem(
                                        headlineContent = { Text(tech.fullName) },
                                        leadingContent = { AvatarCircle(tech.initials, techColor, 28.dp) },
                                        trailingContent = { if (assignedTo == tech.id && assignCat == "team") Icon(Icons.Default.Check, null, tint = AppColors.Green) },
                                        modifier = Modifier.clickable { assignCat = "team"; assignedTo = tech.id; assignedRosterTechId = null; notifyPush = true; notifySms = false; notifyEmail = false; showAssignDialog = false }
                                    )
                                }
                            }
                        }
                        "roster" -> {
                            if (state.rosterTechs.isEmpty()) {
                                Text("No roster technicians found.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                state.rosterTechs.forEach { rt ->
                                    ListItem(
                                        headlineContent = { Text(rt.name) },
                                        leadingContent = { Icon(Icons.Default.Engineering, null, tint = AppColors.Blue) },
                                        trailingContent = { if (assignedRosterTechId == rt.id) Icon(Icons.Default.Check, null, tint = AppColors.Green) },
                                        modifier = Modifier.clickable { assignCat = "roster"; assignedRosterTechId = rt.id; assignedTo = null; notifySms = true; notifyEmail = false; notifyPush = false; showAssignDialog = false }
                                    )
                                }
                            }
                        }
                        "partner" -> {
                            Text(
                                "Save the job first, then use 'Send To' from the job detail to assign to a partner company.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            confirmButton = {
                AppButton(onClick = { showAssignDialog = false }, label = "Done")
            }
        )
    }
}

// ── Duplicate Customer Sheet ───────────────────────────────────────────────
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuplicateCustomerSheet(
    info: DuplicateCustomerInfo,
    onReturningCustomer: () -> Unit,
    onGoBack: (linkedJobId: String?) -> Unit,
    onFollowUp: (linkedJobId: String?) -> Unit,
    onCreateNew: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit = onCreateNew  // swipe-to-dismiss → create new from parsed fields (keeps fields; P2.1l/P2.21)
) {
    var step by remember { mutableStateOf<String?>(null) } // null=choose, "go_back", "follow_up"
    var selectedJobId by remember { mutableStateOf<String?>(null) }
    val lastJob = info.recentJobs.firstOrNull()

    ModalBottomSheet(onDismissRequest = onDismiss) {
        SheetHandle()
        if (step == null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(top = 4.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // ── Header ──────────────────────────────────────────────────
                Text("Returning Customer Found", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Person, null, tint = AppColors.Blue, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(info.customerName, fontWeight = FontWeight.SemiBold, color = AppColors.Blue)
                }
                info.phone?.let {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Phone, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                info.address?.let {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.LocationOn, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                // Last job summary
                lastJob?.let { j ->
                    Spacer(Modifier.height(4.dp))
                    val sc = AppColors.jobStatus(j.status)
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        shape  = RoundedCornerShape(8.dp)
                    ) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.History, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Column(Modifier.weight(1f)) {
                                Text("Last job: ${j.jobNumber}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(j.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            }
                            StatusBadge(com.ultimatepro.domain.model.jobStatusText(j.status), sc, small = true)
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))

                // ── Option 1: Returning Customer ────────────────────────────
                AppButton(
                    onClick = onReturningCustomer,
                    label = "Returning Customer",
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Use existing record, book a new job", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))

                // ── Option 2: Go-Back / Warranty ────────────────────────────
                AppButton(
                    onClick = { if (info.recentJobs.isEmpty()) onGoBack(null) else step = "go_back" },
                    label = "Go-Back / Warranty",
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Issue with a previous job, link to original", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))

                // ── Option 3: Follow-Up ─────────────────────────────────────
                AppButton(
                    onClick = { if (info.recentJobs.isEmpty()) onFollowUp(null) else step = "follow_up" },
                    label = "Follow-Up",
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Continuation of a previous visit, link to original", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))

                // ── Option 4: Create New (P2.21) — brand-new customer from parsed fields ──
                AppButton(
                    onClick = onCreateNew,
                    label = "Create New Customer",
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Not the same person — create a separate customer from the entered name/phone", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))

                // ── Option 5: Cancel ────────────────────────────────────────
                AppButton(
                    onClick = onCancel,
                    label = "Cancel — Clear All Fields",
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Dismiss and start over", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
            }
        } else {
            // ── Step 2: Link to a previous job ──────────────────────────────
            val isGoBack  = step == "go_back"
            val onConfirm: (String?) -> Unit = if (isGoBack) onGoBack else onFollowUp
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(top = 4.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Link to Previous Job?", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    "Select the job this ${if (isGoBack) "go-back" else "follow-up"} is for, or skip:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                info.recentJobs.forEach { job ->
                    val isSelected = selectedJobId == job.id
                    val sc = AppColors.jobStatus(job.status)
                    Card(
                        onClick = { selectedJobId = if (isSelected) null else job.id },
                        modifier = Modifier.fillMaxWidth().then(
                            if (isSelected) Modifier.border(2.dp, AppColors.Blue, RoundedCornerShape(12.dp)) else Modifier
                        ),
                        shape  = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isSelected) AppColors.Blue.copy(alpha = 0.1f)
                                             else MaterialTheme.colorScheme.surface
                        )
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(job.jobNumber, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(job.title, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.height(2.dp))
                                StatusBadge(com.ultimatepro.domain.model.jobStatusText(job.status), sc, small = true)
                            }
                            if (isSelected) Icon(Icons.Default.Check, null, tint = AppColors.Blue)
                        }
                    }
                }
                AppButton(
                    onClick = { onConfirm(selectedJobId) },
                    label = if (selectedJobId != null) "Link & Save" else "Skip — Save Without Link",
                    modifier = Modifier.fillMaxWidth()
                )
                AppButton(onClick = { step = null; selectedJobId = null }, modifier = Modifier.fillMaxWidth(), label = "Back")
            }
        }
    }
}

// ── Helpers ────────────────────────────────────────────────────────────────
private fun formatDisplayDate(isoDate: String): String {
    return try {
        val p = isoDate.split("-")
        val months = listOf("Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec")
        "${months[p[1].toInt() - 1]} ${p[2].toInt()}, ${p[0]}"
    } catch (e: Exception) { isoDate }
}

private fun formatDisplayTime(hhmm: String): String {
    return try {
        val p   = hhmm.split(":")
        val h   = p[0].toInt()
        val m   = p[1].toInt()
        val amPm = if (h < 12) "AM" else "PM"
        val h12  = when { h == 0 -> 12; h > 12 -> h - 12; else -> h }
        "$h12:${"%02d".format(m)} $amPm"
    } catch (e: Exception) { hhmm }
}

private fun formatQty(qty: Double): String =
    if (qty == qty.toLong().toDouble()) qty.toLong().toString() else "%.2f".format(qty)

// ── Places Address Autocomplete Field ─────────────────────────────────────────
@Composable
fun PlacesAddressField(
    value:            String,
    onValueChange:    (String) -> Unit,
    onPlaceSelected:  (street: String, city: String, state: String, zip: String, lat: Double?, lng: Double?) -> Unit,
    modifier:         Modifier = Modifier
) {
    val context      = LocalContext.current
    val placesClient = remember { Places.createClient(context) }
    var predictions  by remember { mutableStateOf<List<AutocompletePrediction>>(emptyList()) }
    var showSuggestions by remember { mutableStateOf(false) }
    // P2.18: skip the debounced query for one change after a programmatic set (select/clear)
    // so choosing a suggestion doesn't immediately reopen the dropdown.
    var suppressQuery by remember { mutableStateOf(false) }
    // Suggestions only while the person is typing in this box (same as web). A Paste Ticket or
    // Speak Job fill sets the street without focus, so no list opens over the form where a stray
    // tap would pick a different address (seen in the voice-to-job test: Norfolk became Richmond).
    var focused by remember { mutableStateOf(false) }
    var fieldSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current

    // P2.18: DEBOUNCE (~300ms). The old code called Places on every keystroke AND surfaced
    // suggestions in a focus-stealing DropdownMenu, so the IME (keyboard) was dismissed per
    // letter. Now a single debounced request runs after typing settles; suggestions render in
    // a non-focus-stealing Popup (below) so the keyboard stays up continuously.
    LaunchedEffect(value) {
        if (suppressQuery) { suppressQuery = false; return@LaunchedEffect }
        if (!focused) { predictions = emptyList(); showSuggestions = false; return@LaunchedEffect }
        if (value.trim().length < 3) { predictions = emptyList(); showSuggestions = false; return@LaunchedEffect }
        delay(300)
        val req = FindAutocompletePredictionsRequest.builder().setQuery(value).build()
        placesClient.findAutocompletePredictions(req)
            .addOnSuccessListener { resp ->
                predictions = resp.autocompletePredictions
                showSuggestions = predictions.isNotEmpty()
            }
            .addOnFailureListener { showSuggestions = false }
    }

    val selectPrediction: (AutocompletePrediction) -> Unit = { prediction ->
        showSuggestions = false
        val placeFields = listOf(Place.Field.ADDRESS_COMPONENTS, Place.Field.ADDRESS, Place.Field.LAT_LNG)
        placesClient.fetchPlace(FetchPlaceRequest.newInstance(prediction.placeId, placeFields))
            .addOnSuccessListener { resp ->
                var streetNum = ""; var route = ""; var city = ""; var state = ""; var zip = ""
                resp.place.addressComponents?.asList()?.forEach { comp ->
                    when {
                        "street_number" in comp.types -> streetNum = comp.name
                        "route"         in comp.types -> route     = comp.name
                        "locality"      in comp.types -> city      = comp.name
                        "administrative_area_level_1" in comp.types -> state = comp.shortName ?: comp.name
                        "postal_code"   in comp.types -> zip       = comp.name
                    }
                }
                val street = buildString {
                    if (streetNum.isNotBlank()) append(streetNum)
                    if (route.isNotBlank()) { if (isNotBlank()) append(" "); append(route) }
                }.ifBlank { resp.place.address ?: prediction.getFullText(null).toString() }
                suppressQuery = true
                onValueChange(street)
                onPlaceSelected(street, city, state, zip, resp.place.latLng?.latitude, resp.place.latLng?.longitude)
            }
            .addOnFailureListener {
                suppressQuery = true
                onValueChange(prediction.getFullText(null).toString())
            }
    }

    Box(modifier) {
        OutlinedTextField(
            value         = value,
            onValueChange = { onValueChange(it) },   // P2.18: no inline Places call — the debounced effect drives it
            label      = { Text("Street") },
            singleLine = true,
            modifier   = Modifier.fillMaxWidth().onGloballyPositioned { fieldSize = it.size }
                .onFocusChanged { focused = it.isFocused },
            shape      = RoundedCornerShape(12.dp),
            trailingIcon = {
                if (value.isNotBlank()) {
                    IconButton(
                        onClick   = { suppressQuery = true; onValueChange(""); predictions = emptyList(); showSuggestions = false },
                        modifier  = Modifier.size(36.dp)
                    ) { Icon(Icons.Default.Clear, null, modifier = Modifier.size(16.dp)) }
                }
            }
        )

        if (showSuggestions && predictions.isNotEmpty()) {
            // P2.18: focusable=false Popup anchored directly under the field → keyboard stays up.
            Popup(
                offset = IntOffset(0, fieldSize.height),
                properties = PopupProperties(focusable = false),
                onDismissRequest = { showSuggestions = false }
            ) {
                Surface(
                    modifier = Modifier.width(with(density) { fieldSize.width.toDp() }),
                    shape = RoundedCornerShape(12.dp),
                    tonalElevation = 3.dp,
                    shadowElevation = 6.dp,
                    color = MaterialTheme.colorScheme.surface
                ) {
                    Column {
                        predictions.take(5).forEach { prediction ->
                            Row(
                                Modifier.fillMaxWidth().clickable { selectPrediction(prediction) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Column {
                                    Text(prediction.getPrimaryText(null).toString(), fontWeight = FontWeight.Medium)
                                    Text(
                                        prediction.getSecondaryText(null).toString(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ─── Permissions build: roster tech offer status + job history (mirrors web components/JobOffer.jsx) ───

private fun offerWhen(iso: String?): String = try {
    if (iso.isNullOrBlank()) "" else java.time.OffsetDateTime.parse(iso)
        .atZoneSameInstant(java.time.ZoneId.systemDefault())
        .format(java.time.format.DateTimeFormatter.ofPattern("MMM d, h:mm a"))
} catch (e: Exception) { "" }

@Composable
private fun OfferLine(offer: JobOffer, link: JobLinkInfo?, canManage: Boolean, onResend: () -> Unit, onRevoke: () -> Unit, onRestore: () -> Unit = {}) {
    val name = offer.tech_name ?: "Technician"
    val (text, color) = when (offer.status) {
        "sent"      -> "Offer sent to $name, waiting" to MaterialTheme.colorScheme.onSurfaceVariant
        "accepted"  -> "✓ Accepted by $name" + (if (offer.auto_accepted) " (auto-accept)" else "") to AppColors.Green
        "rejected"  -> "Rejected by $name" to AppColors.Red
        "expired"   -> "No answer from $name, offer expired" to AppColors.Red
        "cancelled" -> "Offer to $name cancelled" to MaterialTheme.colorScheme.onSurfaceVariant
        "failed"    -> "✕ Could not reach $name: check the tech's phone or email, then send again" to AppColors.Red
        else        -> offer.status to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, color = color, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(offerWhen(offer.responded_at ?: offer.sent_at), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (offer.status == "accepted" && link?.active == true) {
            Text("Job link active" + (link.last_used_at?.let { ", last opened ${offerWhen(it)}" } ?: ", not opened yet"),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (offer.status == "accepted" && link != null && !link.active) {
            Text("Job link off: the tech's link does not open.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // David's 104: an on/off switch that stays on the screen (it used to be a button that disappeared).
        if (canManage && offer.status == "accepted" && link != null) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (link.active) "Job link on" else "Job link off", fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                com.ultimatepro.ui.common.AppSwitch(checked = link.active, onCheckedChange = { on -> if (on) onRestore() else onRevoke() })
            }
        }
        if (canManage) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                if (offer.status !in listOf("rejected", "expired", "cancelled"))
                    AppButton(onClick = onResend, label = if (offer.status == "sent") "Send offer again" else "Send job text again")
            }
            // The real tech link (/j/<token>), so the office can test or forward it. Never the office job page address.
            val url = link?.url
            if (offer.status == "accepted" && link?.active == true && !url.isNullOrBlank()) {
                val clipboard = LocalClipboardManager.current
                val ctx = LocalContext.current
                AppButton(onClick = {
                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(url))
                    android.widget.Toast.makeText(ctx, "Tech link copied", android.widget.Toast.LENGTH_SHORT).show()
                }, label = "Copy tech link", modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

private val EVENT_KIND = mapOf(
    "offer_sent" to "Offer sent", "offer_accepted" to "Accepted", "offer_rejected" to "Rejected", "offer_expired" to "Offer expired", "offer_failed" to "Offer not delivered",
    "link_action" to "Through job link", "link_revoked" to "Job link turned off", "link_restored" to "Job link turned on", "edit" to "Edited", "status" to "Status",
    "payment" to "Payment", "parts" to "Parts", "dispatch_started" to "Auto dispatch started", "dispatch_nobody" to "Nobody accepted",
)

private fun eventDesc(e: Map<String, Any?>): String {
    val kind = e["kind"]?.toString() ?: ""
    val detail = e["detail"] as? Map<*, *>
    return when {
        kind == "edit" && e["field"] != null -> "${e["field"].toString().replace('_', ' ')}: ${e["old_value"] ?: "empty"} → ${e["new_value"] ?: "empty"}"
        kind == "link_action" -> "${detail?.get("method") ?: ""} ${detail?.get("path") ?: ""}".trim()
        kind == "offer_accepted" && detail?.get("auto") == true -> "Auto-accept"
        detail?.get("channel") != null -> "by ${detail["channel"]}"
        detail?.get("via") != null -> "by ${detail["via"]}"
        else -> ""
    }
}

// David's 81d: edits close together (2 min) by the same person show as one entry.
private fun groupEvents(events: List<Map<String, Any?>>): List<Pair<Map<String, Any?>, List<Map<String, Any?>>>> {
    val out = mutableListOf<Pair<Map<String, Any?>, MutableList<Map<String, Any?>>>>()
    fun ms(e: Map<String, Any?>) = runCatching { java.time.OffsetDateTime.parse(e["created_at"].toString()).toInstant().toEpochMilli() }.getOrNull()
    for (e in events) {
        val last = out.lastOrNull()
        val a = last?.let { ms(it.first) }; val b = ms(e)
        if (last != null && e["kind"] == "edit" && last.first["kind"] == "edit" && last.first["actor"] == e["actor"] && a != null && b != null && kotlin.math.abs(a - b) < 120_000) {
            last.second.add(e); continue
        }
        out.add(e to mutableListOf())
    }
    return out
}

@Composable
private fun JobEventsCard(events: List<Map<String, Any?>>?) {
    var only by remember { mutableStateOf("all") }
    CRMCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Job history", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            listOf("all" to "All", "edits" to "Edits").forEach { (v, l) ->
                AppButton(onClick = { only = v }, label = (if (only == v) "✓ " else "") + l, labelColor = if (only == v) AppColors.Blue else Color(0xFF1D1C18), modifier = Modifier.padding(start = 4.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        val shown = groupEvents((events ?: emptyList()).filter { only == "all" || it["kind"] == "edit" })
        when {
            events == null -> CircularProgressIndicator(Modifier.size(20.dp))
            shown.isEmpty() -> Text("Nothing yet", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> shown.forEach { (e, more) ->
                val kind = e["kind"]?.toString() ?: ""
                val detail = e["detail"] as? Map<*, *>
                val desc = when {
                    kind == "edit" && e["field"] != null -> "${e["field"].toString().replace('_', ' ')}: ${e["old_value"] ?: "empty"} → ${e["new_value"] ?: "empty"}"
                    kind == "link_action" -> "${detail?.get("method") ?: ""} ${detail?.get("path") ?: ""}".trim()
                    kind == "offer_accepted" && detail?.get("auto") == true -> "Auto-accept"
                    detail?.get("channel") != null -> "by ${detail["channel"]}"
                    detail?.get("via") != null -> "by ${detail["via"]}"
                    else -> ""
                }
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row {
                        Text(EVENT_KIND[kind] ?: kind, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        Text(offerWhen(e["created_at"]?.toString()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(listOfNotNull(e["actor"]?.toString(), desc.ifBlank { null }).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    more.forEach { m -> Text(eventDesc(m), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}

private fun fmtPctNum(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else v.toString()

// Item 84 (David's 84): auto dispatch progress on the job, same text as web components/JobOffer.jsx.
@Composable
private fun DispatchLine(d: JobDispatch, canManage: Boolean, onStart: () -> Unit, onStop: () -> Unit) {
    val mins = d.seconds_left?.let { maxOf(1, (it + 59) / 60) }
    val who = d.offering_to.joinToString(", ")
    val text = when (d.status) {
        "running" -> if (d.mode == "everyone") "Offering to everyone at once ($who)" + (mins?.let { ", $it min left" } ?: "")
                     else "Offering to $who (${d.position} of ${d.total})" + (mins?.let { ", $it min left" } ?: "")
        "accepted" -> "✓ Auto dispatch: accepted by ${d.accepted_by ?: "someone"}"
        "nobody" -> "✕ Auto dispatch: nobody accepted. The job is unassigned."
        else -> "Auto dispatch stopped"
    }
    val color = when (d.status) { "accepted" -> AppColors.Green; "nobody" -> AppColors.Red; else -> MaterialTheme.colorScheme.onSurface }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))
        Text(text, color = color, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
        if (canManage) {
            if (d.status == "running") AppButton(onClick = onStop, label = "Stop auto dispatch", modifier = Modifier.padding(top = 6.dp))
            else if (d.status != "accepted") AppButton(onClick = onStart, label = "Run auto dispatch again", modifier = Modifier.padding(top = 6.dp))
        }
    }
}
