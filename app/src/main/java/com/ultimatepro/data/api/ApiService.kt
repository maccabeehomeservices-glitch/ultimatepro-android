package com.ultimatepro.data.api

import com.ultimatepro.domain.model.*
import okhttp3.MultipartBody
import retrofit2.Response
import retrofit2.http.*

interface ApiService {

    // ── Auth ─────────────────────────────────────────────────────────────
    @POST("auth/register")
    suspend fun register(@Body body: RegisterRequest): Response<AuthResponse>

    @POST("auth/login")
    suspend fun login(@Body body: LoginRequest): Response<AuthResponse>

    @POST("auth/refresh")
    suspend fun refresh(@Body body: Map<String, String>): Response<Map<String, String>>

    // One login, several companies (2026-12-24)
    @POST("auth/switch")
    suspend fun switchCompany(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<AuthResponse>
    @POST("auth/recover")
    suspend fun recoverSession(@Body body: Map<String, String>): Response<AuthResponse>
    @POST("auth/forgot")
    suspend fun forgotPassword(@Body body: Map<String, String>): Response<Map<String, Any?>>
    // Phone code protection: "confirm it is you" (state, code, ask) and My Account
    @POST("auth/confirm/{what}")
    suspend fun confirmStep(@Path("what") what: String, @Body body: Map<String, String>): Response<Map<String, Any?>>
    @POST("auth/confirm")
    suspend fun confirmPerson(@Body body: Map<String, String>): Response<AuthResponse>
    @POST("auth/confirm/session")
    suspend fun confirmSession(@Body body: Map<String, String>): Response<com.google.gson.JsonObject>
    @GET("auth/protection")
    suspend fun protection(): Response<Map<String, Any?>>
    @POST("auth/phone/code")
    suspend fun phoneCode(@Body body: Map<String, String>): Response<Map<String, Any?>>
    @PUT("auth/phone")
    suspend fun savePhone(@Body body: Map<String, String>): Response<Map<String, Any?>>
    @POST("auth/backup-codes")
    suspend fun backupCodes(@Body body: Map<String, String>): Response<Map<String, Any?>>
    @POST("users/{id}/confirm-person")
    suspend fun confirmTeamPerson(@Path("id") id: String, @Body body: Map<String, String>): Response<Map<String, Any?>>
    @PUT("auth/email")
    suspend fun changeEmail(@Body body: Map<String, String>): Response<Map<String, Any?>>
    @POST("users/{id}/reset-link")
    suspend fun sendResetLink(@Path("id") id: String): Response<Map<String, Any?>>

    @GET("auth/me")
    suspend fun getMe(): Response<Map<String, Any>>

    @PUT("auth/me")
    suspend fun updateMe(@Body body: Map<String, @JvmSuppressWildcards String?>): Response<User>

    // David's 77: tax by job address
    @GET("company/tax-area")
    suspend fun getTaxArea(@Query("city") city: String, @Query("state") state: String?): Response<Map<String, Any?>>
    // David 2026-12-19: the tax a NEW estimate / invoice / manual closing starts with (same rule as the server's save)
    @GET("company/tax-default")
    suspend fun getTaxDefault(@Query("job_id") jobId: String?, @Query("customer_id") customerId: String?): Response<Map<String, Any?>>
    @POST("company/tax-areas/quick")
    suspend fun quickTaxArea(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>
    @PUT("estimates/{id}/tax")
    suspend fun setEstimateTax(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>
    @PUT("invoices/{id}/tax")
    suspend fun setInvoiceTax(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    // QA#118: notification preferences stored per user on the server
    @GET("settings/notifications")
    suspend fun getNotificationPrefs(): Response<Map<String, Any>>
    @PUT("settings/notifications")
    suspend fun updateNotificationPrefs(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>
    // Company-wide "remind the tech before each job" time (0, 15, 30, 60, 120 minutes)
    @GET("settings/tech-reminder")
    suspend fun getTechReminder(): Response<Map<String, Any?>>
    @PUT("settings/tech-reminder")
    suspend fun updateTechReminder(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    // QA#126: leave or rejoin the team (login unchanged)
    @PUT("auth/me/team")
    suspend fun setMyTeam(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<User>

    @PUT("auth/change-password")
    suspend fun changePassword(@Body body: Map<String, String>): Response<Map<String, String>>

    @PUT("auth/fcm-token")
    suspend fun updateFcmToken(@Body body: Map<String, String>): Response<Map<String, String>>

    @POST("auth/logout")
    suspend fun logout(): Response<Map<String, String>>

    // ── Company ───────────────────────────────────────────────────────────
    @GET("company")
    suspend fun getCompany(): Response<Company>

    @PUT("company")
    suspend fun updateCompany(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Company>

    @Multipart
    @POST("company/logo")
    suspend fun uploadCompanyLogo(
        @Part logo: MultipartBody.Part
    ): Response<Map<String, String>>

    // P3.10: branded email alias — company's <slug>@ultimatepro.pro claim.
    @GET("company/email-alias")
    suspend fun getEmailAlias(): Response<EmailAlias>

    @GET("company/email-alias/check")
    suspend fun checkEmailAlias(@Query("slug") slug: String): Response<EmailAliasCheck>

    @PUT("company/email-alias")
    suspend fun setEmailAlias(@Body body: Map<String, String>): Response<EmailAlias>

    @DELETE("company/email-alias")
    suspend fun deleteEmailAlias(): Response<EmailAlias>

    // P3.10 Tier 2: BYO sender email — verify the company's own address as the From identity.
    @GET("company/sender-email")
    suspend fun getSenderEmail(): Response<EmailSender>

    @POST("company/sender-email")
    suspend fun setSenderEmail(@Body body: Map<String, String>): Response<EmailSender>

    @GET("company/sender-email/status")
    suspend fun getSenderEmailStatus(): Response<EmailSender>

    @DELETE("company/sender-email")
    suspend fun deleteSenderEmail(): Response<EmailSender>

    // P3.5: self-serve Twilio phone number (calls + texts). Writes gate team_settings:full.
    // SELECT only PREPARES the purchase — no money is spent from the app.
    @GET("provisioning/phone")
    suspend fun getPhoneProvision(): Response<PhoneProvision>

    @POST("provisioning/phone/subaccount")
    suspend fun createPhoneSubaccount(): Response<PhoneProvision>

    @GET("provisioning/phone/search")
    suspend fun searchPhoneNumbers(@Query("area_code") areaCode: String): Response<PhoneSearch>

    // "Turn on texting": one pre-filled screen; Submit needs the pages approved and the cost accepted.
    @GET("texting-registration")
    suspend fun getTextingRegistration(): Response<TextingRegistration>

    @PUT("texting-registration")
    suspend fun saveTextingRegistration(@Body body: TextingRegSave): Response<TextingRegistration>

    @POST("texting-registration/submit")
    suspend fun submitTextingRegistration(@Body body: TextingRegSubmit): Response<TextingRegistration>

    @POST("texting-registration/resend-otp")
    suspend fun resendTextingOtp(): Response<TextingRegistration>

    @GET("customers/{id}/sms-consent")
    suspend fun getSmsConsent(@Path("id") id: String): Response<SmsConsent>

    @POST("customers/{id}/sms-consent")
    suspend fun recordSmsConsent(@Path("id") id: String, @Body body: SmsConsentRecord): Response<SmsConsent>

    @POST("provisioning/phone/select")
    suspend fun selectPhoneNumber(@Body body: Map<String, String>): Response<PhoneSelect>

    @DELETE("provisioning/phone/select")
    suspend fun clearPhoneSelection(): Response<PhoneProvision>

    @GET("provisioning/phone/usage")
    suspend fun getPhoneUsage(): Response<PhoneUsage>

    @GET("company/custom-fields")
    suspend fun getCustomFields(@Query("entity") entity: String? = null): Response<List<Map<String, Any>>>

    // QA#57: tax rates per area + labor taxable
    @GET("company/tax-settings")
    suspend fun getTaxSettings(): Response<Map<String, Any>>

    // Batch 1 (David's 84-94): payment methods, auto dispatch, offers, closing, pay status.
    @GET("company/payment-methods")
    suspend fun getPaymentMethods(): Response<Map<String, Any?>>

    @PUT("company/payment-methods")
    suspend fun putPaymentMethods(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    // Per-company card (ScanPay) account: card buttons only show when card_ready.
    @GET("company/payment-account")
    suspend fun getPaymentAccount(): Response<Map<String, Any?>>

    @PUT("company/payment-account")
    suspend fun putPaymentAccount(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @DELETE("company/payment-account")
    suspend fun deletePaymentAccount(): Response<Map<String, Any?>>

    // David's 110/111: business billing agreements + hiding a job photo from the customer portal.
    @GET("billing-agreements/meta")
    suspend fun getAgreementMeta(): Response<Map<String, Any?>>

    @PUT("billing-agreements/template")
    suspend fun putAgreementTemplate(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @GET("billing-agreements/customer/{customerId}")
    suspend fun getCustomerAgreements(@Path("customerId") customerId: String): Response<Map<String, Any?>>

    @POST("billing-agreements")
    suspend fun createAgreement(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @PUT("billing-agreements/{id}")
    suspend fun updateAgreement(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @DELETE("billing-agreements/{id}")
    suspend fun deleteAgreement(@Path("id") id: String): Response<Map<String, Any?>>

    @POST("billing-agreements/{id}/send")
    suspend fun sendAgreement(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @POST("billing-agreements/{id}/void")
    suspend fun voidAgreement(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?> = emptyMap()): Response<Map<String, Any?>>

    @POST("jobs/{id}/photos/portal")
    suspend fun setPortalPhoto(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @GET("company/auto-dispatch")
    suspend fun getAutoDispatch(): Response<Map<String, Any?>>

    @PUT("company/auto-dispatch")
    suspend fun putAutoDispatch(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @POST("jobs/{id}/dispatch/stop")
    suspend fun stopDispatch(@Path("id") id: String): Response<Map<String, Any?>>

    @POST("jobs/{id}/dispatch/start")
    suspend fun startDispatch(@Path("id") id: String): Response<Map<String, Any?>>

    @GET("jobs/offers/mine")
    suspend fun getMyOffers(): Response<List<Map<String, Any?>>>

    @POST("jobs/offers/{offerId}/respond")
    suspend fun respondOffer(@Path("offerId") offerId: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @GET("jobs/{id}/closing")
    suspend fun getClosing(@Path("id") id: String): Response<Map<String, Any?>>

    // David's 102: messages to the job's outside source (manual send).
    @GET("jobs/{id}/source-notice")
    suspend fun getSourceNotice(@Path("id") id: String, @Query("event") event: String?): Response<Map<String, Any?>>

    @POST("jobs/{id}/source-notice")
    suspend fun sendSourceNotice(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @POST("jobs/{id}/closing/{action}")
    suspend fun closingAction(@Path("id") id: String, @Path("action") action: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @POST("payroll/earnings/job/{jobId}/paid")
    suspend fun setJobPaid(@Path("jobId") jobId: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    // David 2026-12-18: roster tech report link + "I paid with Zelle" claims (backend routes/roster-pay.js).
    @GET("roster-pay/link/{rosterId}")
    suspend fun getRosterPayLink(@Path("rosterId") rosterId: String): Response<Map<String, Any?>>

    @POST("roster-pay/link/{rosterId}/new")
    suspend fun newRosterPayLink(@Path("rosterId") rosterId: String): Response<Map<String, Any?>>

    // David 2026-12-18 (2): 1099 team members get the same link (W-2 do not: 400 with a plain message).
    @GET("roster-pay/team-link/{userId}")
    suspend fun getTeamPayLink(@Path("userId") userId: String): Response<Map<String, Any?>>

    @POST("roster-pay/team-link/{userId}/new")
    suspend fun newTeamPayLink(@Path("userId") userId: String): Response<Map<String, Any?>>

    // David 2026-12-23: closed-job pay fix. Change a closed job's close date (Can reopen jobs);
    // the sending company takes a job back from the partner; the owner lets a moved tech keep the money.
    @PATCH("jobs/{id}/close-date")
    suspend fun setCloseDate(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>
    @POST("jobs/{id}/take-back")
    suspend fun takeBackJob(@Path("id") id: String): Response<Map<String, Any?>>
    @POST("payroll/earnings/moved/{id}/keep")
    suspend fun keepMovedEarning(@Path("id") id: String): Response<Map<String, Any?>>

    // David 2026-12-18 (2): the office closes a job by hand (amount, who collected, method, parts, fees).
    @POST("jobs/{id}/manual-close")
    suspend fun manualCloseJob(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    // David 2026-12-18 (2): the posted profit split of a closed job ({ posted:false } or the lines).
    @GET("jobs/{id}/split")
    suspend fun getJobSplit(@Path("id") id: String): Response<Map<String, Any?>>

    @POST("roster-pay/claims/{id}/{action}")
    suspend fun decideRosterClaim(@Path("id") id: String, @Path("action") action: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @GET("company/zelle")
    suspend fun getZelle(): Response<Map<String, Any?>>

    @PUT("company/zelle")
    suspend fun saveZelle(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @Multipart
    @POST("company/zelle/qr")
    suspend fun uploadZelleQr(@Part qr: MultipartBody.Part): Response<Map<String, Any?>>

    @DELETE("company/zelle/qr")
    suspend fun deleteZelleQr(): Response<Map<String, Any?>>

    @GET("payroll/unpaid")
    suspend fun getUnpaid(): Response<List<Map<String, Any?>>>

    @PUT("company/tax-settings")
    suspend fun updateTaxSettings(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @GET("company/joby-rules")
    suspend fun getJobyRules(): Response<List<Map<String, Any>>>

    // P3.8: the company's editable job-type set (new-job chips read this).
    @GET("company/job-types")
    suspend fun getJobTypes(): Response<List<Map<String, Any?>>>

    @GET("company/trades")
    suspend fun getTrades(): Response<Map<String, Any?>>

    @PUT("company/trades")
    suspend fun setTrades(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @POST("company/job-types")
    suspend fun addJobType(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @DELETE("company/job-types/{id}")
    suspend fun deleteJobType(@retrofit2.http.Path("id") id: String): Response<Map<String, Any?>>

    // QA#22: rule editor
    @POST("company/joby-rules")
    suspend fun createJobyRule(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @DELETE("company/joby-rules/{id}")
    suspend fun deleteJobyRule(@Path("id") id: String): Response<Map<String, Any>>

    @PUT("company/joby-rules/{id}")
    suspend fun updateJobyRule(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @POST("company/custom-fields")
    suspend fun createCustomField(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @PUT("company/custom-fields/{id}")
    suspend fun updateCustomField(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @DELETE("company/custom-fields/{id}")
    suspend fun deleteCustomField(@Path("id") id: String): Response<Map<String, String>>

    // ── Users ─────────────────────────────────────────────────────────────
    @GET("users")
    suspend fun getUsers(@Query("include_off_team") includeOffTeam: Boolean? = null): Response<List<User>>

    @GET("users/technicians")
    suspend fun getTechnicians(): Response<List<User>>

    @POST("users")
    suspend fun createUser(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<User>

    @PUT("users/{id}")
    suspend fun updateUser(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<User>

    @DELETE("users/{id}")
    suspend fun deleteUser(@Path("id") id: String): Response<Map<String, String>>

    @PUT("users/{id}/reactivate")
    suspend fun reactivateUser(@Path("id") id: String): Response<User>

    // Permissions build: login invite, saved custom roles, roster tech offer + job link, job history.
    @POST("users/{id}/invite")
    suspend fun resendInvite(@Path("id") id: String): Response<Map<String, Any?>>

    @POST("users/custom-roles")
    suspend fun createCustomRole(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @DELETE("users/custom-roles/{id}")
    suspend fun deleteCustomRole(@Path("id") id: String): Response<Map<String, Any?>>

    @POST("jobs/{id}/link/resend")
    suspend fun resendJobLink(@Path("id") id: String): Response<Map<String, Any?>>

    @POST("jobs/{id}/link/revoke")
    suspend fun revokeJobLink(@Path("id") id: String): Response<Map<String, Any?>>

    @POST("jobs/{id}/link/restore")   // David's 104
    suspend fun restoreJobLink(@Path("id") id: String): Response<Map<String, Any?>>

    @GET("jobs/{id}/events")
    suspend fun getJobEvents(@Path("id") id: String): Response<List<Map<String, Any?>>>

    // ── Customers ─────────────────────────────────────────────────────────
    @GET("customers")
    suspend fun getCustomers(
        @Query("search")  search: String?  = null,
        @Query("type")    type: String?    = null,
        @Query("page")    page: Int        = 1,
        @Query("limit")   limit: Int       = 50
    ): Response<CustomersResponse>

    @POST("customers")
    suspend fun createCustomer(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Customer>

    @GET("customers/{id}")
    suspend fun getCustomer(@Path("id") id: String): Response<Customer>

    @PUT("customers/{id}")
    suspend fun updateCustomer(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Customer>

    // P2.21: DELETE customers/{id} removed — customers are permanent (backend 403).

    // David's 112: a company's service locations
    @GET("customers/{id}/locations")
    suspend fun getCustomerLocations(@Path("id") id: String): Response<CustomerLocationsResponse>
    @POST("customers/{id}/locations")
    suspend fun addCustomerLocation(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<CustomerLocation>
    @PUT("customers/{id}/locations/{locId}")
    suspend fun updateCustomerLocation(@Path("id") id: String, @Path("locId") locId: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<CustomerLocation>
    @DELETE("customers/{id}/locations/{locId}")
    suspend fun deleteCustomerLocation(@Path("id") id: String, @Path("locId") locId: String): Response<Map<String, @JvmSuppressWildcards Any?>>

    @GET("customers/{id}/stats")
    suspend fun getCustomerStats(@Path("id") id: String): Response<Map<String, Any>>

    @GET("customers/{customerId}/history")
    suspend fun getCustomerHistory(
        @Path("customerId") customerId: String,
        @Query("exclude_job_id") excludeJobId: String
    ): Response<Map<String, Any>>

    @GET("customers/{id}/contacts")
    suspend fun getCustomerContacts(@Path("id") id: String): Response<List<CustomerContact>>

    @POST("customers/{id}/contacts")
    suspend fun addCustomerContact(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<CustomerContact>

    @PUT("customers/contacts/{contactId}")
    suspend fun updateCustomerContact(@Path("contactId") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<CustomerContact>

    @DELETE("customers/contacts/{contactId}")
    suspend fun deleteCustomerContact(@Path("contactId") id: String): Response<Map<String, String>>

    // ── Jobs ─────────────────────────────────────────────────────────────
    @GET("jobs")
    suspend fun getJobs(
        @Query("status")              status: String?  = null,
        @Query("type")                type: String?    = null,
        @Query("assigned_to")         techId: String?  = null,
        @Query("assigned_roster_tech_id") rosterTechId: String? = null, // QA#20
        @Query("customer_id")         custId: String?  = null,
        @Query("from")                from: String?    = null,
        @Query("to")                  to: String?      = null,
        @Query("activity_from")       activityFrom: String? = null,
        @Query("activity_to")         activityTo: String? = null,
        @Query("priority")            priority: String?= null,
        @Query("search")              search: String?  = null,
        @Query("sort")                sort: String? = null,
        @Query("page")                page: Int        = 1,
        @Query("limit")               limit: Int       = 50,
        @Query("include_all_statuses") includeAllStatuses: Boolean? = null,
        @Query("partner_view")        partnerView: Boolean? = null,
        @Query("has_pin")             hasPin: Boolean? = null   // David 2026-12-23: the map's jobs (server pins)
    ): Response<JobsResponse>

    @GET("jobs/today")
    suspend fun getTodayJobs(): Response<List<Job>>

    @POST("jobs")
    suspend fun createJob(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Job>

    @GET("jobs/{id}")
    suspend fun getJob(@Path("id") id: String): Response<Job>

    @PUT("jobs/{id}")
    suspend fun updateJob(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Job>

    @DELETE("jobs/{id}")
    suspend fun deleteJob(@Path("id") id: String): Response<Map<String, String>>

    @POST("jobs/{id}/status")
    suspend fun updateJobStatus(
        @Path("id") id: String,
        @Body body: Map<String, @JvmSuppressWildcards String?>
    ): Response<Map<String, Any>>

    @POST("jobs/{id}/photos")
    suspend fun addJobPhoto(
        @Path("id") id: String,
        @Body body: Map<String, String>
    ): Response<Map<String, Any>>

    @POST("jobs/{id}/complete")
    suspend fun completeJob(
        @Path("id") id: String,
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): Response<Map<String, Any>>

    @GET("jobs/{id}/completion")
    suspend fun getJobCompletion(@Path("id") id: String): Response<Map<String, Any>>

    @POST("jobs/{id}/completion/confirm")
    suspend fun confirmJobCompletion(@Path("id") id: String): Response<Map<String, Any>>

    @POST("jobs/{id}/approve-earnings")
    suspend fun approveEarnings(@Path("id") id: String): Response<Map<String, Any>>

    @POST("jobs/{id}/send-to-partner")
    suspend fun sendJobToPartner(
        @Path("id") id: String,
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): Response<Map<String, Any>>

    @POST("jobs/{id}/confirm-partner-status")
    suspend fun confirmPartnerStatus(
        @Path("id") id: String,
        @Body body: Map<String, String>
    ): Response<Map<String, Any>>

    // ── Schedules ─────────────────────────────────────────────────────────
    @GET("schedules")
    suspend fun getSchedules(
        @Query("from")    from: String?   = null,
        @Query("to")      to: String?     = null,
        @Query("user_id") userId: String? = null
    ): Response<List<Schedule>>

    @GET("schedules/availability")
    suspend fun getAvailability(
        @Query("start") start: String,
        @Query("end")   end: String
    ): Response<List<Map<String, Any>>>

    @POST("schedules")
    suspend fun createSchedule(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Schedule>

    @PUT("schedules/{id}")
    suspend fun updateSchedule(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Schedule>

    @DELETE("schedules/{id}")
    suspend fun deleteSchedule(@Path("id") id: String): Response<Map<String, String>>

    // ── Leads ─────────────────────────────────────────────────────────────
    @GET("leads")
    suspend fun getLeads(@Query("status") status: String? = null): Response<List<Lead>>

    @GET("leads/pipeline")
    suspend fun getPipeline(): Response<Map<String, List<Lead>>>

    @POST("leads")
    suspend fun createLead(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Lead>

    @PUT("leads/{id}")
    suspend fun updateLead(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Lead>

    @POST("leads/{id}/convert")
    suspend fun convertLead(@Path("id") id: String): Response<Map<String, Any>>

    @DELETE("leads/{id}")
    suspend fun deleteLead(@Path("id") id: String): Response<Map<String, String>>

    // ── GPS ───────────────────────────────────────────────────────────────
    @POST("gps/ping")
    suspend fun pingLocation(@Body body: Map<String, @JvmSuppressWildcards Double?>): Response<Map<String, Boolean>>

    @GET("gps/live")
    suspend fun getLiveTechs(): Response<List<TechLiveLocation>>

    // ── Price Book ────────────────────────────────────────────────────────
    @GET("pricebook/categories")
    suspend fun getPricebookCategories(): Response<List<PricebookCategory>>

    @POST("pricebook/categories")
    suspend fun createPricebookCategory(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<PricebookCategory>

    @PUT("pricebook/categories/{id}")
    suspend fun updatePricebookCategory(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<PricebookCategory>

    @DELETE("pricebook/categories/{id}")
    suspend fun deletePricebookCategory(@Path("id") id: String): Response<Map<String, String>>

    @GET("pricebook/items")
    suspend fun getPricebookItems(
        @Query("category_id") categoryId: String? = null,
        @Query("search")      search: String?     = null,
        @Query("type")        type: String?        = null
    ): Response<List<PricebookItem>>

    @GET("pricebook/items/{id}")
    suspend fun getPricebookItem(@Path("id") id: String): Response<PricebookItem>

    @POST("pricebook/items")
    suspend fun createPricebookItem(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<PricebookItem>

    @PUT("pricebook/items/{id}")
    suspend fun updatePricebookItem(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<PricebookItem>

    @DELETE("pricebook/items/{id}")
    suspend fun deletePricebookItem(@Path("id") id: String): Response<Map<String, String>>

    // ── Estimates ─────────────────────────────────────────────────────────
    @GET("estimates")
    suspend fun getEstimates(
        @Query("status")      status: String?  = null,
        @Query("customer_id") custId: String?  = null,
        @Query("job_id")      jobId: String?   = null,
        @Query("page")        page: Int        = 1
    ): Response<EstimatesResponse>

    @POST("estimates")
    suspend fun createEstimate(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Estimate>

    @GET("estimates/{id}")
    suspend fun getEstimate(@Path("id") id: String): Response<Estimate>

    @PUT("estimates/{id}")
    suspend fun updateEstimate(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Estimate>

    @POST("estimates/{id}/send")
    suspend fun sendEstimate(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @POST("estimates/{id}/sign")
    suspend fun signEstimate(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @POST("estimates/{id}/approve")
    suspend fun approveEstimate(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards String?>): Response<Map<String, Any>>

    @POST("estimates/{id}/convert-to-invoice")
    suspend fun convertEstimateToInvoice(@Path("id") id: String): Response<Map<String, Any>>

    // David's 75: Keep & Add / Replace is decided by the server (no client-side merge).
    @POST("estimates/{id}/convert-to-invoice")
    suspend fun convertEstimateToInvoiceWith(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @GET("estimates/{id}/convert-options")
    suspend fun getConvertOptions(@Path("id") id: String): Response<Map<String, Any?>>

    @POST("estimates/{id}/add-photo")
    suspend fun addEstimatePhoto(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards String>): Response<Map<String, Any>>

    @PUT("estimates/{id}/deposit-settings")
    suspend fun updateDepositSettings(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Estimate>

    @POST("estimates/{id}/collect-deposit")
    suspend fun collectDeposit(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    // P2.38: estimate DEPOSIT via ScanPay (QR on-screen + payment link + status poll).
    @POST("estimates/{id}/deposit-scanpay-qr")
    suspend fun createDepositScanPayQr(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?> = emptyMap()): Response<ScanPayQrResponse>

    @POST("estimates/{id}/deposit-scanpay-link")
    suspend fun createDepositScanPayLink(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<ScanPayLinkResponse>

    @GET("estimates/{id}/deposit-status")
    suspend fun getDepositStatus(@Path("id") id: String): Response<DepositStatusResponse>

    @GET("estimates/{id}/tiers")
    suspend fun getEstimateTiers(@Path("id") id: String): Response<List<EstimateTier>>

    @POST("estimates/{id}/tiers")
    suspend fun saveEstimateTiers(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<List<EstimateTier>>

    @POST("estimates/{id}/select-tier")
    suspend fun selectEstimateTier(@Path("id") id: String, @Body body: Map<String, String>): Response<Estimate>

    @DELETE("estimates/{id}")
    suspend fun deleteEstimate(@Path("id") id: String): Response<Map<String, String>>

    // ── Invoices ─────────────────────────────────────────────────────────
    @GET("invoices")
    suspend fun getInvoices(
        @Query("status")      status: String?   = null,
        @Query("customer_id") custId: String?   = null,
        @Query("job_id")      jobId: String?    = null,
        @Query("overdue")     overdue: Boolean? = null,
        @Query("page")        page: Int         = 1
    ): Response<InvoicesResponse>

    @POST("invoices")
    suspend fun createInvoice(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Invoice>

    @GET("invoices/{id}")
    suspend fun getInvoice(@Path("id") id: String): Response<Invoice>

    // David's 103c: delete a whole invoice, only while unpaid (server enforces it).
    @DELETE("invoices/{id}")
    suspend fun deleteInvoice(@Path("id") id: String): Response<Map<String, Any?>>
    // David's 103e: Record refund
    @POST("invoices/{id}/refund")
    suspend fun refundInvoice(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @PUT("invoices/{id}")
    suspend fun updateInvoice(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Invoice>

    @POST("invoices/{id}/send")
    suspend fun sendInvoice(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @POST("invoices/{id}/sign")
    suspend fun signInvoice(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @POST("invoices/{id}/payment")
    suspend fun recordInvoicePayment(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @POST("invoices/{id}/send-receipt")
    suspend fun sendInvoiceReceipt(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @GET("invoices/{id}/scanpay-qr")
    suspend fun getInvoiceScanpayQr(@Path("id") id: String): Response<Map<String, Any>>

    @POST("invoices/{id}/void")
    suspend fun voidInvoice(@Path("id") id: String): Response<Map<String, Any>>

    // David's 81f: estimate / invoice notes save at any time (signed and paid too).
    @PATCH("estimates/{id}/notes")
    suspend fun patchEstimateNotes(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @PATCH("invoices/{id}/notes")
    suspend fun patchInvoiceNotes(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @PATCH("invoices/{id}/stop-followup")
    suspend fun stopInvoiceFollowup(@Path("id") id: String): Response<Map<String, Any>>

    @PATCH("invoices/{id}/reset-followup")
    suspend fun resetInvoiceFollowup(@Path("id") id: String): Response<Map<String, Any>>

    // ── Payments ─────────────────────────────────────────────────────────
    @GET("payments")
    suspend fun getPayments(
        @Query("invoice_id")  invoiceId: String?  = null,
        @Query("customer_id") customerId: String? = null,
        @Query("status")      status: String?     = null,
        @Query("page")        page: Int           = 1,
        @Query("from")        from: String?       = null,
        @Query("to")          to: String?         = null
    ): Response<Map<String, Any>>

    @POST("payments")
    suspend fun recordPayment(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    // P2.5: payments/scanpay/charge removed — phantom (no backend route, no caller).

    @POST("payments/scanpay-qr")
    suspend fun createScanPayQr(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<ScanPayQrResponse>

    @POST("payments/scanpay-link")
    suspend fun createScanPayLink(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<ScanPayLinkResponse>

    @GET("payments/scanpay-status/{invoiceId}")
    suspend fun getScanPayStatus(@Path("invoiceId") invoiceId: String): Response<ScanPayStatusResponse>

    @GET("payments/summary")
    suspend fun getPaymentSummary(
        @Query("from") from: String? = null,
        @Query("to")   to: String?   = null
    ): Response<Map<String, Any>>

    // ── Phone ─────────────────────────────────────────────────────────────
    @GET("phone/numbers")
    suspend fun getPhoneNumbers(): Response<List<PhoneNumber>>

    @GET("phone/calls")
    suspend fun getCallLogs(
        @Query("customer_id") customerId: String? = null,
        @Query("type")        type: String?       = null,
        @Query("page")        page: Int           = 1,
        @Query("limit")       limit: Int          = 50
    ): Response<CallsResponse>

    @POST("phone/calls/outbound")
    suspend fun makeOutboundCall(@Body body: Map<String, @JvmSuppressWildcards String?>): Response<Map<String, String>>

    @POST("phone/calls/{callSid}/disposition")
    suspend fun dispositionCall(
        @Path("callSid") callSid: String,
        @Body body: Map<String, @JvmSuppressWildcards String?>
    ): Response<Map<String, String>>

    @GET("phone/live-queue")
    suspend fun getLiveQueue(): Response<LiveQueueResponse>

    @POST("phone/second-chance/{id}/sms")
    suspend fun sendSecondChanceSms(@Path("id") id: String): Response<Map<String, String>>

    @GET("phone/second-chance")
    suspend fun getSecondChanceLeads(
        @Query("status") status: String = "new",
        @Query("page")   page: Int     = 1
    ): Response<SecondChanceResponse>

    @PUT("phone/second-chance/{id}")
    suspend fun updateSecondChanceLead(
        @Path("id") id: String,
        @Body body: Map<String, @JvmSuppressWildcards String?>
    ): Response<SecondChanceLead>

    @GET("phone/csr-stats")
    suspend fun getCsrStats(
        @Query("from") from: String? = null,
        @Query("to")   to: String?   = null
    ): Response<Map<String, Any>>

    @GET("phone/source-stats")
    suspend fun getSourceStats(
        @Query("from") from: String? = null,
        @Query("to")   to: String?   = null
    ): Response<List<Map<String, Any>>>

    @POST("phone/mask")
    suspend fun activateCallSecure(@Body body: Map<String, String>): Response<Map<String, Any>>

    @POST("phone/sms/send")
    suspend fun sendSms(@Body body: Map<String, @JvmSuppressWildcards String?>): Response<Map<String, String>>

    @GET("phone/call-flows")
    suspend fun getCallFlows(): Response<List<Map<String, Any>>>

    @POST("phone/call-flows")
    suspend fun createCallFlow(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @PUT("phone/call-flows/{id}")
    suspend fun updateCallFlow(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    // ── Reports ───────────────────────────────────────────────────────────
    @GET("reports/dashboard")
    suspend fun getDashboardReport(
        @Query("from") from: String? = null,
        @Query("to")   to: String?   = null
    ): Response<DashboardResponse>

    @GET("reports/revenue")
    suspend fun getRevenueReport(
        @Query("from")     from: String?     = null,
        @Query("to")       to: String?       = null,
        @Query("group_by") groupBy: String   = "day"
    ): Response<List<Map<String, Any>>>

    @GET("reports/jobs")
    suspend fun getJobsReport(
        @Query("from") from: String? = null,
        @Query("to")   to: String?   = null
    ): Response<Map<String, Any>>

    @GET("reports/calls")
    suspend fun getCallsReport(
        @Query("from") from: String? = null,
        @Query("to")   to: String?   = null
    ): Response<Map<String, Any>>

    @GET("reports/earnings")
    suspend fun getEarningsReport(
        @Query("from")    from: String?    = null,
        @Query("to")      to: String?      = null,
        @Query("user_id") userId: String?  = null
    ): Response<Map<String, Any>>

    @GET("reports/revenue/export")
    suspend fun exportRevenueCsv(
        @Query("from") from: String? = null,
        @Query("to")   to: String?   = null,
        @Query("format") format: String = "csv"
    ): Response<okhttp3.ResponseBody>

    @GET("reports/jobs/export")
    suspend fun exportJobsCsv(
        @Query("from") from: String? = null,
        @Query("to")   to: String?   = null,
        @Query("format") format: String = "csv"
    ): Response<okhttp3.ResponseBody>

    @GET("reports/earnings/export")
    suspend fun exportEarningsCsv(
        @Query("from")    from: String?   = null,
        @Query("to")      to: String?     = null,
        @Query("user_id") userId: String? = null,
        @Query("format")  format: String  = "csv"
    ): Response<okhttp3.ResponseBody>

    // Job sources report export (format=pdf|csv), same as web Reports Sources tab.
    @GET("sources/report/export")
    suspend fun exportSourcesReport(
        @Query("date_from") dateFrom: String? = null,
        @Query("date_to")   dateTo: String?   = null,
        @Query("format")    format: String    = "csv"
    ): Response<okhttp3.ResponseBody>

    // ── FCM Token Registration ────────────────────────────────────────────
    @POST("notifications/fcm-token")
    suspend fun registerFcmToken(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    // Retrofit's @DELETE takes no body, and the server reads the token from the body.
    @HTTP(method = "DELETE", path = "notifications/fcm-token", hasBody = true)
    suspend fun unregisterFcmToken(@Body body: Map<String, String>): Response<Map<String, Any?>>

    // ── Notifications ─────────────────────────────────────────────────────
    @GET("notifications")
    suspend fun getNotifications(
        @Query("unread_only") unreadOnly: Boolean? = null
    ): Response<NotificationsResponse>

    @PUT("notifications/read-all")
    suspend fun markAllRead(): Response<Map<String, String>>

    @PUT("notifications/{id}/read")
    suspend fun markRead(@Path("id") id: String): Response<Map<String, String>>

    // QA#114: delete one notification (web had it, Android did not)
    @DELETE("notifications/{id}")
    suspend fun deleteNotification(@Path("id") id: String): Response<Map<String, Any>>

    // ── Bookings ─────────────────────────────────────────────────────────
    @GET("bookings")
    suspend fun getBookings(@Query("status") status: String = "pending"): Response<List<OnlineBooking>>

    @POST("bookings/{id}/confirm")
    suspend fun confirmBooking(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards String?>): Response<Map<String, Any>>

    @POST("bookings/{id}/cancel")
    suspend fun cancelBooking(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards String?>): Response<Map<String, String>>

    @GET("bookings/widget-embed/{companyId}")
    suspend fun getWidgetEmbedCode(@Path("companyId") companyId: String): Response<Map<String, String>>

    // ── Uploads ───────────────────────────────────────────────────────────
    @Multipart
    @POST("uploads")
    suspend fun uploadFile(
        @Part file: MultipartBody.Part,
        @Query("purpose")     purpose: String?     = "photos",
        @Query("entity_type") entityType: String?  = null,
        @Query("entity_id")   entityId: String?    = null,
        @Query("client_id")   clientId: String?    = null,  // David 2026-12-22: same photo sent again = same photo, not a copy
        @Header("Authorization") auth: String?     = null   // the pass of the company the photo was taken in
    ): Response<Map<String, Any?>>

    @GET("uploads")
    suspend fun getUploads(
        @Query("entity_type") entityType: String,
        @Query("entity_id")   entityId: String,
        @Query("purpose")     purpose: String? = null
    ): Response<List<Map<String, Any>>>

    @DELETE("uploads/{filename}")
    suspend fun deleteUpload(@Path("filename") filename: String): Response<Map<String, String>>

    // ── Payroll ──────────────────────────────────────────────────────────
    @GET("payroll/summary")
    suspend fun getPayrollSummary(@QueryMap params: Map<String, String>): Response<Map<String, Any>>

    @GET("payroll/job-report")
    suspend fun getJobReport(@QueryMap params: Map<String, String>): Response<Map<String, Any>>

    // P2.27 (Bundle 4): the NEW per-actor reports that web + the report PDFs use — same
    // reference columns (payment-method split, parts, tip, fees, balance) across actor types.
    @GET("reports/tech/{userId}")
    suspend fun getActorReportTech(@Path("userId") userId: String, @QueryMap params: Map<String, String>): Response<Map<String, Any>>
    @GET("reports/roster/{rosterId}")
    suspend fun getActorReportRoster(@Path("rosterId") rosterId: String, @QueryMap params: Map<String, String>): Response<Map<String, Any>>
    @GET("reports/source/{sourceId}")
    suspend fun getActorReportSource(@Path("sourceId") sourceId: String, @QueryMap params: Map<String, String>): Response<Map<String, Any>>
    @GET("reports/partner/{connectionId}")
    suspend fun getActorReportPartner(@Path("connectionId") connectionId: String, @QueryMap params: Map<String, String>): Response<Map<String, Any>>
    @GET("reports/self")
    suspend fun getActorReportSelf(@QueryMap params: Map<String, String>): Response<Map<String, Any>>
    // David's 102 (B/D): per-actor report export (format=pdf|csv), send by email or text, and source paid marks.
    @GET("reports/{actorType}/{id}")
    suspend fun exportActorReport(@Path("actorType") actorType: String, @Path("id") id: String, @QueryMap params: Map<String, String>): Response<okhttp3.ResponseBody>
    @GET("reports/self")
    suspend fun exportSelfReport(@QueryMap params: Map<String, String>): Response<okhttp3.ResponseBody>
    @POST("reports/{actorType}/{id}/send")
    suspend fun sendActorReport(@Path("actorType") actorType: String, @Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>
    // David's 102 D (item 16): every party's unsettled balance, period + all time (+ we owe them).
    @GET("reports/balances")
    suspend fun getBalances(@QueryMap params: Map<String, String>): Response<Map<String, Any>>
    @POST("reports/source/{id}/settle")
    suspend fun settleSource(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @GET("payroll/profit-by-source")
    suspend fun getProfitBySource(@QueryMap params: Map<String, String>): Response<Map<String, Any>>

    @GET("payroll/profit-rules")
    suspend fun getProfitRules(): Response<List<Map<String, Any>>>

    @POST("payroll/profit-rules")
    suspend fun createProfitRule(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @PUT("payroll/profit-rules/{id}")
    suspend fun updateProfitRule(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @DELETE("payroll/profit-rules/{id}")
    suspend fun deleteProfitRule(@Path("id") id: String): Response<Map<String, String>>

    // Option-1 pay run: mark all earnings in a date range paid (no period lock).
    @POST("payroll/earnings/mark-paid")
    suspend fun markEarningsPaid(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    // Permission model (sections, levels, role templates) for the Team Member grid.
    @GET("users/permission-schema")
    suspend fun getPermissionSchema(): Response<Map<String, Any>>

    @GET("payroll/bonuses")
    suspend fun getBonuses(@Query("user_id") userId: String? = null): Response<List<Map<String, Any>>>

    @POST("payroll/bonuses")
    suspend fun addBonus(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @DELETE("payroll/bonuses/{id}")
    suspend fun deleteBonus(@Path("id") id: String): Response<Map<String, String>>

    @GET("payroll/deductions")
    suspend fun getDeductions(@Query("user_id") userId: String? = null): Response<List<Map<String, Any>>>

    @POST("payroll/deductions")
    suspend fun addDeduction(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @DELETE("payroll/deductions/{id}")
    suspend fun deleteDeduction(@Path("id") id: String): Response<Map<String, String>>

    @POST("payroll/recalculate/{jobId}")
    suspend fun recalculateJobEarnings(@Path("jobId") jobId: String): Response<Map<String, Any>>

    // ── Reimbursements ────────────────────────────────────────────────
    @GET("payroll/reimbursements")
    suspend fun getReimbursements(
        @Query("user_id") userId: String? = null,
        @Query("status")  status: String? = null
    ): Response<List<Map<String, Any>>>

    @POST("payroll/reimbursements/{id}/approve")
    suspend fun approveReimbursement(@Path("id") id: String): Response<Map<String, Any>>

    @POST("payroll/reimbursements/{id}/pay")
    suspend fun payReimbursement(@Path("id") id: String): Response<Map<String, Any>>

    // ── Tech pay settings ─────────────────────────────────────────────
    @GET("payroll/tech-settings/{userId}")
    suspend fun getTechPaySettings(@Path("userId") userId: String): Response<Map<String, Any>>

    @PUT("payroll/tech-settings/{userId}")
    suspend fun updateTechPaySettings(
        @Path("userId") userId: String,
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): Response<Map<String, Any>>

    // ── Profit simulator ──────────────────────────────────────────────
    @POST("payroll/simulate")
    suspend fun simulateProfit(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    // P2.5: payroll/send-report/{userId} removed — phantom (no backend route).
    // Real tech-report send is POST /reports/tech/:userId/send (needs from/to).

    // ── Full user profile update (includes address, pay, emergency) ────
    @GET("users/{id}")
    suspend fun getUser(@Path("id") id: String): Response<User>

    // ── Ticket Parsing ─────────────────────────────────────────────────
    @POST("jobs/parse-ticket")
    suspend fun parseTicket(@Body body: Map<String, String>): Response<Map<String, Any>>

    // ── Voice to estimate / invoice (Ailot allowance) ──────────────────
    @POST("ai/voice-lines")
    suspend fun voiceLines(@Body body: Map<String, String>): Response<Map<String, Any>>
    @GET("ai/usage")
    suspend fun aiUsage(): Response<Map<String, Any>>

    // ── Contractor Network ─────────────────────────────────────────────
    @GET("network/connections")
    suspend fun getConnections(): Response<List<Map<String, Any>>>

    @GET("network/connections/active-simple")
    suspend fun getActiveConnectionsSimple(): Response<List<SimpleConnection>>

    @GET("network/connections/{id}")
    suspend fun getConnection(@Path("id") id: String): Response<Map<String, Any>>

    @POST("network/connections/invite")
    suspend fun inviteConnection(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @PUT("network/connections/{id}/respond")
    suspend fun respondConnection(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @PUT("network/connections/{id}/pause")
    suspend fun pauseConnection(@Path("id") id: String): Response<Map<String, Any>>

    // QA#41: per-partner job permissions (money / edits)
    @PUT("network/connections/{id}/partner-permissions")
    suspend fun setPartnerPermissions(@Path("id") id: String, @Body body: Map<String, Boolean>): Response<Map<String, Any>>

    @POST("network/agreements")
    suspend fun proposeAgreement(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @GET("network/agreements/{connectionId}")
    suspend fun getAgreements(@Path("connectionId") connectionId: String): Response<List<Map<String, Any>>>

    @PUT("network/agreements/{id}/respond")
    suspend fun respondAgreement(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @GET("network/my-id")
    suspend fun getMyNetworkId(): Response<Map<String, Any>>

    @GET("network/search")
    suspend fun searchCompanies(@Query("q") q: String, @Query("type") type: String): Response<List<Map<String, Any>>>

    // QA#53: the P2.34 settlement (/reports/partner), same source as web Reports, so totals
    // match across platforms. It accepts the same date_from/date_to query names.
    @GET("reports/partner/{id}")
    suspend fun getPartnerReport(
        @Path("id")        id:       String,
        @Query("date_from") dateFrom: String? = null,
        @Query("date_to")   dateTo:   String? = null
    ): Response<Map<String, Any>>

    @POST("reports/partner/{id}/send")   // QA#53: body { from, to, via, format, recipient_email? }
    suspend fun sendPartnerReport(
        @Path("id") id:   String,
        @Body       body: Map<String, @JvmSuppressWildcards Any?>
    ): Response<Map<String, Any>>

    @GET("company")
    suspend fun getCompanyMap(): Response<Map<String, Any>>

    // ── Booking Settings ──────────────────────────────────────────────────
    @GET("settings/booking")
    suspend fun getBookingSettings(): Response<Map<String, Any>>

    @PUT("settings/booking")
    suspend fun updateBookingSettings(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    // ── Review Platforms ──────────────────────────────────────────────────
    @GET("settings/review-request")
    suspend fun getReviewRequest(): Response<Map<String, Any>>

    @PUT("settings/review-request")
    suspend fun setReviewRequest(@Body body: okhttp3.RequestBody): Response<Map<String, Any>>

    @GET("settings/review-platforms")
    suspend fun getReviewPlatforms(): Response<List<Map<String, Any>>>

    @POST("settings/review-platforms")
    suspend fun createReviewPlatform(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @PUT("settings/review-platforms/{id}")
    suspend fun updateReviewPlatform(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @DELETE("settings/review-platforms/{id}")
    suspend fun deleteReviewPlatform(@Path("id") id: String): Response<Map<String, Any>>

    // ── Job Sources ───────────────────────────────────────────────────────────
    @GET("sources/contacts")
    suspend fun getSourceContacts(): Response<List<Map<String, Any>>>

    @GET("sources/meta")
    suspend fun getSourceMeta(): Response<Map<String, Any>>

    @POST("sources/contacts")
    suspend fun createSourceContact(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @PUT("sources/contacts/{id}")
    suspend fun updateSourceContact(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @DELETE("sources/contacts/{id}")
    suspend fun deleteSourceContact(@Path("id") id: String): Response<Map<String, String>>

    // ── Ad Channels ───────────────────────────────────────────────────────────
    @GET("sources/channels")
    suspend fun getAdChannels(): Response<List<Map<String, Any>>>

    @POST("sources/channels")
    suspend fun createAdChannel(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @PUT("sources/channels/{id}")
    suspend fun updateAdChannel(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    // ── Source Report ─────────────────────────────────────────────────────────
    @GET("sources/report")
    suspend fun getSourceReport(
        @Query("date_from") dateFrom: String? = null,
        @Query("date_to")   dateTo:   String? = null
    ): Response<Map<String, Any>>

    // ── Commission Rules ──────────────────────────────────────────────────────
    @GET("sources/commission-rules")
    suspend fun getCommissionRules(): Response<List<Map<String, Any>>>

    @POST("sources/commission-rules")
    suspend fun upsertCommissionRule(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @DELETE("sources/commission-rules/{id}")
    suspend fun deleteCommissionRule(@Path("id") id: String): Response<Map<String, String>>

    @GET("sources/commission-rules/resolve")
    suspend fun resolveCommissionForJob(@Query("job_id") jobId: String): Response<Map<String, Any>>

    // ── Inventory Settings ────────────────────────────────────────────────────
    @GET("inventory/settings")
    suspend fun getInventorySettings(): Response<Map<String, Any>>

    @PUT("inventory/settings")
    suspend fun updateInventorySettings(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    // ── Warehouse ─────────────────────────────────────────────────────────────
    @GET("inventory/warehouse")
    suspend fun getWarehouseInventory(): Response<List<Map<String, Any>>>

    @POST("inventory/warehouse")
    suspend fun upsertWarehouseItem(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @PUT("inventory/warehouse/{itemId}")
    suspend fun updateWarehouseItem(@Path("itemId") itemId: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    // ── Trucks ────────────────────────────────────────────────────────────────
    @GET("inventory/trucks")
    suspend fun getTrucks(): Response<List<Map<String, Any>>>

    @POST("inventory/trucks")
    suspend fun createTruck(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @PUT("inventory/trucks/{id}")
    suspend fun updateTruck(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @DELETE("inventory/trucks/{id}")
    suspend fun deleteTruck(@Path("id") id: String): Response<Map<String, String>>

    // ── Truck Stock ───────────────────────────────────────────────────────────
    @GET("inventory/trucks/{truckId}/stock")
    suspend fun getTruckStock(@Path("truckId") truckId: String): Response<List<Map<String, Any>>>

    @POST("inventory/trucks/{truckId}/stock")
    suspend fun upsertTruckStockItem(@Path("truckId") truckId: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @PUT("inventory/trucks/{truckId}/stock/{itemId}")
    suspend fun updateTruckStockItem(@Path("truckId") truckId: String, @Path("itemId") itemId: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @DELETE("inventory/trucks/{truckId}/stock/{itemId}")
    suspend fun deleteTruckStockItem(@Path("truckId") truckId: String, @Path("itemId") itemId: String): Response<Map<String, String>>

    @POST("inventory/trucks/{truckId}/send-items")
    suspend fun sendItemsToTruck(@Path("truckId") truckId: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @POST("inventory/trucks/{truckId}/return-items")
    suspend fun returnItemsFromTruck(@Path("truckId") truckId: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    // ── Restock Requests ──────────────────────────────────────────────────────
    @GET("inventory/restock-requests")
    suspend fun getRestockRequests(@Query("status") status: String? = null): Response<List<Map<String, Any>>>

    @POST("inventory/restock-requests")
    suspend fun createRestockRequest(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @PUT("inventory/restock-requests/{id}/fulfill")
    suspend fun fulfillRestockRequest(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    // ── Job Deduction ─────────────────────────────────────────────────────────
    @POST("inventory/deduct-job/{jobId}")
    suspend fun deductJobParts(@Path("jobId") jobId: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @GET("inventory/tech-truck/{userId}")
    suspend fun getTechTruck(@Path("userId") userId: String): Response<Map<String, Any>?>

    // ── Membership Plans ──────────────────────────────────────────────────────
    @GET("memberships/plans")
    suspend fun getMembershipPlans(): Response<List<Map<String, Any>>>

    @POST("memberships/plans")
    suspend fun createMembershipPlan(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @PUT("memberships/plans/{id}")
    suspend fun updateMembershipPlan(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @DELETE("memberships/plans/{id}")
    suspend fun deleteMembershipPlan(@Path("id") id: String): Response<Map<String, String>>

    // ── Customer Memberships ──────────────────────────────────────────────────
    @GET("memberships/customer/{customerId}")
    suspend fun getCustomerMemberships(@Path("customerId") customerId: String): Response<List<Map<String, Any>>>

    @POST("memberships/customer/{customerId}")
    suspend fun createCustomerMembership(@Path("customerId") customerId: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @PUT("memberships/{id}")
    suspend fun updateCustomerMembership(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @DELETE("memberships/{id}")
    suspend fun deleteCustomerMembership(@Path("id") id: String): Response<Map<String, String>>

    @POST("memberships/{id}/create-next-job")
    suspend fun createNextMembershipJob(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    @GET("memberships/due-soon")
    suspend fun getMembershipsDueSoon(): Response<List<Map<String, Any>>>

    // ── Roster Techs ──────────────────────────────────────────────────────
    @GET("roster-techs")
    suspend fun getRosterTechs(): Response<List<RosterTech>>

    @POST("roster-techs")
    suspend fun createRosterTech(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<RosterTech>

    @PUT("roster-techs/{id}")
    suspend fun updateRosterTech(@Path("id") id: String, @Body body: Map<String, @JvmSuppressWildcards Any?>): Response<RosterTech>

    @DELETE("roster-techs/{id}")
    suspend fun deleteRosterTech(@Path("id") id: String): Response<Map<String, String>>

    @POST("roster-techs/notify-tech")
    suspend fun notifyRosterTech(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any>>

    // ── Import Wizard ─────────────────────────────────────────────────────
    @Multipart
    @POST("import/preview")
    suspend fun previewImport(
        @Part file: MultipartBody.Part,
        @Part("type") type: okhttp3.RequestBody
    ): Response<ImportPreviewResponse>

    @POST("import/execute")
    suspend fun executeImport(@Body request: ImportExecuteRequest): Response<ImportResultResponse>

    // ── Reminder override ─────────────────────────────────────────────────
    @PATCH("jobs/{id}/reminder-method")
    suspend fun updateJobReminderMethod(
        @Path("id") id: String,
        @Body body: Map<String, @JvmSuppressWildcards String>
    ): Response<Map<String, Any>>

    // ── Dispatch ──────────────────────────────────────────────────────────
    @POST("jobs/{id}/dispatch")
    suspend fun dispatchJob(
        @Path("id") id: String,
        @Body body: Map<String, @JvmSuppressWildcards Any>
    ): Response<Map<String, Any>>

    @POST("jobs/{id}/arrived")
    suspend fun arrivedJob(@Path("id") id: String): Response<Map<String, Any>>

    // ── Job Parts ─────────────────────────────────────────────────────────
    @GET("jobs/{id}/parts")
    suspend fun getJobParts(@Path("id") id: String): Response<List<JobPart>>

    @POST("jobs/{id}/parts")
    suspend fun addJobPart(
        @Path("id") id: String,
        @Body body: Map<String, @JvmSuppressWildcards Any?>
    ): Response<JobPart>

    // David's 102 items 21-23: Add Part choices, partner parts per side, Who supplies parts?
    @GET("jobs/{id}/parts/options")
    suspend fun getPartOptions(@Path("id") id: String): Response<Map<String, Any?>>

    @GET("jobs/{id}/partner-parts")
    suspend fun getPartnerParts(@Path("id") id: String): Response<Map<String, Any?>>

    @GET("company/parts-settings")
    suspend fun getPartsSettings(): Response<Map<String, Any?>>

    @PUT("company/parts-settings")
    suspend fun putPartsSettings(@Body body: Map<String, @JvmSuppressWildcards Any?>): Response<Map<String, Any?>>

    @DELETE("jobs/{id}/parts/{partId}")
    suspend fun deleteJobPart(
        @Path("id") id: String,
        @Path("partId") partId: String
    ): Response<Map<String, String>>

    // ── SMS Conversations ─────────────────────────────────────────────────────
    @GET("sms/conversations")
    suspend fun getSmsConversations(): Response<List<SmsConversation>>

    @GET("sms/conversations/{id}/messages")
    suspend fun getConversationMessages(
        @Path("id") conversationId: String
    ): Response<ThreadResponse>

    @POST("sms/conversations/{id}/send")
    suspend fun sendSmsReply(
        @Path("id") conversationId: String,
        @Body body: Map<String, String>
    ): Response<SmsMessage>

    @GET("sms/customer/{customerId}/messages")
    suspend fun getCustomerMessages(
        @Path("customerId") customerId: String
    ): Response<List<SmsMessage>>

    @GET("sms/job/{jobId}/messages")
    suspend fun getJobMessages(
        @Path("jobId") jobId: String
    ): Response<List<SmsMessage>>

    // ── Timesheets ─────────────────────────────────────────────────────────
    @POST("timesheets/clock-in")
    suspend fun clockIn(): Response<Timesheet>

    @POST("timesheets/clock-out")
    suspend fun clockOut(): Response<Timesheet>

    @GET("timesheets/today")
    suspend fun getTodayTimesheet(): Response<Timesheet>

    @GET("timesheets/status")
    suspend fun getTimesheetStatus(): Response<TimesheetStatus>

    // QA#94: timesheet CSV, same as web (format=csv)
    @GET("timesheets/report")
    suspend fun exportTimesheetCsv(
        @Query("start_date") startDate: String,
        @Query("end_date")   endDate: String,
        @Query("user_id")    userId: String? = null,
        @Query("format")     format: String = "csv"
    ): Response<okhttp3.ResponseBody>

    @GET("timesheets/report")
    suspend fun getTimesheetReport(
        @Query("start_date") startDate: String,
        @Query("end_date")   endDate: String,
        @Query("user_id")    userId: String? = null
    ): Response<TimesheetReport>

    // ── QuickBooks Online Integration ─────────────────────────────────────
    @GET("integrations/quickbooks/status")
    suspend fun getQboStatus(): Response<QboStatus>

    @GET("integrations/quickbooks/connect")
    suspend fun getQboConnectUrl(): Response<QboConnectResponse>

    @POST("integrations/quickbooks/sync/customers")
    suspend fun syncQboCustomers(): Response<QboSyncResult>

    @POST("integrations/quickbooks/sync/invoices")
    suspend fun syncQboInvoices(): Response<QboSyncResult>

    @POST("integrations/quickbooks/sync/payments")
    suspend fun syncQboPayments(): Response<QboSyncResult>

    @POST("integrations/quickbooks/sync/all")
    suspend fun syncQboAll(): Response<Map<String, @JvmSuppressWildcards QboSyncResult>>

    @PUT("integrations/quickbooks/settings")
    suspend fun updateQboSettings(@Body body: Map<String, String>): Response<Map<String, @JvmSuppressWildcards Any?>>

    @DELETE("integrations/quickbooks/disconnect")
    suspend fun disconnectQbo(): Response<Map<String, @JvmSuppressWildcards Any?>>
}
