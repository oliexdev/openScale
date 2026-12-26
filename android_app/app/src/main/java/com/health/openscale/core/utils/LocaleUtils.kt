/*
 * openScale
 * Copyright (C) 2025 olie.xdev <olie.xdeveloper@googlemail.com>
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package com.health.openscale.core.utils

import android.app.LocaleManager
import android.content.res.Configuration
import android.content.res.Resources
import android.icu.text.DateIntervalFormat
import android.icu.text.DisplayContext
import android.icu.text.MeasureFormat
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.DateInterval
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.icu.util.ULocale
import android.os.Build
import android.os.LocaleList
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.View
import androidx.activity.ComponentActivity
import com.health.openscale.core.data.SupportedLanguage
import com.health.openscale.core.data.UnitType
import java.math.RoundingMode
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.WeekFields
import java.util.Date
import java.util.Locale
import kotlin.math.pow

/**
 * Utility object for language-related operations within the application.
 * Includes functions for changing the app's language and retrieving
 * supported languages.
 */
object LocaleUtils {

    private const val TAG = "LanguageUtil"

    @Volatile
    private var appLocaleOverride: Locale? = null

    private fun effectiveLocale(): Locale = appLocaleOverride ?: Locale.getDefault()

    /**
     * Updates the application's locale for the given activity.
     * The change is made persistent through the system (depending on the API version)
     * and typically requires a `recreate()` of the activity to take effect.
     *
     * @param activity The ComponentActivity whose locale is to be updated.
     * @param languageCode The language code (e.g., "en", "de") of the target language.
     *                     If null, the app follows the language of the system.
     */
    fun updateAppLocale(activity: ComponentActivity, languageCode: String?) {
        if (languageCode == null) {
            appLocaleOverride = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                activity.getSystemService(LocaleManager::class.java)?.applicationLocales = LocaleList.getEmptyLocaleList()
            } else {
                activity.recreate()
            }
            return
        }
        val targetLanguageEnum = SupportedLanguage.fromCode(languageCode)
            ?: SupportedLanguage.getDefault() // Fallback to the default language defined in the enum

        val effectiveLanguageCode = targetLanguageEnum.code

        if (effectiveLanguageCode.isBlank()) {
            LogManager.w(TAG, "Language code is blank, cannot update locale.")
            return
        }

