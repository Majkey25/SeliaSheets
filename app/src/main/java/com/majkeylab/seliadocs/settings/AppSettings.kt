package com.majkeylab.seliadocs.settings

import com.majkeylab.seliadocs.BuildConfig
import com.majkeylab.seliadocs.data.PageOrientation
import com.majkeylab.seliadocs.data.PaperTemplate
import com.majkeylab.seliadocs.data.CoverColor
import com.majkeylab.seliadocs.data.CoverPattern
import com.majkeylab.seliadocs.recognition.RecognitionLanguage

internal enum class DefaultTool { PEN, PENCIL, HIGHLIGHTER }

internal enum class ToolDock { AUTO, TOP, BOTTOM }

internal enum class AppTheme { SYSTEM, LIGHT, DARK }

internal val PEN_WIDTH_RANGE = 1f..32f
internal val HIGHLIGHTER_WIDTH_RANGE = 4f..64f

internal data class AppSettings(
    val defaultTool: DefaultTool = DefaultTool.PEN,
    val penWidth: Float = 4f,
    val highlighterWidth: Float = 22f,
    val penColorArgb: Int = 0xFF202124.toInt(),
    val highlighterColorArgb: Int = 0x66FFD54F,
    val fingerDrawing: Boolean = true,
    val toolDock: ToolDock = ToolDock.AUTO,
    val paperEffects: Boolean = true,
    val paperGuides: Boolean = true,
    val paperNumbers: Boolean = true,
    val swipePages: Boolean = true,
    val quickTools: Boolean = true,
    val savedPens: List<SavedPen> = emptyList(),
    val resumePages: Boolean = true,
    val contentsGrid: Boolean = false,
    val libraryList: Boolean = false,
    val defaultCoverColor: CoverColor = CoverColor.PERIWINKLE,
    val defaultCoverPattern: CoverPattern = CoverPattern.SOLID,
    val defaultPaper: PaperTemplate = PaperTemplate.RULED,
    val defaultOrientation: PageOrientation = PageOrientation.PORTRAIT,
    val theme: AppTheme = AppTheme.SYSTEM,
    val themePalette: ThemePalette = ThemePalette.CLASSIC,
    val darkThemePalette: ThemePalette? = null,
    val lightCustomTheme: CustomThemeColors = CustomThemeColors(),
    val darkCustomTheme: CustomThemeColors = CustomThemeColors.Dark,
    val interfaceFont: InterfaceFont = InterfaceFont.SYSTEM,
    val interfaceTextScale: Float = 1f,
    val interfaceCorners: InterfaceCorners = InterfaceCorners.STANDARD,
    val onboardingComplete: Boolean = false,
    val pageTransition: Boolean = false,
    val shapeAssist: Boolean = true,
    val imageOcr: Boolean = true,
    val handwritingRecognition: Boolean = false,
    val recognitionLanguage: RecognitionLanguage = RecognitionLanguage.CZECH,
) {
    fun validated(): AppSettings =
        copy(
            lightCustomTheme = lightCustomTheme.validated(),
            darkCustomTheme = darkCustomTheme.validated(),
            interfaceTextScale = interfaceTextScale.takeIf { it.isFinite() }?.coerceIn(INTERFACE_TEXT_SCALE_RANGE) ?: 1f,
            penWidth = penWidth.takeIf { it.isFinite() }?.coerceIn(PEN_WIDTH_RANGE) ?: PEN_WIDTH_RANGE.start,
            highlighterWidth = highlighterWidth.takeIf { it.isFinite() }?.coerceIn(HIGHLIGHTER_WIDTH_RANGE) ?: HIGHLIGHTER_WIDTH_RANGE.start,
            // Keep pen and pencil within the control's 1-100% opacity range.
            penColorArgb = ((penColorArgb ushr 24).coerceAtLeast(3) shl 24) or (penColorArgb and 0x00FFFFFF),
            // Match the highlighter control's 10-80% opacity range without changing its RGB.
            highlighterColorArgb =
                ((highlighterColorArgb ushr 24).coerceIn(26, 204) shl 24) or (highlighterColorArgb and 0x00FFFFFF),
            savedPens = savedPens.map(SavedPen::validated).distinct().take(MAX_SAVED_PENS),
        )
}

internal val SUPPORT_URL = if (BuildConfig.EXTERNAL_DONATIONS_ENABLED) "https://www.buymeacoffee.com/majkey" else ""
