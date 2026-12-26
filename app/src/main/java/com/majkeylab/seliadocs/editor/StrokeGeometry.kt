package com.majkeylab.seliadocs.editor

/** The gesture is reused across strokes. Never retain a pointer to a JNI array. */
internal class StrokeGeometry(private val gesture: List<CanvasPoint>) {
    private val xy by lazy(LazyThreadSafetyMode.NONE) { gesture.coordinates() }

    fun query(stroke: StrokePath, radius: Float, lasso: Boolean): Boolean? {
        if (!useNative(stroke.points.size)) return null
        return when (StrokeKernel.evaluate(stroke.points.coordinates(), xy, radius, lasso, null)) {
            1 -> false
            2 -> true
            else -> null
        }
    }

    fun mask(size: Int, radius: Float, coordinates: () -> FloatArray): ByteArray? {
        if (!useNative(size)) return null
        val mask = ByteArray(size)
        return if (StrokeKernel.evaluate(coordinates(), xy, radius, false, mask) == 1) mask else null
    }

    // Below this size the array packing and JNI call cost more than the distance checks.
    fun useNative(size: Int) = size.toLong() * gesture.size >= 512 && StrokeKernel.available

    private fun List<CanvasPoint>.coordinates(): FloatArray {
        val data = FloatArray(size * 2)
        forEachIndexed { index, p ->
            data[index * 2] = p.x
            data[index * 2 + 1] = p.y
        }
        return data
    }
}

internal object StrokeKernel {
    val available = try {
        if (System.getProperty("os.arch").orEmpty() in setOf("aarch64", "arm64")) {
            System.loadLibrary("seliaink_jni")
            version() == 1
        } else false
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    private external fun version(): Int
    external fun evaluate(path: FloatArray, gesture: FloatArray, radius: Float, lasso: Boolean, mask: ByteArray?): Int
}
