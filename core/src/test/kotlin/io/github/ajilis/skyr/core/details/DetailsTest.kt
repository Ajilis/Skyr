package io.github.ajilis.skyr.core.details

import io.github.ajilis.skyr.core.documents.TemplateFormat
import io.github.ajilis.skyr.core.model.Meeting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailsTest {
    private val vocabulary = Tags.vocabulary(listOf("Urgent", "commercial"))

    @Test fun `tags are kept clean and once each, whatever their case and accents`() {
        assertEquals("À facturer", Tags.clean("  à   facturer "))
        assertEquals(listOf("Projet", "Commercial", "Terrain", "Client", "Prospect", "Personnel", "Urgent"), vocabulary)
        assertEquals(listOf("Terrain", "Urgent"), Tags.merge(listOf("Terrain"), listOf("terrain", "urgent", "  ", "Urgent")))
        assertTrue(Tags.same("Réunion", "reunion"))
    }

    @Test fun `a title's words and the library templates written give tags`() {
        assertEquals(listOf("Prospect"), DetailsRules.fromTitle("Appel prospect Dupont SA").tags)
        assertEquals(listOf("Personnel"), DetailsRules.fromTitle("RDV perso banque").tags)
        // the staff, not a private matter
        assertEquals(emptyList<String>(), DetailsRules.fromTitle("Réunion du personnel").tags)
        assertEquals(listOf("Projet"), DetailsRules.fromTitle("COPIL projet Atlas").tags)
        assertEquals(listOf("Terrain"), DetailsRules.fromTitle("Réunion de chantier, lot 3").tags)
        assertEquals(listOf("Commercial", "Client"), DetailsRules.fromTitle("Devis client Martin").tags)
        assertEquals(emptyList<String>(), DetailsRules.fromTitle("Point budget T1").tags)
        // whole words: "clientèle" is not "client"
        assertEquals(emptyList<String>(), DetailsRules.fromTitle("Étude de clientèle").tags)
        val library = TemplateFormat.library.associateBy { it.id }
        assertEquals(listOf("Terrain", "Commercial"), DetailsRules.fromTemplates(listOfNotNull(library["copil"], library["visite-chantier"], library["negociation"])).tags)
    }

    @Test fun `what is found never replaces what the person typed, and only adds tags`() {
        val m = Meeting(id = "m", createdAt = 0, client = "Dupont SA", tags = listOf("Urgent"))
        val after = m.withFound(Found(tags = listOf("Prospect", "urgent"), client = "Société Dupont", project = "Atlas", place = "Lyon"))
        assertEquals("Dupont SA", after.client)
        assertEquals("Atlas", after.project)
        assertEquals("Lyon", after.place)
        assertEquals(listOf("Urgent", "Prospect"), after.tags)
        // a field emptied by the person counts as empty
        assertEquals("Atlas", m.copy(project = " ").withFound(Found(project = "Atlas")).project)
        assertEquals("Client: Dupont SA. Project: Atlas. Place: Lyon. Tags: Urgent, Prospect", after.detailsLine())
        assertEquals("Client : Dupont SA", Meeting(id = "x", createdAt = 0, client = "Dupont SA").detailsLine(DetailsLabels("Client", "Projet", "Lieu", "Étiquettes", " : ")))
    }

    @Test fun `the model's four lines are read back, with only the person's tags`() {
        val found = DetailsPrompt.parse(
            """
            Tags: Commercial, Prospect, Vente, urgent
            Client: Dupont SA
            Project: NONE
            Place: Lyon, agence Part-Dieu.
            """.trimIndent(),
            vocabulary,
        )
        assertEquals(listOf("Commercial", "Prospect", "Urgent"), found.tags)
        assertEquals("Dupont SA", found.client)
        assertNull(found.project)
        assertEquals("Lyon, agence Part-Dieu", found.place)
        // in French, as bullets in bold, with "aucun"
        val fr = DetailsPrompt.parse("- **Étiquettes :** Terrain\n- **Client :** aucun\n- **Projet :** « Atlas »\n- **Lieu :** non précisé", vocabulary)
        assertEquals(listOf("Terrain"), fr.tags)
        assertNull(fr.client)
        assertEquals("Atlas", fr.project)
        assertNull(fr.place)
        assertEquals(Found(), DetailsPrompt.parse("## Notes factices\n- rien à voir", vocabulary))
    }

    @Test fun `the question names the tags, says what the suggested ones mean, and forbids guessing`() {
        val q = DetailsPrompt.question(vocabulary)
        assertTrue(q.startsWith("Now say what this meeting is about"))
        assertTrue(q.contains("Prospect (with a possible client, not yet one)"))
        assertTrue(q.contains(", Urgent."))
        assertTrue(q.contains("Never guess"))
        val alone = DetailsPrompt.standalone("Appel Dupont", "## Besoins\n- Un devis pour 20 postes.", vocabulary)
        assertTrue(alone.startsWith("Here are the notes of a meeting titled \"Appel Dupont\":"))
        assertTrue(alone.contains("from these notes"))
    }
}
