package io.github.ajilis.skyr.core.ask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** words, dates, names and kinds read out of questions, in French and English */
class SearchWordsTest {
    private val zone = ZoneId.of("Europe/Paris")
    /** Saturday 5 December 2026, 17:00 in Paris */
    private val now = ZonedDateTime.of(2026, 12, 5, 17, 0, 0, 0, zone).toInstant().toEpochMilli()
    private fun at(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atStartOfDay(zone).toInstant().toEpochMilli()
    private fun range(q: String) = parseFilters(q, emptyList(), now, zone).let { it.from to it.to }

    @Test fun `words are folded, stemmed and stripped of common ones`() {
        assertEquals(listOf("budget", "toiture"), wordsOf("Qu'est-ce qu'on a dit sur les budgets de la toiture ?"))
        assertEquals(listOf("reunion"), tokensOf("Réunion").distinct())
        assertEquals(listOf("pricing", "launch"), wordsOf("What did they say about pricing for the launch?"))
    }

    @Test fun `French dates narrow the meetings`() {
        assertEquals(at(2026, 12, 4) to at(2026, 12, 5), range("Qu'a-t-on dit hier ?"))
        assertEquals(at(2026, 12, 3) to at(2026, 12, 4), range("et avant-hier ?"))
        assertEquals(at(2026, 12, 5) to at(2026, 12, 6), range("la réunion d'aujourd’hui"))
        assertEquals(at(2026, 11, 23) to at(2026, 11, 30), range("les décisions de la semaine dernière"))
        assertEquals(at(2026, 11, 30) to at(2026, 12, 7), range("cette semaine"))
        assertEquals(at(2026, 11, 1) to at(2026, 12, 1), range("le mois dernier"))
        assertEquals(at(2026, 10, 1) to at(2026, 11, 1), range("les réunions d'octobre"))
        assertEquals(at(2026, 10, 12) to at(2026, 10, 13), range("le 12 octobre"))
        // the month we are in is this year's; one still to come, last year's
        assertEquals(at(2026, 12, 1) to at(2027, 1, 1), range("en décembre"))
        val june = ZonedDateTime.of(2026, 6, 15, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(at(2025, 9, 1) to at(2025, 10, 1), parseFilters("en septembre", emptyList(), june, zone).let { it.from to it.to })
        // Saturday: Monday is five days back; "lundi dernier" the same, today's weekday a week back
        assertEquals(at(2026, 11, 30) to at(2026, 12, 1), range("lundi"))
        assertEquals(at(2026, 11, 28) to at(2026, 11, 29), range("samedi dernier"))
        assertEquals(now - 7 * 86_400_000L to now, range("au cours des 7 derniers jours"))
    }

    @Test fun `English dates still work`() {
        assertEquals(at(2026, 12, 4) to at(2026, 12, 5), range("what did we say yesterday?"))
        assertEquals(at(2026, 11, 23) to at(2026, 11, 30), range("last week"))
        assertEquals(at(2026, 10, 12) to at(2026, 10, 13), range("on october 12"))
        assertNull(range("may I ask about the budget").first)
    }

    @Test fun `the date words leave the rest for the word search`() {
        val f = parseFilters("Qu'a dit Claire sur le devis la semaine dernière ?", listOf("Claire Martin", "Marc"), now, zone)
        assertEquals(listOf("Claire Martin"), f.people)
        assertTrue(f.rest, "semaine" !in f.rest && "devis" in f.rest)
    }

    @Test fun `everyday first names count only with their capital`() {
        assertEquals(emptyList<String>(), parseFilters("la pierre de la façade", listOf("Pierre Durand"), now, zone).people)
        assertEquals(listOf("Pierre Durand"), parseFilters("qu'a dit Pierre ?", listOf("Pierre Durand"), now, zone).people)
        assertEquals(listOf("Hélène Roux"), parseFilters("et helene ?", listOf("Hélène Roux"), now, zone).people)
    }

    @Test fun `question kinds in French and English`() {
        fun kind(q: String) = questionKind(q, parseFilters(q, emptyList(), now, zone))
        assertEquals(Kind.FIND, kind("Qu'est-ce que Marc a dit sur le devis ?"))
        assertEquals(Kind.ACROSS, kind("Quelles sont mes actions ?"))
        assertEquals(Kind.ACROSS, kind("Qu'est-ce qu'on a décidé ?"))
        assertEquals(Kind.ACROSS, kind("Toutes les décisions"))
        assertEquals(Kind.ACROSS, kind("Résume les réunions de la semaine dernière"))
        assertEquals(Kind.OVERVIEW, kind("Comment s'est passée la réunion ?"))
        assertEquals(Kind.OVERVIEW, kind("De quoi on a parlé avec le client ?"))
        assertEquals(Kind.ACROSS, kind("What are my action items?"))
        assertEquals(Kind.OVERVIEW, kind("How did the call go?"))
    }
}
