package io.github.ajilis.skyr

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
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
@Config(sdk = [34])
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
                    startedAt = at(3, 9, 30), endedAt = at(3, 10, 24),
                    attendees = listOf(Person("Claire Martin"), Person("Marc Dubois"), Person("Sophie Laurent")),
                )
            }
            store.setTranscript(m.id, listOf(
                Segment(0, 7_000, "Bonjour à tous, on commence par le budget du premier trimestre.", "Claire Martin"),
                Segment(7_000, 15_000, "Le marketing demande 42 000 euros, soit 5 000 de plus que prévu.", "Marc Dubois"),
                Segment(15_000, 22_000, "C'est acceptable si on décale le salon de mars à juin.", "Sophie Laurent"),
                Segment(22_000, 30_000, "D'accord. Marc envoie le budget révisé avant vendredi.", "Claire Martin"),
            ))
            store.setEnhancedNotes(m.id, """
                ## Décisions
                - Le budget marketing du premier trimestre passe à **42 000 €**.
                - Le salon de mars est décalé à juin.

                ## Actions
                - **Marc** : envoyer le budget révisé avant vendredi.
                - **Sophie** : prévenir l'organisateur du salon.
            """.trimIndent())
        }
        store.create(title = "Entretien candidat développeur", source = Source.AUDIO_FILE).also { m ->
            store.update(m.id) {
                it.copy(titleSource = TitleSource.USER, state = MeetingState.READY, kind = MeetingKind.INTERVIEW, startedAt = at(2, 14, 0), endedAt = at(2, 14, 46))
            }
            store.setTranscript(m.id, listOf(Segment(0, 6_000, "Pouvez-vous nous parler de votre dernier projet ?", "Speaker 1")))
        }
        store.create(title = "Réunion d'équipe du lundi").also { m ->
            store.update(m.id) { it.copy(titleSource = TitleSource.USER, state = MeetingState.FAILED, error = "audio file unreadable", startedAt = at(1, 9, 0), endedAt = at(1, 9, 32)) }
        }
        store.create().also { m -> store.update(m.id) { it.copy(startedAt = at(4, 16, 15)) } }
    }

    // the Pixel 6a, the phone Skyr is tried on: 411 × 914 dp
    @Test fun list() = shot("01-liste-clair") {}
    @Test fun listDark() = shot("02-liste-sombre", PHONE_NIGHT) {}
    @Test fun listMaterialYou() = shot("03-liste-material-you", brand = false) {}
    @Test fun listSmallPhone() = shot("04-liste-petit-telephone", SMALL) {}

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

    @Test fun ask() = shot("14-demander") { compose.onAllNodesWithText("Demander").onLast().performClick() }
    @Test fun settings() = shot("15-reglages") { compose.onAllNodesWithText("Réglages").onLast().performClick() }
    @Test fun settingsDark() = shot("16-reglages-sombre", PHONE_NIGHT) { compose.onAllNodesWithText("Réglages").onLast().performClick() }

    /**
     * Opens the app as [qualifiers] say (size, orientation, light or dark), with [fontScale] and C-Cure's colours or
     * not, waits for the meetings, does [act], then saves the screen, or the dialog on top if not [whole].
     */
    private fun shot(name: String, qualifiers: String = PHONE, fontScale: Float = 1f, brand: Boolean = true, whole: Boolean = true, act: () -> Unit) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        RuntimeEnvironment.setFontScale(fontScale)
        graph.settings.setBrandColors(brand)
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.waitUntil(WAIT_MS) { compose.onAllNodesWithText(BUDGET).fetchSemanticsNodes().isNotEmpty() }
            act()
            compose.waitForIdle()
            val node: SemanticsNodeInteraction = if (whole) compose.onRoot() else compose.onAllNodes(isRoot()).onLast()
            save(name, node.captureToImage())
        }
    }

    private fun open(title: String) {
        compose.onAllNodesWithText(title).onFirst().performClick()
        compose.waitForIdle()
    }

    private fun save(name: String, image: ImageBitmap) {
        File(out, "$name.png").outputStream().use { image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        const val PARIS = "Europe/Paris"
        const val BUDGET = "Point budget T1"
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