        LogManager.d(TAG, "Attempting to set app locale to: $effectiveLanguageCode for Activity: ${activity::class.java.simpleName}")
        val newLocale = targetLanguageEnum.toLocale() // Use the toLocale() method of the enum
        val newLocaleList = LocaleList(newLocale)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                val localeManager = activity.getSystemService(LocaleManager::class.java)
                if (localeManager != null) {
                    LogManager.i(TAG, "Using LocaleManager to set application locales to: ${newLocale.toLanguageTag()}")
                    localeManager.applicationLocales = newLocaleList
                } else {
                    LogManager.w(TAG, "LocaleManager is null on API ${Build.VERSION.SDK_INT}, falling back to older method.")
                    applyConfigurationToActivity(activity, newLocale, newLocaleList)
                }
            } catch (e: Exception) {
                LogManager.e(TAG, "Error using LocaleManager", e)
                applyConfigurationToActivity(activity, newLocale, newLocaleList) // Fallback on error
            }
        } else {
            LogManager.i(TAG, "Using applyOverrideConfiguration for API ${Build.VERSION.SDK_INT} to set locale: ${newLocale.toLanguageTag()}")
            applyConfigurationToActivity(activity, newLocale, newLocaleList)
        }

        appLocaleOverride = newLocale  // keep a cached copy for formatters
    }

    /**
     * Applies the new locale configuration to the given activity.
     * This is the fallback method for older API versions or when LocaleManager is not available.
     */
    private fun applyConfigurationToActivity(activity: ComponentActivity, newLocale: Locale, newLocaleList: LocaleList) {
        // The locale change is triggered asynchronously from a coroutine; the activity may
        // already be finishing/destroyed, in which case applyOverrideConfiguration throws
        // IllegalStateException. Skip in that case — the new locale is persisted elsewhere
        // and applies on the next launch.
        if (activity.isFinishing || activity.isDestroyed) {
            LogManager.w(TAG, "Activity is finishing or destroyed, skipping locale override.")
            return
        }

        val currentActivityConfiguration = activity.resources.configuration
        val currentActivityLocale = currentActivityConfiguration.locales.get(0)

        // Only apply if the language or country actually changes,
        // to avoid unnecessary configuration changes.
        if (currentActivityLocale.language != newLocale.language ||
            (newLocale.country.isNotBlank() && currentActivityLocale.country != newLocale.country)) {

            val newConfiguration = Configuration(currentActivityConfiguration)
            newConfiguration.setLocale(newLocale)
            newConfiguration.setLocales(newLocaleList) // Important for a consistent locale list

            try {
                activity.applyOverrideConfiguration(newConfiguration)
                LogManager.i(TAG, "Applied override configuration to activity for locale: ${newLocale.toLanguageTag()}.")
            } catch (e: IllegalStateException) {
                LogManager.e(TAG, "applyOverrideConfiguration failed (activity in invalid state).", e)
            }
        } else {
            LogManager.d(TAG, "Activity locale is already set to: ${newLocale.toLanguageTag()}. No configuration override needed.")
        }
    }

    /**
     * Format a numeric *string* for display according to the given UnitType.
     * - For ST, 'value' is expected to be decimal stones (e.g., "12.5") and will be shown as "12 st 7 lb".
     * - For KG/LB, the number is localized and a short unit suffix is appended.
     * - If includeSign = true, a '+' or '−' (Unicode minus) is prefixed based on the numeric sign.
     * - Returns "" for blank input; returns the raw string if parsing fails.
     */
    @JvmStatic
    fun formatValueForDisplay(
        value: String,
        unit: UnitType,
        includeSign: Boolean = false,
        locale: Locale = effectiveLocale(), // oder Locale.getDefault()
    ): String {
        if (value.isBlank()) return ""

        val n = value.replace(',', '.').toDoubleOrNull() ?: return value
        val signPrefix = when {
            !includeSign -> ""
            n == 0.0     -> ""
            else         -> signOf(n)
        }
        val absVal = kotlin.math.abs(n)

        if (unit == UnitType.ST) {
            val (st, lb) = ConverterUtils.decimalStToStLb(absVal)
            return "$signPrefix$st st $lb lb"
        }
        val number = formatNumber(absVal, maxFractionFor(unit), locale)
        val suffix = if (unit.displayName.isEmpty()) "" else " ${unit.displayName}"
        return "$signPrefix$number$suffix"
    }

    /**
     * A measured value with its unit: "78.4 kg", "78.35 kg", "58.0 %".
     *
     * [computed] marks averages and trends, which are not exact beyond one decimal.
     */
    fun formatMeasurement(value: Float, unit: UnitType, computed: Boolean = false): String {
        if (unit == UnitType.ST) return formatValueForDisplay(value.toString(), unit)
        val maxFraction = measurementFraction(unit, computed)
        val number = formatNumber(value.toDouble(), maxFraction, effectiveLocale(), minFraction = minOf(1, maxFraction))
        return if (unit.displayName.isEmpty()) number else "$number ${unit.displayName}"
    }

    /** A range with the unit named once, or only its upper end if it starts at zero. */
    fun formatRange(range: ClosedFloatingPointRange<Float>, unit: UnitType): String {
        val high = formatMeasurement(range.endInclusive, unit, computed = true)
        return when {
            range.start <= 0f -> "≤ $high"
            unit == UnitType.ST -> "${formatMeasurement(range.start, unit)} – $high"
            else -> "${formatMeasurement(range.start, UnitType.NONE, computed = true)}–$high"
        }
    }

    /** The value as [formatMeasurement] prints it, so that sums and differences match what the reader sees. */
    fun roundMeasurement(value: Float, unit: UnitType, computed: Boolean = false): Float {
        val factor = 10.0.pow(measurementFraction(unit, computed))
        return (Math.round(value * factor) / factor).toFloat()
    }

    private fun measurementFraction(unit: UnitType, computed: Boolean): Int =
        maxFractionFor(unit).coerceAtMost(if (computed) 1 else 2)

    /** [value] as the text of an input field: the decimal separator of the locale, but no grouping. */
    fun numberInput(value: Float, unit: UnitType): String {
        // Stones are entered as stones and pounds; two decimals are too few to hit every pound.
        val decimals = if (unit == UnitType.ST) 3 else 2
        val rounded = value.toBigDecimal().setScale(decimals, RoundingMode.HALF_UP).stripTrailingZeros()
        return rounded.setScale(maxOf(rounded.scale(), 1)).toPlainString()
            .replace('.', DecimalFormatSymbols.getInstance(effectiveLocale()).decimalSeparator)
    }

    /** Reads what a user typed, whichever digits and decimal separator the keyboard offers. */
    fun parseNumber(text: String): Float? = text.trim()
        .map { char ->
            when {
                char.isDigit() -> Character.digit(char, 10).digitToChar()
                char == ',' || char == '\u066B' -> '.'
                else -> char
            }
        }
        .joinToString("").toFloatOrNull()?.takeIf { it.isFinite() }

    /** The mark keeps the sign in front of the number in right-to-left languages. */
    private fun signOf(value: Double): String {
        val sign = if (value < 0) "−" else "+"
        val isRtl = TextUtils.getLayoutDirectionFromLocale(effectiveLocale()) == View.LAYOUT_DIRECTION_RTL
        return if (isRtl) "\u200E$sign" else sign
    }

    /** A change with its sign; "±0 kg" when it is too small to show. */
    fun formatChange(change: Float, unit: UnitType, computed: Boolean = false): String {
        val amount = kotlin.math.abs(change)
        val sign = signOf(change.toDouble())
        if (unit == UnitType.ST) {
            val (stones, pounds) = ConverterUtils.decimalStToStLb(amount.toDouble())
            return when {
                stones == 0 && pounds == 0 -> "±0 lb"
                stones == 0 -> "$sign$pounds lb"
                else -> "$sign$stones st $pounds lb"
            }
        }
        val maxFraction = measurementFraction(unit, computed)
        val smallest = 0.5 * 10.0.pow(-maxFraction)
        if (amount < smallest) return "±0 ${unit.displayName}".trimEnd()
        return sign + formatMeasurement(amount, unit, computed)
    }

    /**
     * How many decimals a value of this [unit] is shown with. Single source of truth for
     * [formatValueForDisplay] and for callers that need the bare number — a table that puts the
     * unit in its column header still has to round the way the rest of the app rounds.
     *
     * [UnitType.ST] has no meaningful answer: it renders as two parts ("12 st 7 lb").
     */
    @JvmStatic
    fun maxFractionFor(unit: UnitType): Int = when (unit) {
        UnitType.KG, UnitType.INCH -> 2
        UnitType.KCAL, UnitType.BPM -> 0
        else -> 1
    }

    /**
     * The value alone, rounded as [formatValueForDisplay] would round it but without the unit —
     * for tables that name the unit once, in the row or column header.
     *
     * [fixedDecimals] keeps trailing zeros, so a column of numbers lines up on the decimal point:
     * "80.61" above "78.60", not above "78.6".
     *
     * [UnitType.ST] keeps its suffixes, since "12 st 7 lb" cannot be written as a bare number.
     */
    @JvmStatic
    fun formatValueWithoutUnit(
        value: String,
        unit: UnitType,
        includeSign: Boolean = false,
        locale: Locale = effectiveLocale(),
        fixedDecimals: Boolean = false,
    ): String {
        if (unit == UnitType.ST) return formatValueForDisplay(value, unit, includeSign, locale)
        if (value.isBlank()) return ""

        val n = value.replace(',', '.').toDoubleOrNull() ?: return value
        val signPrefix = when {
            !includeSign -> ""
            n == 0.0     -> ""
            else         -> signOf(n)
        }
        val fractions = maxFractionFor(unit)
        return signPrefix + formatNumber(
            value       = kotlin.math.abs(n),
            maxFraction = fractions,
            locale      = locale,
            minFraction = if (fixedDecimals) fractions else 0,
        )
    }

    /**
     * The calendar-week rule (first day of week, minimal days in first week) for grouping
     * measurements into weeks.
     *
     * Deliberately read from the **device** configuration, never from [effectiveLocale] or
     * `Locale.getDefault()`: [SupportedLanguage.toLocale] builds region-less locales such as
     * `de`, and `WeekFields.of(Locale("de"))` is Sunday-based with a 1-day first week — so a
     * German user picking the German in-app language would get Sunday weeks. On API 33+
     * [updateAppLocale] additionally pushes that region-less locale into `LocaleManager`,
     * where it can also become `Locale.getDefault()`.
     *
     * Falls back to ISO whenever no region is known (or the framework is unavailable, as in
     * plain JVM unit tests), so the result is deterministic instead of accidentally Sunday.
     */
    @JvmStatic
    fun systemWeekFields(): WeekFields = runCatching {
        val locale = Resources.getSystem().configuration.locales[0]
        if (locale.country.isNullOrBlank()) WeekFields.ISO else WeekFields.of(locale)
    }.getOrDefault(WeekFields.ISO)

    /**
     * Formats the span from [from] to [to] as weeks and days, e.g. "6 weeks, 3 days". Zero
     * components are left out; below a week only the day count is returned.
     *
     * Weeks are the coarsest unit on purpose — months would have to come from [java.time.Period]
     * to be calendar-correct, and a diet is counted in weeks anyway.
     *
     * Unit names, plural rules and the list separator come from [MeasureFormat] — a hand-rolled
     * singular/plural pair is wrong in every language with more than two forms, and openScale
     * ships Polish, Russian and Slovenian among others.
     */
    @JvmStatic
    fun formatElapsed(from: LocalDate, to: LocalDate): String {
        val totalDays = ChronoUnit.DAYS.between(from, to).coerceAtLeast(0L).toInt()
        if (totalDays < DAYS_PER_WEEK) return formatDays(totalDays)

        val parts = buildList {
            add(Measure(totalDays / DAYS_PER_WEEK, MeasureUnit.WEEK))
            val days = totalDays % DAYS_PER_WEEK
            if (days > 0) add(Measure(days, MeasureUnit.DAY))
        }
        return measureFormat(MeasureFormat.FormatWidth.WIDE).formatMeasures(*parts.toTypedArray())
    }

    /** An epoch timestamp as the calendar date it falls on in the device's zone. */
    @JvmStatic
    fun toLocalDate(timestampMillis: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(timestampMillis).atZone(zone).toLocalDate()

    fun startOfDay(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Long =
        date.atStartOfDay(zone).toInstant().toEpochMilli()

    // Pure calendar dates (birth date, goal target date) are stored as UTC midnight of that day.
    // The Material date picker takes and returns the same form, so use these two for it as well.

    /** Writes a pure calendar date in its stored form. */
    fun toStoredDate(date: LocalDate): Long =
        date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    /**
     * Reads a pure calendar date from its stored form. Values that are not UTC midnight come from
     * old app versions, which stored a local time.
     */
    fun fromStoredDate(storedMillis: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        toLocalDate(storedMillis, if (storedMillis % MILLIS_PER_DAY == 0L) ZoneOffset.UTC else zone)

    /** Moves [timestamp] to [date], keeping its local time of day. */
    fun moveDate(timestamp: Long, date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Long =
        Instant.ofEpochMilli(timestamp).atZone(zone).with(date).toInstant().toEpochMilli()

    /**
     * A short localized date, e.g. "Oct 31" or "31. Okt". The year is only spelled out when the
     * date is not in the current one, where leaving it off would be ambiguous.
     */
    @JvmStatic
    fun formatCompactDate(date: LocalDate): String =
        date.format(dateFormatter(if (date.year == LocalDate.now().year) "dMMM" else "dMMMy"))

    /** From one day to another, naming month and year only once where they are the same: "Jan 7 – 21, 2024". */
    fun formatPeriod(startMillis: Long, endMillis: Long): String =
        DateIntervalFormat.getInstance("yMMMd", ULocale.forLocale(effectiveLocale())).format(DateInterval(startMillis, endMillis))

    /** "Yesterday", "Today" or "Tomorrow"; null for any other day. */
    fun relativeDay(date: LocalDate): String? {
        val direction = when (date) {
            LocalDate.now() -> RelativeDateTimeFormatter.Direction.THIS
            LocalDate.now().minusDays(1) -> RelativeDateTimeFormatter.Direction.LAST
            LocalDate.now().plusDays(1) -> RelativeDateTimeFormatter.Direction.NEXT
            else -> return null
        }
        return RelativeDateTimeFormatter.getInstance(
            ULocale.forLocale(effectiveLocale()),
            null,
            RelativeDateTimeFormatter.Style.LONG,
            DisplayContext.CAPITALIZATION_FOR_BEGINNING_OF_SENTENCE,
        ).format(direction, RelativeDateTimeFormatter.AbsoluteUnit.DAY)
    }

    /** When something was measured: "Today, 07:12", "Tue, Dec 22, 07:12", "Dec 22, 2025, 07:12". */
    fun formatMoment(timestamp: Long): String {
        val date = toLocalDate(timestamp)
        val day = relativeDay(date)
            ?: date.format(dateFormatter(if (date.year == LocalDate.now().year) "EdMMM" else "dMMMy"))
        return "$day, ${formatTime(timestamp)}"
    }

    // java.text.DateFormat follows the 12/24 hour choice of the device.
    fun formatTime(timestamp: Long): String =
        java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, effectiveLocale()).format(Date(timestamp))

    /** A formatter for a date skeleton such as "dMMM", in the app locale's field order. */
    @JvmStatic
    fun dateFormatter(skeleton: String): DateTimeFormatter {
        // LocalDate is Gregorian; a locale calendar such as "zh-CN-u-ca-chinese" yields pattern
        // fields DateTimeFormatter rejects.
        val locale = Locale.Builder()
            .setLocale(effectiveLocale())
            .setUnicodeLocaleKeyword("ca", "gregory")
            .build()
        return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
    }

    fun formatAge(years: Int): String =
        measureFormat(MeasureFormat.FormatWidth.WIDE).formatMeasures(Measure(years, MeasureUnit.YEAR))

    /** A bare localized day count, e.g. "45 days". */
    @JvmStatic
    fun formatDays(days: Int): String =
        measureFormat(MeasureFormat.FormatWidth.WIDE)
            .formatMeasures(Measure(days.coerceAtLeast(0), MeasureUnit.DAY))

    private fun measureFormat(width: MeasureFormat.FormatWidth): MeasureFormat =
        MeasureFormat.getInstance(effectiveLocale(), width)

    private const val DAYS_PER_WEEK = 7
    private const val MILLIS_PER_DAY = 86_400_000L

    /**
     * Locale-aware number formatting with clamped fraction digits.
     * Returns the raw string if parsing fails.
     */
    @JvmStatic
    fun formatNumber(value: Double, maxFraction: Int, locale: Locale, minFraction: Int = 0): String {
        val cleaned = if (kotlin.math.abs(value) < 1e-9) 0.0 else value // avoid "-0"
        return NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = minFraction
            maximumFractionDigits = maxFraction
            isGroupingUsed = false
        }.format(cleaned)
    }
}
