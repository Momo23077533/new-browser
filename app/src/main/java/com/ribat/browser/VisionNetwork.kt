// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.ribat.core.VisionMode
import com.ribat.core.VisionSignals
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlin.math.min

/** Coordinates are normalized, independent of the dimensions of the detector. */
internal data class Region(val x: Float, val y: Float, val width: Float, val height: Float) {
    fun overlap(b: Region): Float {
        val w = ((width + b.width) / 2 - kotlin.math.abs(x - b.x)).coerceIn(0f, min(width, b.width))
        val h = ((height + b.height) / 2 - kotlin.math.abs(y - b.y)).coerceIn(0f, min(height, b.height))
        return w * h / (width * height + b.width * b.height - w * h)
    }

    fun containsHead(face: Region) =
        kotlin.math.abs(x - face.x) <= width * .55f && face.y in (y - height * .6f)..(y + height * .1f)
}

internal class VisionNetwork(private val root: File) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val sessions = mutableMapOf<String, OrtSession>()
    private val widths = floatArrayOf(9.4f, 25.1f, 14.7f, 34.7f, 143f, 77.4f, 128.8f, 51.1f, 75.6f)
    private val heights = floatArrayOf(15f, 39.6f, 25.5f, 63.2f, 227.5f, 162.9f, 124.5f, 105.1f, 72.6f)
    private val bodiesW = floatArrayOf(11.33f,17f,20.68f,23.52f,28.05f,37.4f,30.03f,35.7f,44.2f,55.25f,78.12f,135.15f)
    private val bodiesH = floatArrayOf(34.07f,47.11f,54.22f,65.78f,75.56f,80.89f,89.78f,99.26f,115.56f,163.26f,194.07f,197.33f)

    private fun infer(key: String, w: Int, h: Int, pixels: IntArray): List<FloatArray> {
        val session = sessions.getOrPut(key) {
            OrtSession.SessionOptions().use {
                it.setIntraOpNumThreads(2)
                it.setInterOpNumThreads(1)
                env.createSession(File(root, "$key.onnx").absolutePath, it)
            }
        }
        val n = w * h
        require(pixels.size == n)
        val input = FloatArray(n * 3)
        for (i in pixels.indices) {
            val rgb = pixels[i]
            for (c in 0..2) {
                val shift = if (key == "safety") 16 - c * 8 else c * 8
                val value = (rgb ushr shift) and 255
                input[c * n + i] = if (key == "safety") value / 127.5f - 1f else value.toFloat()
            }
        }
        val shape = longArrayOf(1, 3, h.toLong(), w.toLong())
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), shape).use { tensor ->
            session.run(mapOf("image" to tensor)).use { result ->
                return (0 until result.size()).map {
                    val buffer = (result[it] as OnnxTensor).floatBuffer
                    FloatArray(buffer.remaining()).also { values ->
                        buffer.get(values)
                        require(values.all(Float::isFinite))
                    }
                }
            }
        }
    }

    private fun regions(out: List<FloatArray>, threshold: Float, face: Boolean): List<Region> {
        val (loc, scores) = out
        val w = if (face) 300 else 544
        val h = if (face) 300 else 320
        val cols = (w + 15) / 16
        val ws = if (face) widths else bodiesW
        val hs = if (face) heights else bodiesH
        val boxes = mutableListOf<Region>()
        val candidates = (0 until scores.size / 2).filter { scores[it * 2 + 1] >= threshold }
            .sortedByDescending { scores[it * 2 + 1] }
        for (i in candidates) {
            val prior = i % ws.size
            val cell = i / ws.size
            val box = Region(
                ((cell % cols + .5f) * 16 + loc[4*i] * .1f * ws[prior]) / w,
                ((cell / cols + .5f) * 16 + loc[4*i+1] * .1f * hs[prior]) / h,
                ws[prior] * exp(loc[4*i+2] * .2f) / w,
                hs[prior] * exp(loc[4*i+3] * .2f) / h
            )
            require(box.width.isFinite() && box.height.isFinite() && box.width > 0 && box.height > 0)
            if (boxes.none { it.overlap(box) > .45f }) boxes.add(box)
            if (boxes.size > 8) break
        }
        return boxes
    }

    /** The safety pass is independent of the face detector, including on illustrations. */
    fun safe(mode: VisionMode, width: Int, height: Int, read: (Int, Int, Region?) -> IntArray): Boolean {
        require(mode != VisionMode.OFF)
        fun image(name: String, w: Int, h: Int) = infer(name, w, h, read(w, h, null))
        val faces = regions(image("face", 300, 300), mode.faceThreshold, true)
        if (faces.size > 8) return false
        val male = mutableListOf<Float>()
        for (face in faces) {
            if (mode == VisionMode.STRICT && min(face.width * width, face.height * height) < 62) return false
            val crop = face.copy(width = face.width * 1.25f, height = face.height * 1.25f)
            val score = infer("gender", 62, 62, read(62, 62, crop)).single()[1]
            if (score < mode.maleThreshold) return false
            male.add(score)
        }
        if (mode == VisionMode.STRICT) {
            val people = regions(image("person", 544, 320), mode.personThreshold, false)
            val remaining = faces.toMutableList()
            for (person in people) {
                val match = remaining.firstOrNull { person.containsHead(it) } ?: return false
                remaining.remove(match)
            }
        }
        return mode.allow(VisionSignals(image("safety", 384, 384).single()[0], male, false))
    }

    override fun close() {
        sessions.values.forEach { it.close() }
        sessions.clear()
    }
}
