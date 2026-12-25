package com.onyxdrive.companion

import android.Manifest
import android.os.Build
import com.onyxdrive.companion.InstallerDiagnostics.AACompatibilityStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallerDiagnosticsTest {

    @Test
    fun `api 30+ play store install is compatible`() {
        val status = InstallerDiagnostics.evaluateCompatibility(
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            installingPackage = InstallerDiagnostics.VENDING_PKG,
            initiatingPackage = InstallerDiagnostics.VENDING_PKG
        )
        assertEquals(AACompatibilityStatus.COMPATIBLE, status)
    }

    @Test
    fun `api 30+ kinginstaller classic mode via google package installer is compatible`() {
        val status = InstallerDiagnostics.evaluateCompatibility(
            sdkInt = 35,
            installingPackage = InstallerDiagnostics.VENDING_PKG,
            initiatingPackage = InstallerDiagnostics.GOOGLE_INSTALLER_PKG
        )
        assertEquals(AACompatibilityStatus.COMPATIBLE, status)
    }

    @Test
    fun `api 30+ kinginstaller classic mode via samsung package installer is compatible`() {
        val status = InstallerDiagnostics.evaluateCompatibility(
            sdkInt = 35,
            installingPackage = InstallerDiagnostics.VENDING_PKG,
            initiatingPackage = InstallerDiagnostics.SAMSUNG_INSTALLER_PKG
        )
        assertEquals(AACompatibilityStatus.COMPATIBLE, status)
    }

    @Test
    fun `api 30+ adb install with vending flag still fails due to shell initiator`() {
        val status = InstallerDiagnostics.evaluateCompatibility(
            sdkInt = 35,
            installingPackage = InstallerDiagnostics.VENDING_PKG,
            initiatingPackage = InstallerDiagnostics.SHELL_PKG
        )
        assertEquals(AACompatibilityStatus.INCOMPATIBLE, status)
    }

    @Test
    fun `api 30+ raw adb install without installer is incompatible`() {
        val status = InstallerDiagnostics.evaluateCompatibility(
            sdkInt = 35,
            installingPackage = null,
            initiatingPackage = InstallerDiagnostics.SHELL_PKG
        )
        assertEquals(AACompatibilityStatus.INCOMPATIBLE, status)
    }

    @Test
    fun `api 30+ file manager sideload is incompatible`() {
        val status = InstallerDiagnostics.evaluateCompatibility(
            sdkInt = 35,
            installingPackage = "com.sec.android.app.myfiles",
            initiatingPackage = "com.sec.android.app.myfiles"
        )
        assertEquals(AACompatibilityStatus.INCOMPATIBLE, status)
    }

    @Test
    fun `api 30+ unknown install source returns pending`() {
        val status = InstallerDiagnostics.evaluateCompatibility(
            sdkInt = 35,
            installingPackage = null,
            initiatingPackage = null
        )
        assertEquals(AACompatibilityStatus.PENDING, status)
    }

    @Test
    fun `api 29 legacy vending installer is compatible`() {
        val status = InstallerDiagnostics.evaluateCompatibility(
            sdkInt = 29,
            installingPackage = InstallerDiagnostics.VENDING_PKG,
            initiatingPackage = null
        )
        assertEquals(AACompatibilityStatus.COMPATIBLE, status)
    }

    @Test
    fun `api 29 legacy sideload is incompatible`() {
        val status = InstallerDiagnostics.evaluateCompatibility(
            sdkInt = 29,
            installingPackage = InstallerDiagnostics.SAMSUNG_INSTALLER_PKG,
            initiatingPackage = null
        )
        assertEquals(AACompatibilityStatus.INCOMPATIBLE, status)
    }

    @Test
    fun `api 29 legacy null installer is pending`() {
        val status = InstallerDiagnostics.evaluateCompatibility(
            sdkInt = 29,
            installingPackage = null,
            initiatingPackage = null
        )
        assertEquals(AACompatibilityStatus.PENDING, status)
    }

    @Test
    fun `samsung detection handles manufacturer and brand case-insensitively`() {
        assertTrue(InstallerDiagnostics.isSamsungDevice(manufacturer = "samsung", brand = "samsung"))
        assertTrue(InstallerDiagnostics.isSamsungDevice(manufacturer = "SAMSUNG", brand = "Galaxy"))
        assertTrue(InstallerDiagnostics.isSamsungDevice(manufacturer = "Other", brand = "Samsung"))
        assertFalse(InstallerDiagnostics.isSamsungDevice(manufacturer = "Google", brand = "google"))
        assertFalse(InstallerDiagnostics.isSamsungDevice(manufacturer = "Xiaomi", brand = "Redmi"))
    }

    @Test
    fun `one ui version decodes sem platform int and falls back cleanly`() {
        assertEquals("7.0", InstallerDiagnostics.formatOneUiVersion(160000, sdkInt = 35, isSamsung = true))
        assertEquals("6.1", InstallerDiagnostics.formatOneUiVersion(150100, sdkInt = 34, isSamsung = true))
        assertEquals("7.0", InstallerDiagnostics.formatOneUiVersion(null, sdkInt = 35, isSamsung = true))
        assertEquals("8.0+", InstallerDiagnostics.formatOneUiVersion(null, sdkInt = 36, isSamsung = true))
        assertNull(InstallerDiagnostics.formatOneUiVersion(160000, sdkInt = 35, isSamsung = false))
    }

    @Test
    fun `classic mode guidance includes samsung auto blocker and kinginstaller steps when incompatible`() {
        val steps = InstallerDiagnostics.buildClassicModeGuidance(
            status = AACompatibilityStatus.INCOMPATIBLE,
            isSamsung = true,
            initiatingPackage = InstallerDiagnostics.SHELL_PKG
        )
        assertTrue(steps.any { it.contains("Bloqueador automático", ignoreCase = true) })
        assertTrue(steps.any { it.contains("KingInstaller", ignoreCase = true) })
        assertTrue(steps.any { it.contains("Modo Clássico", ignoreCase = true) })
        assertTrue(steps.any { it.contains(InstallerDiagnostics.SHELL_PKG) })
    }

    @Test
    fun `classic mode guidance warns about sideload updates when already compatible`() {
        val steps = InstallerDiagnostics.buildClassicModeGuidance(
            status = AACompatibilityStatus.COMPATIBLE,
            isSamsung = true,
            initiatingPackage = InstallerDiagnostics.VENDING_PKG
        )
        assertEquals(2, steps.size)
        assertTrue(steps.first().contains(InstallerDiagnostics.VENDING_PKG))
    }

    @Test
    fun `setup checklist bluetooth matching is case-insensitive and supports partial names`() {
        val bonded = listOf("Galaxy Buds2 Pro", "myChevrolet", "JBL Flip 6")
        assertTrue(SetupChecklist.isDeviceNameMatched(bonded, "myChevrolet"))
        assertTrue(SetupChecklist.isDeviceNameMatched(bonded, "MYCHEVROLET"))
        assertTrue(SetupChecklist.isDeviceNameMatched(bonded, "chevrolet"))
        assertFalse(SetupChecklist.isDeviceNameMatched(bonded, "VW Media"))
        assertFalse(SetupChecklist.isDeviceNameMatched(bonded, "   "))
    }

    @Test
    fun `runtime permissions adapt cleanly to android sdk level`() {
        val api35 = SetupChecklist.requiredRuntimePermissions(sdkInt = 35)
        assertTrue(Manifest.permission.BLUETOOTH_CONNECT in api35)
        assertTrue(Manifest.permission.BLUETOOTH_SCAN in api35)
        assertTrue(Manifest.permission.POST_NOTIFICATIONS in api35)
        assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in api35)
        assertTrue(Manifest.permission.RECORD_AUDIO in api35)

        val api29 = SetupChecklist.requiredRuntimePermissions(sdkInt = 29)
        assertFalse(Manifest.permission.BLUETOOTH_CONNECT in api29)
        assertFalse(Manifest.permission.POST_NOTIFICATIONS in api29)
        assertTrue(Manifest.permission.ACCESS_FINE_LOCATION in api29)
        assertTrue(Manifest.permission.RECORD_AUDIO in api29)
    }
}
