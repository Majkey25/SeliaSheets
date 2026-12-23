package com.majkeylab.seliadocs.editor

import java.util.IdentityHashMap

/** Parts that successive states share by identity. The history charges each retained part once. */
internal interface SharedWeight<T> {
    fun parts(value: T): List<Any>

    fun weight(part: Any): Int
}

internal class PageHistory<T>(
    initial: T,
    private val limit: Int = 100,
    private val maxWeight: Int = Int.MAX_VALUE,
    private val shared: SharedWeight<T>? = null,
    private val weightOf: (T) -> Int = { 0 },
) {
    private data class Entry<T>(val value: T, val weight: Int)

    init {
        require(limit > 0 && maxWeight >= 0)
    }

    private val undo = ArrayDeque<Entry<T>>()
    private val redo = ArrayDeque<Entry<T>>()
    private val sharedCounts = IdentityHashMap<Any, Int>()
    private var retainedWeight = 0L
    private var currentEntry = retain(initial)

    val current: T
        get() = currentEntry.value

    val canUndo: Boolean
        get() = undo.isNotEmpty()

    val canRedo: Boolean
        get() = redo.isNotEmpty()

    fun push(value: T) {
        val next = retain(value)
        clear(redo)
        undo.addLast(currentEntry)
        currentEntry = next
        trimUndo()
    }

    fun amend(transform: (T) -> T) {
        val amendedCurrent = transform(current)
        val amendedUndo = undo.map { transform(it.value) }
        val amendedRedo = redo.map { transform(it.value) }
        clear(undo)
        clear(redo)
        release(currentEntry)
        currentEntry = retain(amendedCurrent)
        amendedUndo.forEach { undo.addLast(retain(it)) }
        amendedRedo.forEach { redo.addLast(retain(it)) }
        trimUndo()
        while (redo.isNotEmpty() && retainedWeight > maxWeight) release(redo.removeFirst())
    }

    fun undo(): T? {
        val previous = undo.removeLastOrNull() ?: return null
        redo.addLast(currentEntry)
        currentEntry = previous
        return current
    }

    suspend fun undo(apply: suspend (T) -> Unit): T? {
        val previous = undo() ?: return null
        try {
            apply(previous)
        } catch (failure: Throwable) {
            redo()
            throw failure
        }
        return previous
    }

    fun redo(): T? {
        val next = redo.removeLastOrNull() ?: return null
        undo.addLast(currentEntry)
        currentEntry = next
        return current
    }

    suspend fun redo(apply: suspend (T) -> Unit): T? {
        val next = redo() ?: return null
        try {
            apply(next)
        } catch (failure: Throwable) {
            undo()
            throw failure
        }
        return next
    }

    private fun retain(value: T): Entry<T> {
        val weight = weightOf(value)
        require(weight >= 0)
        retainedWeight += weight
        shared?.let { source ->
            source.parts(value).forEach { part ->
                val count = sharedCounts[part] ?: 0
                if (count == 0) retainedWeight += source.weight(part)
                sharedCounts[part] = count + 1
            }
        }
        return Entry(value, weight)
    }

    private fun release(entry: Entry<T>) {
        retainedWeight -= entry.weight
        shared?.let { source ->
            source.parts(entry.value).forEach { part ->
                val count = checkNotNull(sharedCounts[part])
                if (count == 1) {
                    sharedCounts.remove(part)
                    retainedWeight -= source.weight(part)
                } else {
                    sharedCounts[part] = count - 1
                }
            }
        }
    }

    private fun clear(entries: ArrayDeque<Entry<T>>) {
        while (entries.isNotEmpty()) release(entries.removeLast())
    }

    private fun trimUndo() {
        while (undo.isNotEmpty() && (undo.size > limit || retainedWeight > maxWeight.toLong())) {
            release(undo.removeFirst())
        }
    }
}
