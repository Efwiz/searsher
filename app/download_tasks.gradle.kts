import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

val assetDir = extra["ASSET_DIR"] as String
val modelFile = file("$assetDir/hand_landmarker.task")
val temporaryModelFile = file("$assetDir/hand_landmarker.task.tmp")
val modelUrl = "https://huggingface.co/litert-community/MediaPipe-HandLandmarker-Full/resolve/main/hand_landmarker.task"
val expectedSha256 = "fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1"

fun File.sha256Hex(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

val downloadHandLandmarker = tasks.register("downloadHandLandmarker") {
    outputs.file(modelFile)
    onlyIf { !modelFile.exists() || modelFile.length() == 0L || modelFile.sha256Hex() != expectedSha256 }
    doLast {
        modelFile.parentFile?.mkdirs()
        try {
            logger.lifecycle("Downloading official MediaPipe Hand Landmarker model...")
            URI(modelUrl).toURL().openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 90_000
            }.getInputStream().use { input ->
                Files.copy(input, temporaryModelFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            val actualSha256 = temporaryModelFile.sha256Hex()
            if (actualSha256 != expectedSha256) {
                throw GradleException("Hand Landmarker SHA-256 mismatch: expected $expectedSha256, got $actualSha256")
            }
            Files.move(temporaryModelFile.toPath(), modelFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            logger.lifecycle("Hand Landmarker model verified (" + modelFile.length() + " bytes).")
        } finally {
            temporaryModelFile.delete()
        }
    }
}

tasks.register("verifyHandLandmarkerModel") {
    dependsOn(downloadHandLandmarker)
    doLast {
        if (!modelFile.exists() || modelFile.length() == 0L) {
            throw GradleException("hand_landmarker.task is missing or empty.")
        }
        val actual = modelFile.sha256Hex()
        if (actual != expectedSha256) {
            throw GradleException("Hand Landmarker SHA-256 mismatch: expected $expectedSha256, got $actual")
        }
    }
}

tasks.named("preBuild") {
    dependsOn(downloadHandLandmarker)
}
