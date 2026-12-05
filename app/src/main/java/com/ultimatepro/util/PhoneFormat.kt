package com.ultimatepro.util

// QA#18: one display format for US numbers on both apps (web lib/api.js formatPhone is
// the twin): 10 digits (or 11 starting with 1) -> "(555) 123-4567"; anything else as typed.
// Display only: dial / SMS intents keep using the raw stored number.
fun formatPhone(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    var d = raw.filter { it.isDigit() }
    if (d.length == 11 && d.startsWith("1")) d = d.substring(1)
    return if (d.length == 10) "(${d.substring(0, 3)}) ${d.substring(3, 6)}-${d.substring(6)}" else raw.trim()
}
