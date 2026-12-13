package com.majkeylab.seliadocs.editor

import android.app.Application
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.majkeylab.seliadocs.data.CoverColor
import com.majkeylab.seliadocs.data.CoverPattern
import com.majkeylab.seliadocs.data.CreateNotebookRequest
import com.majkeylab.seliadocs.data.PageOrientation
import com.majkeylab.seliadocs.data.PaperTemplate
import com.majkeylab.seliadocs.data.SeliaDocsDatabase
import com.majkeylab.seliadocs.data.SeliaDocsRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EraserFlowTest {
    @Test
    fun segmentAndWholeStrokeModesAreUndoable() = runBlocking {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val repository = SeliaDocsRepository(SeliaDocsDatabase.get(application))
        val notebookId =
            repository.createNotebook(
                CreateNotebookRequest(
                    "Eraser ${System.nanoTime()}",
                    CoverColor.PERIWINKLE,
                    CoverPattern.SOLID,
                    PaperTemplate.BLANK,
                    PageOrientation.PORTRAIT,
                    false,
                ),
            )
        try {
            lateinit var viewModel: EditorViewModel
            onMain { viewModel = EditorViewModel(application, notebookId) }
            val pageId = await(viewModel, "page") { it.selectedPage != null }.selectedPage!!.id
            onMain { viewModel.addStroke(pageId, testStroke()) }
            await(viewModel, "stroke") { it.strokes.size == 1 }

            onMain {
                viewModel.setEraserMode(EraserMode.SEGMENT)
                viewModel.eraseStrokes(pageId, listOf(CanvasPoint(50f, -20f), CanvasPoint(50f, 20f)))
            }
            await(viewModel, "segment erase") { it.strokes.size == 2 && it.canUndo }
            onMain(viewModel::undo)
            await(viewModel, "segment undo") { it.strokes.size == 1 }

            onMain {
                viewModel.setEraserMode(EraserMode.STROKE)
                viewModel.eraseStrokes(pageId, listOf(CanvasPoint(50f, -20f), CanvasPoint(50f, 20f)))
            }
            val erased = await(viewModel, "whole stroke erase") { it.strokes.isEmpty() }
            assertEquals(EraserMode.STROKE, erased.eraserMode)
            onMain(viewModel::undo)
            await(viewModel, "whole stroke undo") { it.strokes.size == 1 }
            onMain { viewModel.addStroke(pageId, testStroke(y = 7f)) }
            val lines = await(viewModel, "two close rows") { it.strokes.size == 2 }
            val upper = lines.strokes.first()
            val gesture = EraserGesture(listOf(CanvasPoint(50f, 7f)), radius = 3f)
            onMain {
                viewModel.setEraserMode(EraserMode.SEGMENT)
                viewModel.eraseStrokes(pageId, gesture)
                viewModel.setEraserMode(EraserMode.STROKE)
            }
            val split = await(viewModel, "only lower row split") { it.strokes.size == 3 }
            assertEquals(upper.id, split.strokes.first().id)
            onMain(viewModel::undo)
            await(viewModel, "restore both rows") { it.strokes.size == 2 }
            onMain { viewModel.eraseStrokes(pageId, gesture) }
            val kept = await(viewModel, "only lower row removed") { it.strokes.size == 1 }
            assertEquals(upper.id, kept.strokes.single().id)
            org.junit.Assert.assertArrayEquals(upper.inputs, kept.strokes.single().inputs)

            onMain { viewModel.addStroke(pageId, testStroke(y = 40f, kind = BrushKind.HIGHLIGHTER, size = 22f)) }
            await(viewModel, "thick highlight") { it.strokes.size == 2 }
            val edge = EraserGesture(listOf(CanvasPoint(50f, 48f)), radius = 2f)
            onMain { viewModel.eraseStrokes(pageId, edge) }
            assertEquals(upper.id, await(viewModel, "highlight edge") { it.strokes.size == 1 }.strokes.single().id)
            onMain(viewModel::undo)
            await(viewModel, "restore highlight") { it.strokes.size == 2 }
            onMain {
                viewModel.setEraserMode(EraserMode.SEGMENT)
                viewModel.eraseStrokes(pageId, EraserGesture(listOf(CanvasPoint(50f, 40f)), radius = 2f))
            }
            val parts = await(viewModel, "highlight gap") { it.strokes.size == 3 }.strokes.drop(1)
            val gap = parts.last().toStrokePath().points.first().x - parts.first().toStrokePath().points.last().x
            assertTrue("Round ends must not cover the erased gap", gap > 22f)
        } finally {
            repository.deleteNotebook(notebookId)
        }
    }

    private fun testStroke(y: Float = 0f, kind: BrushKind = BrushKind.PRESSURE_PEN, size: Float = 4f): Stroke {
        val inputs = MutableStrokeInputBatch()
        repeat(5) { index ->
            inputs.add(InputToolType.STYLUS, index * 25f, y, index * 10L, 0.01f, 0.6f, 0.2f, 0.3f)
        }
        return Stroke(InkCodec.createBrush(kind, 0xFF202124.toInt(), size), inputs)
    }

    private suspend fun await(
        viewModel: EditorViewModel,
        label: String,
        predicate: (EditorUiState) -> Boolean,
    ): EditorUiState =
        withTimeoutOrNull(30_000) { viewModel.state.first(predicate) }
            ?: throw AssertionError("Timed out waiting for $label")

    private fun onMain(block: () -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    }
}
