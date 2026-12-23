package com.majkeylab.seliadocs.editor

import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val MAX_EXPRESSION_LENGTH = 256
private const val MAX_PARSE_DEPTH = 64
// Binary fractions are exact to 15 decimal digits, so 0.1 + 0.2 shows 0.3 and long whole numbers stay intact.
private val RESULT_PRECISION = MathContext(15)
private const val MAX_EXACT_WHOLE_NUMBER = 9_007_199_254_740_992.0
// "1,000" is a thousand in one country and one in another, so it gets no answer. "0,125" has one meaning.
private val AMBIGUOUS_COMMA = Regex("[1-9]\\d{0,2},\\d{3}")

internal fun evaluateExpression(
    source: String,
    variables: Map<String, Double> = emptyMap(),
): Result<Double> =
    runCatching {
        require(source.length <= MAX_EXPRESSION_LENGTH && source.endsWith('='))
        val expression = source.dropLast(1).replace('×', '*').replace('÷', '/')
        Parser(expression, variables.mapKeys { it.key.lowercase() }).parse().also { require(it.isFinite()) }
    }

/** Pass the [source] expression to answer with the decimal separator it uses. */
internal fun formatMathResult(value: Double, source: String = ""): String {
    require(value.isFinite())
    if (value == 0.0) return "0"
    val exact = BigDecimal.valueOf(value)
    val isExactWhole = value % 1.0 == 0.0 && abs(value) <= MAX_EXACT_WHOLE_NUMBER
    val result = (if (isExactWhole) exact else exact.round(RESULT_PRECISION)).stripTrailingZeros().toPlainString()
    return if (',' in source) result.replace('.', ',') else result
}

internal fun completeTrailingMath(text: String): String {
    val equationEnd = text.indexOfLast { !it.isWhitespace() } + 1
    if (equationEnd == 0) return text
    val expressionStart = text.lastIndexOf('\n', equationEnd - 1) + 1
    val expression = text.substring(expressionStart, equationEnd)
    val variables = mathVariablesFromText(text.substring(0, expressionStart))
    // "E=" starts a formula. Only a name the page defined asks for its value.
    val name = expression.dropLast(1).trim().lowercase()
    if (name.isIdentifier() && name !in variables) return text
    val value = evaluateExpression(expression, variables).getOrNull() ?: return text
    return text.substring(0, equationEnd) + formatMathResult(value, expression) + text.substring(equationEnd)
}

internal fun mathVariablesFromText(text: String): Map<String, Double> {
    val variables = linkedMapOf<String, Double>()
    text.lineSequence().forEach { source ->
        val line = source.trim()
        val separator = line.indexOf('=')
        if (separator <= 0 || separator != line.lastIndexOf('=')) return@forEach
        val name = line.substring(0, separator).trim().lowercase()
        if (!name.isIdentifier()) return@forEach
        evaluateExpression(line.substring(separator + 1).trim() + '=', variables).getOrNull()?.let { value ->
            variables[name] = value
        }
    }
    return variables
}

private fun String.isIdentifier(): Boolean =
    isNotEmpty() && (first().isLetter() || first() == '_') && all { it.isLetterOrDigit() || it == '_' }

private class Parser(
    private val source: String,
    private val variables: Map<String, Double>,
) {
    private var index = 0
    private var depth = 0

    fun parse(): Double {
        val value = parseExpression()
        skipWhitespace()
        require(index == source.length)
        return value
    }

    private fun parseExpression(): Double {
        var value = parseTerm()
        while (true) {
            value =
                when {
                    match('+') -> value + parseTerm()
                    match('-') -> value - parseTerm()
                    else -> return value
                }
        }
    }

    private fun parseTerm(): Double {
        var value = parseUnary()
        while (true) {
            value =
                when {
                    match('*') -> value * parseUnary()
                    match('/') -> {
                        val divisor = parseUnary()
                        require(divisor != 0.0)
                        value / divisor
                    }
                    else -> return value
                }
        }
    }

    private fun parseUnary(): Double {
        require(depth < MAX_PARSE_DEPTH)
        depth++
        return try {
            when {
                match('+') -> parseUnary()
                match('-') -> -parseUnary()
                else -> parsePower()
            }
        } finally {
            depth--
        }
    }

    private fun parsePower(): Double {
        val base = parsePostfix()
        return if (match('^')) base.pow(parseUnary()) else base
    }

    private fun parsePostfix(): Double {
        var value = parsePrimary()
        while (match('%')) value /= 100.0
        return value
    }

    private fun parsePrimary(): Double {
        if (match('(')) {
            val value = parseExpression()
            require(match(')'))
            return value
        }
        skipWhitespace()
        if (index < source.length && (source[index].isLetter() || source[index] == '_')) {
            return parseIdentifierValue()
        }
        return parseNumber()
    }

    private fun parseIdentifierValue(): Double {
        val start = index
        while (index < source.length && (source[index].isLetterOrDigit() || source[index] == '_')) index++
        val name = source.substring(start, index).lowercase()
        if (match('(')) {
            val argument = parseExpression()
            require(match(')'))
            return when (name) {
                "sqrt" -> sqrt(argument)
                "sin" -> sin(argument)
                "cos" -> cos(argument)
                else -> error("Unsupported function")
            }
        }
        return variables[name] ?: when (name) {
            "pi" -> Math.PI
            "e" -> Math.E
            else -> error("Unknown name")
        }
    }

    private fun parseNumber(): Double {
        skipWhitespace()
        val start = index
        var digitSeen = false
        var dotSeen = false
        while (index < source.length) {
            val character = source[index]
            when {
                character.isDigit() -> {
                    digitSeen = true
                    index++
                }
                (character == '.' || character == ',') && !dotSeen -> {
                    dotSeen = true
                    index++
                }
                else -> break
            }
        }
        require(digitSeen)
        val number = source.substring(start, index)
        require(!AMBIGUOUS_COMMA.matches(number))
        return number.replace(',', '.').toDouble()
    }

    private fun match(expected: Char): Boolean {
        skipWhitespace()
        if (index >= source.length || source[index] != expected) return false
        index++
        return true
    }

    private fun skipWhitespace() {
        while (index < source.length && source[index].isWhitespace()) index++
    }
}
