package com.onyxdrive.companion

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Ported & modernized from KingInstaller (InstallationUtils.kt & DiagnosticsUtils.kt).
 *
 * Verifies whether the APK install source satisfies Android Auto's Play Store ownership
 * check (`com.android.vending`) on real head units, with specific diagnostics for
 * Samsung One UI (Android 11–17) where `adb install -i com.android.vending` still fails
 * because `initiatingPackageName == "com.android.shell"`.
 */
object InstallerDiagnostics {

    const val VENDING_PKG = "com.android.vending"
    const val GOOGLE_INSTALLER_PKG = "com.google.android.packageinstaller"
    const val AOSP_INSTALLER_PKG = "com.android.packageinstaller"
    const val SAMSUNG_INSTALLER_PKG = "com.samsung.android.packageinstaller"
    const val SHELL_PKG = "com.android.shell"
    const val GEARHEAD_PKG = "com.google.android.projection.gearhead"

    enum class AACompatibilityStatus {
        COMPATIBLE,
        INCOMPATIBLE,
        PENDING
    }

    data class InstallSourceReport(
        val packageName: String,
        val installingPackage: String?,
        val initiatingPackage: String?,
        val originatingPackage: String?,
        val status: AACompatibilityStatus,
        val isSamsung: Boolean,
        val oneUiVersion: String?,
        val manufacturer: String,
        val model: String,
        val androidRelease: String,
        val sdkInt: Int,
        val gearheadInstalled: Boolean,
        val classicModeGuidance: List<String>
    ) {
        fun installSourceSummary(): String =
            if (sdkInt >= Build.VERSION_CODES.R) {
                "Instalado por: ${installingPackage ?: "-"} | Solicitado por: ${initiatingPackage ?: "-"}"
            } else {
                "Instalado por: ${installingPackage ?: "-"}"
            }

        fun deviceLabel(): String = buildString {
            append(manufacturer.replaceFirstChar { it.uppercase() })
            append(" ")
            append(model)
            if (oneUiVersion != null) {
                append(" • One UI ")
                append(oneUiVersion)
            }
            append(" (Android ")
            append(androidRelease)
            append(" / API ")
            append(sdkInt)
            append(")")
        }

        fun buildDiagnosticText(appVersion: String = "1.0.0", includeLogcat: Boolean = false): String {
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            return buildString {
                appendLine("=== OnyxDrive Installer Diagnostics ===")
                appendLine("Timestamp: $timestamp")
                appendLine("App: $packageName v$appVersion")
                appendLine("Device: ${deviceLabel()}")
                appendLine("Samsung One UI: ${if (isSamsung) oneUiVersion ?: "detected" else "no"}")
                appendLine("Android Auto (Gearhead) installed: $gearheadInstalled")
                appendLine()
                appendLine("-- Install Source --")
                appendLine("Status: $status")
                appendLine("installingPackageName: ${installingPackage ?: "-"}")
                appendLine("initiatingPackageName: ${initiatingPackage ?: "-"}")
                appendLine("originatingPackageName: ${originatingPackage ?: "-"}")
                appendLine(installSourceSummary())
                appendLine()
                appendLine("-- Guidance --")
                classicModeGuidance.forEachIndexed { index, step ->
                    appendLine("${index + 1}. $step")
                }
                if (includeLogcat) {
                    appendLine()
                    appendLine("-- Logcat (own process) --")
                    appendLine(readOwnLogcat())
                }
            }
        }
    }

