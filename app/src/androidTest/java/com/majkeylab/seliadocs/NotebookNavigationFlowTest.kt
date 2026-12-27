package com.majkeylab.seliadocs

import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.activity.compose.setContent
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.WindowSize
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso.pressBack
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.majkeylab.seliadocs.data.AssetStore
import com.majkeylab.seliadocs.data.CoverColor
import com.majkeylab.seliadocs.data.CoverPattern
import com.majkeylab.seliadocs.data.CreateNotebookRequest
import com.majkeylab.seliadocs.data.PageOrientation
import com.majkeylab.seliadocs.data.PaperTemplate
import com.majkeylab.seliadocs.data.PdfPageSpec
import com.majkeylab.seliadocs.data.SeliaDocsDatabase
import com.majkeylab.seliadocs.data.SeliaDocsRepository
import com.majkeylab.seliadocs.settings.AppSettings
import com.majkeylab.seliadocs.settings.DefaultTool
import com.majkeylab.seliadocs.settings.SavedPen
import com.majkeylab.seliadocs.settings.SettingsRepository
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Finding the way back to a page: the last page, search across notebooks, page previews and saved pens. */
@RunWith(AndroidJUnit4::class)
class NotebookNavigationFlowTest {
    val rule = createAndroidComposeRule<MainActivity>()
    @get:Rule val appReady = readyAppRule(rule)

    private val settings get() = SettingsRepository.create(rule.activity.application)
    private val repository get() = SeliaDocsRepository(SeliaDocsDatabase.get(rule.activity.application))
    private lateinit var previous: AppSettings
    private lateinit var title: String
    private lateinit var notebookId: String
    private val capture get() = InstrumentationRegistry.getArguments().getString("captureNotebook") == "true"

