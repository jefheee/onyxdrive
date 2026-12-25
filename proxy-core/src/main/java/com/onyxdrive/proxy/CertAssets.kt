package com.onyxdrive.proxy

import android.content.Context
import androidx.annotation.VisibleForTesting
import java.io.File
import java.io.InputStream

/**
 * Extracts the bundled Android Auto MITM TLS certificates (`md_cert.pem`, `md_key.pem`,
 * `hu_cert.pem`, `hu_key.pem`) from `assets/certs/` into app-private storage (`filesDir/certs`)
 * so the native Rust proxy (`libonyx_proxy.so`) can load them via filesystem paths.
 */
object CertAssets {
    const val ASSETS_DIR = "certs"

    val REQUIRED_FILES: List<String> = listOf(
        "md_cert.pem",
        "md_key.pem",
        "hu_cert.pem",
        "hu_key.pem"
    )

    private val extractLock = Any()

    /**
     * Ensures all 4 TLS PEM files exist and are non-empty inside `File(context.filesDir, "certs")`.
     * Safe to call repeatedly from any thread; extraction is idempotent and atomic per file.
     */
    fun ensureExtracted(context: Context): File {
        val appContext = context.applicationContext ?: context
        val targetDir = File(appContext.filesDir, ASSETS_DIR)
        return ensureExtracted(targetDir) { fileName ->
            appContext.assets.open("$ASSETS_DIR/$fileName")
        }
    }

    @VisibleForTesting
    internal fun ensureExtracted(
        targetDir: File,
        openAsset: (fileName: String) -> InputStream
    ): File = synchronized(extractLock) {
        if (!targetDir.exists() && !targetDir.mkdirs() && !targetDir.isDirectory) {
            throw IllegalStateException("Failed to create certs directory: ${targetDir.absolutePath}")
        }

        for (fileName in REQUIRED_FILES) {
            val dest = File(targetDir, fileName)
            if (dest.isFile && dest.length() > 0L) {
                continue
            }

            val temp = File(targetDir, "$fileName.tmp")
            openAsset(fileName).use { input ->
                temp.outputStream().use { output ->
                    input.copyTo(output)
                }
            }

            if (temp.length() <= 0L) {
                temp.delete()
                throw IllegalStateException("Extracted certificate asset is empty: $fileName")
            }

            if (dest.exists()) {
                dest.delete()
            }
            if (!temp.renameTo(dest)) {
                temp.copyTo(dest, overwrite = true)
                temp.delete()
            }

            if (fileName.endsWith("_key.pem")) {
                runCatching {
                    dest.setReadable(false, false)
                    dest.setReadable(true, true)
                    dest.setWritable(false, false)
                    dest.setWritable(true, true)
                }
            }
        }

        targetDir
    }
}
