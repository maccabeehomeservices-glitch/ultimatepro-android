package com.ultimatepro.util

// QA#12 / QA#13: DATE-only columns (invoices.due_date, estimates.valid_until) arrive as
// "2026-09-14T00:00:00.000Z" (UTC midnight) and were shown raw. Read the calendar day
// straight from the first 10 chars (no zone math, so it can never shift a day) and show
// it like the web does: "Sep 14, 2026".
private val MONTHS = listOf("Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec")

fun formatDateOnly(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    val p = raw.trim().take(10).split("-")
    val m = p.getOrNull(1)?.toIntOrNull()
    val d = p.getOrNull(2)?.toIntOrNull()
    return if (p.size == 3 && m != null && m in 1..12 && d != null) "${MONTHS[m - 1]} $d, ${p[0]}" else raw
}
