package com.ultimatepro.data.repository

import com.ultimatepro.util.asDouble
import com.ultimatepro.util.asInt

import com.google.gson.Gson
import com.ultimatepro.data.api.ApiService
import com.ultimatepro.data.local.TokenStore
import com.ultimatepro.data.session.SessionManager
import com.ultimatepro.domain.model.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Response
import javax.inject.Inject
import javax.inject.Singleton

// Sealed result - every API call returns one of these
sealed class Result<out T> {
    data class Success<T>(val data: T) : Result<T>()
    data class Error(val message: String, val code: Int = 0, val reason: String? = null,
        /** The whole answer, for the few callers that need more than the text. */
        val data: Map<*, *>? = null) : Result<Nothing>()
}

@Singleton
class CrmRepository @Inject constructor(
    private val api: ApiService,
    private val store: TokenStore,
    private val sessionManager: SessionManager
) {
    private val gson = Gson()
    private val refreshMutex = Mutex()

    // Central wrapper that converts Retrofit responses. P2.2: a 401 on a non-auth endpoint
    // triggers ONE token-refresh attempt; if that fails (e.g. the stored JWT was invalidated
    // by a staging reseed → the user no longer exists → refresh also 401s), the session is
    // cleared and SessionManager.expire() fires so the app routes to the login screen instead
    // of the old dead "Retry" loop. Auth endpoints (login/register/refresh) are excluded so a
    // wrong-password 401 is never treated as an expired session.
    private suspend fun <T> call(block: suspend () -> Response<T>): Result<T> {
        return try {
            val tokenBefore = store.getAccessToken()
            val userBefore = store.getUserId()
            var resp = block()
            // Only treat a 401 as an EXPIRED SESSION when we actually had a token — otherwise a
            // fresh launch's unauthenticated probe (e.g. /me before login) would fire expire()
            // and, if it lands right after the user signs in, bounce them back to login (a race).
            if (resp.code() == 401 && !isAuthPath(resp) && !tokenBefore.isNullOrBlank()) {
                val why = try { Gson().fromJson(resp.errorBody()?.string(), Map::class.java)?.get("reason")?.toString() } catch (e: Exception) { null }
                val refreshed = tryRefresh(tokenBefore)
                // The person switched company while this was on its way: it belonged to the other company.
                if (store.getUserId() != userBefore) return Result.Error("You switched company", 0)
                if (refreshed) resp = block()
                if (resp.code() == 401) {
                    // Removed from this company only: go on in another company of the same person.
                    if (why == "not_active" && recover(userBefore)) return Result.Error("You are no longer in that company", 0)
                    store.clear()
                    sessionManager.expire()
                    return Result.Error("Your session has expired. Please sign in again.", 401)
                }
            }
            if (resp.isSuccessful) {
                resp.raw().request.let { com.ultimatepro.data.session.UnsavedWork.afterCall(it.method, it.url.encodedPath) }
                Result.Success(resp.body()!!)
            } else {
                val errorStr = resp.errorBody()?.string() ?: "Unknown error"
                val parsed = try { Gson().fromJson(errorStr, Map::class.java) } catch (e: Exception) { null }
                val msg = parsed?.get("error")?.toString() ?: errorStr
                // P3.10: machine `reason` code (e.g. format|address_required|no_key) for the UI to localize.
                val reason = parsed?.get("reason")?.toString()
                Result.Error(msg, resp.code(), reason, parsed)
            }
        } catch (e: Exception) {
            Result.Error(e.message ?: "Network error — check your connection")
        }
    }

    private fun isAuthPath(resp: Response<*>): Boolean {
        val p = resp.raw().request.url.encodedPath
        return p.endsWith("/auth/login") || p.endsWith("/auth/register") || p.endsWith("/auth/refresh") || p.endsWith("/auth/recover")
    }

    private suspend fun recover(userBefore: String?): Boolean = refreshMutex.withLock {
        if (store.getUserId() != userBefore) return@withLock true      // another call already did
        val rt = store.getRefreshToken()?.takeIf { it.isNotBlank() } ?: return@withLock false
        try {
            val r = api.recoverSession(mapOf("refresh_token" to rt))
            val s = r.body()
            if (!r.isSuccessful || s == null) return@withLock false
            saveSession(s)
            sessionManager.movedTo(CompanyRef(s.company.id, s.company.name, s.company.logo_url))
            true
        } catch (e: Exception) { false }
    }

    // Serialize refreshes so concurrent 401s don't each rotate the refresh token. If another
    // call already refreshed (access token changed), reuse it instead of refreshing again.
    private suspend fun tryRefresh(tokenBefore: String?): Boolean = refreshMutex.withLock {
        val current = store.getAccessToken()
        if (!tokenBefore.isNullOrBlank() && !current.isNullOrBlank() && current != tokenBefore) return@withLock true
        val rt = store.getRefreshToken()?.takeIf { it.isNotBlank() } ?: return@withLock false
        try {
            val r = api.refresh(mapOf("refresh_token" to rt))
            val body = r.body()
            val newAccess = body?.get("token")
            if (r.isSuccessful && !newAccess.isNullOrBlank()) {
                store.updateTokens(rt, newAccess, body["refresh_token"])
            } else false
        } catch (e: Exception) { false }
    }

    // ── Auth ─────────────────────────────────────────────────────────────

    suspend fun login(email: String, password: String, fcmToken: String? = null): Result<AuthResponse> {
        val r = call { api.login(LoginRequest(email.trim().lowercase(), password, fcmToken)) }
        if (r is Result.Success) saveSession(r.data)
        return r
    }

    suspend fun register(req: RegisterRequest): Result<AuthResponse> {
        val r = call { api.register(req) }
        if (r is Result.Success) saveSession(r.data)
        return r
    }

    suspend fun logout() {
        try { api.logout() } catch (e: Exception) { /* ignore */ }
        store.clear()
    }

    suspend fun isLoggedIn() = store.isLoggedIn()

    // ── One login, several companies (2026-12-24) ────────────────────────
    val place = store.place

    /** A new pass for another company this person accepted; everything saved here is then that company's. */
    suspend fun switchCompany(companyId: String): Result<AuthResponse> {
        val r = call { api.switchCompany(mapOf("company_id" to companyId)) }
        if (r is Result.Success) saveSession(r.data)
        return r
    }

    suspend fun changeMyPassword(current: String, new: String, deviceToken: String?): Result<Map<String, String>> {
        val rt = store.getRefreshToken().orEmpty()
        val r = call { api.changePassword(listOfNotNull("current_password" to current, "new_password" to new, deviceToken?.let { "device_token" to it }).toMap()) }
        if (r is Result.Success) r.data["token"]?.let { store.updateTokens(rt, it, r.data["refresh_token"]) }
        return r
    }
    suspend fun changeMyEmail(email: String, current: String, code: String? = null) =
        call { api.changeEmail(listOfNotNull("email" to email, "current_password" to current, code?.let { "code" to it }).toMap()) }
    suspend fun forgotPassword(email: String) = call { api.forgotPassword(mapOf("email" to email)) }

    // ── Phone code protection (2026-12-24) ──────────────────────────────
    // pending = the paper from a sign-in where no company is open yet; null = the open session asks.
    private fun with(pending: String?, vararg more: Pair<String, String>) = listOfNotNull(pending?.let { "pending" to it }, *more).toMap()
    suspend fun confirmStep(what: String, pending: String?, vararg more: Pair<String, String>) = call { api.confirmStep(what, with(pending, *more)) }
    suspend fun confirmPerson(pending: String?, kind: String, value: String): Result<AuthResponse> {
        val r = call { api.confirmPerson(with(pending, kind to value)) }
        if (r is Result.Success) saveSession(r.data)
        return r
    }
    /** Somebody typed the number: the session, else null (still waiting, or no connection now). */
    suspend fun confirmedSession(pending: String?): AuthResponse? {
        val r = call { api.confirmSession(with(pending)) }
        if (r !is Result.Success || !r.data.has("token")) return null
        return gson.fromJson(r.data, AuthResponse::class.java).also { saveSession(it) }
    }
    suspend fun protection() = call { api.protection() }
    suspend fun phoneCode(phone: String, current: String) = call { api.phoneCode(mapOf("phone" to phone, "current_password" to current)) }
    suspend fun savePhone(code: String) = call { api.savePhone(mapOf("code" to code)) }
    suspend fun backupCodes(current: String) = call { api.backupCodes(mapOf("current_password" to current)) }
    suspend fun confirmTeamPerson(userId: String, number: String) = call { api.confirmTeamPerson(userId, mapOf("number" to number)) }

    suspend fun sendResetLink(userId: String) = call { api.sendResetLink(userId) }

    /**
     * A kept photo goes up to the company it was taken in, also after the person switched. Null = not
     * possible now (someone else is signed in): it waits.
     */
    suspend fun uploadKept(part: MultipartBody.Part, purpose: String, jobId: String, clientId: String, companyId: String?, email: String?): Result<Map<String, Any?>>? {
        val here = store.place.first() ?: return null
        if (companyId.isNullOrBlank() || companyId == here.companyId) return call {
            val now = store.place.first()
            if (now?.companyId != here.companyId) throw IllegalStateException("switched company")   // tried again later
            api.uploadFile(part, purpose, "job", jobId, clientId, "Bearer ${now.token}")
        }
        if (here.companies.none { it.id == companyId })
            return if (!email.isNullOrBlank() && email == here.email) Result.Error("You are no longer in the company of this photo", 403) else null
        return try {
            val pass = api.switchCompany(mapOf("company_id" to companyId, "background" to true)).body()?.token ?: return Result.Error("Try again", 0)
            val r = api.uploadFile(part, purpose, "job", jobId, clientId, "Bearer $pass")
            if (r.isSuccessful) Result.Success(r.body() ?: emptyMap())
            else Result.Error(try { Gson().fromJson(r.errorBody()?.string(), Map::class.java)?.get("error")?.toString() } catch (e: Exception) { null } ?: "Error ${r.code()}", r.code())
        } catch (e: Exception) { Result.Error(e.message ?: "Network error", 0) }
    }

    suspend fun getCurrentUser(): User? = store.getUserJson()?.let {
        try { gson.fromJson(it, User::class.java) } catch (e: Exception) { null }
    }

    // Stored role (reliable even on a stale session — saved since before 3a). Phase 3a.
    suspend fun getStoredRole(): String? = store.getRole()

    // Resolved per-section permission levels saved at login (no network). Phase 3a-0.
    suspend fun getStoredPermissions(): Map<String, String> =
        store.getPermissionsJson()?.let {
            try { gson.fromJson(it, object : com.google.gson.reflect.TypeToken<Map<String, String>>() {}.type) }
            catch (e: Exception) { null }
        } ?: emptyMap()

    // Resolved per-section permission levels from /me (live refresh, e.g. Option B).
    suspend fun getMyPermissions(): Map<String, String> =
        when (val r = call { api.getMe() }) {
            is Result.Success -> {
                (r.data["user"] as? Map<*, *>)?.get("id")?.toString()?.let { id ->
                    store.updateCompanies(id, r.data["company"]?.let { gson.toJson(it) }, r.data["companies"]?.let { gson.toJson(it) }, r.data["more_locked"] == true)
                }
                com.ultimatepro.domain.model.flattenPerms(r.data["permissions_resolved"] as? Map<*, *>, r.data["toggles_resolved"] as? Map<*, *>)
            }
            is Result.Error   -> emptyMap()
        }

    suspend fun getCurrentCompany(): Company? = store.getCompanyJson()?.let {
        try { gson.fromJson(it, Company::class.java) } catch (e: Exception) { null }
    }

    suspend fun updateFcmToken(token: String) =
        call { api.updateFcmToken(mapOf("fcm_token" to token)) }

    suspend fun registerFcmToken(token: String, deviceInfo: String? = null) =
        // data_only: this app draws the alert itself (company logo, Accept / Decline).
        call { api.registerFcmToken(mapOf("token" to token, "device_info" to (deviceInfo ?: "android ${android.os.Build.MODEL}"), "data_only" to true)) }

    suspend fun unregisterFcmToken(token: String) =
        call { api.unregisterFcmToken(mapOf("token" to token)) }

    private suspend fun saveSession(r: AuthResponse) {
        store.save(
            r.token, r.refresh_token,
            gson.toJson(r.user), gson.toJson(r.company),
            r.user.role, r.user.company_id, r.user.id,
            gson.toJson(com.ultimatepro.domain.model.flattenPerms(r.permissions_resolved, r.toggles_resolved)),
            gson.toJson(r.companies.orEmpty()), r.more_locked == true
        )
    }

    // ── Company ───────────────────────────────────────────────────────────

    suspend fun getCompany()                             = call { api.getCompany() }
    suspend fun updateCompany(data: Map<String, Any?>)  = call { api.updateCompany(data) }

    // P3.10: branded email alias (<slug>@ultimatepro.pro) claim/check/change/release.
    suspend fun getEmailAlias()                  = call { api.getEmailAlias() }
    suspend fun checkEmailAlias(slug: String)    = call { api.checkEmailAlias(slug) }
    suspend fun setEmailAlias(slug: String)      = call { api.setEmailAlias(mapOf("slug" to slug)) }
    suspend fun deleteEmailAlias()               = call { api.deleteEmailAlias() }

    // P3.10 Tier 2: BYO sender email (verify your own address). POST rejection reason is
    // surfaced via Result.Error.reason (format | address_required | sendgrid | no_key).
    suspend fun getSenderEmail()                 = call { api.getSenderEmail() }
    suspend fun setSenderEmail(email: String)    = call { api.setSenderEmail(mapOf("email" to email)) }
    suspend fun getSenderEmailStatus()           = call { api.getSenderEmailStatus() }
    suspend fun deleteSenderEmail()              = call { api.deleteSenderEmail() }

    // P3.5: self-serve Twilio phone number (calls + texts). Writes gate team_settings:full
    // server-side. SELECT only PREPARES the purchase — the app never spends money. Error
    // reason surfaces via Result.Error.reason (area_code | not_configured | format).
    suspend fun getPhoneProvision()              = call { api.getPhoneProvision() }
    suspend fun createPhoneSubaccount()          = call { api.createPhoneSubaccount() }
    suspend fun searchPhoneNumbers(areaCode: String) = call { api.searchPhoneNumbers(areaCode) }
    suspend fun selectPhoneNumber(number: String) = call { api.selectPhoneNumber(mapOf("phone_number" to number)) }
    suspend fun clearPhoneSelection()            = call { api.clearPhoneSelection() }
    suspend fun getPhoneUsage()                  = call { api.getPhoneUsage() }
    suspend fun getTextingRegistration()         = call { api.getTextingRegistration() }
    suspend fun saveTextingRegistration(path: String, details: Map<String, String>, useCases: List<String>) =
        call { api.saveTextingRegistration(TextingRegSave(path, details, useCases)) }
    suspend fun submitTextingRegistration(approvePages: Boolean, acceptCost: Boolean) =
        call { api.submitTextingRegistration(TextingRegSubmit(approvePages, acceptCost)) }
    suspend fun resendTextingOtp()               = call { api.resendTextingOtp() }
    suspend fun getSmsConsent(customerId: String) = call { api.getSmsConsent(customerId) }
    suspend fun recordSmsConsent(customerId: String, status: String, method: String, note: String?) =
        call { api.recordSmsConsent(customerId, SmsConsentRecord(status, method, note)) }

    // P3.8: the company's active job types as (key, label) pairs. Empty on error.
    suspend fun getJobTypes(): List<Pair<String, String>> =
        when (val r = call { api.getJobTypes() }) {
            is Result.Success -> r.data.mapNotNull {
                val k = it["key"] as? String; val l = it["label"] as? String
                if (k != null && l != null) k to l else null
            }
            is Result.Error -> emptyList()
        }

    // P3.8 job-types curation (Job Types settings screen).
    suspend fun getTrades()                       = call { api.getTrades() }
    suspend fun setTrades(trades: List<String>)   = call { api.setTrades(mapOf("trades" to trades)) }
    suspend fun addJobType(label: String)         = call { api.addJobType(mapOf("label" to label)) }
    suspend fun deleteJobType(id: String)         = call { api.deleteJobType(id) }
    // The company's active job types with ids (for the curation screen's manage list).
    suspend fun getJobTypesFull(): List<Triple<String, String, String>> =
        when (val r = call { api.getJobTypes() }) {
            is Result.Success -> r.data.mapNotNull {
                val id = it["id"] as? String; val k = it["key"] as? String; val l = it["label"] as? String
                if (id != null && k != null && l != null) Triple(id, k, l) else null
            }
            is Result.Error -> emptyList()
        }

    suspend fun uploadCompanyLogo(file: java.io.File): Result<String> {
        return try {
            val requestFile = file.readBytes().toRequestBody("image/*".toMediaTypeOrNull())
            val part = MultipartBody.Part.createFormData("logo", file.name, requestFile)
            val response = api.uploadCompanyLogo(part)
            if (response.isSuccessful) {
                Result.Success(response.body()?.get("logo_url") ?: "")
            } else {
                Result.Error("Upload failed: ${response.code()}")
            }
        } catch (e: Exception) {
            Result.Error(e.message ?: "Upload failed")
        }
    }

    suspend fun getCustomFields(entity: String? = null) = call { api.getCustomFields(entity) }
    suspend fun createCustomField(data: Map<String, Any?>) = call { api.createCustomField(data) }
    suspend fun updateCustomField(id: String, data: Map<String, Any?>) = call { api.updateCustomField(id, data) }
    suspend fun deleteCustomField(id: String) = call { api.deleteCustomField(id) }
    suspend fun getJobyRules()                          = call { api.getJobyRules() }
    // QA#57
    suspend fun getTaxSettings(): Result<com.ultimatepro.ui.settings.TaxSettings> = when (val r = call { api.getTaxSettings() }) {
        is Result.Success -> Result.Success(com.ultimatepro.ui.settings.TaxSettings.fromMap(r.data))
        is Result.Error -> r
    }
    suspend fun updateTaxSettings(t: com.ultimatepro.ui.settings.TaxSettings): Result<com.ultimatepro.ui.settings.TaxSettings> = when (val r = call { api.updateTaxSettings(t.toMap()) }) {
        is Result.Success -> Result.Success(com.ultimatepro.ui.settings.TaxSettings.fromMap(r.data))
        is Result.Error -> r
    }
    suspend fun updateJobyRule(id: String, data: Map<String, Any?>) = call { api.updateJobyRule(id, data) }
    suspend fun createJobyRule(data: Map<String, Any?>) = call { api.createJobyRule(data) }   // QA#22
    suspend fun deleteJobyRule(id: String) = call { api.deleteJobyRule(id) }   // QA#22

    // ── Users ─────────────────────────────────────────────────────────────

    suspend fun getUsers(includeOffTeam: Boolean = false)            = call { api.getUsers(if (includeOffTeam) true else null) }
    suspend fun updateMyDetails(first: String, last: String, phone: String) =
        call { api.updateMe(mapOf("first_name" to first, "last_name" to last.ifBlank { null }, "phone" to phone)) }
    suspend fun getMe()                                              = call { api.getMe() }
    suspend fun getTaxArea(city: String, state: String?)             = call { api.getTaxArea(city, state) }
    suspend fun quickTaxArea(city: String, state: String?, rate: Double) = call { api.quickTaxArea(mapOf("city" to city, "state" to state, "rate" to rate)) }
    suspend fun getTaxDefault(jobId: String?, customerId: String?)     = call { api.getTaxDefault(jobId?.takeIf { it.isNotBlank() }, customerId?.takeIf { it.isNotBlank() }) }
    suspend fun setEstimateTax(id: String, body: Map<String, Any?>)  = call { api.setEstimateTax(id, body) }
    suspend fun setInvoiceTax(id: String, body: Map<String, Any?>)   = call { api.setInvoiceTax(id, body) }
    suspend fun getNotificationPrefs()                               = call { api.getNotificationPrefs() }
    suspend fun deleteNotification(id: String)                       = call { api.deleteNotification(id) }
    suspend fun setNotificationPref(key: String, on: Boolean)        = call { api.updateNotificationPrefs(mapOf(key to on)) }
    // QA#147: one alert type, one channel (push / email / text)
    suspend fun setNotificationChannel(type: String, channel: String, on: Boolean) =
        call { api.updateNotificationPrefs(mapOf("channels" to mapOf(type to mapOf(channel to on)))) }
    // Company-wide tech reminder minutes (GET needs team_settings view, PUT needs full)
    suspend fun getTechReminderMinutes(): Result<Int> = when (val r = call { api.getTechReminder() }) {
        is Result.Success -> Result.Success((r.data["tech_reminder_minutes"] as? Number)?.toInt() ?: 0)
        is Result.Error -> r
    }
    suspend fun setTechReminderMinutes(minutes: Int): Result<Int> =
        when (val r = call { api.updateTechReminder(mapOf("tech_reminder_minutes" to minutes)) }) {
            is Result.Success -> Result.Success((r.data["tech_reminder_minutes"] as? Number)?.toInt() ?: minutes)
            is Result.Error -> r
        }
    suspend fun setOnTeam(onTeam: Boolean)                           = call { api.setMyTeam(mapOf("on_team" to onTeam)) }
    suspend fun getTechnicians()                                     = call { api.getTechnicians() }
    suspend fun createUser(data: Map<String, Any?>)                 = call { api.createUser(data) }
    suspend fun updateUser(id: String, data: Map<String, Any?>)     = call { api.updateUser(id, data) }
    suspend fun deleteUser(id: String)                              = call { api.deleteUser(id) }
    suspend fun reactivateUser(id: String)                          = call { api.reactivateUser(id) }
    suspend fun resendInvite(id: String)                            = call { api.resendInvite(id) }
    suspend fun createCustomRole(data: Map<String, Any?>)           = call { api.createCustomRole(data) }
    suspend fun deleteCustomRole(id: String)                        = call { api.deleteCustomRole(id) }
    suspend fun resendJobLink(jobId: String)                        = call { api.resendJobLink(jobId) }
    suspend fun revokeJobLink(jobId: String)                        = call { api.revokeJobLink(jobId) }
    suspend fun restoreJobLink(jobId: String)                        = call { api.restoreJobLink(jobId) }
    suspend fun getJobEvents(jobId: String)                         = call { api.getJobEvents(jobId) }

    // ── Customers ─────────────────────────────────────────────────────────

    suspend fun getCustomers(search: String? = null, type: String? = null, page: Int = 1) =
        call { api.getCustomers(search, type, page) }
    suspend fun createCustomer(data: Map<String, Any?>)                = call { api.createCustomer(data) }
    suspend fun getCustomer(id: String)                                = call { api.getCustomer(id) }
    suspend fun updateCustomer(id: String, data: Map<String, Any?>)   = call { api.updateCustomer(id, data) }
    // David's 112
    suspend fun getCustomerLocations(id: String)                      = call { api.getCustomerLocations(id) }
    suspend fun addCustomerLocation(id: String, data: Map<String, Any?>) = call { api.addCustomerLocation(id, data) }
    suspend fun updateCustomerLocation(id: String, locId: String, data: Map<String, Any?>) = call { api.updateCustomerLocation(id, locId, data) }
    suspend fun deleteCustomerLocation(id: String, locId: String)     = call { api.deleteCustomerLocation(id, locId) }
    // P2.21: deleteCustomer removed — customers are permanent (backend returns 403).
    suspend fun getCustomerStats(id: String)                          = call { api.getCustomerStats(id) }

    @Suppress("UNCHECKED_CAST")
    suspend fun getCustomerHistory(customerId: String, excludeJobId: String): com.ultimatepro.data.repository.Result<com.ultimatepro.domain.model.CustomerHistory> {
        return when (val r = call { api.getCustomerHistory(customerId, excludeJobId) }) {
            is Result.Success -> {
                val m = r.data
                val estimates = (m["estimates"] as? List<*>)?.mapNotNull { it as? Map<String, Any> }
                    ?.map { e -> com.ultimatepro.domain.model.EstimateSummary(
                        id             = e["id"] as? String ?: "",
                        estimateNumber = e["estimate_number"] as? String ?: "",
                        total          = e["total"].asDouble() ?: 0.0,
                        status         = e["status"] as? String ?: "",
                        createdAt      = e["created_at"] as? String,
                        jobId          = e["job_id"] as? String
                    ) } ?: emptyList()
                val invoices = (m["invoices"] as? List<*>)?.mapNotNull { it as? Map<String, Any> }
                    ?.map { i -> com.ultimatepro.domain.model.InvoiceSummary(
                        id            = i["id"] as? String ?: "",
                        invoiceNumber = i["invoice_number"] as? String ?: "",
                        total         = i["total"].asDouble() ?: 0.0,
                        status        = i["status"] as? String ?: "",
                        createdAt     = i["created_at"] as? String,
                        jobId         = i["job_id"] as? String
                    ) } ?: emptyList()
                val photos = (m["photos"] as? List<*>)?.mapNotNull { it as? Map<String, Any> }
                    ?.map { p -> com.ultimatepro.domain.model.HistoryPhoto(
                        id        = p["id"] as? String ?: "",
                        url       = p["url"] as? String ?: "",
                        purpose   = p["purpose"] as? String ?: "",
                        createdAt = p["created_at"] as? String,
                        jobId     = p["job_id"] as? String,
                        jobNumber = p["job_number"] as? String
                    ) } ?: emptyList()
                val notes = (m["notes"] as? List<*>)?.mapNotNull { it as? Map<String, Any> }
                    ?.map { n -> com.ultimatepro.domain.model.HistoryNote(
                        id        = n["id"] as? String ?: "",
                        content   = n["content"] as? String ?: "",
                        createdAt = n["created_at"] as? String,
                        jobId     = n["job_id"] as? String,
                        jobNumber = n["job_number"] as? String,
                        jobTitle  = n["job_title"] as? String
                    ) } ?: emptyList()
                val jobs = (m["jobs"] as? List<*>)?.mapNotNull { it as? Map<String, Any> }
                    ?.map { j -> com.ultimatepro.domain.model.JobSummary(
                        id             = j["id"] as? String ?: "",
                        jobNumber      = j["job_number"] as? String ?: "",
                        title          = j["title"] as? String ?: "",
                        status         = j["status"] as? String ?: "",
                        scheduledStart = j["scheduled_start"] as? String,
                        address        = j["address"] as? String,
                        totalCharged   = j["total_charged"].asDouble()
                    ) } ?: emptyList()
                Result.Success(com.ultimatepro.domain.model.CustomerHistory(estimates, invoices, photos, notes, jobs))
            }
            is Result.Error -> Result.Error(r.message)
        }
    }

    suspend fun getCustomerContacts(id: String)                       = call { api.getCustomerContacts(id) }
    suspend fun addCustomerContact(id: String, type: String, value: String, label: String? = null) =
        call { api.addCustomerContact(id, buildMap { put("type", type); put("value", value); if (label != null) put("label", label) }) }
    suspend fun updateCustomerContact(contactId: String, value: String, label: String? = null) =
        call { api.updateCustomerContact(contactId, buildMap { put("value", value); if (label != null) put("label", label) }) }
    suspend fun deleteCustomerContact(contactId: String)              = call { api.deleteCustomerContact(contactId) }

    // ── Jobs ─────────────────────────────────────────────────────────────

    suspend fun getJobs(
        status: String? = null, type: String? = null, techId: String? = null, custId: String? = null,
        from: String? = null, to: String? = null,
        activityFrom: String? = null, activityTo: String? = null,
        priority: String? = null, search: String? = null,
        sort: String? = null, page: Int = 1, includeAllStatuses: Boolean = false,
        partnerView: Boolean = false,
        rosterTechId: String? = null,  // QA#20: roster-tech filter (server ORs it with assigned_to)
        hasPin: Boolean? = null, limit: Int = 50
    ) = call { api.getJobs(status = status, type = type, techId = techId, rosterTechId = rosterTechId, custId = custId,
        from = from, to = to, activityFrom = activityFrom, activityTo = activityTo,
        priority = priority, search = search, sort = sort, page = page,
        includeAllStatuses = if (includeAllStatuses) true else null,
        partnerView = if (partnerView) true else null,
        hasPin = hasPin, limit = limit) }

    suspend fun getTodayJobs()                                        = call { api.getTodayJobs() }
    suspend fun createJob(data: Map<String, Any?>)                   = call { api.createJob(data) }
    suspend fun getJob(id: String)                                   = call { api.getJob(id) }
    suspend fun updateJob(id: String, data: Map<String, Any?>)       = call { api.updateJob(id, data) }
    suspend fun deleteJob(id: String)                                = call { api.deleteJob(id) }

    suspend fun updateJobStatus(id: String, status: String, notes: String? = null, reason: String? = null) =
        call { api.updateJobStatus(id, buildMap { put("status", status); if (notes != null) put("notes", notes); if (reason != null) put("reason", reason) }) }

    suspend fun completeJob(id: String, body: Map<String, Any?>)  = call { api.completeJob(id, body) }
    suspend fun approveEarnings(id: String)                       = call { api.approveEarnings(id) }
    suspend fun getJobCompletion(id: String): Result<com.ultimatepro.domain.model.JobCompletionDetails?> {
        return when (val r = call { api.getJobCompletion(id) }) {
            is Result.Success -> {
                val m = r.data
                // P2.23 F-a: the backend returns numeric fields as JSON STRINGS ("56.00"), so the
                // old `as? Double` yielded null → 0.0 (the $56 tech-paid part read back as $0, which
                // is what looked like a "part not captured" write-path gap). Parse String OR Number.
                fun d(k: String): Double = when (val v = m?.get(k)) {
                    is Number -> v.toDouble(); is String -> v.toDoubleOrNull() ?: 0.0; else -> 0.0
                }
                // Backend returns {} when no completion record exists
                if (m == null || m["id"] == null) Result.Success(null)
                else Result.Success(com.ultimatepro.domain.model.JobCompletionDetails(
                    id                   = m["id"] as? String ?: "",
                    job_id               = m["job_id"] as? String ?: "",
                    parts_paid_by        = m["parts_paid_by"] as? String,
                    parts_amount         = d("parts_amount"),
                    payment_collected_by = m["payment_collected_by"] as? String,
                    cc_fee_amount        = d("cc_fee_amount"),
                    cc_fee_paid_by       = m["cc_fee_paid_by"] as? String,
                    net_after_deductions = d("net_after_deductions"),
                    sender_earns         = d("sender_earns"),
                    receiver_earns       = d("receiver_earns"),
                    submitted_by         = m["submitted_by"] as? String,
                    confirmed_by         = m["confirmed_by"] as? String,
                    confirmed_at         = m["confirmed_at"] as? String,
                    status               = m["status"] as? String ?: "pending",
                    notes                = m["notes"] as? String,
                    submitter_first      = m["submitter_first"] as? String,
                    submitter_last       = m["submitter_last"] as? String,
                    confirmer_first      = m["confirmer_first"] as? String,
                    confirmer_last       = m["confirmer_last"] as? String,
                    created_at           = m["created_at"] as? String
                ))
            }
            is Result.Error -> Result.Error(r.message)
        }
    }
    suspend fun confirmJobCompletion(id: String)                   = call { api.confirmJobCompletion(id) }

    suspend fun addJobPhoto(id: String, photoUrl: String) =
        call { api.addJobPhoto(id, mapOf("photo_url" to photoUrl)) }

    // ── Schedules ─────────────────────────────────────────────────────────

    suspend fun getSchedules(from: String? = null, to: String? = null, userId: String? = null) =
        call { api.getSchedules(from, to, userId) }
    suspend fun getAvailability(start: String, end: String) = call { api.getAvailability(start, end) }
    suspend fun createSchedule(data: Map<String, Any?>)      = call { api.createSchedule(data) }
    suspend fun updateSchedule(id: String, data: Map<String, Any?>) = call { api.updateSchedule(id, data) }
    suspend fun deleteSchedule(id: String)                   = call { api.deleteSchedule(id) }

    // ── Leads ─────────────────────────────────────────────────────────────

    suspend fun getLeads(status: String? = null)             = call { api.getLeads(status) }
    suspend fun getPipeline()                                = call { api.getPipeline() }
    suspend fun createLead(data: Map<String, Any?>)          = call { api.createLead(data) }
    suspend fun updateLead(id: String, data: Map<String, Any?>) = call { api.updateLead(id, data) }
    suspend fun convertLead(id: String)                      = call { api.convertLead(id) }
    suspend fun deleteLead(id: String)                       = call { api.deleteLead(id) }

    // ── GPS ───────────────────────────────────────────────────────────────

    suspend fun pingLocation(lat: Double, lng: Double, heading: Double? = null) =
        call { api.pingLocation(buildMap { put("lat", lat); put("lng", lng); if (heading != null) put("heading", heading) }) }

    suspend fun getLiveTechs() = call { api.getLiveTechs() }

    // ── Price Book ────────────────────────────────────────────────────────

    suspend fun getPricebookCategories()                                        = call { api.getPricebookCategories() }
    suspend fun createPricebookCategory(data: Map<String, Any?>)               = call { api.createPricebookCategory(data) }
    suspend fun updatePricebookCategory(id: String, data: Map<String, Any?>)  = call { api.updatePricebookCategory(id, data) }
    suspend fun deletePricebookCategory(id: String)                            = call { api.deletePricebookCategory(id) }
    suspend fun getPricebookItems(categoryId: String? = null, search: String? = null, type: String? = null) =
        call { api.getPricebookItems(categoryId, search, type) }
    suspend fun getPricebookItem(id: String)                                   = call { api.getPricebookItem(id) }
    suspend fun createPricebookItem(data: Map<String, Any?>)                   = call { api.createPricebookItem(data) }
    suspend fun updatePricebookItem(id: String, data: Map<String, Any?>)       = call { api.updatePricebookItem(id, data) }
    suspend fun deletePricebookItem(id: String)                                = call { api.deletePricebookItem(id) }

    // ── Roster Techs ──────────────────────────────────────────────────────

    suspend fun getRosterTechs()                                          = call { api.getRosterTechs() }
    suspend fun createRosterTech(data: Map<String, Any?>)                = call { api.createRosterTech(data) }
    suspend fun updateRosterTech(id: String, data: Map<String, Any?>)   = call { api.updateRosterTech(id, data) }
    suspend fun deleteRosterTech(id: String)                             = call { api.deleteRosterTech(id) }
    suspend fun notifyTech(jobId: String, techId: String, techType: String, method: String) =
        call { api.notifyRosterTech(mapOf("job_id" to jobId, "tech_id" to techId, "tech_type" to techType, "method" to method)) }

    suspend fun updateJobReminderMethod(jobId: String, method: String)   =
        call { api.updateJobReminderMethod(jobId, mapOf("reminder_method" to method)) }

    suspend fun dispatchJob(jobId: String, techLat: Double, techLng: Double) =
        call { api.dispatchJob(jobId, mapOf("tech_lat" to techLat, "tech_lng" to techLng)) }

    suspend fun arrivedJob(jobId: String) = call { api.arrivedJob(jobId) }
    suspend fun getJobParts(jobId: String) = call { api.getJobParts(jobId) }
    suspend fun addJobPart(jobId: String, data: Map<String, Any?>) = call { api.addJobPart(jobId, data) }
    suspend fun deleteJobPart(jobId: String, partId: String) = call { api.deleteJobPart(jobId, partId) }
    suspend fun getPartOptions(jobId: String) = call { api.getPartOptions(jobId) }
    suspend fun getPartnerParts(jobId: String) = call { api.getPartnerParts(jobId) }
    suspend fun getPartsSettings() = call { api.getPartsSettings() }
    suspend fun putPartsSettings(v: String) = call { api.putPartsSettings(mapOf("parts_supplier" to v)) }

    // ── Estimates ─────────────────────────────────────────────────────────

    suspend fun getEstimates(status: String? = null, custId: String? = null, jobId: String? = null, page: Int = 1) =
        call { api.getEstimates(status, custId, jobId, page) }
    suspend fun createEstimate(data: Map<String, Any?>)              = call { api.createEstimate(data) }
    suspend fun getEstimate(id: String)                              = call { api.getEstimate(id) }
    suspend fun updateEstimate(id: String, data: Map<String, Any?>) = call { api.updateEstimate(id, data) }
    suspend fun sendEstimate(id: String, sendSms: Boolean = true, sendEmail: Boolean = true, emails: List<String> = emptyList(), phones: List<String> = emptyList()): Result<Map<String, Any>> {
        android.util.Log.d("SendEstimate", "repo.sendEstimate emails=$emails phones=$phones")
        return call { api.sendEstimate(id, mapOf("send_sms" to sendSms, "send_email" to sendEmail, "emails" to emails, "phones" to phones)) }
    }
    suspend fun signEstimate(id: String, signature: String, signerName: String? = null) =
        call { api.signEstimate(id, buildMap { put("signature", signature); if (signerName != null) put("signer_name", signerName) }) }
    suspend fun approveEstimate(id: String, signatureUrl: String?, signerName: String?) =
        call { api.approveEstimate(id, mapOf("signature_url" to signatureUrl, "signer_name" to signerName)) }
    suspend fun convertEstimateToInvoice(id: String)                = call { api.convertEstimateToInvoice(id) }
    suspend fun convertEstimateToInvoiceWith(id: String, mode: String, invoiceId: String) = call { api.convertEstimateToInvoiceWith(id, mapOf("mode" to mode, "invoice_id" to invoiceId)) }
    suspend fun getConvertOptions(id: String)                       = call { api.getConvertOptions(id) }
    suspend fun addEstimatePhoto(id: String, url: String, photoType: String = "before") =
        call { api.addEstimatePhoto(id, mapOf("url" to url, "photo_type" to photoType)) }
    suspend fun getEstimateTiers(id: String)                        = call { api.getEstimateTiers(id) }
    suspend fun saveEstimateTiers(id: String, tiers: List<Map<String, Any?>>) =
        call { api.saveEstimateTiers(id, mapOf("tiers" to tiers)) }
    suspend fun selectEstimateTier(id: String, tierId: String)      =
        call { api.selectEstimateTier(id, mapOf("tier_id" to tierId)) }
    suspend fun deleteEstimate(id: String)                          = call { api.deleteEstimate(id) }
    suspend fun updateDepositSettings(id: String, depositRequired: Boolean, depositAmount: Double, depositType: String) =
        call { api.updateDepositSettings(id, mapOf("deposit_required" to depositRequired, "deposit_amount" to depositAmount, "deposit_type" to depositType)) }
    suspend fun collectDeposit(id: String, amountCollected: Double, paymentMethod: String, collectedBy: String? = null) =
        call { api.collectDeposit(id, buildMap { put("amount_collected", amountCollected); put("payment_method", paymentMethod)
            if (!collectedBy.isNullOrBlank()) put("collected_by", collectedBy) }) }

    // Batch 1 (David's 84-94)
    private var paymentMethodsCache: List<Map<String, Any?>>? = null
    private var cardReadyCache: Boolean? = null
    /** This company has its own card (ScanPay) account; card buttons stay hidden without it. */
    suspend fun getCardReady(force: Boolean = false): Boolean { if (force || cardReadyCache == null) getPaymentMethods(true); return cardReadyCache == true }
    suspend fun getPaymentMethods(force: Boolean = false): List<Map<String, Any?>> {
        if (!force) paymentMethodsCache?.let { return it }
        val r = call { api.getPaymentMethods() }
        @Suppress("UNCHECKED_CAST")
        val list = (r as? Result.Success)?.data?.get("methods") as? List<Map<String, Any?>>
        (r as? Result.Success)?.data?.let { cardReadyCache = it["card_ready"] == true }
        if (list != null) paymentMethodsCache = list
        return list ?: paymentMethodsCache ?: emptyList()
    }
    suspend fun putPaymentMethods(methods: List<Map<String, Any?>>) = call { api.putPaymentMethods(mapOf("methods" to methods)) }.also { paymentMethodsCache = null }
    suspend fun getPaymentAccount()                      = call { api.getPaymentAccount() }
    suspend fun putPaymentAccount(body: Map<String, Any?>) = call { api.putPaymentAccount(body) }.also { cardReadyCache = null; paymentMethodsCache = null }
    suspend fun deletePaymentAccount()                   = call { api.deletePaymentAccount() }.also { cardReadyCache = null; paymentMethodsCache = null }
    suspend fun getAgreementMeta()                       = call { api.getAgreementMeta() }
    suspend fun putAgreementTemplate(text: String)       = call { api.putAgreementTemplate(mapOf("text" to text)) }
    suspend fun getCustomerAgreements(customerId: String) = call { api.getCustomerAgreements(customerId) }
    suspend fun createAgreement(body: Map<String, Any?>) = call { api.createAgreement(body) }
    suspend fun updateAgreement(id: String, body: Map<String, Any?>) = call { api.updateAgreement(id, body) }
    suspend fun deleteAgreement(id: String)              = call { api.deleteAgreement(id) }
    suspend fun sendAgreement(id: String, body: Map<String, Any?>) = call { api.sendAgreement(id, body) }
    suspend fun voidAgreement(id: String)                = call { api.voidAgreement(id) }
    suspend fun setPortalPhoto(jobId: String, url: String, hidden: Boolean) = call { api.setPortalPhoto(jobId, mapOf("photo_url" to url, "hidden" to hidden)) }
    suspend fun getAutoDispatch()                        = call { api.getAutoDispatch() }
    suspend fun putAutoDispatch(body: Map<String, Any?>) = call { api.putAutoDispatch(body) }
    suspend fun stopDispatch(jobId: String)              = call { api.stopDispatch(jobId) }
    suspend fun startDispatch(jobId: String)             = call { api.startDispatch(jobId) }
    suspend fun getMyOffers()                            = call { api.getMyOffers() }
    suspend fun respondOffer(offerId: String, action: String) = call { api.respondOffer(offerId, mapOf("action" to action)) }
    suspend fun getClosing(jobId: String)                = call { api.getClosing(jobId) }
    suspend fun getSourceNotice(jobId: String, event: String? = null) = call { api.getSourceNotice(jobId, event) }
    suspend fun sendSourceNotice(jobId: String, event: String, text: String, via: List<String>) =
        call { api.sendSourceNotice(jobId, mapOf("event" to event, "text" to text, "via" to via)) }
    suspend fun closingAction(jobId: String, action: String, body: Map<String, Any?> = emptyMap()) = call { api.closingAction(jobId, action, body) }
    suspend fun setJobPaid(jobId: String, paid: Boolean) = call { api.setJobPaid(jobId, mapOf("paid" to paid)) }
    // David 2026-12-18: roster tech report link + Zelle claims; the company's Zelle details.
    suspend fun getRosterPayLink(rosterId: String) = call { api.getRosterPayLink(rosterId) }
    suspend fun newRosterPayLink(rosterId: String) = call { api.newRosterPayLink(rosterId) }
    suspend fun getTeamPayLink(userId: String) = call { api.getTeamPayLink(userId) }
    suspend fun newTeamPayLink(userId: String) = call { api.newTeamPayLink(userId) }
    suspend fun manualCloseJob(jobId: String, body: Map<String, Any?>) = call { api.manualCloseJob(jobId, body) }
    suspend fun setCloseDate(jobId: String, date: String) = call { api.setCloseDate(jobId, mapOf("close_date" to date)) }
    suspend fun takeBackJob(jobId: String) = call { api.takeBackJob(jobId) }
    suspend fun keepMovedEarning(earningId: String) = call { api.keepMovedEarning(earningId) }
    suspend fun getJobSplit(jobId: String) = call { api.getJobSplit(jobId) }
    suspend fun decideRosterClaim(id: String, confirm: Boolean, reason: String = "") =
        call { api.decideRosterClaim(id, if (confirm) "confirm" else "reject", if (confirm) emptyMap() else mapOf("reason" to reason)) }
    suspend fun getZelle() = call { api.getZelle() }
    // David 2026-12-19: email, phone and Zelle tag are separate; fill any or all.
    suspend fun saveZelle(name: String, email: String, phone: String, tag: String) =
        call { api.saveZelle(mapOf("name" to name, "email" to email, "phone" to phone, "tag" to tag)) }
    suspend fun deleteZelleQr() = call { api.deleteZelleQr() }
    suspend fun uploadZelleQr(file: java.io.File): Result<Map<String, Any?>> = try {
        val part = MultipartBody.Part.createFormData("qr", file.name, file.readBytes().toRequestBody("image/*".toMediaTypeOrNull()))
        val r = api.uploadZelleQr(part)
        if (r.isSuccessful) Result.Success(r.body() ?: emptyMap()) else Result.Error("Upload failed: ${r.code()}")
    } catch (e: Exception) { Result.Error(e.message ?: "Upload failed") }
    suspend fun getUnpaid()                              = call { api.getUnpaid() }
    suspend fun patchEstimateNotes(id: String, notes: String) = call { api.patchEstimateNotes(id, mapOf("notes" to notes)) } is Result.Success
    suspend fun patchInvoiceNotes(id: String, notes: String)  = call { api.patchInvoiceNotes(id, mapOf("notes" to notes)) } is Result.Success
    // P2.38: estimate deposit via ScanPay.
    suspend fun createDepositScanPayQr(id: String)                  = call { api.createDepositScanPayQr(id) }
    suspend fun createDepositScanPayLink(id: String, method: String = "sms") =
        call { api.createDepositScanPayLink(id, mapOf("method" to method)) }
    suspend fun getDepositStatus(id: String)                        = call { api.getDepositStatus(id) }

    // ── Invoices ─────────────────────────────────────────────────────────

    suspend fun getInvoices(status: String? = null, custId: String? = null, jobId: String? = null, overdue: Boolean? = null, page: Int = 1) =
        call { api.getInvoices(status, custId, jobId, overdue, page) }
    suspend fun createInvoice(data: Map<String, Any?>)              = call { api.createInvoice(data) }
    suspend fun getInvoice(id: String)                              = call { api.getInvoice(id) }
    suspend fun deleteInvoice(id: String)                           = call { api.deleteInvoice(id) }
    suspend fun refundInvoice(id: String, body: Map<String, Any?>)  = call { api.refundInvoice(id, body) }
    suspend fun updateInvoice(id: String, data: Map<String, Any?>) = call { api.updateInvoice(id, data) }
    suspend fun sendInvoice(id: String, sendSms: Boolean = true, sendEmail: Boolean = true, emails: List<String> = emptyList(), phones: List<String> = emptyList()) =
        call { api.sendInvoice(id, mapOf("send_sms" to sendSms, "send_email" to sendEmail, "emails" to emails, "phones" to phones)) }
    suspend fun signInvoice(id: String, signature: String) =
        call { api.signInvoice(id, mapOf("signature" to signature)) }
    suspend fun recordInvoicePayment(id: String, method: String, amount: Double?, notes: String? = null, confirmOverpayment: Boolean = false, collectedBy: String? = null) =
        call { api.recordInvoicePayment(id, buildMap {
            put("method", method); if (amount != null) put("amount", amount); if (notes != null) put("notes", notes)
            if (!collectedBy.isNullOrBlank()) put("collected_by", collectedBy)   // David's 90
            if (confirmOverpayment) put("confirm_overpayment", true)   // P2.27 #3
        }) }
    suspend fun sendInvoiceReceipt(id: String, sendSms: Boolean = true, sendEmail: Boolean = true, emails: List<String> = emptyList(), phones: List<String> = emptyList(), sendReviewRequest: Boolean = false) =
        call { api.sendInvoiceReceipt(id, mapOf("send_sms" to sendSms, "send_email" to sendEmail, "emails" to emails, "phones" to phones, "send_review_request" to sendReviewRequest)) }
    suspend fun getInvoiceScanpayQr(id: String)                     = call { api.getInvoiceScanpayQr(id) }
    suspend fun voidInvoice(id: String)                             = call { api.voidInvoice(id) }
    suspend fun stopInvoiceFollowup(id: String)                     = call { api.stopInvoiceFollowup(id) }
    suspend fun resetInvoiceFollowup(id: String)                    = call { api.resetInvoiceFollowup(id) }

    // ── Payments ─────────────────────────────────────────────────────────

    suspend fun getPayments(invoiceId: String? = null, customerId: String? = null, status: String? = null, page: Int = 1, from: String? = null, to: String? = null) =
        call { api.getPayments(invoiceId, customerId, status, page, from, to) }
    suspend fun recordPayment(data: Map<String, Any?>)              = call { api.recordPayment(data) }
    // P2.5: scanpayCharge removed — phantom (no backend payments/scanpay/charge route, no caller).
    suspend fun createScanPayQr(invoiceId: String, amount: Double)  =
        call { api.createScanPayQr(mapOf("invoice_id" to invoiceId, "amount" to amount)) }
    suspend fun createScanPayLink(invoiceId: String, amount: Double, customerPhone: String? = null,
                                  customerEmail: String? = null, method: String = "sms") =
        call { api.createScanPayLink(buildMap {
            put("invoice_id", invoiceId); put("amount", amount); put("method", method)
            if (customerPhone != null) put("customer_phone", customerPhone)
            if (customerEmail != null) put("customer_email", customerEmail)
        }) }
    suspend fun getScanPayStatus(invoiceId: String)                 = call { api.getScanPayStatus(invoiceId) }
    suspend fun getPaymentSummary(from: String? = null, to: String? = null) = call { api.getPaymentSummary(from, to) }

    // ── Phone ─────────────────────────────────────────────────────────────

    suspend fun getPhoneNumbers()                                    = call { api.getPhoneNumbers() }
    suspend fun getCallLogs(customerId: String? = null, type: String? = null, page: Int = 1) =
        call { api.getCallLogs(customerId, type, page) }
    suspend fun makeOutboundCall(to: String, customerId: String?)    =
        call { api.makeOutboundCall(buildMap { put("to", to); if (customerId != null) put("customer_id", customerId) }) }
    suspend fun dispositionCall(callSid: String, disposition: String, customerId: String? = null, jobId: String? = null, notes: String? = null) =
        call { api.dispositionCall(callSid, buildMap {
            put("disposition", disposition)
            if (customerId != null) put("customer_id", customerId)
            if (jobId != null) put("job_id", jobId)
            if (notes != null) put("notes", notes)
        })}
    suspend fun getLiveQueue()                                       = call { api.getLiveQueue() }
    suspend fun sendSecondChanceSms(id: String)                      = call { api.sendSecondChanceSms(id) }
    suspend fun getSecondChanceLeads(status: String = "new", page: Int = 1) = call { api.getSecondChanceLeads(status, page) }
    suspend fun updateSecondChanceLead(id: String, data: Map<String, String?>) = call { api.updateSecondChanceLead(id, data) }
    suspend fun getCsrStats(from: String? = null, to: String? = null)         = call { api.getCsrStats(from, to) }
    suspend fun getSourceStats(from: String? = null, to: String? = null)      = call { api.getSourceStats(from, to) }
    suspend fun activateCallSecure(jobId: String)                  = call { api.activateCallSecure(mapOf("job_id" to jobId)) }
    suspend fun sendSms(to: String, body: String, customerId: String? = null) =
        call { api.sendSms(buildMap { put("to", to); put("body", body); if (customerId != null) put("customer_id", customerId) }) }
    suspend fun getCallFlows()                                       = call { api.getCallFlows() }
    suspend fun createCallFlow(data: Map<String, Any?>)             = call { api.createCallFlow(data) }
    suspend fun updateCallFlow(id: String, data: Map<String, Any?>) = call { api.updateCallFlow(id, data) }

    // ── Reports ───────────────────────────────────────────────────────────

    suspend fun getDashboardReport(from: String? = null, to: String? = null)         = call { api.getDashboardReport(from, to) }
    suspend fun getRevenueReport(from: String? = null, to: String? = null, groupBy: String = "day") = call { api.getRevenueReport(from, to, groupBy) }
    suspend fun getJobsReport(from: String? = null, to: String? = null)             = call { api.getJobsReport(from, to) }
    suspend fun getCallsReport(from: String? = null, to: String? = null)            = call { api.getCallsReport(from, to) }
    suspend fun getEarningsReport(from: String? = null, to: String? = null, userId: String? = null) = call { api.getEarningsReport(from, to, userId) }

    // ── Notifications ─────────────────────────────────────────────────────

    suspend fun getNotifications(unreadOnly: Boolean? = null)       = call { api.getNotifications(unreadOnly) }
    suspend fun markAllRead()                                        = call { api.markAllRead() }
    suspend fun markRead(id: String)                                = call { api.markRead(id) }

    // ── Bookings ─────────────────────────────────────────────────────────

    suspend fun getBookings(status: String = "pending")             = call { api.getBookings(status) }
    suspend fun confirmBooking(id: String, assignedTo: String?)     = call { api.confirmBooking(id, buildMap { if (assignedTo != null) put("assigned_to", assignedTo) }) }
    suspend fun cancelBooking(id: String, reason: String?)          = call { api.cancelBooking(id, buildMap { if (reason != null) put("reason", reason) }) }
    suspend fun getWidgetEmbedCode(companyId: String)               = call { api.getWidgetEmbedCode(companyId) }

    // ── Uploads ───────────────────────────────────────────────────────────

    suspend fun uploadFile(part: okhttp3.MultipartBody.Part, purpose: String? = "photos", entityType: String? = null, entityId: String? = null, clientId: String? = null) =
        call { api.uploadFile(part, purpose, entityType, entityId, clientId) }

    suspend fun getUploads(entityType: String, entityId: String, purpose: String? = null) =
        call { api.getUploads(entityType, entityId, purpose) }

    suspend fun deleteUpload(filename: String) =
        call { api.deleteUpload(filename) }

    // ── Payroll ──────────────────────────────────────────────────────────

    suspend fun getPayrollSummary(params: Map<String, String>)                   = call { api.getPayrollSummary(params) }
    suspend fun markEarningsPaid(body: Map<String, Any?>)                        = call { api.markEarningsPaid(body) }
    suspend fun getPermissionSchema()                                            = call { api.getPermissionSchema() }
    suspend fun getJobReport(params: Map<String, String>)                        = call { api.getJobReport(params) }
    // P2.27 (Bundle 4): new per-actor reports (reference columns, same as web + report PDFs).
    suspend fun exportActorReport(actorType: String, id: String, params: Map<String, String>) =
        if (actorType == "self") call { api.exportSelfReport(params) } else call { api.exportActorReport(actorType, id, params) }
    suspend fun sendActorReport(actorType: String, id: String, body: Map<String, Any?>) = call { api.sendActorReport(actorType, id, body) }
    suspend fun settleSource(id: String, body: Map<String, Any?>) = call { api.settleSource(id, body) }
    suspend fun getBalances(params: Map<String, String>) = call { api.getBalances(params) }
    suspend fun getActorReport(actorType: String, id: String, params: Map<String, String>) = call {
        when (actorType) {
            "roster"  -> api.getActorReportRoster(id, params)
            "source"  -> api.getActorReportSource(id, params)
            "partner" -> api.getActorReportPartner(id, params)
            "self"    -> api.getActorReportSelf(params)
            else       -> api.getActorReportTech(id, params)   // user tech
        }
    }
    suspend fun getProfitBySource(params: Map<String, String>)                   = call { api.getProfitBySource(params) }
    suspend fun getProfitRules()                                                 = call { api.getProfitRules() }
    suspend fun createProfitRule(data: Map<String, Any?>)                        = call { api.createProfitRule(data) }
    suspend fun updateProfitRule(id: String, data: Map<String, Any?>)            = call { api.updateProfitRule(id, data) }
    suspend fun deleteProfitRule(id: String)                                     = call { api.deleteProfitRule(id) }
    suspend fun getBonuses(userId: String? = null)                               = call { api.getBonuses(userId) }
    suspend fun addBonus(data: Map<String, Any?>)                                = call { api.addBonus(data) }
    suspend fun deleteBonus(id: String)                                          = call { api.deleteBonus(id) }
    suspend fun getDeductions(userId: String? = null)                            = call { api.getDeductions(userId) }
    suspend fun addDeduction(data: Map<String, Any?>)                            = call { api.addDeduction(data) }
    suspend fun deleteDeduction(id: String)                                      = call { api.deleteDeduction(id) }
    suspend fun recalculateJobEarnings(jobId: String)                            = call { api.recalculateJobEarnings(jobId) }

    // ── Reimbursements ─────────────────────────────────────────────────
    suspend fun getReimbursements(userId: String? = null, status: String? = null) =
        call { api.getReimbursements(userId, status) }

    suspend fun approveReimbursement(id: String) = call { api.approveReimbursement(id) }
    suspend fun payReimbursement(id: String)      = call { api.payReimbursement(id) }

    // ── Tech pay settings ──────────────────────────────────────────────
    suspend fun getTechPaySettings(userId: String) = call { api.getTechPaySettings(userId) }

    suspend fun updateTechPaySettings(userId: String, data: Map<String, Any?>) =
        call { api.updateTechPaySettings(userId, data) }

    // ── Profit simulator ───────────────────────────────────────────────
    suspend fun simulateProfit(data: Map<String, Any?>) = call { api.simulateProfit(data) }

    // P2.5: sendPayrollReport removed — phantom (payroll/send-report/{userId} has no backend route).

    // ── Get single user ─────────────────────────────────────────────────
    suspend fun getUser(id: String) = call { api.getUser(id) }

    // ── Full user profile save ──────────────────────────────────────────
    suspend fun saveUserProfile(id: String, data: Map<String, Any?>) =
        call { api.updateUser(id, data) }

    // ── Ticket parsing ──────────────────────────────────────────────────
    suspend fun parseTicket(text: String) = call { api.parseTicket(mapOf("text" to text)) }
    suspend fun voiceLines(text: String, docType: String) = call { api.voiceLines(mapOf("text" to text, "doc_type" to docType)) }
    suspend fun aiUsage() = call { api.aiUsage() }

    // ── Contractor Network ───────────────────────────────────────────────
    suspend fun getMyNetworkId()                                   = call { api.getMyNetworkId() }
    suspend fun getConnections()                                   = call { api.getConnections() }
    suspend fun getActiveConnectionsSimple()                       = call { api.getActiveConnectionsSimple() }
    suspend fun getConnection(id: String)                          = call { api.getConnection(id) }
    suspend fun inviteConnection(body: Map<String, Any?>)          = call { api.inviteConnection(body) }
    suspend fun respondConnection(id: String, action: String)      = call { api.respondConnection(id, mapOf("action" to action)) }
    suspend fun pauseConnection(id: String)                        = call { api.pauseConnection(id) }
    suspend fun setPartnerPermissions(id: String, body: Map<String, Boolean>) = call { api.setPartnerPermissions(id, body) }   // QA#41
    suspend fun proposeAgreement(body: Map<String, Any?>)          = call { api.proposeAgreement(body) }
    suspend fun getAgreements(connectionId: String)                = call { api.getAgreements(connectionId) }
    suspend fun respondAgreement(id: String, body: Map<String, Any?>) = call { api.respondAgreement(id, body) }
    suspend fun searchCompanies(q: String, type: String)           = call { api.searchCompanies(q, type) }
    suspend fun getPartnerReport(id: String, dateFrom: String? = null, dateTo: String? = null) =
        call { api.getPartnerReport(id, dateFrom, dateTo) }
    suspend fun sendPartnerReport(id: String, body: Map<String, Any?>) = call { api.sendPartnerReport(id, body) }

    // ── Job partner sharing ───────────────────────────────────────────────
    suspend fun sendJobToPartner(jobId: String, body: Map<String, Any?>) = call { api.sendJobToPartner(jobId, body) }
    suspend fun confirmPartnerStatus(jobId: String, action: String)      = call { api.confirmPartnerStatus(jobId, mapOf("action" to action)) }
    suspend fun getPartnerJobs()                                         = call { api.getJobs(partnerView = true) }

    suspend fun getCompanyRaw(): Result<Map<String, Any>> = call { api.getCompanyMap() }

    // ── Booking Settings ──────────────────────────────────────────────────
    @Suppress("UNCHECKED_CAST")
    suspend fun getBookingSettings(): Result<BookingSettings> {
        return when (val r = call { api.getBookingSettings() }) {
            is Result.Success -> Result.Success(mapToBookingSettings(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun updateBookingSettings(
        enabled: Boolean? = null,
        companyDisplayName: String? = null,
        companyTagline: String? = null,
        primaryColor: String? = null,
        workingDays: List<String>? = null,
        timeWindows: List<Map<String, Any>>? = null,
        maxBookingsPerWindow: Int? = null,
        serviceAreaZips: String? = null,
        serviceAreas: List<ServiceArea>? = null,
        services: List<String>? = null,
        confirmationMessage: String? = null,
        reminderEnabled: Boolean? = null,
        reminderHoursBefore: Int? = null,
        reminderMethod: String? = null,
        techReminderMinutes: Int? = null,
        followupEnabled: Boolean? = null,
        followupDaysAfter: Int? = null,
        followupRepeatEvery: Int? = null,
        followupMaxReminders: Int? = null,
        followupMethod: String? = null
    ): Result<BookingSettings> {
        val body = buildMap<String, Any?> {
            enabled?.let { put("enabled", it) }
            companyDisplayName?.let { put("company_display_name", it) }
            companyTagline?.let { put("company_tagline", it) }
            primaryColor?.let { put("primary_color", it) }
            workingDays?.let { put("working_days", it) }
            timeWindows?.let { put("time_windows", it) }
            maxBookingsPerWindow?.let { put("max_bookings_per_window", it) }
            serviceAreaZips?.let { put("service_area_zips", it) }
            serviceAreas?.let { list ->
                put("service_areas", list.map { sa ->
                    mapOf("zip_code" to sa.zipCode, "radius_miles" to sa.radiusMiles, "label" to sa.label)
                })
            }
            services?.let { put("services", it) }
            confirmationMessage?.let { put("confirmation_message", it) }
            reminderEnabled?.let { put("reminder_enabled", it) }
            reminderHoursBefore?.let { put("reminder_hours_before", it) }
            reminderMethod?.let { put("reminder_method", it) }
            techReminderMinutes?.let { put("tech_reminder_minutes", it) }
            followupEnabled?.let { put("followup_enabled", it) }
            followupDaysAfter?.let { put("followup_days_after", it) }
            followupRepeatEvery?.let { put("followup_repeat_every", it) }
            followupMaxReminders?.let { put("followup_max_reminders", it) }
            followupMethod?.let { put("followup_method", it) }
        }
        return when (val r = call { api.updateBookingSettings(body) }) {
            is Result.Success -> Result.Success(mapToBookingSettings(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun mapToBookingSettings(m: Map<String, Any>): BookingSettings {
        val rawWindows = m["time_windows"] as? List<*> ?: emptyList<Any>()
        val windows = rawWindows.filterIsInstance<Map<String, Any>>().map { w ->
            TimeWindow(
                id      = w["id"] as? String ?: "",
                label   = w["label"] as? String ?: "",
                time    = w["time"] as? String ?: "",
                enabled = w["enabled"] as? Boolean ?: true
            )
        }
        val rawServiceAreas = m["service_areas"] as? List<*> ?: emptyList<Any>()
        val serviceAreas = rawServiceAreas.filterIsInstance<Map<String, Any>>().map { sa ->
            ServiceArea(
                zipCode     = sa["zip_code"] as? String ?: "",
                radiusMiles = sa["radius_miles"].asInt() ?: 25,
                label       = sa["label"] as? String
            )
        }
        val rawServices = m["services"] as? List<*> ?: emptyList<Any>()
        val rawDays = m["working_days"] as? List<*> ?: emptyList<Any>()
        return BookingSettings(
            id                   = m["id"] as? String,
            enabled              = m["enabled"] as? Boolean ?: false,
            companyDisplayName   = m["company_display_name"] as? String,
            companyTagline       = m["company_tagline"] as? String,
            primaryColor         = m["primary_color"] as? String ?: "#1A73E8",
            workingDays          = rawDays.filterIsInstance<String>(),
            timeWindows          = windows,
            maxBookingsPerWindow = m["max_bookings_per_window"].asInt() ?: 3,
            serviceAreaZips      = m["service_area_zips"] as? String ?: "",
            serviceAreas         = serviceAreas,
            services             = rawServices.filterIsInstance<String>(),
            confirmationMessage  = m["confirmation_message"] as? String
                                   ?: "Thank you! We will confirm your appointment shortly.",
            reminderEnabled      = m["reminder_enabled"] as? Boolean ?: true,
            reminderHoursBefore  = m["reminder_hours_before"].asInt() ?: 24,
            reminderMethod       = m["reminder_method"] as? String ?: "email",
            techReminderMinutes  = m["tech_reminder_minutes"].asInt() ?: 0,
            followupEnabled      = m["followup_enabled"] as? Boolean ?: false,
            followupDaysAfter    = m["followup_days_after"].asInt() ?: 3,
            followupRepeatEvery  = m["followup_repeat_every"].asInt() ?: 7,
            followupMaxReminders = m["followup_max_reminders"].asInt() ?: 3,
            followupMethod       = m["followup_method"] as? String ?: "email"
        )
    }

    // ── Review Platforms ──────────────────────────────────────────────────
    @Suppress("UNCHECKED_CAST")
    suspend fun getReviewRequest() = call { api.getReviewRequest() }
    // Written out here because the shared converter drops nulls, and max_age_days null means off.
    suspend fun setReviewRequest(changes: Map<String, Any?>) = call {
        api.setReviewRequest(com.google.gson.GsonBuilder().serializeNulls().create().toJson(changes).toRequestBody("application/json".toMediaTypeOrNull()))
    }

    suspend fun getReviewPlatforms(): Result<List<ReviewPlatform>> {
        return when (val r = call { api.getReviewPlatforms() }) {
            is Result.Success -> Result.Success(r.data.map { m -> mapToReviewPlatform(m) })
            is Result.Error   -> Result.Error(r.message)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun mapToReviewPlatform(m: Map<String, Any>) = ReviewPlatform(
        id        = m["id"] as? String ?: "",
        // QA#87: GET returns the column platform_name (POST/PUT take name); was always blank
        name      = (m["name"] ?: m["platform_name"]) as? String ?: "",
        url       = m["url"] as? String ?: "",
        isDefault = m["is_default"] as? Boolean ?: false,
        isActive  = m["is_active"] as? Boolean ?: true,
        createdAt = m["created_at"] as? String
    )

    suspend fun createReviewPlatform(name: String, url: String, isDefault: Boolean, isActive: Boolean): Result<ReviewPlatform> {
        return when (val r = call { api.createReviewPlatform(mapOf("name" to name, "url" to url, "is_default" to isDefault, "is_active" to isActive)) }) {
            is Result.Success -> Result.Success(mapToReviewPlatform(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    suspend fun updateReviewPlatform(id: String, name: String? = null, url: String? = null, isDefault: Boolean? = null, isActive: Boolean? = null): Result<ReviewPlatform> {
        val body = buildMap<String, Any?> {
            name?.let { put("name", it) }
            url?.let { put("url", it) }
            isDefault?.let { put("is_default", it) }
            isActive?.let { put("is_active", it) }
        }
        return when (val r = call { api.updateReviewPlatform(id, body) }) {
            is Result.Success -> Result.Success(mapToReviewPlatform(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    suspend fun deleteReviewPlatform(id: String) = call { api.deleteReviewPlatform(id) }

    // ── Job Sources ───────────────────────────────────────────────────────────

    @Suppress("UNCHECKED_CAST")
    suspend fun getSourceContacts(): Result<List<JobSource>> {
        return when (val r = call { api.getSourceContacts() }) {
            is Result.Success -> Result.Success(r.data.map { mapToJobSource(it) })
            is Result.Error   -> Result.Error(r.message)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun mapToJobSource(m: Map<String, Any>) = JobSource(
        id                  = m["id"] as? String ?: "",
        name                = m["name"] as? String ?: "",
        companyName         = m["company_name"] as? String,
        phone               = m["phone"] as? String,
        email               = m["email"] as? String,
        profitAllocationPct = m["profit_allocation_pct"].asDouble() ?: 0.0,
        sendUpdates         = m["send_updates"] as? Boolean ?: true,
        sendClosings        = m["send_closings"] as? Boolean ?: true,
        notes               = m["notes"] as? String,
        isActive            = m["is_active"] as? Boolean ?: true,
        contactName         = m["contact_name"] as? String,
        leadPhones          = (m["lead_phones"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList(),
        payMethod           = m["pay_method"] as? String,
        payDetails          = m["pay_details"] as? String,
        autoDispatch        = m["auto_dispatch"] as? Boolean ?: false,
        notify              = com.ultimatepro.domain.model.SOURCE_NOTIFY_EVENTS.associate { (e, _) -> e to ((m["notify_$e"] as? String) ?: "manual") }
    )

    // { pay_methods: [...], can_see_rates: bool } for the job source profile form.
    suspend fun getSourceMeta(): Result<Map<String, Any>> = call { api.getSourceMeta() }

    suspend fun createSourceContactBody(body: Map<String, Any?>): Result<JobSource> {
        return when (val r = call { api.createSourceContact(body) }) {
            is Result.Success -> Result.Success(mapToJobSource(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    suspend fun createSourceContact(
        name: String, companyName: String? = null, phone: String? = null, email: String? = null,
        profitAllocationPct: Double = 0.0, sendUpdates: Boolean = true, sendClosings: Boolean = true,
        notes: String? = null
    ): Result<JobSource> {
        val body = buildMap<String, Any?> {
            put("name", name); put("company_name", companyName); put("phone", phone)
            put("email", email); put("profit_allocation_pct", profitAllocationPct)
            put("send_updates", sendUpdates); put("send_closings", sendClosings); put("notes", notes)
        }
        return when (val r = call { api.createSourceContact(body) }) {
            is Result.Success -> Result.Success(mapToJobSource(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    suspend fun updateSourceContact(id: String, body: Map<String, Any?>): Result<JobSource> {
        return when (val r = call { api.updateSourceContact(id, body) }) {
            is Result.Success -> Result.Success(mapToJobSource(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    suspend fun deleteSourceContact(id: String) = call { api.deleteSourceContact(id) }

    // ── Ad Channels ───────────────────────────────────────────────────────────

    @Suppress("UNCHECKED_CAST")
    suspend fun getAdChannels(): Result<List<AdChannel>> {
        return when (val r = call { api.getAdChannels() }) {
            is Result.Success -> Result.Success(r.data.map { mapToAdChannel(it) })
            is Result.Error   -> Result.Error(r.message)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun mapToAdChannel(m: Map<String, Any>) = AdChannel(
        id           = m["id"] as? String ?: "",
        name         = m["name"] as? String ?: "",
        isCustom     = m["is_custom"] as? Boolean ?: false,
        isActive     = m["is_active"] as? Boolean ?: true,
        displayOrder = m["display_order"].asInt() ?: 0
    )

    suspend fun createAdChannel(name: String): Result<AdChannel> {
        return when (val r = call { api.createAdChannel(mapOf("name" to name)) }) {
            is Result.Success -> Result.Success(mapToAdChannel(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    suspend fun updateAdChannel(id: String, name: String? = null, isActive: Boolean? = null): Result<AdChannel> {
        val body = buildMap<String, Any?> {
            name?.let { put("name", it) }
            isActive?.let { put("is_active", it) }
        }
        return when (val r = call { api.updateAdChannel(id, body) }) {
            is Result.Success -> Result.Success(mapToAdChannel(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    // ── Commission Rules ──────────────────────────────────────────────────────

    @Suppress("UNCHECKED_CAST")
    suspend fun getCommissionRules(): Result<List<CommissionRule>> {
        return when (val r = call { api.getCommissionRules() }) {
            is Result.Success -> Result.Success(r.data.map { mapToCommissionRule(it) })
            is Result.Error   -> Result.Error(r.message)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun mapToCommissionRule(m: Map<String, Any>) = CommissionRule(
        id                = m["id"] as? String ?: "",
        ruleType          = m["rule_type"] as? String ?: "default",
        jobSourceId       = m["job_source_id"] as? String,
        jobSourceName     = m["job_source_name"] as? String,
        adChannelId       = m["ad_channel_id"] as? String,
        adChannelName     = m["ad_channel_name"] as? String,
        techCommissionPct = m["tech_commission_pct"].asDouble() ?: 0.0,
        notes             = m["notes"] as? String
    )

    suspend fun upsertCommissionRule(
        ruleType: String, jobSourceId: String? = null, adChannelId: String? = null,
        techCommissionPct: Double, notes: String? = null
    ): Result<CommissionRule> {
        val body = buildMap<String, Any?> {
            put("rule_type", ruleType)
            put("job_source_id", jobSourceId)
            put("ad_channel_id", adChannelId)
            put("tech_commission_pct", techCommissionPct)
            put("notes", notes)
        }
        return when (val r = call { api.upsertCommissionRule(body) }) {
            is Result.Success -> Result.Success(mapToCommissionRule(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    suspend fun deleteCommissionRule(id: String) = call { api.deleteCommissionRule(id) }

    @Suppress("UNCHECKED_CAST")
    suspend fun resolveCommissionForJob(jobId: String): Result<ResolvedCommission> {
        return when (val r = call { api.resolveCommissionForJob(jobId) }) {
            is Result.Success -> {
                val m = r.data
                Result.Success(ResolvedCommission(
                    pct        = m["pct"].asDouble(),
                    ruleType   = m["rule_type"] as? String,
                    sourceName = m["source_name"] as? String,
                    isDefault  = m["is_default"] as? Boolean ?: false
                ))
            }
            is Result.Error -> Result.Error(r.message)
        }
    }

    // ── Source Report ─────────────────────────────────────────────────────────

    @Suppress("UNCHECKED_CAST")
    suspend fun getSourceReport(dateFrom: String? = null, dateTo: String? = null): Result<SourceReport> {
        return when (val r = call { api.getSourceReport(dateFrom, dateTo) }) {
            is Result.Success -> {
                val m = r.data
                fun parseRows(key: String, includePct: Boolean): List<SourceReportRow> =
                    (m[key] as? List<*>)?.filterIsInstance<Map<String, Any>>()?.map { row ->
                        SourceReportRow(
                            sourceName          = row["source_name"] as? String ?: "",
                            jobCount            = row["job_count"].asInt() ?: 0,
                            totalRevenue        = row["total_revenue"].asDouble() ?: 0.0,
                            avgTicket           = row["avg_ticket"].asDouble() ?: 0.0,
                            profitAllocationPct = if (includePct) row["profit_allocation_pct"].asDouble() else null
                        )
                    } ?: emptyList()
                Result.Success(SourceReport(
                    network          = parseRows("network", false),
                    externalContacts = parseRows("external_contacts", true),
                    ownCompany       = parseRows("own_company", false)
                ))
            }
            is Result.Error -> Result.Error(r.message)
        }
    }

    // ── Inventory ─────────────────────────────────────────────────────────────

    @Suppress("UNCHECKED_CAST")
    suspend fun getInventorySettings(): Result<InventorySettings> {
        return when (val r = call { api.getInventorySettings() }) {
            is Result.Success -> Result.Success(mapToInventorySettings(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    suspend fun updateInventorySettings(enabled: Boolean): Result<InventorySettings> {
        return when (val r = call { api.updateInventorySettings(mapOf("enabled" to enabled)) }) {
            is Result.Success -> Result.Success(mapToInventorySettings(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    private fun mapToInventorySettings(m: Map<String, Any>) = InventorySettings(
        id      = m["id"] as? String,
        enabled = m["enabled"] as? Boolean ?: false
    )

    @Suppress("UNCHECKED_CAST")
    suspend fun getWarehouseInventory(): Result<List<InventoryItem>> {
        return when (val r = call { api.getWarehouseInventory() }) {
            is Result.Success -> Result.Success(r.data.map { mapToInventoryItem(it) })
            is Result.Error   -> Result.Error(r.message)
        }
    }

    suspend fun upsertWarehouseItem(pricebookItemId: String, qtyOnHand: Int, minQty: Int) =
        call { api.upsertWarehouseItem(mapOf("pricebook_item_id" to pricebookItemId, "qty_on_hand" to qtyOnHand, "min_qty" to minQty)) }

    suspend fun updateWarehouseItem(itemId: String, qtyOnHand: Int? = null, minQty: Int? = null) =
        call { api.updateWarehouseItem(itemId, buildMap { qtyOnHand?.let { put("qty_on_hand", it) }; minQty?.let { put("min_qty", it) } }) }

    @Suppress("UNCHECKED_CAST")
    suspend fun getTrucks(): Result<List<Truck>> {
        return when (val r = call { api.getTrucks() }) {
            is Result.Success -> Result.Success(r.data.map { mapToTruck(it) })
            is Result.Error   -> Result.Error(r.message)
        }
    }

    private fun mapToTruck(m: Map<String, Any>) = Truck(
        id               = m["id"] as? String ?: "",
        name             = m["name"] as? String ?: "",
        assignedToId     = m["assigned_to_id"] as? String,
        assignedToType   = m["assigned_to_type"] as? String,
        assignedToName   = m["assigned_to_name"] as? String,
        isActive         = m["is_active"] as? Boolean ?: true,
        itemCount        = m["item_count"].asInt() ?: 0,
        lowStockCount    = m["low_stock_count"].asInt() ?: 0
    )

    suspend fun createTruck(name: String, assignedToId: String?, assignedToType: String?, assignedToName: String?): Result<Truck> {
        return when (val r = call { api.createTruck(mapOf("name" to name, "assigned_to_id" to assignedToId, "assigned_to_type" to assignedToType, "assigned_to_name" to assignedToName)) }) {
            is Result.Success -> Result.Success(mapToTruck(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    suspend fun updateTruck(id: String, body: Map<String, Any?>): Result<Truck> {
        return when (val r = call { api.updateTruck(id, body) }) {
            is Result.Success -> Result.Success(mapToTruck(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    suspend fun deleteTruck(id: String) = call { api.deleteTruck(id) }

    @Suppress("UNCHECKED_CAST")
    suspend fun getTruckStock(truckId: String): Result<List<InventoryItem>> {
        return when (val r = call { api.getTruckStock(truckId) }) {
            is Result.Success -> Result.Success(r.data.map { mapToInventoryItem(it) })
            is Result.Error   -> Result.Error(r.message)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun mapToInventoryItem(m: Map<String, Any>) = InventoryItem(
        id              = m["id"] as? String ?: "",
        pricebookItemId = m["pricebook_item_id"] as? String ?: "",
        itemName        = m["item_name"] as? String ?: "",
        sku             = m["sku"] as? String,
        unitCost        = m["unit_cost"].asDouble() ?: 0.0,
        qtyOnHand       = m["qty_on_hand"].asInt() ?: 0,
        minQty          = m["min_qty"].asInt() ?: 0,
        isPermanent     = m["is_permanent"] as? Boolean ?: false,
        isLowStock      = m["is_low_stock"] as? Boolean ?: false
    )

    suspend fun upsertTruckStockItem(truckId: String, pricebookItemId: String, qtyOnHand: Int, minQty: Int, isPermanent: Boolean) =
        call { api.upsertTruckStockItem(truckId, mapOf("pricebook_item_id" to pricebookItemId, "qty_on_hand" to qtyOnHand, "min_qty" to minQty, "is_permanent" to isPermanent)) }

    suspend fun updateTruckStockItem(truckId: String, itemId: String, qtyOnHand: Int? = null, minQty: Int? = null, isPermanent: Boolean? = null) =
        call { api.updateTruckStockItem(truckId, itemId, buildMap { qtyOnHand?.let { put("qty_on_hand", it) }; minQty?.let { put("min_qty", it) }; isPermanent?.let { put("is_permanent", it) } }) }

    suspend fun deleteTruckStockItem(truckId: String, itemId: String) = call { api.deleteTruckStockItem(truckId, itemId) }

    suspend fun sendItemsToTruck(truckId: String, items: List<Map<String, Any?>>) =
        call { api.sendItemsToTruck(truckId, mapOf("items" to items)) }

    suspend fun returnItemsFromTruck(truckId: String, items: List<Map<String, Any?>>) =
        call { api.returnItemsFromTruck(truckId, mapOf("items" to items)) }

    @Suppress("UNCHECKED_CAST")
    suspend fun getRestockRequests(status: String? = null): Result<List<RestockRequest>> {
        return when (val r = call { api.getRestockRequests(status) }) {
            is Result.Success -> Result.Success(r.data.map { mapToRestockRequest(it) })
            is Result.Error   -> Result.Error(r.message)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun mapToRestockRequest(m: Map<String, Any>) = RestockRequest(
        id                = m["id"] as? String ?: "",
        truckId           = m["truck_id"] as? String ?: "",
        truckName         = m["truck_name"] as? String,
        requestedByName   = m["requested_by_name"] as? String,
        status            = m["status"] as? String ?: "pending",
        notes             = m["notes"] as? String,
        createdAt         = m["created_at"] as? String,
        fulfilledAt       = m["fulfilled_at"] as? String,
        items             = (m["items"] as? List<*>)?.filterIsInstance<Map<String, Any>>()?.map { item ->
            RestockRequestItem(
                id               = item["id"] as? String ?: "",
                pricebookItemId  = item["pricebook_item_id"] as? String ?: "",
                itemName         = item["item_name"] as? String ?: "",
                qtyRequested     = item["qty_requested"].asInt() ?: 0,
                qtyFulfilled     = item["qty_fulfilled"].asInt() ?: 0
            )
        } ?: emptyList()
    )

    suspend fun createRestockRequest(truckId: String, notes: String?, items: List<Map<String, Any?>>) =
        call { api.createRestockRequest(mapOf("truck_id" to truckId, "notes" to notes, "items" to items)) }

    suspend fun fulfillRestockRequest(id: String, items: List<Map<String, Any?>>) =
        call { api.fulfillRestockRequest(id, mapOf("items" to items)) }

    suspend fun deductJobParts(jobId: String, truckId: String, items: List<Map<String, Any?>>) =
        call { api.deductJobParts(jobId, mapOf("truck_id" to truckId, "items" to items)) }

    @Suppress("UNCHECKED_CAST")
    suspend fun getTechTruck(userId: String): Result<Truck?> {
        return when (val r = call { api.getTechTruck(userId) }) {
            is Result.Success -> Result.Success(r.data?.let { mapToTruck(it) })
            is Result.Error   -> Result.Error(r.message)
        }
    }

    // ── Membership Plans ──────────────────────────────────────────────────────

    @Suppress("UNCHECKED_CAST")
    suspend fun getMembershipPlans(): Result<List<MembershipPlan>> {
        return when (val r = call { api.getMembershipPlans() }) {
            is Result.Success -> Result.Success(r.data.map { mapToMembershipPlan(it) })
            is Result.Error   -> Result.Error(r.message)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun mapToMembershipPlan(m: Map<String, Any>) = MembershipPlan(
        id          = m["id"] as? String ?: "",
        name        = m["name"] as? String ?: "",
        description = m["description"] as? String,
        frequency   = m["frequency"] as? String ?: "monthly",
        price       = m["price"].asDouble() ?: 0.0,
        isActive    = m["is_active"] as? Boolean ?: true
    )

    suspend fun createMembershipPlan(name: String, description: String?, frequency: String, price: Double): Result<MembershipPlan> {
        return when (val r = call { api.createMembershipPlan(mapOf("name" to name, "description" to description, "frequency" to frequency, "price" to price)) }) {
            is Result.Success -> Result.Success(mapToMembershipPlan(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    suspend fun updateMembershipPlan(id: String, name: String, description: String?, frequency: String, price: Double, isActive: Boolean): Result<MembershipPlan> {
        return when (val r = call { api.updateMembershipPlan(id, mapOf("name" to name, "description" to description, "frequency" to frequency, "price" to price, "is_active" to isActive)) }) {
            is Result.Success -> Result.Success(mapToMembershipPlan(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    suspend fun deleteMembershipPlan(id: String) = call { api.deleteMembershipPlan(id) }

    // ── Customer Memberships ──────────────────────────────────────────────────

    @Suppress("UNCHECKED_CAST")
    suspend fun getCustomerMemberships(customerId: String): Result<List<CustomerMembership>> {
        return when (val r = call { api.getCustomerMemberships(customerId) }) {
            is Result.Success -> Result.Success(r.data.map { mapToCustomerMembership(it) })
            is Result.Error   -> Result.Error(r.message)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun mapToCustomerMembership(m: Map<String, Any>) = CustomerMembership(
        id            = m["id"] as? String ?: "",
        customerId    = m["customer_id"] as? String ?: "",
        planId        = m["plan_id"] as? String,
        planName      = m["plan_name"] as? String ?: "",
        planFrequency = m["plan_frequency"] as? String ?: "monthly",
        planPrice     = m["plan_price"].asDouble() ?: 0.0,
        status        = m["status"] as? String ?: "active",
        startDate     = m["start_date"] as? String ?: "",
        nextJobDate   = m["next_job_date"] as? String,
        notes         = m["notes"] as? String
    )

    suspend fun createCustomerMembership(customerId: String, planId: String, startDate: String? = null, endDate: String? = null, renewalDate: String? = null, notes: String? = null): Result<CustomerMembership> {
        val body = mapOf("plan_id" to planId, "start_date" to startDate, "end_date" to endDate, "renewal_date" to renewalDate, "notes" to notes)
        android.util.Log.d("MembershipRepo", "createCustomerMembership customerId=$customerId body=$body")
        return when (val r = call { api.createCustomerMembership(customerId, body) }) {
            is Result.Success -> Result.Success(mapToCustomerMembership(r.data))
            is Result.Error   -> {
                android.util.Log.e("MembershipRepo", "createCustomerMembership failed: code=${r.code} message=${r.message}")
                Result.Error(r.message, r.code)
            }
        }
    }

    suspend fun updateCustomerMembership(id: String, status: String? = null, nextJobDate: String? = null, notes: String? = null): Result<CustomerMembership> {
        return when (val r = call { api.updateCustomerMembership(id, mapOf("status" to status, "next_job_date" to nextJobDate, "notes" to notes)) }) {
            is Result.Success -> Result.Success(mapToCustomerMembership(r.data))
            is Result.Error   -> Result.Error(r.message)
        }
    }

    suspend fun deleteCustomerMembership(id: String) = call { api.deleteCustomerMembership(id) }

    suspend fun createNextMembershipJob(membershipId: String, description: String? = null, techId: String? = null) =
        call { api.createNextMembershipJob(membershipId, mapOf("description" to description, "tech_id" to techId)) }

    @Suppress("UNCHECKED_CAST")
    suspend fun getMembershipsDueSoon(): Result<List<MembershipDueSoon>> {
        return when (val r = call { api.getMembershipsDueSoon() }) {
            is Result.Success -> Result.Success(r.data.map { m ->
                MembershipDueSoon(
                    id            = m["id"] as? String ?: "",
                    customerId    = m["customer_id"] as? String ?: "",
                    planName      = m["plan_name"] as? String ?: "",
                    planFrequency = m["plan_frequency"] as? String ?: "",
                    nextJobDate   = m["next_job_date"] as? String,
                    firstName     = m["first_name"] as? String ?: "",
                    lastName      = m["last_name"] as? String ?: "",
                    address       = m["address"] as? String,
                    city          = m["city"] as? String,
                    state         = m["state"] as? String
                )
            })
            is Result.Error -> Result.Error(r.message)
        }
    }

    // ── SMS Conversations ─────────────────────────────────────────────────────
    suspend fun getSmsConversations(): Result<List<SmsConversation>>      = call { api.getSmsConversations() }
    // Endpoint now returns { conversation, messages }; unwrap .messages so callers
    // (PhoneScreens) still get the message list unchanged. The name keeps coming from
    // the cached conversation list (threadConversation); the response's conversation is
    // available too as a fallback.
    suspend fun getConversationMessages(conversationId: String): Result<List<SmsMessage>> =
        when (val r = call { api.getConversationMessages(conversationId) }) {
            is Result.Success -> Result.Success(r.data.messages)
            is Result.Error   -> Result.Error(r.message)
        }
    /** QA#80: the thread endpoint also returns the conversation (name, phone). */
    suspend fun getConversationThread(conversationId: String): Result<ThreadResponse> =
        call { api.getConversationMessages(conversationId) }
    suspend fun sendSmsReply(conversationId: String, message: String, jobId: String? = null): Result<SmsMessage> =
        call { api.sendSmsReply(conversationId, buildMap { put("message", message); if (!jobId.isNullOrBlank()) put("job_id", jobId) }) }
    suspend fun getCustomerMessages(customerId: String): Result<List<SmsMessage>> = call { api.getCustomerMessages(customerId) }
    suspend fun getJobMessages(jobId: String): Result<List<SmsMessage>>   = call { api.getJobMessages(jobId) }

    // ── Timesheets ────────────────────────────────────────────────────────────
    suspend fun clockIn(): Result<Timesheet>                          = call { api.clockIn() }
    suspend fun clockOut(): Result<Timesheet>                         = call { api.clockOut() }
    suspend fun getTodayTimesheet(): Result<Timesheet>                = call { api.getTodayTimesheet() }
    suspend fun getTimesheetStatus(): Result<TimesheetStatus>         = call { api.getTimesheetStatus() }
    suspend fun getTimesheetReport(startDate: String, endDate: String, userId: String? = null): Result<TimesheetReport> =
        call { api.getTimesheetReport(startDate, endDate, userId) }

    // ── Import Wizard ────────────────────────────────────────────────────────
    suspend fun previewImport(fileBytes: ByteArray, fileName: String, type: String): Result<ImportPreviewResponse> {
        val mediaType  = "application/octet-stream".toMediaTypeOrNull()
        val requestFile = fileBytes.toRequestBody(mediaType)
        val filePart    = MultipartBody.Part.createFormData("file", fileName, requestFile)
        val typePart    = type.toRequestBody("text/plain".toMediaTypeOrNull())
        return call { api.previewImport(filePart, typePart) }
    }

    suspend fun executeImport(request: ImportExecuteRequest): Result<ImportResultResponse> =
        call { api.executeImport(request) }

    // ── Report CSV Export ─────────────────────────────────────────────────────
    // format = "pdf" | "csv" (every export offers both, same as web).
    suspend fun exportTimesheetCsv(start: String, end: String, userId: String? = null, format: String = "csv") = call { api.exportTimesheetCsv(start, end, userId, format) }
    suspend fun exportRevenueCsv(from: String? = null, to: String? = null, format: String = "csv") = call { api.exportRevenueCsv(from, to, format) }
    suspend fun exportJobsCsv(from: String? = null, to: String? = null, format: String = "csv")    = call { api.exportJobsCsv(from, to, format) }
    suspend fun exportEarningsCsv(from: String? = null, to: String? = null, format: String = "csv") = call { api.exportEarningsCsv(from, to, null, format) }
    suspend fun exportSourcesReport(from: String? = null, to: String? = null, format: String = "csv") = call { api.exportSourcesReport(from, to, format) }

    // ── QuickBooks Online ─────────────────────────────────────────────────────
    suspend fun getQboStatus()      = call { api.getQboStatus() }
    suspend fun getQboConnectUrl()  = call { api.getQboConnectUrl() }
    suspend fun syncQboCustomers()  = call { api.syncQboCustomers() }
    suspend fun syncQboInvoices()   = call { api.syncQboInvoices() }
    suspend fun syncQboPayments()   = call { api.syncQboPayments() }
    suspend fun syncQboAll()        = call { api.syncQboAll() }
    suspend fun disconnectQbo()     = call { api.disconnectQbo() }
}
