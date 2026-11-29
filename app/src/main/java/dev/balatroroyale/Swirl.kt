// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.View

/**
 * A colour theme for the launcher and the second-screen panel: a dark
 * background in two tones for the swirl, plus a darker edge colour.
 */
data class Theme(val name: String, val a: Int, val b: Int, val edge: Int, val swirl: Boolean = true)

object Themes {
    val ALL = listOf(
        Theme("Midnight", 0xFF2A1838.toInt(), 0xFF10203A.toInt(), 0xFF0A0F1C.toInt()),
        Theme("Felt", 0xFF2C6A4E.toInt(), 0xFF153C2C.toInt(), 0xFF0A1F17.toInt()),
        Theme("Red deck", 0xFF8A2630.toInt(), 0xFF243C78.toInt(), 0xFF140A14.toInt()),
        Theme("Blue deck", 0xFF1F5596.toInt(), 0xFF0E2547.toInt(), 0xFF07111F.toInt()),
        Theme("Purple", 0xFF5A2E86.toInt(), 0xFF1E1440.toInt(), 0xFF0C0818.toInt()),
        Theme("OLED black", Color.BLACK, Color.BLACK, Color.BLACK, swirl = false),
    )
    const val OLED = 5
    fun get(i: Int) = ALL[i.coerceIn(ALL.indices)]

    /** The start-screen style for each theme, in [ALL]'s order (res/values-v31/royale_styles.xml). */
    private val SPLASH by lazy {
        listOf(
            org.love2d.android.executable.R.style.Royale_Splash_Midnight,
            org.love2d.android.executable.R.style.Royale_Splash_Felt,
            org.love2d.android.executable.R.style.Royale_Splash_RedDeck,
            org.love2d.android.executable.R.style.Royale_Splash_BlueDeck,
            org.love2d.android.executable.R.style.Royale_Splash_Purple,
            org.love2d.android.executable.R.style.Royale_Splash_Oled,
        )
    }

    /** Android 13+: starts the app next time on [theme]'s colour instead of the default. */
    fun applyToSplash(activity: android.app.Activity, theme: Int) {
        if (Build.VERSION.SDK_INT < 33) return
        val id = SPLASH[theme.coerceIn(SPLASH.indices)]
        if (id != 0) runCatching { activity.splashScreen.setSplashScreenTheme(id) }
    }
}

/**
 * Our own slowly turning swirl behind the launcher and the panel (written
 * for this app; nothing from the game's shader). Android 13+ draws it on the
 * GPU with an AGSL shader; older versions, still frames and OLED black get a
 * plain gradient. [fps] caps redraws: the launcher animates smoothly, the
 * panel ticks over slowly to spare the battery, and [paused] stops it (the
 * panel pauses while dimmed).
 */
class SwirlView(context: Context, theme: Theme, private val fps: Int, animate: Boolean) : View(context) {
    var theme = theme
        set(v) { field = v; applyTheme(); invalidate() }
    var animate = animate
        set(v) { field = v; invalidate() }
    var paused = false
        set(v) { field = v; invalidate() }

    private val paint = Paint()
    private val shader: RuntimeShader? =
        if (Build.VERSION.SDK_INT >= 33) runCatching { RuntimeShader(AGSL) }.getOrNull() else null
    // Starts at a random point so the launcher and panel don't look stamped.
    private val t0 = SystemClock.uptimeMillis() - (Math.random() * 600_000).toLong()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = false
        isFocusable = false
    }

    private fun applyTheme() {
        if (shader != null && theme.swirl) {
            shader.setColorUniform("ca", theme.a)
            shader.setColorUniform("cb", theme.b)
            shader.setColorUniform("ce", theme.edge)
            paint.shader = shader
        } else {
            paint.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(theme.a, theme.b, theme.edge), null, Shader.TileMode.CLAMP)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        shader?.setFloatUniform("size", w.toFloat(), h.toFloat())
        applyTheme()
    }

    override fun onDraw(canvas: Canvas) {
        val running = animate && !paused && theme.swirl && shader != null
        shader?.setFloatUniform("time", ((SystemClock.uptimeMillis() - t0) / 1000.0 % 3600.0).toFloat())
        canvas.drawPaint(paint)
        if (running && isShown) postInvalidateDelayed(1000L / fps)
    }

    private companion object {
        val AGSL = """
            uniform float2 size;
            uniform float time;
            layout(color) uniform half4 ca;
            layout(color) uniform half4 cb;
            layout(color) uniform half4 ce;

            half4 main(float2 p) {
                float2 uv = (p - 0.5 * size) / min(size.x, size.y);
                float r = length(uv);
                float ang = atan(uv.y, uv.x);
                // A spiral that winds tighter outward and turns slowly, bent
                // by two soft waves so its arms never repeat exactly.
                float spiral = ang * 2.0 + r * 5.0 - time * 0.18;
                float bend = sin(r * 7.0 - time * 0.35) * 0.9 + sin(uv.x * 3.0 + uv.y * 2.0 + time * 0.12) * 0.6;
                float m = mix(0.5, 0.5 + 0.5 * sin(spiral + bend), smoothstep(0.0, 0.3, r));
                float soft = 0.5 + 0.5 * sin(uv.y * 4.0 - uv.x * 2.5 - time * 0.2);
                half3 col = mix(cb.rgb, ca.rgb, smoothstep(0.2, 0.8, m * 0.75 + soft * 0.25));
                col = mix(col, ce.rgb, smoothstep(0.35, 1.05, r));
                return half4(col, 1.0);
            }
        """.trimIndent()
    }
}
