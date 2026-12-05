/*
 * Ported from Yogurt (https://github.com/FrigadeHQ/yogurt), app/src/main/library/filters.ts at commit
 * 369c79c295c8ca611496ebf3a8320fe5c3fb6e55. Copyright (c) 2026 Frigade, MIT License (see NOTICE.md).
 * Skyr adds the same rules in French.
 */
package io.github.ajilis.skyr.core.ask

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * Dates and people read out of a question in plain code, no model: they narrow which meetings are searched before
 * anything else. English and French words. [from]/[to]: a range of meeting start times (local days, weeks starting on
 * Monday). [people]: full names it mentions. [rest]: the question without its date words (folded), for the word search.
 */
data class Filters(val from: Long? = null, val to: Long? = null, val people: List<String> = emptyList(), val rest: String)

private const val DAY = 86_400_000L
private val MONTHS_EN = listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")
private val SHORT_EN = MONTHS_EN.map { it.take(3) }
private val MONTHS_FR = listOf("janvier", "fevrier", "mars", "avril", "mai", "juin", "juillet", "aout", "septembre", "octobre", "novembre", "decembre")
private val WEEKDAYS_EN = listOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
private val WEEKDAYS_FR = listOf("lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche")
/** first names that are also everyday words: a person only when written with a capital */
private val EVERYDAY = setOf(
    "will", "may", "mark", "bill", "june", "april", "august", "art", "grace", "hope", "joy", "rose", "max", "sky", "dawn", "faith", "frank", "pat", "sue", "ray", "rob", "jack", "chase", "drew", "gene", "guy", "lane", "skip", "sunny", "summer", "river", "page", "wade", "win",
    // French
    "pierre", "marine", "france", "victoire", "olive", "prudence", "constance", "aime", "claire", "blanche", "marguerite", "violette", "jean",
)

private class Rule(val re: Regex, val range: (MatchResult, Long, ZoneId) -> Pair<Long, Long>?)

