package io.github.ajilis.skyr.core.documents

import io.github.ajilis.skyr.core.model.MeetingKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class TemplateLibraryTest {
    private val library = TemplateFormat.library

    /** the COPIL of the Professional Document Generator package, as it is there: four tables */
    private val packageCopil = """
        {"id": "copil", "category": "reunions", "title": "Comité de pilotage (COPIL)",
         "use_when": "Gouvernance de projet, jalons, arbitrages et risques",
         "specific_rule": "Mettre les écarts et décisions attendues en tête.",
         "sections": [
           {"id": "s1", "title": "Vue exécutive", "kind": "text", "instruction": "Exposer l'état global."},
           {"id": "s2", "title": "Avancement et jalons", "kind": "table", "instruction": "Comparer.", "columns": ["Jalon", "Prévu", "Réel", "Statut"]},
           {"id": "s3", "title": "Risques et alertes", "kind": "table", "instruction": "Isoler les menaces.", "columns": ["Risque", "Impact", "Mesure", "Responsable"]},
           {"id": "s4", "title": "Arbitrages", "kind": "table", "instruction": "Séparer.", "columns": ["Sujet", "Arbitrage", "Statut"]},
           {"id": "s5", "title": "Actions de pilotage", "kind": "table", "instruction": "Recenser.", "columns": ["Action", "Responsable", "Échéance", "Statut", "Commentaire"]}
         ]}
    """.trimIndent()

    @Test fun `the library has meetings, projects, sales and work on site, sized for a phone`() {
        assertEquals(21, library.size)
        assertEquals(setOf("reunions", "projet", "commercial", "terrain"), library.map { it.category }.toSet())
        assertEquals(library.size, library.map { it.id }.toSet().size)
        library.forEach { t ->
            assertTrue(t.id, Templates.ID.matches(t.id) && !t.builtIn)
            assertEquals(t.id, "fr", t.language)
            assertTrue(t.id, t.useWhen.isNotBlank() && t.instruction.isNotBlank() && t.keywords.isNotEmpty() && t.kinds.isNotEmpty())
            assertTrue(t.id, t.parts.count { it.kind == SectionKind.TABLE } <= TemplateFormat.MAX_TABLES)
            assertTrue(t.id, t.parts.filter { it.kind == SectionKind.TABLE }.all { it.columns.size in 2..TemplateFormat.MAX_COLUMNS })
        }
        // the documents someone must check before relying on them say so
        assertEquals(setOf("proces-verbal", "audit", "incident", "procedure"), library.filter { it.toValidate }.map { it.id }.toSet())
        // what Skyr writes already is not there twice
        assertTrue(library.none { it.id in setOf("compte-rendu-standard", "synthese-courte", "plan-action") })
    }

    @Test fun `a template from the package keeps two tables, the earlier ones become lists of the same details`() {
        val t = TemplateFormat.parse(packageCopil).single()
        assertEquals("copil", t.id)
        assertEquals("Comité de pilotage (COPIL)", t.name)
        assertEquals("Mettre les écarts et décisions attendues en tête.", t.instruction)
        assertEquals("fr", t.language)
        assertEquals(listOf(SectionKind.TEXT, SectionKind.LIST, SectionKind.LIST, SectionKind.TABLE, SectionKind.TABLE), t.parts.map { it.kind })
        assertEquals("Comparer. Chaque élément : jalon, prévu, réel, statut.", t.parts[1].instruction)
        assertTrue(t.parts[1].columns.isEmpty())
        // four columns at most
        assertEquals(listOf("Action", "Responsable", "Échéance", "Statut"), t.parts[4].columns)
    }

    @Test fun `a file holds one template or a list, and what can't be used is left out`() {
        val list = """[$packageCopil,
            {"id": "Pas un id !", "title": "x", "sections": [{"title": "a"}]},
            {"id": "sans-section", "title": "Sans section", "sections": []},
            {"id": "en-table", "title": "Table d'une colonne", "language": "en", "kinds": ["call", "nope"],
             "sections": [{"title": "Points", "kind": "table", "columns": ["Seule"]}, {"title": "Autre", "kind": "bizarre"}]}]"""
        val found = TemplateFormat.parse(list)
        assertEquals(listOf("copil", "en-table"), found.map { it.id })
        val odd = found[1]
        assertEquals(listOf(SectionKind.LIST, SectionKind.TEXT), odd.parts.map { it.kind })
        assertEquals(listOf(MeetingKind.CALL), odd.kinds)
        assertEquals("en", odd.language)
    }

    @Test fun `the package's ZIP gives its templates, not its catalogue or examples`() {
        val zip = ByteArrayOutputStream().also { bytes ->
            ZipOutputStream(bytes).use { z ->
                z.putNextEntry(ZipEntry("professional-document-generator/templates/reunions/copil.json")); z.write(packageCopil.toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("professional-document-generator/references/catalogue.json"))
                z.write("""[{"id": "copil", "title": "Comité de pilotage", "use_when": "…"}]""".toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("professional-document-generator/README.md")); z.write("# Lisez-moi".toByteArray()); z.closeEntry()
            }
        }.toByteArray()
        val found = TemplateFormat.parseZip(ByteArrayInputStream(zip))
        assertEquals(listOf("copil"), found.map { it.id })
        assertEquals(5, found.single().parts.size)
    }

    @Test fun `written out and read back, a template is the same`() {
        assertEquals(library, TemplateFormat.parse(TemplateFormat.write(library)))
    }

    @Test fun `a meeting's title ticks the templates its words name`() {
        fun ticked(title: String) = Templates.matching(title, library).map { it.id }
        assertEquals(listOf("copil"), ticked("COPIL projet Atlas"))
        assertEquals(listOf("visite-chantier"), ticked("Réunion de chantier, lot 3"))
        assertEquals(listOf("reunion-equipe"), ticked("réunion D'EQUIPE du lundi"))
        assertEquals(listOf("decouverte-besoins"), ticked("Appel prospect Dupont SA"))
        assertEquals(emptyList<String>(), ticked("Point budget T1"))
        // whole words only: "agenda" is not "AG", "visite de chantier" not a client visit
        assertEquals(emptyList<String>(), ticked("Revue de l'agenda"))
        assertFalse("visite-client" in ticked("Visite de chantier"))
    }

    @Test fun `a library template's prompt describes each section, in the meeting's language`() {
        val copil = library.first { it.id == "copil" }
        fun prompt(t: Template, code: String, lang: String) = DocumentPrompts.prompt(
            t, DocumentPromptInput("COPIL Atlas", MeetingKind.MEETING, emptyList(), "", "Speaker 1: On décale le jalon 2.", lang, code),
        )
        val fr = prompt(copil, "fr", "French")
        assertTrue(fr.contains("Write the document \"Comité de pilotage (COPIL)\" from this meeting. It is for: Gouvernance de projet"))
        assertTrue(fr.contains("Its own rule: \"Mettre les écarts"))
        assertTrue(fr.contains("Exactly these \"## \" headings, in this order: \"Vue exécutive\", \"Avancement et jalons\", \"Risques et alertes\", \"Arbitrages\", \"Actions de pilotage\"."))
        assertTrue(fr.contains("- Avancement et jalons: Seulement les jalons cités ; le prévu et le réel s'ils ont été dits. A Markdown table with the columns \"Jalon\", \"Prévu\", \"Réel\", \"Statut\", one row per item."))
        assertTrue(fr.contains("- Risques et alertes: Chaque risque"))
        assertTrue(fr.contains("As \"- \" bullets."))
        assertTrue(fr.contains("a table with no row known: that line instead of the table"))
        assertTrue(fr.contains("Start right away with the first \"## \" heading"))
        // an English meeting gets the headings in English
        assertTrue(prompt(copil, "en", "English").contains("in this order (written in English): \"Vue exécutive\""))
        // a draft to check: the writer adds the line, the model starts with the first heading as for any document
        assertTrue(prompt(library.first { it.id == "proces-verbal" }, "fr", "French").contains("Start right away with the first \"## \" heading"))
        assertEquals("*Projet à valider*", DocumentPrompts.draftLine("fr"))
        assertEquals("*Draft, to be checked*", DocumentPrompts.draftLine("en"))
    }

    @Test fun `every document keeps decisions, dates and opinions as they were said`() {
        val minutes = DocumentPrompts.prompt(
            Template(Templates.MINUTES, "Compte rendu"),
            DocumentPromptInput("Point", MeetingKind.MEETING, emptyList(), "", "Speaker 1: Bonjour.", "French", "fr"),
        )
        assertTrue(minutes.contains("A decision is only what people explicitly agreed on"))
        assertTrue(minutes.contains("\"next Tuesday\" stays \"next Tuesday\""))
        assertTrue(minutes.contains("Opinions and disagreements stay with who said them"))
    }
}
