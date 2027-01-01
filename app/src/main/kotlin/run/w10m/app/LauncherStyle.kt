package run.w10m.app

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Window
import android.view.WindowManager

/**
 * Modular launcher appearance preferences using Android 12-16 window behind-blur
 * (`Window.setBackgroundBlurRadius` / `FLAG_BLUR_BEHIND`) with a safe translucent fallback
 * when cross-window blur is disabled (for example in battery saver) or unavailable.
 */
class LauncherStyle(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    enum class TileLayout { COMPACT, STANDARD, WIDE }

    var blurEnabled: Boolean
        get() = prefs.getBoolean(KEY_BLUR, true)
        set(v) = prefs.edit().putBoolean(KEY_BLUR, v).apply()

    /** 20..100 opacity percentage for translucent launcher surfaces. */
    var surfaceAlphaPercent: Int
        get() = prefs.getInt(KEY_ALPHA, DEFAULT_ALPHA_PERCENT).coerceIn(MIN_ALPHA_PERCENT, MAX_ALPHA_PERCENT)
        set(v) = prefs.edit().putInt(KEY_ALPHA, v.coerceIn(MIN_ALPHA_PERCENT, MAX_ALPHA_PERCENT)).apply()

    var tileLayout: TileLayout
        get() = runCatching { TileLayout.valueOf(prefs.getString(KEY_LAYOUT, TileLayout.STANDARD.name)!!) }
            .getOrDefault(TileLayout.STANDARD)
        set(v) = prefs.edit().putString(KEY_LAYOUT, v.name).apply()

    fun applyWindowBackdrop(window: Window, windowManager: WindowManager, baseColor: Int = Color.BLACK) {
        val alpha = computeSurfaceAlpha(surfaceAlphaPercent)
        val color = Color.argb(alpha, Color.red(baseColor), Color.green(baseColor), Color.blue(baseColor))
        window.setBackgroundDrawable(ColorDrawable(color))

        val crossWindowBlur = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { windowManager.isCrossWindowBlurEnabled }.getOrDefault(false)
        } else {
            false
        }
        val radius = effectiveBlurRadius(blurEnabled, Build.VERSION.SDK_INT, crossWindowBlur)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                window.setBackgroundBlurRadius(radius)
                val attrs = window.attributes
                attrs.blurBehindRadius = radius
                if (radius > 0) {
                    attrs.flags = attrs.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                } else {
                    attrs.flags = attrs.flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
                }
                window.attributes = attrs
            }
        }
    }

    companion object {
        private const val PREFS = "launcher_style"
        private const val KEY_BLUR = "blur_enabled"
        private const val KEY_ALPHA = "surface_alpha_percent"
        private const val KEY_LAYOUT = "tile_layout"
        const val MIN_ALPHA_PERCENT = 20
        const val MAX_ALPHA_PERCENT = 100
        const val DEFAULT_ALPHA_PERCENT = 78
        const val BLUR_RADIUS_PX = 32

        internal fun computeSurfaceAlpha(percent: Int): Int {
            val clamped = percent.coerceIn(MIN_ALPHA_PERCENT, MAX_ALPHA_PERCENT)
            return ((clamped / 100f) * 255).toInt().coerceIn(0, 255)
        }

        internal fun effectiveBlurRadius(
            blurEnabled: Boolean,
            sdkInt: Int,
            crossWindowBlurEnabled: Boolean,
        ): Int = if (blurEnabled && sdkInt >= Build.VERSION_CODES.S && crossWindowBlurEnabled) BLUR_RADIUS_PX else 0
    }
}
