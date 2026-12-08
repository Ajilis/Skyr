package io.github.ajilis.skyr

import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.ViewParent
import android.view.Window
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.and
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ajilis.skyr.core.export.ExportSection
import io.github.ajilis.skyr.core.model.FollowUp
import io.github.ajilis.skyr.sharing.PdfInput
import io.github.ajilis.skyr.sharing.PdfLabels
import io.github.ajilis.skyr.sharing.PdfMinutes
import io.github.ajilis.skyr.core.model.MeetingKind
import io.github.ajilis.skyr.core.model.MeetingState
import io.github.ajilis.skyr.core.model.Person
import io.github.ajilis.skyr.core.model.Segment
import io.github.ajilis.skyr.core.model.Source
import io.github.ajilis.skyr.core.model.TitleSource
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.TimeZone

/**
 * Pictures of the real screens, drawn on the JVM by Robolectric (no emulator): the list, a meeting, the swipe and its
 * bin, the date dialog, Ask and Settings; in light and dark, C-Cure's colours and Material You's, at twice the text
 * size, on a small phone, in landscape and on a tablet. They land in app/build/screenshots, and the Screenshots
 * workflow publishes them on a branch, to look at each change of the UI (docs/design-system/MASTER.md).
 *
 * Android 14 (SDK 34): later SDKs need Java 21 in Robolectric, the build uses 17. The native libraries don't load on
 * the JVM, as on a phone they weren't built for: the app says so and goes on, which is what is drawn.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// French from the start: the app reads its built-in template names and the meetings' language when it starts
@Config(sdk = [34], qualifiers = "fr-rFR")
class ScreenshotsTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val graph get() = ApplicationProvider.getApplicationContext<SkyrApp>().graph
    private val out = File(System.getProperty("skyr.screenshots") ?: "build/screenshots").apply { mkdirs() }

    @Before
    fun meetings() {
        Locale.setDefault(Locale.FRANCE)
        TimeZone.setDefault(TimeZone.getTimeZone(PARIS))
        val store = graph.store
        store.create(title = "Point budget T1").also { m ->
            store.update(m.id) {
                it.copy(
                    titleSource = TitleSource.USER, state = MeetingState.READY, kind = MeetingKind.MEETING,
                    startedAt = at(3, 9, 30), endedAt = at(3, 10, 24), project = "Budget 2027", tags = listOf("Projet"), followUp = FollowUp.IN_PROGRESS,
                    attendees = listOf(Person("Claire Martin"), Person("Marc Dubois"), Person("Sophie Laurent")),
                )
            }
            store.setTranscript(m.id, listOf(
                Segment(0, 7_000, "Bonjour à tous, on commence par le budget du premier trimestre.", "Claire Martin"),
                Segment(7_000, 15_000, "Le marketing demande 42 000 euros, soit 5 000 de plus que prévu.", "Marc Dubois"),
                Segment(15_000, 22_000, "C'est acceptable si on décale le salon de mars à juin.", "Sophie Laurent"),
                Segment(22_000, 30_000, "D'accord. Marc envoie le budget révisé avant vendredi.", "Claire Martin"),
            ))
            // its audio, so that a recording can be added to it (a short silence: the screens only need it to exist)
            io.github.ajilis.skyr.core.audio.WavWriter(store.audioFile(m.id)).use { it.write(ShortArray(1_600)) }
            store.setEnhancedNotes(m.id, """
                ## Décisions
                - Le budget marketing du premier trimestre passe à **42 000 €**.
                - Le salon de mars est décalé à juin.

                ## Actions
                - **Marc** : envoyer le budget révisé avant vendredi.
                - **Sophie** : prévenir l'organisateur du salon.
            """.trimIndent())
        }
        // a meeting whose title names a library template: the chooser ticks the COPIL
        store.create(title = COPIL).also { m ->
            store.update(m.id) {
                it.copy(titleSource = TitleSource.USER, state = MeetingState.READY, kind = MeetingKind.MEETING, startedAt = at(4, 14, 0), endedAt = at(4, 15, 10))
            }
            store.setTranscript(m.id, listOf(Segment(0, 8_000, "Le jalon 2 glisse de deux semaines, il faut arbitrer.", "Claire Martin")))
        }
        // every kind of conversation shows in the list, each with its pictogram
        store.create(title = "Appel prospect Dupont SA").also { m ->
            store.update(m.id) {
                it.copy(
                    titleSource = TitleSource.USER, state = MeetingState.READY, kind = MeetingKind.CALL, startedAt = at(4, 11, 0), endedAt = at(4, 11, 18),
                    client = "Dupont SA", place = "Lyon", tags = listOf("Commercial", "Prospect"), followUp = FollowUp.TO_DO,
                )
            }
            store.setTranscript(m.id, listOf(Segment(0, 5_000, "Bonjour, je vous appelle au sujet de votre demande de devis.", "Speaker 1")))
        }
        store.create(title = "Entretien candidat développeur", source = Source.AUDIO_FILE).also { m ->
            store.update(m.id) {
                it.copy(titleSource = TitleSource.USER, state = MeetingState.READY, kind = MeetingKind.INTERVIEW, startedAt = at(2, 14, 0), endedAt = at(2, 14, 46))
            }
            store.setTranscript(m.id, listOf(Segment(0, 6_000, "Pouvez-vous nous parler de votre dernier projet ?", "Speaker 1")))
        }
        store.create(title = "Réunion d'équipe du lundi").also { m ->
            store.update(m.id) { it.copy(titleSource = TitleSource.USER, state = MeetingState.FAILED, kind = MeetingKind.VIDEO, error = "audio file unreadable", startedAt = at(1, 9, 0), endedAt = at(1, 9, 32)) }
        }
        store.create().also { m -> store.update(m.id) { it.copy(startedAt = at(4, 16, 15)) } }
    }

    // the Pixel 6a, the phone Skyr is tried on: 411 × 914 dp
    @Test fun list() = shot("01-liste-clair") {}
    @Test fun listDark() = shot("02-liste-sombre", PHONE_NIGHT) {}
    @Test fun listMaterialYou() = shot("03-liste-material-you", brand = false) {}
    @Test fun listSmallPhone() = shot("04-liste-petit-telephone", SMALL) {}
    @Test fun listLandscape() = shot("04b-liste-paysage", LANDSCAPE) {}
    @Test fun listLargeText() = shot("04c-liste-texte-x2", fontScale = 2f) {}

    @Test fun swipe() = shot("05-liste-glisser-corbeille") {
        compose.onAllNodesWithText(BUDGET).onFirst().performTouchInput { swipeLeft() }
    }

    @Test fun undo() = shot("06-liste-annuler") {
        compose.onAllNodesWithText(BUDGET).onFirst().performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onAllNodesWithContentDescription(DELETE).onFirst().performClick()
        // the snackbar lasts 10 s: a moment for the trash and for it to come in, not enough to go
        repeat(20) { Thread.sleep(20); compose.waitForIdle(); compose.mainClock.advanceTimeBy(50) }
    }

    @Test fun meeting() = shot("07-reunion-clair") { open(BUDGET) }
    @Test fun meetingDark() = shot("08-reunion-sombre", PHONE_NIGHT) { open(BUDGET) }
    @Test fun meetingLargeText() = shot("09-reunion-texte-x2", fontScale = 2f) { open(BUDGET) }
    @Test fun meetingTranscript() = shot("10-reunion-transcription") {
        open(BUDGET)
        compose.onAllNodesWithText("Transcription").onFirst().performClick()
    }
    @Test fun meetingLandscape() = shot("11-reunion-paysage", LANDSCAPE) { open(BUDGET) }
    @Test fun meetingTablet() = shot("12-reunion-tablette", TABLET) { open(BUDGET) }

    @Test fun times() = shot("13-dialogue-date-heure", whole = false) {
        open(BUDGET)
        compose.onAllNodesWithText("3 déc.", substring = true).onFirst().performClick()
    }

    @Test fun chooseForCopil() = shot("17-choisir-documents-copil", whole = false) {
        open(COPIL)
        compose.onAllNodesWithText("Que faire de cette transcription ?").onFirst().performClick()
    }
    @Test fun settingsLibrary() = shot("18-reglages-bibliotheque") {
        openSettings("Modèles de documents")
        // down to the library: its first group and templates
        compose.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Réunion d'équipe"))
    }
    // what Skyr does by itself after each transcription, gathered under Meetings (the bottom bar has a "Réunions" too)
    @Test fun settingsMeetings() = shot("22-reglages-reunions") { openSettings("Réunions", hint = "agenda") }
    // the models by their level, power and size, never by their names
    @Test fun settingsModels() = shot("24-reglages-modeles-ia") { openSettings("Modèles d'IA") }
    @Test fun settingsNotesModels() = shot("25-reglages-modele-de-notes") {
        openSettings("Modèles d'IA")
        compose.onAllNodes(hasText("Notes et documents") and hasClickAction()).onFirst().performClick()
        compose.waitForIdle()
    }
    // wide: the sections beside the page shown
    @Test fun settingsTablet() = shot("26-reglages-tablette", TABLET) { compose.onAllNodesWithText("Réglages").onLast().performClick() }
    @Test fun chooseLibraryOpen() = shot("17b-choisir-bibliotheque-ouverte", whole = false) {
        open(COPIL)
        compose.onAllNodesWithText("Que faire de cette transcription ?").onFirst().performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Bibliothèque : 20 autres modèles").onFirst().performClick()
        compose.waitForIdle()
        compose.onAllNodes(hasScrollAction()).onLast().performScrollToNode(hasText("Réunion de lancement"))
    }

    @Test fun meetingDetails() = shot("19-reunion-details") { open(PROSPECT) }
    @Test fun meetingDetailsDark() = shot("19b-reunion-details-sombre", PHONE_NIGHT) { open(PROSPECT) }
    @Test fun detailsSheet() = shot("20-feuille-details", whole = false) {
        open(PROSPECT)
        compose.onAllNodesWithText("Modifier les détails").onFirst().performClick()
    }
    @Test fun listFiltered() = shot("21-liste-filtre-commercial") {
        compose.onAllNodesWithText("Commercial").onFirst().performClick()
    }

    /** the first page of a PDF, as shared: the facts band with the meeting's tags in their colours */
    @Test fun pdfFirstPage() {
        RuntimeEnvironment.setQualifiers(PHONE)
        val app = ApplicationProvider.getApplicationContext<SkyrApp>()
        fun s(id: Int) = app.getString(id)
        val labels = PdfLabels(kicker = s(R.string.pdf_kicker), page = s(R.string.pdf_page), footer = s(R.string.pdf_footer), tags = s(R.string.detail_tags))
        val input = PdfInput(
            header = null,
            title = PROSPECT,
            facts = listOf(
                s(R.string.pdf_date) to "vendredi 4 décembre 2026", s(R.string.pdf_start) to "11:00", s(R.string.pdf_end) to "11:18",
                s(R.string.pdf_length) to "18 min", s(R.string.pdf_kind) to "Appel", s(R.string.detail_client) to "Dupont SA",
                s(R.string.detail_place) to "Lyon", s(R.string.pdf_written_by) to s(R.string.pdf_written_by_value),
            ),
            sections = listOf(
                ExportSection(
                    "Notes de réunion",
                    "## Besoins\n- Un devis pour **20 postes**, livrés en mars.\n- Une démonstration sur site en janvier.\n\n" +
                        "## Actions\n- **Claire** : envoyer le devis avant vendredi.\n- **Marc** : proposer deux dates de démonstration.",
                ),
            ),
            logo = graph.loadPdfLogo(),
            tags = listOf("Commercial", "Prospect", "Projet", "Terrain", "Client", "Personnel", "Urgent", "Salon 2027"),
        )
        save("23-pdf-premiere-page", PdfMinutes(labels).firstPage(input))
    }

    @Test fun ask() = shot("14-demander") { compose.onAllNodesWithText("Demander").onLast().performClick() }
    @Test fun settings() = shot("15-reglages") { compose.onAllNodesWithText("Réglages").onLast().performClick() }
    @Test fun settingsDark() = shot("16-reglages-sombre", PHONE_NIGHT) { compose.onAllNodesWithText("Réglages").onLast().performClick() }

    /**
     * Opens the app as [qualifiers] say (size, orientation, light or dark), with [fontScale] and C-Cure's colours or
     * not, waits for the meetings, does [act], then saves the screen, or the dialog on top if not [whole]. A step that
     * fails still leaves its picture, of where it got stuck, before the test fails.
     */
    private fun shot(name: String, qualifiers: String = PHONE, fontScale: Float = 1f, brand: Boolean = true, whole: Boolean = true, act: () -> Unit) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        RuntimeEnvironment.setFontScale(fontScale)
        // as on a phone, touched rather than driven by keys: nothing takes the focus by itself (the search box)
        runCatching { InstrumentationRegistry.getInstrumentation().setInTouchMode(true) }
        // Robolectric keeps its own flag for the windows it opens (not in every version: looked up by name)
        runCatching {
            Class.forName("org.robolectric.shadows.ShadowWindowManagerGlobal")
                .getMethod("setInTouchMode", Boolean::class.javaPrimitiveType).invoke(null, true)
        }
        graph.settings.setBrandColors(brand)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var activity: Activity? = null
            scenario.onActivity { activity = it }
            val failure = runCatching {
                // the meetings are read from their files on another thread: wait until the list shows them
                compose.waitUntil(WAIT_MS) { runCatching { meetingsList().performScrollToNode(hasText(BUDGET)) }.isSuccess }
                meetingsList().performScrollToNode(hasText(UNTITLED))
                act()
                compose.waitForIdle()
            }.exceptionOrNull()
            val window = if (whole || failure != null) checkNotNull(activity).window else dialogWindow() ?: checkNotNull(activity).window
            save(name, capture(window))
            failure?.let { throw it }
        }
    }

    /** the window of the dialog on top: Compose puts each dialog in a window of its own */
    private fun dialogWindow(): Window? {
        val root = compose.onAllNodes(isRoot()).onLast().fetchSemanticsNode().root as? ViewRootForTest ?: return null
        var parent: ViewParent? = root.view.parent
        while (parent != null) {
            if (parent is DialogWindowProvider) return parent.window
            parent = parent.parent
        }
        return null
    }

    /**
     * The window as the screen shows it. Robolectric draws it for PixelCopy (with Android's hardware renderer, as set
     * in app/build.gradle.kts); Compose's own captureToImage() waits for a drawing pass Robolectric doesn't make.
     */
    private fun capture(window: Window): Bitmap {
        val view = window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        var result: Int? = null
        PixelCopy.request(window, bitmap, { result = it }, Handler(Looper.getMainLooper()))
        shadowOf(Looper.getMainLooper()).idle()
        check(result == PixelCopy.SUCCESS) { "PixelCopy: $result" }
        return bitmap
    }

    /** the list of meetings, which scrolls (in landscape, the card and the search box take the first screen) */
    private fun meetingsList() = compose.onAllNodes(hasScrollToIndexAction()).onFirst()

    /** Settings, then the section named [section] (the row that also says [hint], when the name isn't enough) */
    private fun openSettings(section: String, hint: String? = null) {
        compose.onAllNodesWithText("Réglages").onLast().performClick()
        compose.waitForIdle()
        val row = hasText(section) and hasClickAction()
        compose.onAllNodes(if (hint != null) row and hasText(hint, substring = true) else row).onFirst().performClick()
        compose.waitForIdle()
    }

    private fun open(title: String) {
        meetingsList().performScrollToNode(hasText(title))
        compose.onAllNodesWithText(title).onFirst().performClick()
        compose.waitForIdle()
    }

    private fun save(name: String, image: Bitmap) {
        File(out, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        const val PARIS = "Europe/Paris"
        const val BUDGET = "Point budget T1"
        const val UNTITLED = "Sans titre"
        const val COPIL = "COPIL projet Atlas"
        const val PROSPECT = "Appel prospect Dupont SA"
        const val DELETE = "Supprimer la note"
        const val WAIT_MS = 10_000L
        const val PHONE = "fr-rFR-w411dp-h914dp-port-notnight-xhdpi"
        const val PHONE_NIGHT = "fr-rFR-w411dp-h914dp-port-night-xhdpi"
        const val SMALL = "fr-rFR-w360dp-h640dp-port-notnight-xhdpi"
        const val LANDSCAPE = "fr-rFR-w914dp-h411dp-land-notnight-xhdpi"
        const val TABLET = "fr-rFR-w1280dp-h800dp-land-notnight-mdpi"

        fun at(day: Int, hour: Int, minute: Int) = ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, ZoneId.of(PARIS)).toInstant().toEpochMilli()
    }
}