    /**
     * Pure evaluation of Android Auto install-source compatibility.
     * Mirrors KingInstaller's Android 11+ (API 30+) rules:
     * - `installingPackage` MUST be `"com.android.vending"`.
     * - On API 30+, `initiatingPackage` MUST NOT be `"com.android.shell"` and MUST be
     *   Play Store or a system/OEM package installer (`*packageinstaller*`).
     */
    fun evaluateCompatibility(
        sdkInt: Int,
        installingPackage: String?,
        initiatingPackage: String?
    ): AACompatibilityStatus {
        if (sdkInt >= Build.VERSION_CODES.R) {
            if (installingPackage == null && initiatingPackage == null) {
                return AACompatibilityStatus.PENDING
            }
            if (initiatingPackage == SHELL_PKG) {
                return AACompatibilityStatus.INCOMPATIBLE
            }
            if (installingPackage != VENDING_PKG) {
                return AACompatibilityStatus.INCOMPATIBLE
            }
            if (initiatingPackage == null) {
                return AACompatibilityStatus.PENDING
            }
            return if (isValidInitiatingPackage(initiatingPackage)) {
                AACompatibilityStatus.COMPATIBLE
            } else {
                AACompatibilityStatus.INCOMPATIBLE
            }
        }

        return when (installingPackage) {
            null -> AACompatibilityStatus.PENDING
            VENDING_PKG -> AACompatibilityStatus.COMPATIBLE
            else -> AACompatibilityStatus.INCOMPATIBLE
        }
    }

    fun isValidInitiatingPackage(initiatingPackage: String?): Boolean {
        if (initiatingPackage.isNullOrBlank()) return false
        if (initiatingPackage == SHELL_PKG) return false
        return initiatingPackage == VENDING_PKG ||
            initiatingPackage == GOOGLE_INSTALLER_PKG ||
            initiatingPackage == AOSP_INSTALLER_PKG ||
            initiatingPackage == SAMSUNG_INSTALLER_PKG ||
            initiatingPackage.contains("packageinstaller", ignoreCase = true)
    }

    fun isSamsungDevice(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty()
    ): Boolean =
        manufacturer.equals("samsung", ignoreCase = true) ||
            brand.equals("samsung", ignoreCase = true)

    /**
     * Converts Samsung's `SEM_PLATFORM_INT` (e.g. `160000` -> `"7.0"`, `150100` -> `"6.1"`)
     * into a human-readable One UI version string, falling back to Android API mapping
     * on Samsung hardware when the property is unavailable.
     */
    fun formatOneUiVersion(
        semPlatformInt: Int?,
        sdkInt: Int,
        isSamsung: Boolean
    ): String? {
        if (!isSamsung) return null
        if (semPlatformInt != null && semPlatformInt >= 100000) {
            val offset = semPlatformInt - 90000
            val major = offset / 10000
            val minor = (offset % 10000) / 100
            return "$major.$minor"
        }
        return when {
            sdkInt >= 36 -> "8.0+"
            sdkInt == 35 -> "7.0"
            sdkInt == 34 -> "6.x"
            sdkInt == 33 -> "5.x"
            sdkInt == 31 || sdkInt == 32 -> "4.x"
            sdkInt == 30 -> "3.x"
            else -> "2.x"
        }
    }

    fun buildClassicModeGuidance(
        status: AACompatibilityStatus,
        isSamsung: Boolean,
        initiatingPackage: String?
    ): List<String> {
        if (status == AACompatibilityStatus.COMPATIBLE) {
            return listOf(
                "Origem de instalação validada como Play Store ($VENDING_PKG). O ícone do OnyxDrive aparecerá normalmente no Android Auto do carro.",
                "Atenção ao atualizar: evite instalar updates diretamente pelo Gerenciador de Arquivos ou ADB, pois isso sobrescreve a origem e oculta o app no carro até reinstalar via KingInstaller."
            )
        }

        val steps = mutableListOf<String>()
        if (initiatingPackage == SHELL_PKG) {
            steps.add(
                "Instalação via ADB detectada ($SHELL_PKG). No Google DHU o app aparece normalmente, mas no MyLink 3 real o Android Auto exige origem $VENDING_PKG sem shell."
            )
        }
        if (isSamsung) {
            steps.add(
                "Samsung One UI: abra Configurações > Segurança e privacidade > Bloqueador automático e desative-o temporariamente para permitir instalação externa."
            )
        }
        steps.add(
            "Instale o KingInstaller no celular e selecione o Modo Clássico (Classic Mode) para gravar a origem como $VENDING_PKG."
        )
        steps.add(
            "Desinstale a cópia sideload atual do OnyxDrive, escolha o APK do OnyxDrive dentro do KingInstaller e conclua a instalação pelo instalador do sistema."
        )
        steps.add(
            "No Android Auto (Modo Desenvolvedor), ative \"Fontes desconhecidas\" e toque em \"Atualizar diagnóstico\" aqui para confirmar status Compatível."
        )
        return steps
    }

