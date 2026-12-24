package com.ultimatepro.service

import android.content.Intent

/** What a tapped alert opens: a screen, in the company the alert is from. */
data class AlertLink(val route: String, val companyId: String?) {
    companion object {
        const val EXTRA_ROUTE = "navigate_to"
        const val EXTRA_COMPANY = "company_id"

        /** The screen for an alert's data (nav route), or null when it names none. */
        fun routeFor(data: Map<String, String?>): String? {
            fun v(k: String) = data[k]?.takeIf { it.isNotBlank() }
            val job = v("job_id")?.let { "jobs/$it" }
            val estimate = v("estimate_id")?.let { "estimates/$it" }
            val thread = v("conversation_id")?.let { "phone/sms/$it" }
            return when (v("type")) {
                null, "" -> job ?: estimate ?: thread
                "new_booking" -> job ?: "jobs"
                "estimate_signed" -> estimate ?: job
                // QA#147: a customer text opens the thread to reply in.
                "customer_text" -> thread ?: job ?: "phone"
                "incoming_sms" -> job ?: thread ?: "phone"
                "job_offer" -> "dashboard"          // Accept / Reject is on the dashboard
                else -> job ?: estimate ?: thread
            }
        }

        fun from(intent: Intent?): AlertLink? {
            val x = intent?.extras ?: return null
            val route = x.getString(EXTRA_ROUTE)
                ?: routeFor(listOf("type", "job_id", "estimate_id", "conversation_id").associateWith { x.getString(it) })
            val co = x.getString(EXTRA_COMPANY)?.takeIf { it.isNotBlank() }
            // An alert without a screen of its own still opens the app in its company.
            return (route ?: if (co != null) "dashboard" else null)?.let { AlertLink(it, co) }
        }
    }
}
