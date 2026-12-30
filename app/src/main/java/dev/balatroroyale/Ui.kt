// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 Kyle J Gold and the Balatro Royale contributors

package dev.balatroroyale

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The launcher's look, built in code (one screen at a time, no XML). Colours
 * follow the icon (backgrounds come from the chosen [Theme]), warm gold for the main action,
 * Balatro red and blue as accents. Every control is focusable and shows a
 * gold outline when focused, so a controller always knows where it is.
 */
object Ui {
    const val SURFACE = 0x59000000
    const val SURFACE_LINE = 0x1FFFFFFF
    const val BUTTON = 0xFF2A3350.toInt()
    const val BUTTON_PRESSED = 0xFF36416A.toInt()
    const val GOLD = 0xFFFFD45A.toInt()
    const val GOLD_DEEP = 0xFFE89A10.toInt()
    const val ON_GOLD = 0xFF3A2300.toInt()
    const val RED = 0xFFFF6B6B.toInt()
    const val BLUE = 0xFF5AA9FF.toInt()
    const val GREEN = 0xFF5EDC8C.toInt()
    const val TEXT = Color.WHITE
    const val TEXT_DIM = 0xFFB4B8C8.toInt()
    const val TEXT_FAINT = 0xFF7E8396.toInt()

    fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    fun Context.dpf(v: Float) = v * resources.displayMetrics.density

    private fun Context.rounded(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0) =
        GradientDrawable().apply {
            cornerRadius = dpf(radius)
            setColor(color)
            if (stroke > 0) setStroke(dp(stroke), strokeColor)
        }

    private fun Context.roundedGradient(colors: IntArray, radius: Float, stroke: Int = 0, strokeColor: Int = 0) =
        GradientDrawable().apply {
            orientation = GradientDrawable.Orientation.TOP_BOTTOM
            setColors(colors)
            shape = GradientDrawable.RECTANGLE
            cornerRadii = FloatArray(8) { dpf(radius) }
            if (stroke > 0) setStroke(dp(stroke), strokeColor)
        }

    /** Normal / focused (gold ring) / pressed, with a ripple for touch. */
    private fun Context.buttonBackground(normal: () -> Drawable, focused: () -> Drawable, radius: Float): Drawable {
        val states = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused())
            addState(intArrayOf(), normal())
        }
        val mask = rounded(Color.WHITE, radius)
        return RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), states, mask)
    }

    fun Context.surface(): Drawable = rounded(SURFACE, 18f, 1, SURFACE_LINE)

    fun Context.primaryButton(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = t(text)
        setTextColor(ON_GOLD)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        gravity = Gravity.CENTER
        letterSpacing = 0.04f
        background = buttonBackground(
            { roundedGradient(intArrayOf(GOLD, GOLD_DEEP), 16f) },
            { roundedGradient(intArrayOf(0xFFFFE48A.toInt(), GOLD), 16f, 3, Color.WHITE) },
            16f,
        )
        isFocusable = true
        isClickable = true
        setPadding(dp(24), dp(14), dp(24), dp(14))
        setOnClickListener { onClick() }
    }

    /**
     * A text field. Keyboard learning and suggestions are off, so nothing typed
     * here is remembered by the keyboard; password managers can still fill it.
     */
    fun Context.field(hint: String, password: Boolean = false, numeric: Boolean = false) =
        android.widget.EditText(this).apply {
            this.hint = t(hint)
            setTextColor(TEXT)
            setHintTextColor(TEXT_FAINT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            isSingleLine = true
            background = buttonBackground(
                { rounded(BUTTON, 12f) },
                { rounded(BUTTON_PRESSED, 12f, 3, GOLD) },
                12f,
            )
            setPadding(dp(16), dp(12), dp(16), dp(12))
            val cls = android.text.InputType.TYPE_CLASS_TEXT
            inputType = when {
                password -> cls or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                numeric -> cls or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
                    android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                else -> cls or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
                android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setAutofillHints(when {
                password -> View.AUTOFILL_HINT_PASSWORD
                numeric -> "smsOTPCode"
                else -> View.AUTOFILL_HINT_USERNAME
            })
        }

    fun Context.secondaryButton(text: String, color: Int = TEXT, onClick: () -> Unit) = TextView(this).apply {
        this.text = t(text)
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        gravity = Gravity.CENTER
        background = buttonBackground(
            { rounded(BUTTON, 12f) },
            { rounded(BUTTON_PRESSED, 12f, 3, GOLD) },
            12f,
        )
        isFocusable = true
        isClickable = true
        setPadding(dp(18), dp(12), dp(18), dp(12))
        setOnClickListener { onClick() }
    }

    /**
     * A tappable row in a section: title, optional detail line, and a value on
     * the right ("On", "Off", a chevron...). Returns the row and its value view.
     */
    fun Context.row(
        title: String,
        detail: String? = null,
        value: String? = "›",
        titleColor: Int = TEXT,
        onClick: (() -> Unit)?,
    ): Pair<LinearLayout, TextView> {
        val valueView = TextView(this).apply {
            text = value?.let { t(it) } ?: ""
            setTextColor(TEXT_DIM)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding(dp(12), 0, 0, 0)
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                text = t(title)
                setTextColor(titleColor)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            })
            if (detail != null) addView(TextView(context).apply {
                text = t(detail)
                setTextColor(TEXT_FAINT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(valueView)
            if (onClick != null) {
                background = buttonBackground(
                    { rounded(Color.TRANSPARENT, 12f) },
                    { rounded(0x14FFFFFF, 12f, 2, GOLD) },
                    12f,
                )
                isFocusable = true
                isClickable = true
                setOnClickListener { onClick() }
            }
        }
        return row to valueView
    }

    /** A titled card holding rows. */
    fun Context.section(title: String, accent: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = surface()
        setPadding(dp(8), dp(12), dp(8), dp(8))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(14), dp(6))
            addView(View(context).apply { background = rounded(accent, 3f) }, LinearLayout.LayoutParams(dp(4), dp(16)))
            addView(TextView(context).apply {
                text = t(title).uppercase()
                setTextColor(TEXT_DIM)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                letterSpacing = 0.12f
                setPadding(dp(10), 0, 0, 0)
            })
        })
    }

    fun Context.text(t: String, sp: Float, color: Int = TEXT, bold: Boolean = false, center: Boolean = true) =
        TextView(this).apply {
            text = Strings.t(t)
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            if (center) gravity = Gravity.CENTER
        }

    fun onOff(on: Boolean) = t(if (on) "On" else "Off")
}
