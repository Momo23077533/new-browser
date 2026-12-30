// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import java.io.File
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.InflaterInputStream
import javax.net.ssl.HttpsURLConnection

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
        return digest.digest().joinToString("") { "%02x".format(it) } == sha256
    }

    fun install(file: File, input: InputStream) {
        val part = File(file.parentFile, "$key.part")
        try {
            part.outputStream().use { sink ->
                var bytes = 0L
                val buffer = ByteArray(65536)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    bytes += count
                    require(bytes <= size)
                    sink.write(buffer, 0, count)
                }
                sink.fd.sync()
            }
            require(verified(part))
            check(part.renameTo(file))
        } finally {
            part.delete()
        }
    }

    fun download(file: File) {
        var target = URL(url)
        repeat(5) {
            require(target.protocol == "https" && target.userInfo == null)
            val connection = target.openConnection() as HttpsURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 15000
                connection.readTimeout = 30000
                connection.useCaches = false
                connection.setRequestProperty("Accept-Encoding", "identity")
                when (connection.responseCode) {
                    200 -> {
                        connection.inputStream.use { install(file, it) }
                        return
                    }
                    301, 302, 303, 307, 308 -> {
                        target = URL(target, requireNotNull(connection.getHeaderField("Location")))
                        require(target.host == "huggingface.co" || target.host.endsWith(".hf.co") ||
                            target.host.endsWith(".huggingface.co") || target.host == "storage.openvinotoolkit.org")
                    }
                    else -> error("Pack unavailable")
                }
            } finally {
                connection.disconnect()
            }
        }
        error("Pack redirect limit")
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

    fun prepare(download: Boolean): String {
        check(root.isDirectory || root.mkdirs())
        for (item in files) {
            val file = File(root, item.key + ".weights")
            if (!item.verified(file)) {
                if (!download) return if (file.exists()) "invalid" else "missing"
                item.download(file)
            }
            // These are signed, data-free graphs. External paths are fixed by the APK.
            val graph = File(root, item.key + ".onnx")
            asset("vision/" + item.key + ".txt").use { source ->
                InflaterInputStream(Base64.getMimeDecoder().wrap(source)).use { stream ->
                    graph.outputStream().use { stream.copyTo(it) }
                }
            }
        }
        return "ready"
    }
}
