package com.ultimatepro.ui.common

import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import java.time.DayOfWeek
import java.time.temporal.WeekFields
import java.util.Locale

/**
 * David 2026-12-11 (his 71 / QA#119): every calendar starts the week on MONDAY, so the
 * weekend sits on the same line as its work week. Material3's DatePicker takes the first
 * day of the week from its locale (Sunday for en-US), so every date picker in the app uses
 * this state, built with the device locale plus the Unicode "first weekday = Monday" key.
 * If the platform ignores that key, it falls back to a Monday-first English locale.
 * Same rule as web components/ui/DateField.jsx.
 */
val MondayFirstLocale: Locale by lazy {
    val base = Locale.getDefault()
    val tagged = runCatching { Locale.Builder().setLocale(base).setUnicodeLocaleKeyword("fw", "mon").build() }.getOrNull()
    when {
        tagged != null && WeekFields.of(tagged).firstDayOfWeek == DayOfWeek.MONDAY -> tagged
        WeekFields.of(base).firstDayOfWeek == DayOfWeek.MONDAY -> base
        else -> Locale.UK
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberMondayDatePickerState(
    initialSelectedDateMillis: Long? = null,
    initialDisplayedMonthMillis: Long? = initialSelectedDateMillis,
): DatePickerState = remember {
    DatePickerState(
        locale = MondayFirstLocale,
        initialSelectedDateMillis = initialSelectedDateMillis,
        initialDisplayedMonthMillis = initialDisplayedMonthMillis,
        yearRange = DatePickerDefaults.YearRange,
        initialDisplayMode = DisplayMode.Picker,
    )
}

/**
 * Material3 1.2's DatePicker builds its week header and grid from the screen locale
 * (LocalConfiguration), not from the state, so the picker is shown under a configuration
 * whose locale starts the week on Monday. Use this instead of DatePicker(state = ...).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MondayDatePicker(state: DatePickerState, modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier) {
    val base = androidx.compose.ui.platform.LocalConfiguration.current
    val config = remember(base) {
        android.content.res.Configuration(base).apply { setLocale(MondayFirstLocale) }
    }
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalConfiguration provides config) {
        androidx.compose.material3.DatePicker(state = state, modifier = modifier)
    }
}
