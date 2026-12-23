package com.majkeylab.seliadocs.editor

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import com.majkeylab.seliadocs.R
import com.majkeylab.seliadocs.data.PageEntity
import com.majkeylab.seliadocs.data.PaperTemplate
import com.majkeylab.seliadocs.data.StrokeEntity
import java.io.File
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class InkSelectionOverlayTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun pageInkReusesOnlyUnchangedStrokesAcrossReloads() {
        val cache = PageInkCache()
        val a = strokeEntity("a", 15f, 10f, 30f, 40f)
        val b = strokeEntity("b", 50f, 50f, 70f, 70f)
        val original = cache.decode(listOf(a, b))
        val moved = cache.decode(listOf(b.translated(5f, 0f), a.copy(inputs = a.inputs.copyOf())))
        assertTrue(original.first() === moved.last())
        assertEquals(55f, moved.first().inputs[0].x, 0.01f)
        val recolored = cache.decode(listOf(a.copy(colorArgb = 0xFFCC2200.toInt())))
        assertEquals(0xFFCC2200.toInt(), recolored.single().brush.colorIntArgb)
        assertTrue(cache.decode(emptyList()).isEmpty())
    }

    @Test
    fun preloadingAnotherPageNeverEvictsTheInkOnScreen() = runBlocking {
        val cache = PageInkCache(maxPages = 2, maxStrokes = 3)
        fun page(id: String, count: Int) = List(count) { strokeEntity("$id-$it", 5f, 5f, 20f, 20f).copy(pageId = id) }
        val shown = page("shown", 2)
        val ink = cache.decode(shown)
        assertTrue(cache.hasRoomFor(1))
        assertTrue(!cache.hasRoomFor(2))
        cache.preload(page("next", 2))
        cache.preload(page("previous", 2))
        cache.decode(shown).zip(ink).forEach { (again, first) -> assertTrue(again === first) }
    }

    @Test
    fun boundsIncludeOnlySelectedInkAndHalfBrushWidth() {
        val selected = strokeEntity("selected", 10f, 20f, 30f, 40f, size = 4f)

        assertEquals(Rect(8f, 18f, 32f, 42f), InkSelectionGeometry.of(listOf(selected.toInkStroke()))?.bounds)
        assertEquals(null, InkSelectionGeometry.of(emptyList()))
    }

    @Test
    fun previewPlacesTheSelectionWhereTheCommitPutsIt() {
        val strokes = listOf(
            strokeEntity("a", 20f, 30f, 120f, 60f),
            strokeEntity("b", 60f, 90f, 90f, 40f),
            strokeEntity("other", 300f, 300f, 320f, 320f),
        )
        val ids = setOf("a", "b")
        val geometry = requireNotNull(InkSelectionGeometry.of(strokes.take(2).map(StrokeEntity::toInkStroke)))
        listOf(
            InkSelectionTransform(scale = 1.5f),
            InkSelectionTransform(rotationDegrees = 40f),
            // Close to the page edge, so the commit also shifts the ink back inside.
            InkSelectionTransform(scale = 2f, rotationDegrees = 90f),
        ).forEach { transform ->
            val committed = requireNotNull(
                transformStrokeSelection(strokes, ids, 595f, 842f, transform.scale, transform.rotationDegrees),
            ).filter { it.id in ids }.flatMap { it.toStrokePath().points }
            val placement = requireNotNull(geometry.place(transform, 595f, 842f))
            val radians = Math.toRadians(placement.rotationDegrees.toDouble())
            val previewed = strokes.take(2).flatMap { it.toStrokePath().points }.map { point ->
                val dx = (point.x - placement.pivot.x) * placement.scale
                val dy = (point.y - placement.pivot.y) * placement.scale
                CanvasPoint(
                    (placement.pivot.x + placement.delta.x + dx * cos(radians) - dy * sin(radians)).toFloat(),
                    (placement.pivot.y + placement.delta.y + dx * sin(radians) + dy * cos(radians)).toFloat(),
                )
            }
            committed.zip(previewed).forEach { (saved, shown) ->
                assertEquals("$transform", saved.x, shown.x, 0.1f)
                assertEquals("$transform", saved.y, shown.y, 0.1f)
            }
        }
        assertEquals(null, geometry.place(InkSelectionTransform(scale = 100f), 595f, 842f))
        assertEquals(null, transformStrokeSelection(strokes, ids, 595f, 842f, 100f, 0f))
    }

    @Test
    fun resizeHandlePreviewsAndCommitsOnce() {
        val previews = mutableListOf<InkSelectionTransform>()
        val commits = mutableListOf<InkSelectionTransform>()
        val ownership = mutableListOf<Boolean>()
        rule.setContent {
            MaterialTheme {
                Box(Modifier.size(400.dp)) {
                    InkSelectionOverlay(
                        bounds = Rect(80f, 80f, 180f, 140f),
                        scaleX = 1f,
                        scaleY = 1f,
                        onPreview = { it?.let(previews::add) },
                        onCommit = commits::add,
                        onGestureOwnershipChange = ownership::add,
                    )
                }
            }
        }

        rule.onNodeWithTag("ink-resize-handle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .performTouchInput {
                swipe(center, center + Offset(48f, 48f), durationMillis = 250)
            }

        rule.runOnIdle {
            assertTrue(previews.any { it.scale > 1f && it.rotationDegrees == 0f })
            assertEquals(1, commits.size)
            assertTrue(commits.single().scale > 1f)
            assertEquals(listOf(true, false), ownership)
        }
    }

    @Test
    fun selectedInkShowsHandlesOnlyOnReadyEditablePage() {
        val context = rule.activity
        val stroke = strokeEntity("selected", 50f, 50f, 100f, 100f)
        val commits = mutableListOf<InkSelectionTransform>()
        var editable by mutableStateOf(true)
        var ready by mutableStateOf(true)
        rule.setContent {
            PageCanvas(
                page = PageEntity("page", "notebook", 0, PaperTemplate.RULED.name, 595, 842),
                pageNumber = 1,
                pageCount = 1,
                strokes = listOf(stroke),
                elements = emptyList(),
                blocks = emptyList(),
                selectedStrokeIds = setOf(stroke.id),
                selectedElementId = null,
                pageTextInputEnabled = editable,
                pageContentReady = ready,
                fingerDrawing = false,
                tool = EditorTool.LASSO,
                penWidth = 4f,
                highlighterWidth = 16f,
                pageTransitionEnabled = false,
                onPreviousPage = {},
                onNextPage = {},
                onStrokeFinished = { _, _ -> },
                onEraseFinished = { _, _ -> },
                onSelectContent = { _, _ -> },
                onMoveSelection = { _, _ -> },
                onPageTextChanged = { _, _ -> },
                onCommitElementTransform = {},
                onCommitInkTransform = commits::add,
                assetFile = { File(it) },
            )
        }

        rule.onNodeWithTag("ink-resize-handle").assertIsDisplayed()
        rule.onNodeWithTag("ink-rotate-handle").assertIsDisplayed().assertWidthIsAtLeast(48.dp)
        val rotate =
            rule.onNodeWithContentDescription(context.getString(R.string.rotate_selected_ink))
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
                .first { it.label == context.getString(R.string.rotate_clockwise) }
        rule.runOnIdle { assertTrue(requireNotNull(rotate.action).invoke()) }
        rule.runOnIdle {
            assertEquals(1, commits.size)
            assertEquals(1f, commits.single().scale)
            assertEquals(15f, commits.single().rotationDegrees)
        }
        rule.runOnIdle { editable = false }
        rule.onNodeWithTag("ink-selection-overlay").assertDoesNotExist()
        rule.runOnIdle { editable = true; ready = false }
        rule.onNodeWithTag("ink-selection-overlay").assertDoesNotExist()
        rule.runOnIdle { ready = true }
        rule.onNodeWithTag("ink-selection-overlay").assertIsDisplayed()
        rule.runOnIdle { assertEquals(1, commits.size) }
    }

    @Test
    fun disposingOverlayReleasesGestureOwnership() {
        var visible by mutableStateOf(true)
        val ownership = mutableListOf<Boolean>()
        rule.setContent {
            MaterialTheme {
                if (visible) {
                    InkSelectionOverlay(
                        bounds = Rect(80f, 80f, 180f, 140f),
                        scaleX = 1f,
                        scaleY = 1f,
                        onPreview = {},
                        onCommit = {},
                        onGestureOwnershipChange = ownership::add,
                    )
                }
            }
        }

        rule.runOnIdle { visible = false }

        rule.runOnIdle { assertEquals(listOf(false), ownership) }
    }

    @Test
    fun eachAccessibleCommitStartsFromIdentity() {
        val context = rule.activity
        val commits = mutableListOf<InkSelectionTransform>()
        rule.setContent {
            MaterialTheme {
                InkSelectionOverlay(
                    bounds = Rect(80f, 80f, 180f, 140f),
                    scaleX = 1f,
                    scaleY = 1f,
                    onPreview = {},
                    onCommit = commits::add,
                )
            }
        }

        performAction(
            context.getString(R.string.rotate_selected_ink),
            context.getString(R.string.rotate_clockwise),
        )
        performAction(
            context.getString(R.string.scale_selected_ink),
            context.getString(R.string.scale_up),
        )

        rule.runOnIdle {
            assertEquals(InkSelectionTransform(rotationDegrees = 15f), commits[0])
            assertEquals(InkSelectionTransform(scale = 1.1f), commits[1])
        }
    }

    private fun performAction(description: String, label: String) {
        val action =
            rule.onNodeWithContentDescription(description)
                .fetchSemanticsNode()
                .config[SemanticsActions.CustomActions]
                .first { it.label == label }
        rule.runOnIdle { assertTrue(requireNotNull(action.action).invoke()) }
    }

    private fun strokeEntity(
        id: String,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        size: Float = 4f,
    ): StrokeEntity {
        val inputs =
            MutableStrokeInputBatch().apply {
                add(InputToolType.STYLUS, startX, startY, 0L, 0.01f, 0.5f, 0f, 0f)
                add(InputToolType.STYLUS, endX, endY, 16L, 0.01f, 0.5f, 0f, 0f)
            }
        val encoded =
            InkCodec.encode(
                Stroke(
                    InkCodec.createBrush(BrushKind.PRESSURE_PEN, 0xFF202124.toInt(), size),
                    inputs,
                ),
            )
        return StrokeEntity(
            id,
            "page",
            0,
            encoded.brushKind.name,
            encoded.colorArgb,
            encoded.size,
            encoded.epsilon,
            encoded.inputs,
        )
    }
}
