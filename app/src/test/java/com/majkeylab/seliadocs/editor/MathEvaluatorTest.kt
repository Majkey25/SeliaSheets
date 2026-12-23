package com.majkeylab.seliadocs.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MathEvaluatorTest {
    @Test
    fun precedenceAndParentheses() {
        assertEquals(14.0, evaluateExpression("2+3*4=").getOrThrow(), 0.0)
        assertEquals(20.0, evaluateExpression("(2+3)*4=").getOrThrow(), 0.0)
    }

    @Test
    fun unicodeOperatorsAndRightAssociativePower() {
        assertEquals(7.0, evaluateExpression("18÷3+1=").getOrThrow(), 0.0)
        assertEquals(6.0, evaluateExpression("2×3=").getOrThrow(), 0.0)
        assertEquals(512.0, evaluateExpression("2^3^2=").getOrThrow(), 0.0)
    }

    @Test
    fun unaryMinusHasLowerPrecedenceThanPower() {
        assertEquals(-4.0, evaluateExpression("-2^2=").getOrThrow(), 0.0)
        assertEquals(0.25, evaluateExpression("2^-2=").getOrThrow(), 0.0)
    }

    @Test
    fun percentagesAndFunctionsEvaluateInline() {
        assertEquals(20.0, evaluateExpression("200*10%=").getOrThrow(), 0.0)
        assertEquals(10.0, evaluateExpression("sqrt(81)+cos(0)=").getOrThrow(), 0.000_001)
        assertEquals(1.0, evaluateExpression("sin(pi/2)=").getOrThrow(), 0.000_001)
    }

    @Test
    fun invalidInputsFailWithoutResult() {
        listOf("1/0=", "2+=", "two=", "1", "=", "1".repeat(257) + "=").forEach { value ->
            assertTrue(value, evaluateExpression(value).isFailure)
        }
    }

    @Test
    fun resultsUsePlainReadableNumbers() {
        assertEquals("5", formatMathResult(5.0))
        assertEquals("2.5", formatMathResult(2.5))
        assertEquals("0", formatMathResult(-0.0))
        assertEquals("0.3", formatMathResult(0.1 + 0.2))
        assertEquals("0.333333333333333", formatMathResult(1.0 / 3.0))
        assertEquals("123456789012345", formatMathResult(123_456_789_012_345.0))
    }

    @Test
    fun trailingEquationCompletesInNormalPageText() {
        assertEquals("Lecture notes\n2+3*4=14", completeTrailingMath("Lecture notes\n2+3*4="))
        assertEquals("2×3=6", completeTrailingMath("2×3="))
        assertEquals("2+2=4\n", completeTrailingMath("2+2=\n"))
    }

    @Test
    fun previousAssignmentsFeedTrailingEquation() {
        assertEquals(
            "width=12\nheight=4\nwidth*height=48",
            completeTrailingMath("width=12\nheight=4\nwidth*height="),
        )
    }

    @Test
    fun undefinedVariablesDoNotInsertGuessedResults() {
        assertEquals("known=5\nknown+missing=", completeTrailingMath("known=5\nknown+missing="))
    }

    @Test
    fun invalidOrAlreadyCompletedTextStaysUnchanged() {
        assertEquals("Lecture notes", completeTrailingMath("Lecture notes"))
        assertEquals("A formula that starts with a constant name is left alone", "E=", completeTrailingMath("E="))
        assertEquals("pi =", completeTrailingMath("pi ="))
        assertEquals("2*pi=6.28318530717959", completeTrailingMath("2*pi="))
        assertEquals("A name from the page wins over the constant", "e=1.6\n2*e=3.2", completeTrailingMath("e=1.6\n2*e="))
        assertEquals("e=1.6\ne=1.6", completeTrailingMath("e=1.6\ne="))
        assertEquals("1,5+2=3,5", completeTrailingMath("1,5+2="))
        assertEquals("1,5,2=", completeTrailingMath("1,5,2="))
        assertEquals("A thousands separator must not read as a decimal", "1,000*2=", completeTrailingMath("1,000*2="))
        assertEquals("0,125*2=0,25", completeTrailingMath("0,125*2="))
        assertEquals("12,3456+1=13,3456", completeTrailingMath("12,3456+1="))
        assertEquals("2^53=9007199254740992", completeTrailingMath("2^53="))
        assertEquals("2+=", completeTrailingMath("2+="))
        assertEquals("2+2=4", completeTrailingMath("2+2=4"))
    }
}
