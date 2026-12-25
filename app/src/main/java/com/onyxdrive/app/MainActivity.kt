package com.onyxdrive.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.onyxdrive.companion.CompanionScreen
import com.onyxdrive.companion.SetupChecklist

class MainActivity : ComponentActivity() {

    private var permissionRefreshTick by mutableIntStateOf(0)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionRefreshTick++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            OnyxCompanionTheme {
                CompanionScreen(
                    refreshSignal = permissionRefreshTick,
                    onRequestPermissions = { permissions ->
                        val missing = permissions.ifEmpty {
                            SetupChecklist.missingRuntimePermissions(this)
                        }
                        if (missing.isNotEmpty()) {
                            permissionLauncher.launch(missing.toTypedArray())
                        }
                    }
                )
            }
        }
    }
}

private val OnyxDarkColors = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF041A27),
    primaryContainer = Color(0xFF0C364D),
    onPrimaryContainer = Color(0xFFC9EEFF),
    secondary = Color(0xFF818CF8),
    onSecondary = Color(0xFF0F1336),
    secondaryContainer = Color(0xFF1F2747),
    onSecondaryContainer = Color(0xFFDDE2FF),
    background = Color(0xFF0B0E14),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF0E121A),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF1A2130),
    onSurfaceVariant = Color(0xFF9AA7BD),
    surfaceContainerLowest = Color(0xFF0A0D13),
    surfaceContainerLow = Color(0xFF121722),
    surfaceContainer = Color(0xFF161C29),
    surfaceContainerHigh = Color(0xFF1D2434),
    surfaceContainerHighest = Color(0xFF242D40),
    outline = Color(0xFF334155),
    outlineVariant = Color(0xFF243043)
)

private val OnyxLightColors = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F2FE),
    onPrimaryContainer = Color(0xFF082F49),
    secondary = Color(0xFF4F46E5),
    onSecondary = Color.White,
    background = Color(0xFFF8FAFC),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF475569)
)

@Composable
private fun OnyxCompanionTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) OnyxDarkColors else OnyxLightColors,
        content = content
    )
}