    private fun capturePage(name: String) {
        if (!capture) return
        val context = rule.activity
        check(context.packageName.endsWith(".review9d6"))
        rule.waitForIdle()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        try {
            context.cacheDir.resolve("pen-$name.png").outputStream().use {
                check(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Before
    fun rememberSettings() {
        previous = runBlocking { settings.settings.first() }
    }

    @After
    fun restore() = runBlocking {
        settings.update { previous }
        if (::notebookId.isInitialized) repository.deleteNotebook(notebookId)
    }

    @Test
    fun notebookReopensAtTheLastPageUnlessTheSettingIsOff() {
        start(pages = 3)
        openNotebook()
        waitForPage(1, 3)
        rule.onNodeWithTag("compact-page-location").performClick()
        rule.onNodeWithTag("contents-jump-page").performClick()
        rule.onNodeWithTag("contents-page-number").performTextReplacement("3")
        rule.onNodeWithTag("contents-go-page").performClick()
        waitForPage(3, 3)
        leaveNotebook()

        openNotebook()
        waitForPage(3, 3)
        waitUntilShown { rule.onNodeWithText("Text on page 3") }
        leaveNotebook()

        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithTag("settings-list").performScrollToNode(hasText("Workspace"))
        rule.onNodeWithText("Workspace").performClick()
        rule.onNodeWithTag("settings-list").performScrollToNode(hasTestTag("settings-resume_pages"))
        rule.onNodeWithTag("settings-resume_pages").assertIsOn().performClick()
        rule.waitUntil(5_000) { runCatching { rule.onNodeWithTag("settings-resume_pages").assertIsOff() }.isSuccess }
        pressBack()
        openNotebook()
        waitForPage(1, 3)
    }

    @Test
    fun librarySearchOpensThePageThatContainsTheText() {
        start(pages = 3)
        val word = if (capture) "quasar" else "quasar${System.nanoTime()}"
        val target = runBlocking { repository.getPages(notebookId)[1].id }
        runBlocking { repository.updatePageText(target, "Notes about a $word\nand its light") }
        rule.onNodeWithText("Search notebooks and pages").performTextInput("q")
        rule.onNodeWithText("Type at least 2 characters to search inside pages.").assertIsDisplayed()
        rule.onNodeWithTag("library-search").performTextReplacement("q".repeat(257))
        rule.onNodeWithText("Shorten the search to 256 characters to include pages.").assertIsDisplayed()
        rule.onNodeWithTag("library-search").performTextReplacement(word)
        rule.onNodeWithText("Shelf search skips handwriting and PDF text.").assertIsDisplayed()
        waitUntilShown { rule.onNodeWithTag("library-page-match") }
        capturePage("search")
        runBlocking { settings.update { it.copy(imageOcr = false) } }
        waitUntilShown { rule.onNodeWithText("Image text and handwriting are excluded.") }
        rule.onNodeWithText("Set up image search").assertIsDisplayed()
        rule.onNodeWithTag("library-pdf-search").assertDoesNotExist()
        runBlocking { settings.update { it.copy(imageOcr = true) } }
        waitUntilShown { rule.onNodeWithText("Shelf search skips handwriting and PDF text.") }
        waitUntilShown { rule.onNodeWithTag("library-page-match") }
        rule.onNodeWithTag("library-page-match")
            .assertTextContains(title)
            .assertTextContains("Page 2")
            .assertTextContains("Notes about a $word and its light")
            .performClick()
        waitForPage(2, 3)
        leaveNotebook(waitForCover = false)
        waitUntilShown { rule.onNodeWithTag("library-page-match") }
    }

    @Test
    fun shelfSearchesAnImportedPdfOnlyOnRequestAndOpensItsPage() {
        start(pages = 1)
        val assets = AssetStore(File(rule.activity.filesDir, "assets"))
        val file = File.createTempFile("shelf-", ".pdf", assets.prepare())
        try {
            val document = PdfDocument()
            try {
                val page = document.startPage(PdfDocument.PageInfo.Builder(600, 800, 1).create())
                page.canvas.drawColor(Color.WHITE)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 36f }
                page.canvas.drawText("Alpha Beta", 60f, 100f, paint)
                document.finishPage(page)
                file.outputStream().use(document::writeTo)
            } finally {
                document.close()
            }
            val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            runBlocking {
                repository.importPdf(
                    notebookId, file.name, "Lab notes.pdf", file.length(), hash, listOf(PdfPageSpec(600, 800)),
                )
            }
            rule.onNodeWithTag("library-search").performTextReplacement("Alpha Beta")
            val empty = rule.onNodeWithText(rule.activity.getString(R.string.no_matching_pages))
            runBlocking { settings.update { it.copy(imageOcr = false) } }
            val button = rule.onNodeWithTag("library-pdf-search")
            val setup = rule.onNodeWithText("Set up image search")
            waitUntilShown { setup }
            if (android.os.Build.VERSION.SDK_INT < 35) {
                button.assertDoesNotExist()
            } else {
                button.assertTextContains("Search PDF text")
                rule.onNodeWithText("Images, scanned pages and handwriting are excluded.").assertIsDisplayed()
                rule.onNodeWithText("No matches in searchable text").assertDoesNotExist()
                button.performClick()
                waitUntilShown { rule.onNodeWithTag("library-page-match") }
            }
            empty.assertDoesNotExist()
            capturePage("pdf-disabled")
            setup.performClick()
            rule.onNodeWithText("Cancel").performClick()
            assertEquals(false, runBlocking { settings.settings.first().imageOcr })
            setup.performClick()
            capturePage("pdf-prompt")
            rule.onNodeWithText("Turn on").performClick()
            waitUntilShown { rule.onNodeWithText("Search inside PDFs") }
            assertTrue(runBlocking { settings.settings.first().imageOcr })
            rule.onNodeWithTag("library-search").assertTextContains("Alpha Beta")
            setup.assertDoesNotExist()
            rule.onNodeWithTag("library-page-match").assertDoesNotExist()
            empty.assertDoesNotExist()
            capturePage("pdf-start")
            // Simulate a temporarily unavailable asset, then retry the same query.
            val unavailable = File(file.parentFile, file.name + ".pending")
            check(file.renameTo(unavailable))
            try {
                button.performClick()
                waitUntilShown { rule.onNodeWithText("Retry") }
            } finally {
                check(unavailable.renameTo(file))
            }
            empty.assertDoesNotExist()
            rule.onNodeWithText("Some PDF pages could not be searched.").assertIsDisplayed()
            capturePage("pdf-retry")
            button.performClick()
            val hit = rule.onNodeWithTag("library-page-match")
            rule.waitUntil(30_000) { rule.onAllNodes(hasTestTag("library-page-match")).fetchSemanticsNodes().isNotEmpty() }
            hit.assertTextContains("Page 2").assertTextContains("PDF · Alpha Beta")
            capturePage("pdf")
            if (android.os.Build.VERSION.SDK_INT < 35) {
                rule.onNodeWithTag("library-search").performTextReplacement("Beta")
                rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("library-page-match")).fetchSemanticsNodes().isEmpty() }
                waitUntilShown { rule.onNodeWithText("Search inside PDFs") }
                button.performClick()
                rule.waitUntil(30_000) { rule.onAllNodes(hasText("PDF · Alpha Beta")).fetchSemanticsNodes().isNotEmpty() }
                capturePage("pdf-context")
            }
            hit.performClick()
            waitForPage(2, 2)
            // Exceed the five-second stop timeout of the shelf subscription.
            android.os.SystemClock.sleep(5_500)
            leaveNotebook(waitForCover = false)
            waitUntilShown { hit }
            rule.onNodeWithTag("favorites-filter").performClick()
            rule.waitUntil(10_000) { rule.onAllNodes(hasTestTag("library-page-match")).fetchSemanticsNodes().isEmpty() }
            button.assertDoesNotExist()
        } finally {
            file.delete()
        }
    }

    @Test
    fun shelfKeepsTheLateResultVisibleAfterOpeningItInTheEditor() {
        start(pages = 53)
        rule.onNodeWithTag("library-search").performTextReplacement("Text on page")
        val first = hasTestTag("library-page-match") and hasText("Page 1")
        val late = hasTestTag("library-page-match") and hasText("Page 51")
        waitUntilShown { rule.onNode(first) }
        val more = "Show more matching pages"
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(more))
        rule.onNodeWithText(more).performClick()
        rule.waitUntil(10_000) { rule.onAllNodes(hasText(more)).fetchSemanticsNodes().isEmpty() }
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(late)
        rule.onNode(late).assertIsDisplayed().performClick()
        waitForPage(51, 53)
        leaveNotebook(waitForCover = false)
        // Do not scroll or ask for another batch. The same row should already be visible.
        waitUntilShown { rule.onNode(late) }
        rule.onNodeWithTag("library-search").assertTextContains("Text on page")
        capturePage("return")
    }

