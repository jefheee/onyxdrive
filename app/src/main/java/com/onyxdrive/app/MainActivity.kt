package com.onyxdrive.app

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.onyxdrive.companion.CompanionScreen
import com.onyxdrive.companion.OnixOemColors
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
            val isDark = isSystemInDarkTheme()
            SideEffect {
                val statusStyle = if (isDark) {
                    SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                } else {
                    SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                }
                val navStyle = if (isDark) {
                    SystemBarStyle.dark(AndroidColor.parseColor("#101318"))
                } else {
                    SystemBarStyle.light(
                        AndroidColor.parseColor("#FFFFFF"),
                        AndroidColor.parseColor("#101318")
                    )
                }
                enableEdgeToEdge(
                    statusBarStyle = statusStyle,
                    navigationBarStyle = navStyle
                )
            }

            OnyxCompanionTheme(darkTheme = isDark) {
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
    primary = OnixOemColors.DarkAccent,
    onPrimary = Color.White,
    primaryContainer = OnixOemColors.DarkAccentContainer,
    onPrimaryContainer = Color(0xFFD6ECFF),
    secondary = OnixOemColors.ChevyGold,
    onSecondary = Color(0xFF1A1404),
    secondaryContainer = Color(0xFF2B230E),
    onSecondaryContainer = Color(0xFFF7E2A4),
    background = OnixOemColors.DarkBackground,
    onBackground = OnixOemColors.DarkTextPrimary,
    surface = OnixOemColors.DarkSurface,
    onSurface = OnixOemColors.DarkTextPrimary,
    surfaceVariant = OnixOemColors.DarkSurfaceElevated,
    onSurfaceVariant = OnixOemColors.DarkTextSecondary,
    surfaceContainerLowest = OnixOemColors.DarkBackground,
    surfaceContainerLow = OnixOemColors.DarkSurface,
    surfaceContainer = OnixOemColors.DarkSurface,
    surfaceContainerHigh = OnixOemColors.DarkSurfaceElevated,
    surfaceContainerHighest = OnixOemColors.DarkSurfaceHighest,
    outline = OnixOemColors.DarkBorder,
    outlineVariant = OnixOemColors.DarkBorder,
    error = OnixOemColors.StatusDangerDark
)

private val OnyxLightColors = lightColorScheme(
    primary = OnixOemColors.LightAccent,
    onPrimary = Color.White,
    primaryContainer = OnixOemColors.LightAccentContainer,
    onPrimaryContainer = Color(0xFF072D47),
    secondary = OnixOemColors.ChevyGoldDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF9EFC9),
    onSecondaryContainer = Color(0xFF3A2C03),
    background = OnixOemColors.LightBackground,
    onBackground = OnixOemColors.LightTextPrimary,
    surface = OnixOemColors.LightSurface,
    onSurface = OnixOemColors.LightTextPrimary,
    surfaceVariant = OnixOemColors.LightSurfaceElevated,
    onSurfaceVariant = OnixOemColors.LightTextSecondary,
    surfaceContainerLowest = OnixOemColors.LightSurface,
    surfaceContainerLow = OnixOemColors.LightSurfaceElevated,
    surfaceContainer = OnixOemColors.LightSurface,
    surfaceContainerHigh = OnixOemColors.LightSurfaceElevated,
    surfaceContainerHighest = OnixOemColors.LightSurfaceHighest,
    outline = OnixOemColors.LightBorder,
    outlineVariant = OnixOemColors.LightBorder,
    error = OnixOemColors.StatusDangerLight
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
