package run.w10m.app

import android.os.Build
import org.junit.Assert.assertEquals
import org.junit.Test

class LauncherStyleTest {
    @Test
    fun clampsSurfaceAlphaWithinAllowedRange() {
        assertEquals(51, LauncherStyle.computeSurfaceAlpha(0))
        assertEquals(51, LauncherStyle.computeSurfaceAlpha(20))
        assertEquals(198, LauncherStyle.computeSurfaceAlpha(78))
        assertEquals(255, LauncherStyle.computeSurfaceAlpha(100))
        assertEquals(255, LauncherStyle.computeSurfaceAlpha(140))
    }

    @Test
    fun computesEffectiveBlurRadiusWithSafeFallback() {
        assertEquals(
            LauncherStyle.BLUR_RADIUS_PX,
            LauncherStyle.effectiveBlurRadius(blurEnabled = true, sdkInt = Build.VERSION_CODES.S, crossWindowBlurEnabled = true),
        )
        assertEquals(
            0,
            LauncherStyle.effectiveBlurRadius(blurEnabled = false, sdkInt = Build.VERSION_CODES.S, crossWindowBlurEnabled = true),
        )
        assertEquals(
            0,
            LauncherStyle.effectiveBlurRadius(blurEnabled = true, sdkInt = Build.VERSION_CODES.S, crossWindowBlurEnabled = false),
        )
        assertEquals(
            0,
            LauncherStyle.effectiveBlurRadius(blurEnabled = true, sdkInt = Build.VERSION_CODES.R, crossWindowBlurEnabled = true),
        )
    }

    @Test
    fun exposesExpectedTileLayoutValues() {
        assertEquals(
            listOf(LauncherStyle.TileLayout.COMPACT, LauncherStyle.TileLayout.STANDARD, LauncherStyle.TileLayout.WIDE),
            LauncherStyle.TileLayout.entries,
        )
    }
}
