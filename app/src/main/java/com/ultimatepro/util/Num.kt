package com.ultimatepro.util

// QA#11: node-postgres returns NUMERIC / DECIMAL / COUNT(*) / SUM() values as JSON
// STRINGS ("199.00", "60.00", "3"). The old `(x as? Number)?.toDouble() ?: 0.0` pattern
// is null for a String, so every such field silently became 0 ($0 payments, $0 plans,
// 0%/0% agreements, 0 calls). These read a Number OR a numeric String.
// (Same contract as PayrollScreens' numD, which fixed this for Payroll in P2.23.)

/** The value as a Double, or null when absent / not numeric. */
fun Any?.asDouble(): Double? = when (this) {
    is Number -> this.toDouble()
    is String -> this.trim().toDoubleOrNull()
    else -> null
}

/** The value as an Int (truncating), or null when absent / not numeric. */
fun Any?.asInt(): Int? = when (this) {
    is Number -> this.toInt()
    is String -> this.trim().let { s -> s.toIntOrNull() ?: s.toDoubleOrNull()?.toInt() }
    else -> null
}