    fun inspect(
        context: Context,
        packageName: String = context.packageName
    ): InstallSourceReport {
        val pm = context.packageManager
        val sdkInt = Build.VERSION.SDK_INT

        var installing: String? = null
        var initiating: String? = null
        var originating: String? = null

        try {
            if (sdkInt >= Build.VERSION_CODES.R) {
                val info = pm.getInstallSourceInfo(packageName)
                installing = info.installingPackageName
                initiating = info.initiatingPackageName
                originating = info.originatingPackageName
            } else {
                @Suppress("DEPRECATION")
                installing = pm.getInstallerPackageName(packageName)
            }
        } catch (_: Exception) {
            // Keep null fields; evaluated as PENDING
        }

        val samsung = isSamsungDevice()
        val oneUi = formatOneUiVersion(readSemPlatformInt(), sdkInt, samsung)
        val status = evaluateCompatibility(sdkInt, installing, initiating)
        val gearheadInstalled = isPackageInstalled(pm, GEARHEAD_PKG)

        return InstallSourceReport(
            packageName = packageName,
            installingPackage = installing,
            initiatingPackage = initiating,
            originatingPackage = originating,
            status = status,
            isSamsung = samsung,
            oneUiVersion = oneUi,
            manufacturer = Build.MANUFACTURER.orEmpty().ifBlank { "Unknown" },
            model = Build.MODEL.orEmpty().ifBlank { "Device" },
            androidRelease = Build.VERSION.RELEASE.orEmpty().ifBlank { sdkInt.toString() },
            sdkInt = sdkInt,
            gearheadInstalled = gearheadInstalled,
            classicModeGuidance = buildClassicModeGuidance(status, samsung, initiating)
        )
    }

    fun isPackageInstalled(pm: PackageManager, packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun shareDiagnosticsReport(context: Context, report: InstallSourceReport) {
        val appVersion = try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }

        val text = report.buildDiagnosticText(appVersion = appVersion, includeLogcat = true)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "OnyxDrive Diagnostics (${report.model})")
            putExtra(Intent.EXTRA_TEXT, text.take(12_000))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = Intent.createChooser(shareIntent, "Compartilhar diagnóstico OnyxDrive").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(chooser) }
    }

    private fun readSemPlatformInt(): Int? {
        return try {
            val field = Build.VERSION::class.java.getDeclaredField("SEM_PLATFORM_INT")
            field.getInt(null).takeIf { it > 0 }
        } catch (_: Exception) {
            readProp("ro.build.version.oneui")?.toIntOrNull()
        }
    }

    private fun readProp(key: String): String? {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("getprop", key))
            val value = process.inputStream.bufferedReader().use { it.readText().trim() }
            process.waitFor()
            value.ifEmpty { null }
        } catch (_: Exception) {
            null
        }
    }

    private fun readOwnLogcat(): String {
        return try {
            val process = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "time", "-t", "200"))
            val out = process.inputStream.bufferedReader().use { it.readText().trim() }
            process.waitFor()
            out.ifBlank { "(logcat indisponível neste dispositivo)" }
        } catch (e: Exception) {
            "(erro ao ler logcat: ${e.message})"
        }
    }
}
