package com.soraguard.app.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader

/**
 * Renders the crisp Swiss precision capsule gauge for the 4×1 SoraGuard Widget showing
 * today's live filtered ratio (Sora-Cyan → Coral-Rose gradient over frosted slate track
 * with subtle 25% / 50% / 75% horology ticks).
 */
object WidgetChartRenderer {

    fun renderSlimRatioBar(
        ratioPercent: Int,
        isPausedOrStopped: Boolean = false
    ): Bitmap {
        val w = 320
        val h = 14
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val radius = h / 2f

        // Frosted hairline track
        val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(54, 148, 163, 184)
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(0f, 1f, w.toFloat(), h - 1f, radius, radius, trackPaint)

        // Subtle 25% / 50% / 75% Swiss precision micro-ticks inside track
        val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(64, 14, 18, 27)
            strokeWidth = 2f
        }
        for (q in 1..3) {
            val tx = w * (q / 4f)
            canvas.drawLine(tx, 1f, tx, h - 1f, tickPaint)
        }

        val clamped = ratioPercent.coerceIn(0, 100)
        if (clamped > 0) {
            val fillW = (w * (clamped / 100f)).coerceIn(h.toFloat(), w.toFloat())
            val startCol = if (isPausedOrStopped) Color.parseColor("#8C97AD") else Color.parseColor("#38BDF8")
            val endCol = if (isPausedOrStopped) Color.parseColor("#94A3B8") else Color.parseColor("#F46476")
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                shader = LinearGradient(0f, 0f, fillW, 0f, startCol, endCol, Shader.TileMode.CLAMP)
            }
            canvas.drawRoundRect(0f, 1f, fillW, h - 1f, radius, radius, fillPaint)
        }
        return bmp
    }
}
