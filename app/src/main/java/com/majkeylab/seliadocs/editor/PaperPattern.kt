package com.majkeylab.seliadocs.editor

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.core.graphics.withScale
import com.majkeylab.seliadocs.data.PageEntity
import com.majkeylab.seliadocs.data.PaperTemplate

@Composable
internal fun PaperPattern(page: PageEntity, modifier: Modifier) {
    ComposeCanvas(modifier) {
        drawIntoCanvas { target ->
            target.nativeCanvas.withScale(size.width / page.widthPoints, size.height / page.heightPoints) {
                drawPaper(this, page)
            }
        }
    }
}

// Ink, PDF output and the editor all use page points, independent of the current zoom.
internal fun drawPaper(canvas: Canvas, page: PageEntity) {
    val template = runCatching { PaperTemplate.valueOf(page.paper) }.getOrDefault(PaperTemplate.BLANK)
    if (template == PaperTemplate.BLANK) return
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(213, 215, 220) }
    val columns = 28 until page.widthPoints step 28
    val rows = 28 until page.heightPoints step 28
    if (template == PaperTemplate.DOT) {
        for (y in rows) for (x in columns) canvas.drawCircle(x.toFloat(), y.toFloat(), 1.3f, paint)
        return
    }
    for (y in rows) canvas.drawLine(0f, y.toFloat(), page.widthPoints.toFloat(), y.toFloat(), paint)
    if (template == PaperTemplate.GRID) {
        for (x in columns) canvas.drawLine(x.toFloat(), 0f, x.toFloat(), page.heightPoints.toFloat(), paint)
    }
}