private fun day(t: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(t).atZone(zone).toLocalDate()
private fun LocalDate.at(zone: ZoneId) = atStartOfDay(zone).toInstant().toEpochMilli()
private fun today(now: Long, zone: ZoneId) = day(now, zone).let { it.at(zone) to it.plusDays(1).at(zone) }
private fun dayRange(d: LocalDate, zone: ZoneId) = d.at(zone) to d.plusDays(1).at(zone)
private fun weekRange(now: Long, zone: ZoneId, back: Long): Pair<Long, Long> {
    val monday = day(now, zone).let { it.minusDays((it.dayOfWeek.value - 1).toLong()) }.minusWeeks(back)
    return monday.at(zone) to monday.plusWeeks(1).at(zone)
}
private fun monthRange(now: Long, zone: ZoneId, back: Long): Pair<Long, Long> {
    val first = day(now, zone).withDayOfMonth(1).minusMonths(back)
    return first.at(zone) to first.plusMonths(1).at(zone)
}
/** a named month (0-11), with a day or not: a month still to come this year means last year's */
private fun named(month: Int, dayOfMonth: Int?, now: Long, zone: ZoneId): Pair<Long, Long>? {
    val today = day(now, zone)
    val year = if (month + 1 > today.monthValue) today.year - 1 else today.year
    val first = LocalDate.of(year, month + 1, 1)
    if (dayOfMonth == null) return first.at(zone) to first.plusMonths(1).at(zone)
    if (dayOfMonth < 1 || dayOfMonth > first.lengthOfMonth()) return null
    return dayRange(first.withDayOfMonth(dayOfMonth), zone)
}
/** the last [weekday] (0 = Monday), today included unless [strictlyBefore] */
private fun lastWeekday(weekday: Int, strictlyBefore: Boolean, now: Long, zone: ZoneId): Pair<Long, Long> {
    val today = day(now, zone)
    var back = ((today.dayOfWeek.value - 1) - weekday + 7) % 7
    if (back == 0 && strictlyBefore) back = 7
    return dayRange(today.minusDays(back.toLong()), zone)
}

private val RULES: List<Rule> = listOf(
    // English (Yogurt's)
    Rule(Regex("\\b(?:in |over |during )?the (?:past|last) (\\d{1,3}) days\\b")) { m, now, _ -> (now - m.groupValues[1].toLong() * DAY) to now },
    Rule(Regex("\\btoday\\b|\\bthis (?:morning|afternoon|evening)\\b")) { _, now, z -> today(now, z) },
    Rule(Regex("\\byesterday\\b")) { _, now, z -> dayRange(day(now, z).minusDays(1), z) },
    Rule(Regex("\\b(this|last|past) week\\b")) { m, now, z -> weekRange(now, z, if (m.groupValues[1] == "this") 0 else 1) },
    Rule(Regex("\\b(this|last|past) month\\b")) { m, now, z -> monthRange(now, z, if (m.groupValues[1] == "this") 0 else 1) },
    // a month: after in/during/from/of/since/last, or with a day number ("october 12"); never "may" on its own
    Rule(Regex("\\b(?:(in|during|from|of|since|last) )?(${(MONTHS_EN + SHORT_EN.filter { it != "may" }).joinToString("|")})\\b(?: (\\d{1,2})(?:st|nd|rd|th)?\\b)?")) { m, now, z ->
        val word = m.groupValues[2]
        val dayNumber = m.groupValues[3].toIntOrNull()
        // "may" and short names ("oct", "jan") alone are too often something else
        if (m.groupValues[1].isEmpty() && dayNumber == null && (word == "may" || word in SHORT_EN)) null
        else named(MONTHS_EN.indexOf(word).takeIf { it >= 0 } ?: SHORT_EN.indexOf(word), dayNumber, now, z)
    },
    Rule(Regex("\\b(?:(on|last) )?(${WEEKDAYS_EN.joinToString("|")})(?:'s)?\\b")) { m, now, z ->
        lastWeekday(WEEKDAYS_EN.indexOf(m.groupValues[2]), m.groupValues[1] == "last", now, z)
    },
    // French, on the folded question (no accents)
    Rule(Regex("\\b(?:au cours des |lors des |pendant les |ces |les )(\\d{1,3}) derniers jours\\b")) { m, now, _ -> (now - m.groupValues[1].toLong() * DAY) to now },
    Rule(Regex("\\bavant[- ]hier\\b")) { _, now, z -> dayRange(day(now, z).minusDays(2), z) },
    Rule(Regex("\\baujourd'?hui\\b|\\bce matin\\b|\\bcet apres[- ]midi\\b|\\bce soir\\b")) { _, now, z -> today(now, z) },
    Rule(Regex("\\bhier\\b")) { _, now, z -> dayRange(day(now, z).minusDays(1), z) },
    Rule(Regex("\\bcette semaine\\b")) { _, now, z -> weekRange(now, z, 0) },
    Rule(Regex("\\b(?:la )?semaine (?:derniere|passee)\\b|\\bla derniere semaine\\b")) { _, now, z -> weekRange(now, z, 1) },
    Rule(Regex("\\bce mois(?:-ci| ci)?\\b")) { _, now, z -> monthRange(now, z, 0) },
    Rule(Regex("\\b(?:le )?mois (?:dernier|passe)\\b")) { _, now, z -> monthRange(now, z, 1) },
    // "en octobre", "le 12 octobre", "1er mars", "octobre dernier"
    Rule(Regex("\\b(?:(?:en|depuis|debut|fin|mi-?) |(?:le )?(\\d{1,2})(?:er)? )?(${MONTHS_FR.joinToString("|")})(?: dernier)?\\b")) { m, now, z ->
        named(MONTHS_FR.indexOf(m.groupValues[2]), m.groupValues[1].toIntOrNull(), now, z)
    },
    Rule(Regex("\\b(?:(?:le|ce) )?(${WEEKDAYS_FR.joinToString("|")})( dernier)?\\b")) { m, now, z ->
        lastWeekday(WEEKDAYS_FR.indexOf(m.groupValues[1]), m.groupValues[2].isNotEmpty(), now, z)
    },
)

private val SPACES_BEFORE = Regex("\\s+([?.!,])")
private val SPACES = Regex("\\s+")

/** [names]: everyone known from the meetings (invited, or heard speaking), as full names */
fun parseFilters(question: String, names: List<String>, now: Long, zone: ZoneId = ZoneId.systemDefault()): Filters {
    var rest = fold(question)
    var range: Pair<Long, Long>? = null
    for (r in RULES) {
        val m = r.re.find(rest) ?: continue
        val found = r.range(m, now, zone) ?: continue
        if (range == null) range = found
        rest = rest.replaceRange(m.range, " ")
    }
    rest = rest.replace(SPACES_BEFORE, "$1").replace(SPACES, " ").trim()

    val folded = fold(question)
    val people = names.map { it.trim() }.filter { it.isNotEmpty() }.distinct().filter { name ->
        val first = name.split(SPACES)[0]
        val whole = Regex("(?<![\\p{L}\\p{N}])${Regex.escape(fold(name))}(?![\\p{L}\\p{N}])")
        // a two-letter first name (Bo, Al) or an everyday word (Will, Pierre) only with its capital
        val exact = fold(first) in EVERYDAY || first.length < 3
        val firstRe = if (exact) Regex("(?<![\\p{L}\\p{N}])${Regex.escape(first)}(?![\\p{L}\\p{N}])")
        else Regex("(?<![\\p{L}\\p{N}])${Regex.escape(fold(first))}(?![\\p{L}\\p{N}])")
        whole.containsMatchIn(folded) || (first.length >= 2 && firstRe.containsMatchIn(if (exact) question else folded))
    }.sortedBy { n -> folded.indexOf(fold(n.split(SPACES)[0])).let { if (it < 0) Int.MAX_VALUE else it } }
    return Filters(range?.first, range?.second, people, rest)
}

/** for tests and logs: how many days a range covers */
internal fun Filters.days(): Long? = if (from == null || to == null) null else ChronoUnit.DAYS.between(Instant.ofEpochMilli(from), Instant.ofEpochMilli(to))
