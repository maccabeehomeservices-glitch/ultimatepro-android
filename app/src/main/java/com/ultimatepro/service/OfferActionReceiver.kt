package com.ultimatepro.service

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.ultimatepro.BuildConfig
import com.ultimatepro.R
import com.ultimatepro.UltimateProApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Accept / Decline on the job offer alert (David 2026-12-24). Answers that one offer with its own
 * one-time token (the same as the text's link), so the app neither opens nor switches company.
 */
class OfferActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val token = intent.getStringExtra("offer_token") ?: return
        val action = intent.getStringExtra("answer") ?: return
        val id = intent.getIntExtra("notification_id", 0)
        val company = intent.getStringExtra("company_name").orEmpty()
        val app = context.applicationContext
        val done = goAsync()
        show(app, id, company, if (action == "accept") "Accepting..." else "Declining...", false)
        CoroutineScope(Dispatchers.IO).launch {
            val text = try {
                val req = Request.Builder().url("${BuildConfig.API_BASE_URL}offer-answer/$token")
                    .post(JSONObject().put("action", action).toString().toRequestBody("application/json".toMediaType())).build()
                client.newCall(req).execute().use { r ->
                    val j = runCatching { JSONObject(r.body?.string().orEmpty()) }.getOrNull()
                    if (!r.isSuccessful) j?.optString("error")?.ifBlank { null } ?: "Could not answer. Open the app to try again."
                    else when (j?.optString("state")) {
                        "accepted" -> "Job accepted"
                        "rejected" -> "Job declined"
                        "expired" -> "This offer timed out"
                        "cancelled" -> "The office closed this offer"
                        "taken" -> "Someone else took this job"
                        "failed" -> "This offer is closed"
                        else -> "Answer sent"
                    }
                }
            } catch (e: Exception) { "No connection. Open the app to answer." }
            show(app, id, company, text, true)
            done.finish()
        }
    }

    private fun show(ctx: Context, id: Int, company: String, text: String, dismissable: Boolean) {
        val open = android.app.PendingIntent.getActivity(ctx, id, Intent(ctx, com.ultimatepro.MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
        ctx.getSystemService(NotificationManager::class.java).notify(id, NotificationCompat.Builder(ctx, UltimateProApp.CH_OFFERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (company.isBlank()) text else "$company: $text")
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).setGroup("offer-$id").setOngoing(!dismissable).build())
    }

    private companion object {
        val client: OkHttpClient = OkHttpClient.Builder().callTimeout(9, TimeUnit.SECONDS).build()   // a receiver has about 10 s
    }
}
