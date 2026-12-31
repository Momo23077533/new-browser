// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.InflaterInputStream

private const val RETAIL = "https://storage.openvinotoolkit.org/repositories/open_model_zoo/2022.3/models_bin/1/"
private fun intel(name: String) = "$RETAIL$name/FP16/$name.bin"

internal data class VisionFile(val key: String, val url: String, val size: Long, val sha256: String) {
    fun verified(file: File): Boolean {
        if (!file.isFile || file.length() != size) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(java.util.Locale.ROOT, it) } == sha256
    }

    fun install(file: File, input: InputStream) {
        val part = File(file.parentFile, "$key.part")
        try {
            packStep(key, "write") {
                part.outputStream().use { sink ->
                    var bytes = 0L
                    val buffer = ByteArray(65536)
                    while (true) {
                        val count = packStep(key, "read") { input.read(buffer) }
                        if (count < 0) break
                        bytes += count
                        if (bytes > size) throw PackIntegrity("oversize")
                        sink.write(buffer, 0, count)
                    }
                    if (bytes != size) throw PackIntegrity("truncated")
                    sink.fd.sync()
                }
            }
            packStep(key, "verify") {
                if (!verified(part)) throw PackIntegrity("SHA-256")
            }
            packStep(key, "commit") { check(part.renameTo(file)) }
        } finally {
            part.delete()
        }
    }
}

/** Only a complete pack can be opened. Every process start rechecks all four external tensors. */
internal class VisionPack(private val root: File, private val asset: (String) -> InputStream) {
    val files = listOf(
        VisionFile("face", intel("face-detection-retail-0004"), 1176544,
            "ae161abd6a462ead7f92522634bbb3cc862675c76bba89f324d7a3262d2fbd10"),
        VisionFile("person", intel("person-detection-retail-0013"), 1445734,
            "4f7b51a97be06dbd6f4171832b3413e56bae3e71b89f60f3579949635ae53534"),
        VisionFile("gender", intel("age-gender-recognition-retail-0013"), 4276038,
            "59095b3440e09d93e92c5ee79cafeeafc11a3c292a5d6133efe6a34b9d554916"),
        VisionFile("safety", "https://huggingface.co/Marqo/nsfw-image-detection-384/resolve/" +
            "0c26ec22111b83f106d72a55f611ec35962bcb65/model.safetensors", 22404720,
            "6bf2e0f64a1d20169736c2836e3a787b12379fdc08ba87f7d94a7a3d58eeefce")
    )

    fun prepare(download: Boolean): String = prepare(download, AndroidHttps, null) {}

    fun prepare(download: Boolean, primary: PackTransport, fallback: PackTransport?,
                report: (PackFailure) -> Unit): String {
        packStep("pack", "directory") { check(root.isDirectory || root.mkdirs()) }
        for (item in files) {
            val file = File(root, item.key + ".weights")
            if (!packStep(item.key, "cache") { item.verified(file) }) {
                if (!download) {
                    if (!file.exists()) return "missing"
                    report(PackFailure(item.key, "cache", PackIntegrity("SHA-256")))
                    return "invalid"
                }
                try {
                    item.download(file, primary)
                } catch (failure: PackFailure) {
                    if (fallback == null || failure.cause is PackIntegrity ||
                        failure.stage !in listOf("connect", "response", "read")) throw failure
                    report(failure)
                    if (!item.verified(file)) item.download(file, fallback)
                }
            }
            // Graphs are signed assets. Each launch checks all external tensors before use.
            packStep(item.key, "graph") {
                val graph = File(root, item.key + ".onnx")
                asset("vision/" + item.key + ".txt").use { source ->
                    InflaterInputStream(Base64.getMimeDecoder().wrap(source)).use { stream ->
                        graph.outputStream().use { stream.copyTo(it) }
                    }
                }
            }
        }
        return "ready"
    }
}