    @Test
    fun pageOverviewKeepsPageProportionsAndOpensTheTappedPage() {
        start(pages = 3, orientation = PageOrientation.LANDSCAPE)
        openNotebook()
        waitForPage(1, 3)
        rule.onNodeWithTag("compact-page-location").performClick()
        val listWidth = assertLandscapePreview()
        rule.onNodeWithContentDescription("Show large page previews").performClick()
        waitUntilShown { rule.onNodeWithContentDescription("Show pages as a list") }
        assertTrue("The overview must enlarge the previews", assertLandscapePreview() > listWidth * 1.5f)
        rule.onNode(hasTestTag("page-thumbnail") and hasText("Page 1")).assertIsSelected()
        rule.onNode(hasTestTag("page-thumbnail") and hasText("Page 2")).assertIsNotSelected().performClick()
        waitForPage(2, 3)
        rule.onNodeWithTag("compact-page-location").performClick()
        rule.onNodeWithContentDescription("Show pages as a list").assertIsDisplayed()
    }

    @Test
    fun contentsKeepsTheCurrentPageAndJumpControlVisibleInALongNotebook() {
        start(pages = 19)
        openNotebook()
        waitForPage(1, 19)
        rule.onNodeWithTag("compact-page-location").performClick()
        rule.onNodeWithTag("contents-jump-page").performClick()
        rule.onNodeWithTag("contents-page-number").performTextReplacement("17")
        rule.onNodeWithTag("contents-go-page").performClick()
        waitForPage(17, 19)
        rule.onNodeWithTag("compact-page-location").performClick()
        val current = hasTestTag("page-thumbnail") and hasText("Page 17")
        waitUntilShown { rule.onNode(current) }
        rule.onNode(current).assertIsSelected()
        capturePage("long-list")
        rule.onNodeWithTag("contents-layout").assertIsDisplayed().performClick()
        waitUntilShown { rule.onNodeWithContentDescription("Show pages as a list") }
        waitUntilShown { rule.onNode(current) }
        rule.onNodeWithTag("contents-jump-page").assertIsDisplayed()
        capturePage("long-grid")
    }

