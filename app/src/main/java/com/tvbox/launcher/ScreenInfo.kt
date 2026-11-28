package com.tvbox.launcher

import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display

/** Tamanho real (em pixels, na rotação atual) do Display.DEFAULT_DISPLAY. */
object ScreenInfo {

    data class Real(val width: Int, val height: Int, val densityDpi: Int) {
        val isLandscape: Boolean get() = width >= height
    }

    @Suppress("DEPRECATION")
    fun real(context: Context): Real {
        val dm = context.getSystemService(DisplayManager::class.java)
        val display: Display = dm.getDisplay(Display.DEFAULT_DISPLAY)
        val size = Point()
        display.getRealSize(size)
        val metrics = DisplayMetrics()
        display.getRealMetrics(metrics)
        return Real(size.x.coerceAtLeast(1), size.y.coerceAtLeast(1), metrics.densityDpi)
    }
}
