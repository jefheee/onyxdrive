package com.onyxdrive.proxy

import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings as AndroidSettings
import android.view.Surface
import java.io.ByteArrayInputStream
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RotationLockDimmerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var fakeContext: Context
    private lateinit var rotationPlatform: FakeRotationPlatform
    private lateinit var dimmerPlatform: FakeDimmerPlatform

    private class FakeContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getPackageName(): String = "com.onyxdrive.app"
    }

    private class FakeRotationPlatform : RotationLock.Platform {
        var allowed: Boolean = true
        var lockLandscapePref: Boolean = true
        var liveDisplayRotation: Int? = Surface.ROTATION_0
        val systemInts = mutableMapOf(
            AndroidSettings.System.ACCELEROMETER_ROTATION to 1,
            RotationLock.USER_ROTATION to Surface.ROTATION_0
        )
        val writeLog = mutableListOf<Pair<String, Int>>()
        val backups = mutableMapOf<String, Int>()
        val scheduled = mutableListOf<Pair<Long, Runnable>>()

        override fun isAllowed(context: Context): Boolean = allowed

        override fun getSystemInt(context: Context, key: String, defaultValue: Int): Int =
            systemInts[key] ?: defaultValue

        override fun putSystemInt(context: Context, key: String, value: Int): Boolean {
            systemInts[key] = value
            writeLog.add(key to value)
            if (key == RotationLock.USER_ROTATION) {
                liveDisplayRotation = value
            }
            return true
        }

        override fun displayRotation(context: Context): Int? = liveDisplayRotation

        override fun hasBackup(context: Context, key: String): Boolean = backups.containsKey(key)

        override fun getBackupInt(context: Context, key: String, defaultValue: Int): Int =
            backups[key] ?: defaultValue

        override fun putBackupInts(context: Context, autoRotate: Int, userRotation: Int) {
            backups["autorotate_backup"] = autoRotate
            backups["user_rotation_backup"] = userRotation
        }

        override fun clearBackups(context: Context) {
            backups.clear()
        }

        override fun isLockLandscapePreferred(context: Context): Boolean = lockLandscapePref

        override fun setLockLandscapePreferred(context: Context, enabled: Boolean) {
            lockLandscapePref = enabled
        }

        override fun postDelayed(delayMs: Long, action: Runnable) {
            scheduled.add(delayMs to action)
        }

        override fun logWarn(message: String, cause: Throwable?) = Unit

        fun flushScheduled() {
            val pending = scheduled.toList()
            scheduled.clear()
            pending.forEach { it.second.run() }
        }
    }

    private class FakeDimmerPlatform : ScreenDimmer.Platform {
        var allowed: Boolean = true
        var projecting: Boolean = false
        var enabledCache: Boolean = false
        val systemInts = mutableMapOf(
            AndroidSettings.System.SCREEN_BRIGHTNESS to 200,
            AndroidSettings.System.SCREEN_BRIGHTNESS_MODE to
                AndroidSettings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        )
        val writeLog = mutableListOf<Pair<String, Int>>()
        var backupBrightness: Int? = null
        var backupMode: Int? = null
        val pendingTimers = mutableListOf<Pair<Long, Runnable>>()

        override fun isAllowed(context: Context): Boolean = allowed

        override fun getSystemInt(context: Context, key: String, defaultValue: Int): Int =
            systemInts[key] ?: defaultValue

        override fun putSystemInt(context: Context, key: String, value: Int): Boolean {
            systemInts[key] = value
            writeLog.add(key to value)
            return true
        }

        override fun hasBackup(context: Context): Boolean = backupBrightness != null

        override fun getBackupBrightness(context: Context): Int = backupBrightness ?: 128

        override fun getBackupMode(context: Context): Int =
            backupMode ?: AndroidSettings.System.SCREEN_BRIGHTNESS_MODE_MANUAL

        override fun saveBackup(context: Context, brightness: Int, mode: Int) {
            backupBrightness = brightness
            backupMode = mode
        }

        override fun clearBackup(context: Context) {
            backupBrightness = null
            backupMode = null
        }

        override fun isEnabledCached(context: Context): Boolean = enabledCache

        override fun setEnabledCached(context: Context, enabled: Boolean) {
            enabledCache = enabled
        }

        override fun isProjecting(context: Context): Boolean = projecting

        override fun postDelayed(delayMs: Long, action: Runnable) {
            pendingTimers.add(delayMs to action)
        }

        override fun removeCallbacks(action: Runnable) {
            pendingTimers.removeAll { it.second === action }
        }

        override fun logWarn(message: String, cause: Throwable?) = Unit

        fun firePendingTimers() {
            val snapshot = pendingTimers.toList()
            pendingTimers.clear()
            snapshot.forEach { it.second.run() }
        }
    }

    @Before
    fun setUp() {
        fakeContext = allocateWithoutConstructor(FakeContext::class.java)
        rotationPlatform = FakeRotationPlatform()
        dimmerPlatform = FakeDimmerPlatform()
        RotationLock.resetForTesting()
        RotationLock.platform = rotationPlatform
        ScreenDimmer.resetForTesting()
        ScreenDimmer.platform = dimmerPlatform
    }

    @After
    fun tearDown() {
        RotationLock.resetForTesting()
        ScreenDimmer.resetForTesting()
    }

    @Test
    fun rotationLockDeniesActionsWhenWriteSettingsNotAllowed() {
        rotationPlatform.allowed = false

        assertFalse(RotationLock.isAllowed(fakeContext))
        assertFalse(RotationLock.lockLandscape(fakeContext))
        assertFalse(RotationLock.togglePortraitLandscape(fakeContext))
        assertTrue(rotationPlatform.writeLog.isEmpty())
    }

    @Test
    fun rotationLockLocksLandscapeAndRestoresUserRotationBeforeAutoRotate() {
        rotationPlatform.systemInts[AndroidSettings.System.ACCELEROMETER_ROTATION] = 1
        rotationPlatform.systemInts[RotationLock.USER_ROTATION] = Surface.ROTATION_0
        rotationPlatform.liveDisplayRotation = Surface.ROTATION_0

        assertTrue(RotationLock.isAllowed(fakeContext))
        assertTrue(RotationLock.lockLandscape(fakeContext))

        assertEquals(0, rotationPlatform.systemInts[AndroidSettings.System.ACCELEROMETER_ROTATION])
        assertEquals(Surface.ROTATION_90, rotationPlatform.systemInts[RotationLock.USER_ROTATION])

        rotationPlatform.writeLog.clear()
        RotationLock.unlock(fakeContext)

        assertEquals(1, rotationPlatform.systemInts[AndroidSettings.System.ACCELEROMETER_ROTATION])
        assertEquals(Surface.ROTATION_0, rotationPlatform.systemInts[RotationLock.USER_ROTATION])
        // user_rotation must be written BEFORE re-enabling accelerometer_rotation
        assertEquals(
            listOf(
                RotationLock.USER_ROTATION to Surface.ROTATION_0,
                AndroidSettings.System.ACCELEROMETER_ROTATION to 1
            ),
            rotationPlatform.writeLog
        )
        assertTrue(rotationPlatform.backups.isEmpty())
    }

    @Test
    fun rotationToggleWithLockPrefHoldsLandscapeAndPortraitUntilUnlock() {
        rotationPlatform.lockLandscapePref = true
        rotationPlatform.liveDisplayRotation = Surface.ROTATION_0

        assertTrue(RotationLock.togglePortraitLandscape(fakeContext))
        assertEquals(Surface.ROTATION_90, rotationPlatform.systemInts[RotationLock.USER_ROTATION])
        assertEquals(0, rotationPlatform.systemInts[AndroidSettings.System.ACCELEROMETER_ROTATION])

        assertTrue(RotationLock.togglePortraitLandscape(fakeContext))
        assertEquals(Surface.ROTATION_0, rotationPlatform.systemInts[RotationLock.USER_ROTATION])
        assertEquals(0, rotationPlatform.systemInts[AndroidSettings.System.ACCELEROMETER_ROTATION])

        RotationLock.unlock(fakeContext)
        assertEquals(1, rotationPlatform.systemInts[AndroidSettings.System.ACCELEROMETER_ROTATION])
    }

    @Test
    fun rotationToggleWithoutLockPrefPerformsOneShotHoldThenRestoresAutoRotate() {
        rotationPlatform.lockLandscapePref = false
        rotationPlatform.systemInts[AndroidSettings.System.ACCELEROMETER_ROTATION] = 1
        rotationPlatform.liveDisplayRotation = Surface.ROTATION_0

        assertTrue(RotationLock.togglePortraitLandscape(fakeContext))
        assertEquals(Surface.ROTATION_90, rotationPlatform.systemInts[RotationLock.USER_ROTATION])
        assertEquals(0, rotationPlatform.systemInts[AndroidSettings.System.ACCELEROMETER_ROTATION])
        assertEquals(1, rotationPlatform.scheduled.size)
        assertEquals(700L, rotationPlatform.scheduled.first().first)

        rotationPlatform.flushScheduled()

        assertEquals(1, rotationPlatform.systemInts[AndroidSettings.System.ACCELEROMETER_ROTATION])
        assertEquals(Surface.ROTATION_0, rotationPlatform.systemInts[RotationLock.USER_ROTATION])
    }

    @Test
    fun rotationToggleWithoutLockPrefAndManualUserLeavesAutoRotateOff() {
        rotationPlatform.lockLandscapePref = false
        rotationPlatform.systemInts[AndroidSettings.System.ACCELEROMETER_ROTATION] = 0
        rotationPlatform.liveDisplayRotation = Surface.ROTATION_0

        assertTrue(RotationLock.togglePortraitLandscape(fakeContext))
        assertEquals(Surface.ROTATION_90, rotationPlatform.systemInts[RotationLock.USER_ROTATION])
        assertEquals(0, rotationPlatform.systemInts[AndroidSettings.System.ACCELEROMETER_ROTATION])
        assertTrue(rotationPlatform.scheduled.isEmpty())
        assertTrue(rotationPlatform.backups.isEmpty())
    }

    @Test
    fun screenDimmerAppliesLevel1OledDimAndRestoresBrightnessBeforeMode() {
        dimmerPlatform.systemInts[AndroidSettings.System.SCREEN_BRIGHTNESS] = 190
        dimmerPlatform.systemInts[AndroidSettings.System.SCREEN_BRIGHTNESS_MODE] =
            AndroidSettings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC

        assertTrue(ScreenDimmer.isAllowed(fakeContext))
        assertFalse(ScreenDimmer.isDimmed())

        assertTrue(ScreenDimmer.dim(fakeContext))
        assertTrue(ScreenDimmer.isDimmed())
        assertEquals(
            AndroidSettings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
            dimmerPlatform.systemInts[AndroidSettings.System.SCREEN_BRIGHTNESS_MODE]
        )
        assertEquals(
            ScreenDimmer.DIM_BRIGHTNESS,
            dimmerPlatform.systemInts[AndroidSettings.System.SCREEN_BRIGHTNESS]
        )
        assertEquals(190, dimmerPlatform.backupBrightness)
        assertEquals(
            AndroidSettings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC,
            dimmerPlatform.backupMode
        )

        dimmerPlatform.writeLog.clear()
        assertTrue(ScreenDimmer.restore(fakeContext))
        assertFalse(ScreenDimmer.isDimmed())
        assertEquals(190, dimmerPlatform.systemInts[AndroidSettings.System.SCREEN_BRIGHTNESS])
        assertEquals(
            AndroidSettings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC,
            dimmerPlatform.systemInts[AndroidSettings.System.SCREEN_BRIGHTNESS_MODE]
        )
        // Brightness value must be restored BEFORE auto-brightness mode
        assertEquals(
            listOf(
                AndroidSettings.System.SCREEN_BRIGHTNESS to 190,
                AndroidSettings.System.SCREEN_BRIGHTNESS_MODE to
                    AndroidSettings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            ),
            dimmerPlatform.writeLog
        )
        assertFalse(dimmerPlatform.hasBackup(fakeContext))
    }

    @Test
    fun screenDimmerToggleCyclesDimAndRestoreAndRespectsPermission() {
        assertTrue(ScreenDimmer.toggle(fakeContext))
        assertTrue(ScreenDimmer.isDimmed())
        assertEquals(1, dimmerPlatform.systemInts[AndroidSettings.System.SCREEN_BRIGHTNESS])

        assertFalse(ScreenDimmer.toggle(fakeContext))
        assertFalse(ScreenDimmer.isDimmed())
        assertEquals(200, dimmerPlatform.systemInts[AndroidSettings.System.SCREEN_BRIGHTNESS])

        dimmerPlatform.allowed = false
        assertFalse(ScreenDimmer.isAllowed(fakeContext))
        assertFalse(ScreenDimmer.toggle(fakeContext))
        assertFalse(ScreenDimmer.isDimmed())
    }

    @Test
    fun screenDimmerOnUserTouchWakesImmediatelyAndRedimsAfter10Seconds() {
        assertTrue(ScreenDimmer.dim(fakeContext))
        assertTrue(ScreenDimmer.isDimmed())

        ScreenDimmer.onUserTouch(fakeContext)

        assertFalse(ScreenDimmer.isDimmed())
        assertEquals(200, dimmerPlatform.systemInts[AndroidSettings.System.SCREEN_BRIGHTNESS])
        assertEquals(
            AndroidSettings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC,
            dimmerPlatform.systemInts[AndroidSettings.System.SCREEN_BRIGHTNESS_MODE]
        )
        assertTrue(dimmerPlatform.hasBackup(fakeContext))
        assertEquals(1, dimmerPlatform.pendingTimers.size)
        assertEquals(10_000L, dimmerPlatform.pendingTimers.first().first)

        // After 10s without another touch, screen re-dims to level 1 OLED
        dimmerPlatform.firePendingTimers()

        assertTrue(ScreenDimmer.isDimmed())
        assertEquals(1, dimmerPlatform.systemInts[AndroidSettings.System.SCREEN_BRIGHTNESS])
        assertEquals(
            AndroidSettings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
            dimmerPlatform.systemInts[AndroidSettings.System.SCREEN_BRIGHTNESS_MODE]
        )
    }

    @Test
    fun screenDimmerRestoreIfIdleRecoversAbandonedBackupWhenNotProjecting() {
        dimmerPlatform.projecting = false
        dimmerPlatform.saveBackup(
            fakeContext,
            brightness = 165,
            mode = AndroidSettings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        )
        dimmerPlatform.systemInts[AndroidSettings.System.SCREEN_BRIGHTNESS] = 1

        ScreenDimmer.restoreIfIdle(fakeContext)

        assertEquals(165, dimmerPlatform.systemInts[AndroidSettings.System.SCREEN_BRIGHTNESS])
        assertFalse(dimmerPlatform.hasBackup(fakeContext))
        assertFalse(ScreenDimmer.isDimmed())
    }

    @Test
    fun certAssetsExtractsAllFourPemFilesIdempotently() {
        val targetDir = File(tempFolder.root, "certs")
        var openCalls = 0

        val extractedDir = CertAssets.ensureExtracted(targetDir) { name ->
            openCalls++
            ByteArrayInputStream("-----BEGIN TEST $name-----\nDATA\n-----END TEST-----\n".toByteArray())
        }

        assertEquals(targetDir, extractedDir)
        assertEquals(4, openCalls)
        for (name in CertAssets.REQUIRED_FILES) {
            val f = File(extractedDir, name)
            assertTrue("Missing $name", f.isFile)
            assertTrue("Empty $name", f.length() > 0L)
        }

        // Second call must skip already extracted non-empty files
        CertAssets.ensureExtracted(targetDir) { name ->
            openCalls++
            ByteArrayInputStream("should-not-read-$name".toByteArray())
        }
        assertEquals(4, openCalls)
    }

    @Test
    fun accessibilityGestureCompanionMethodsFailSafelyWhenUnbound() {
        assertFalse(AaStarterAccessibilityService.isGestureInjectionReady())
        assertFalse(AaStarterAccessibilityService.injectTap(100f, 200f))
        assertFalse(AaStarterAccessibilityService.injectLongPress(100f, 200f))
        assertFalse(AaStarterAccessibilityService.injectSwipe(10f, 20f, 300f, 400f))
        assertFalse(AaStarterAccessibilityService.performGlobalBack())
        assertFalse(AaStarterAccessibilityService.performGlobalHome())
        assertFalse(AaStarterAccessibilityService.performGlobalRecents())
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> allocateWithoutConstructor(clazz: Class<T>): T {
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val field = unsafeClass.getDeclaredField("theUnsafe")
        field.isAccessible = true
        val unsafe = field.get(null)
        val allocate = unsafeClass.getMethod("allocateInstance", Class::class.java)
        return allocate.invoke(unsafe, clazz) as T
    }
}