    @Test
    fun aSavedPenRestoresItsToolWidthAndColorInOneTap() {
        start(pages = 1)
        openNotebook()
        waitForPage(1, 1)
        rule.onNodeWithTag("compact-tool-pen").performClick()
        rule.onNodeWithTag("brush-save-pen").assertIsDisplayed().assertContentDescriptionEquals("Save pen").performClick()
        rule.waitUntil(5_000) {
            runCatching { rule.onNodeWithTag("brush-save-pen").assertContentDescriptionEquals("Remove pen") }.isSuccess
        }
        rule.onNodeWithTag("compact-tool-pen").performClick()
        rule.onNodeWithContentDescription("Saved Pen, Blue, 6 pt, 100% opacity").assertIsSelected()

        rule.onNodeWithTag("quick-color-red").performScrollTo().performClick()
        rule.waitUntil(5_000) { runCatching { rule.onNodeWithTag("saved-pen-0").assertIsNotSelected() }.isSuccess }
        rule.onNodeWithTag("compact-tool-highlighter").performClick()
        rule.waitUntil(5_000) {
            runCatching { rule.onNodeWithTag("compact-tool-highlighter").assertIsSelected() }.isSuccess
        }
        rule.onNodeWithTag("saved-pen-0").performScrollTo().performClick()
        rule.waitUntil(5_000) {
            runCatching {
                rule.onNodeWithTag("compact-tool-pen").assertIsSelected()
                rule.onNodeWithTag("saved-pen-0").assertIsSelected()
            }.isSuccess
        }
        val stored = runBlocking { settings.settings.first() }
        assertEquals(listOf(SavedPen(DefaultTool.PEN, 6f, BLUE)), stored.savedPens)
        assertEquals(6f, stored.penWidth, 0f)
        assertEquals(BLUE, stored.penColorArgb)
        val faint = SavedPen(DefaultTool.PEN, 6f, 0x333156D9)
        runBlocking { settings.update { it.copy(savedPens = it.savedPens + faint) } }
        val secondPen = rule.onNodeWithContentDescription("Saved Pen, Blue, 6 pt, 20% opacity")
        waitUntilShown { secondPen.performScrollTo() }
        capturePage("saved-pens")
        secondPen.assertIsNotSelected().performClick()
        rule.waitUntil(5_000) { runCatching { secondPen.assertIsSelected() }.isSuccess }
        assertEquals(faint.colorArgb, runBlocking { settings.settings.first().penColorArgb })
    }

    /** Seeds synthetic data and known settings before the app content is created again at phone size. */
    private fun start(pages: Int, orientation: PageOrientation = PageOrientation.PORTRAIT) {
        title = if (capture) "Field notes" else "Navigation ${System.nanoTime()}"
        runBlocking {
            settings.update {
                it.copy(
                    resumePages = true, contentsGrid = false, savedPens = emptyList(), quickTools = true,
                    libraryList = false, interfaceTextScale = 1f, defaultTool = DefaultTool.PEN, imageOcr = true,
                    penWidth = 6f, penColorArgb = BLUE,
                )
            }
            notebookId = repository.createNotebook(CreateNotebookRequest(
                title, CoverColor.PERIWINKLE, CoverPattern.SOLID, PaperTemplate.RULED, orientation, true,
            ))
            repeat(pages - 1) { repository.addPage(notebookId) }
            repository.getPages(notebookId).forEach { page ->
                repository.updatePageText(page.id, "Text on page ${page.pageIndex + 1}")
            }
        }
        rule.activity.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.WindowSize(DpSize(360.dp, 744.dp))) {
                SeliaDocsApp()
            }
        }
        waitUntilShown { rule.onNodeWithContentDescription("Open $title") }
    }

    private fun openNotebook() {
        waitUntilShown { rule.onNodeWithContentDescription("Open $title") }
        rule.onNodeWithContentDescription("Open $title").performClick()
    }

    private fun leaveNotebook(waitForCover: Boolean = true) {
        rule.onNodeWithTag("compact-back").performClick()
        if (waitForCover) waitUntilShown { rule.onNodeWithContentDescription("Open $title") }
    }

    private fun waitForPage(number: Int, count: Int) {
        val location = hasTestTag("compact-page-location") and
            hasContentDescription("$title, Page $number of $count")
        rule.waitUntil(10_000) { rule.onAllNodes(location).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun assertLandscapePreview(): Float {
        waitUntilShown { rule.onNodeWithContentDescription("Preview of page 1", useUnmergedTree = true) }
        val bounds = rule.onNodeWithContentDescription("Preview of page 1", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals("Preview is stretched: $bounds", 842f / 595f, bounds.width / bounds.height, 0.05f)
        return bounds.width
    }

    private fun waitUntilShown(node: () -> androidx.compose.ui.test.SemanticsNodeInteraction) {
        rule.waitUntil(10_000) { runCatching { node().assertIsDisplayed() }.isSuccess }
    }

    private companion object {
        val BLUE = 0xFF3156D9.toInt()
    }
}
