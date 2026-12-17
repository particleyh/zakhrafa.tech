package com.zakhrafa.keyboard

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/** Toolbar buttons, suggestion chips and sheet rows. Keys are drawn by [KeyboardView]. */
internal class KeyRenderer(private val svc: ZakhrafaKeyboardService) {

    fun controlButton(
        label: String,
        widthDp: Int? = null,
        weight: Float = 0f,
        onClick: () -> Unit
    ): TextView {
        return TextView(svc).apply {
            text = label
            textSize = if (label == "⚙" || label == "🖼" || label == "📋" || label == "😊") 18f else 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setSingleLine(true)
            ellipsize = android.text.TextUtils.TruncateAt.END
            minWidth = 0
            includeFontPadding = false
            isClickable = true
            isFocusable = true
            contentDescription = when (label) {
                "⚙" -> "إعدادات الكيبورد"
                "🖼" -> "تغيير خلفية الكيبورد"
                "📋" -> "الحافظة"
                else -> label
            }
            setTextColor(svc.currentTheme.toolbarTextColor)
            // Flat toolbar buttons: no outline at rest, a soft fill when pressed.
            background = StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    rounded(svc.currentTheme.specialKeyBackground, svc.dp(19).toFloat(), svc.currentTheme.specialKeyBackground)
                )
                addState(
                    intArrayOf(),
                    rounded(android.graphics.Color.TRANSPARENT, svc.dp(19).toFloat(), android.graphics.Color.TRANSPARENT)
                )
            }
            setPadding(svc.dp(10), 0, svc.dp(10), 0)
            layoutParams = if (widthDp != null) {
                LinearLayout.LayoutParams(svc.dp(widthDp), svc.dp(38))
            } else {
                LinearLayout.LayoutParams(0, svc.dp(38), weight)
            }.apply { setMargins(svc.dp(2), 0, svc.dp(2), 0) }
            setOnClickListener {
                svc.tapFeedback(this)
                onClick()
            }
        }
    }

    fun suggestionChip(
        label: String,
        primary: Boolean = false,
        passive: Boolean = false,
        onClick: () -> Unit = {}
    ): TextView {
        return TextView(svc).apply {
            text = label
            textSize = if (primary) 16f else 15f
            typeface = if (primary) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setSingleLine(true)
            isClickable = !passive
            isFocusable = !passive
            val theme = svc.currentTheme
            setTextColor(if (primary) theme.primaryColor else theme.keyTextColor)
            val rest = if (primary) KeyboardView.withAlpha(theme.primaryColor, 0x2E) else android.graphics.Color.TRANSPARENT
            background = StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    rounded(theme.specialKeyBackground, svc.dp(19).toFloat(), theme.specialKeyBackground)
                )
                addState(intArrayOf(), rounded(rest, svc.dp(19).toFloat(), rest))
            }
            setPadding(svc.dp(14), svc.dp(2), svc.dp(14), svc.dp(2))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                svc.dp(38)
            ).apply { setMargins(svc.dp(3), 0, svc.dp(3), 0) }
            if (!passive) {
                setOnClickListener {
                    svc.tapFeedback(this)
                    onClick()
                }
            }
        }
    }

    fun sheetItem(label: String, selected: Boolean = false, onClick: () -> Unit): TextView {
        return TextView(svc).apply {
            text = label
            textSize = 16f
            setSingleLine(true)
            isClickable = true
            isFocusable = true
            setTextColor(if (selected) svc.currentTheme.background else svc.currentTheme.keyTextColor)
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            background = StateListDrawable().apply {
                addState(
                    intArrayOf(android.R.attr.state_pressed),
                    rounded(svc.currentTheme.specialKeyBackground, svc.dp(10).toFloat(), svc.currentTheme.primaryColor)
                )
                addState(
                    intArrayOf(),
                    rounded(
                        if (selected) svc.currentTheme.primaryColor else svc.currentTheme.surface,
                        svc.dp(10).toFloat(),
                        if (selected) svc.currentTheme.primaryColor else svc.currentTheme.borderColor
                    )
                )
            }
            setPadding(svc.dp(14), 0, svc.dp(14), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                svc.dp(48)
            ).apply { setMargins(0, svc.dp(4), 0, svc.dp(4)) }
            setOnClickListener {
                svc.tapFeedback(this)
                onClick()
            }
        }
    }

    internal fun rounded(color: Int, radius: Float, stroke: Int): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
            setStroke(svc.dp(1), stroke)
        }
    }
}
