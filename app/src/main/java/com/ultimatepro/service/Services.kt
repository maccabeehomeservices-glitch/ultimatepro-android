package com.ultimatepro.service

import android.app.*
import android.content.Intent
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.datastore.preferences.core.Preferences
import com.google.android.gms.location.*
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.ultimatepro.MainActivity
import com.ultimatepro.R
import com.ultimatepro.UltimateProApp
import com.ultimatepro.data.local.TokenStore
import com.ultimatepro.data.repository.CrmRepository
import com.ultimatepro.ui.common.NotificationPreferences
import com.ultimatepro.ui.company.companyBitmap
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import javax.inject.Inject

// ── FCM Push Notification Service ─────────────────────────────────────────

@AndroidEntryPoint
class FcmService : FirebaseMessagingService() {

    @Inject lateinit var repo: CrmRepository
    @Inject lateinit var notifPrefs: NotificationPreferences

    override fun onMessageReceived(message: RemoteMessage) {
        val title = message.notification?.title ?: message.data["title"] ?: "UltimatePro"
        val body  = message.notification?.body  ?: message.data["body"]  ?: ""
        val type  = message.data["type"] ?: ""

        // This runs on a worker thread; the alert must be up before the method returns, or the phone
        // may stop the app first.
        runBlocking(Dispatchers.IO) {
            if (!repo.isLoggedIn()) return@runBlocking      // signed out here: nothing to show
            // Check user's notification preferences before showing
            val enabled = when (type) {
                "new_job"                      -> notifPrefs.newJobs.first()
                "job_status"                   -> notifPrefs.statusUpdates.first()
                "partner_job", "partner_confirm" -> notifPrefs.partnerJobs.first()
                "new_booking"                  -> notifPrefs.newBookings.first()
                "estimate_signed"              -> notifPrefs.estimateSigned.first()
                else                           -> true
            }
            if (!enabled) return@runBlocking

            val data = message.data
            val company = data["company_name"].orEmpty()
            // One alert per offer: a repeat replaces it instead of leaving two pairs of buttons.
            val offerToken = data["offer_token"]?.takeIf { it.isNotBlank() }
            val id = data["offer_id"]?.takeIf { it.isNotBlank() }?.hashCode() ?: System.currentTimeMillis().toInt()

            val open = Intent(this@FcmService, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                AlertLink.routeFor(data)?.let { putExtra(AlertLink.EXTRA_ROUTE, it) }
                putExtra(AlertLink.EXTRA_COMPANY, data["company_id"])
            }
            val builder = NotificationCompat.Builder(this@FcmService, when {
                    type.startsWith("call") -> UltimateProApp.CH_CALLS
                    offerToken != null -> UltimateProApp.CH_OFFERS
                    else -> UltimateProApp.CH_GENERAL
                })
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(this@FcmService, id, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                .setPriority(if (type.startsWith("call")) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_DEFAULT)
            val logo = if (company.isNotBlank()) companyBitmap(this@FcmService, company, data["company_logo"]) else null
            if (logo != null) builder.setLargeIcon(logo)
            // Its own group: the phone must not fold it in with other alerts and hide the buttons.
            if (offerToken != null) builder.setGroup("offer-$id").setPriority(NotificationCompat.PRIORITY_HIGH)
            if (offerToken != null) for ((i, a) in listOf("accept" to "Accept", "reject" to "Decline").withIndex()) {
                val answer = Intent(this@FcmService, OfferActionReceiver::class.java)
                    .putExtra("offer_token", offerToken).putExtra("answer", a.first)
                    .putExtra("notification_id", id).putExtra("company_name", company)
                builder.addAction(0, a.second, PendingIntent.getBroadcast(this@FcmService, id * 2 + i, answer,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            }
            val nm = getSystemService(NotificationManager::class.java)
            val companyId = data["company_id"]?.takeIf { it.isNotBlank() && company.isNotBlank() }
            if (offerToken == null && companyId != null && !type.startsWith("call")) {
                // Several alerts fold together per company. Left to the phone they fold across companies,
                // and tapping that line opens whichever company was open last.
                val group = "company-$companyId"
                val home = Intent(this@FcmService, MainActivity::class.java)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(AlertLink.EXTRA_COMPANY, companyId)
                builder.setGroup(group).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                nm.notify(id, builder.build())
                nm.notify(group.hashCode(), NotificationCompat.Builder(this@FcmService, UltimateProApp.CH_GENERAL)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(company).setSubText(company)
                    .setLargeIcon(logo)
                    .setGroup(group).setGroupSummary(true)
                    .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                    .setAutoCancel(true)
                    .setContentIntent(PendingIntent.getActivity(this@FcmService, group.hashCode(), home, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                    .build())
            } else nm.notify(id, builder.build())
        }
    }

    override fun onNewToken(token: String) {
        // Also sent at every app start, so a miss here (no connection) is made up then.
        runBlocking(Dispatchers.IO) { if (repo.isLoggedIn()) withTimeoutOrNull(9_000) { repo.registerFcmToken(token) } }
    }
}

// ── Background GPS Location Service ───────────────────────────────────────

@AndroidEntryPoint
class LocationService : Service() {

    @Inject lateinit var repo:       CrmRepository
    @Inject lateinit var tokenStore: TokenStore

    private lateinit var fusedClient: FusedLocationProviderClient
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.lastLocation?.let { loc ->
                scope.launch {
                    try {
                        repo.pingLocation(loc.latitude, loc.longitude, loc.bearing.toDouble())
                    } catch (e: Exception) { /* silent — don't crash the service */ }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        startForeground(NOTIF_ID, buildNotification())
        startTracking()
    }

    @SuppressWarnings("MissingPermission")
    private fun startTracking() {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 30_000L)
            .setMinUpdateDistanceMeters(30f)
            .setWaitForAccurateLocation(false)
            .build()
        fusedClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
    }

    override fun onDestroy() {
        fusedClient.removeLocationUpdates(locationCallback)
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, UltimateProApp.CH_LOCATION)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("UltimatePro")
            .setContentText("Location tracking active")
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }

    companion object {
        const val NOTIF_ID = 1001
    }
}
