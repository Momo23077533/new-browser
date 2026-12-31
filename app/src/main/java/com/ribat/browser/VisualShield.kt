// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import android.app.Application
import android.util.Log
import org.mozilla.geckoview.GeckoRuntime
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ribat.core.VisionMode
import java.io.File
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal class VisualShield(app: Application, runtime: GeckoRuntime, private val scope: CoroutineScope, private val changed: () -> Unit) {
    private val root = File(app.noBackupFilesDir, "vision-1")
    private val pack = VisionPack(root) { app.assets.open(it) }
    private val primary = GeckoPackTransport(runtime)
    var detail by mutableStateOf("")
        private set
    private val access = Mutex()
    private var network: VisionNetwork? = null
    private var pending = 0
    var state by mutableStateOf("checking")
        private set

    init { prepare(false) }

    fun switchMode(mode: VisionMode) {
        if (state != "ready") return
        if (mode == VisionMode.OFF) {
            scope.launch(Dispatchers.IO) {
                access.withLock {
                    network?.close()
                    network = null
                }
            }
        } else {
            state = "checking"
            prepare(false)
        }
    }

    fun download() {
        if (state in listOf("invalid", "missing")) prepare(true)
    }

    private fun prepare(download: Boolean) {
        if (download) {
            state = "downloading"
            changed()
        }
        scope.launch {
            detail = ""
            val failures = mutableListOf<String>()
            fun record(failure: PackFailure) {
                Log.e("RibatVision", failure.detail, failure.cause)
                failures += failure.detail
            }
            val result = withContext(Dispatchers.IO) {
                access.withLock {
                    try {
                        packStep("pack", "close") { network?.close() }
                        network = null
                        pack.prepare(download, primary, AndroidHttps, ::record)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        record(error as? PackFailure ?: PackFailure("pack", "prepare", error))
                        "invalid"
                    } catch (error: LinkageError) {
                        record(PackFailure("pack", "runtime", error))
                        "invalid"
                    }
                }
            }
            detail = failures.joinToString(" → ")
            state = result
            changed()
        }
    }

    fun scan(mode: VisionMode, jpeg: String, done: (Boolean) -> Unit) {
        if (state != "ready" || mode == VisionMode.OFF || jpeg.length !in 4..600000 || pending >= 2)
            return done(false)
        pending++
        scope.launch {
            val accepted = try {
                withContext(Dispatchers.Default) {
                    access.withLock {
                        val bytes = Base64.getDecoder().decode(jpeg)
                        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                        require(options.outWidth in 1..640 && options.outHeight in 1..640 &&
                            options.outMimeType == "image/jpeg")
                        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                        try {
                            val model = network ?: VisionNetwork(root).also { network = it }
                            model.safe(mode, bitmap.width, bitmap.height) { w, h, face -> sample(bitmap, w, h, face) }
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                reportInference(error)
                false
            } catch (error: LinkageError) {
                reportInference(error)
                false
            } finally {
                pending--
            }
            done(accepted && state == "ready")
        }
    }

    private fun reportInference(error: Throwable) {
        val failure = PackFailure("pack", "inference", error)
        if (detail != failure.detail) Log.e("RibatVision", failure.detail, error)
        detail = failure.detail
    }

    private fun sample(bitmap: Bitmap, w: Int, h: Int, face: Region?): IntArray {
        val width = bitmap.width
        val height = bitmap.height
        val src = if (face == null) Rect(0, 0, width, height) else Rect(
            ((face.x - face.width / 2) * width).roundToInt().coerceIn(0, width),
            ((face.y - face.height / 2) * height).roundToInt().coerceIn(0, height),
            ((face.x + face.width / 2) * width).roundToInt().coerceIn(0, width),
            ((face.y + face.height / 2) * height).roundToInt().coerceIn(0, height)
        )
        require(!src.isEmpty)
        val resized = createBitmap(w, h)
        return try {
            Canvas(resized).drawBitmap(bitmap, src, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
            IntArray(w * h).also { resized.getPixels(it, 0, w, 0, 0, w, h) }
        } finally {
            resized.recycle()
        }
    }
}
