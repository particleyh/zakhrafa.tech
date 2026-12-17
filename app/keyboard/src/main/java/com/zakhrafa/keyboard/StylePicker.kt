package com.zakhrafa.keyboard

import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.zakhrafa.engine.ZakhrafaEngine
import com.zakhrafa.engine.models.StyleMap
import com.zakhrafa.keyboard.core.DecorationCatalog
import com.zakhrafa.keyboard.core.DecorationStyle
import com.zakhrafa.keyboard.core.KeyboardMode

/**
 * Decoration picker shown in place of the keys.
 *
 * Each style is a card that previews the word being typed (or a sample word),
 * so users pick by how it looks rather than by name. Cards render in pages as the
 * list scrolls, so opening the picker stays instant with hundreds of styles.
 * Long-press a card to add or remove it from favourites.
 *
 * There is deliberately no search field: an EditText inside the keyboard window
 * cannot receive this keyboard's own typing.
 */
internal class StylePicker(
    private val svc: ZakhrafaKeyboardService,
    private val renderer: KeyRenderer
) {

    private val catalog by lazy { DecorationCatalog(svc) }

    private enum class Category(val label: String) {
        ALL("الكل"),
        FAVORITES("★ المفضلة"),
        RECENT("الأخيرة"),
        LETTERS("حروف"),
        FRAMES("إطارات"),
        PREMIUM("مميزة")
    }

    fun showStylePicker() {
        if (svc.isSensitiveEditor()) {
            Toast.makeText(svc, "الزخارف مخفية في حقول كلمات المرور", Toast.LENGTH_SHORT).show()
            return
        }
        val english = (if (svc.mode == ZakhrafaKeyboardService.LayoutMode.ARABIC ||
                svc.mode == ZakhrafaKeyboardService.LayoutMode.ENGLISH) svc.mode else svc.lastTextMode) ==
            ZakhrafaKeyboardService.LayoutMode.ENGLISH
        val allStyles = catalog.stylesFor(if (english) KeyboardMode.ENGLISH else KeyboardMode.ARABIC)
        val sample = svc.currentWord.takeIf { it.isNotBlank() && it.length <= 14 }
            ?: if (english) "Zakhrafa" else "زخرفة"
        val theme = svc.currentTheme

        svc.keyboardContainer.removeAllViews()
        val sheet = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(theme.background)
            setPadding(svc.dp(8), svc.dp(6), svc.dp(8), svc.dp(6))
        }

        // Header: title + "none" + close.
        sheet.addView(LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            addView(TextView(svc).apply {
                text = "الزخارف"
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(theme.keyTextColor)
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(svc.dp(6), 0, svc.dp(6), 0)
                layoutParams = LinearLayout.LayoutParams(0, svc.dp(40), 1f)
            })
            if (svc.activeStyle != null) {
                addView(renderer.controlButton("بدون زخرفة", widthDp = 104) {
                    svc.setActiveDecorationStyle(null)
                    closeSheet()
                })
            }
            addView(renderer.controlButton("⌨", widthDp = 48) { closeSheet() }.apply {
                contentDescription = "رجوع إلى الكيبورد"
                textSize = 20f
            })
        })

        val categoryRow = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        sheet.addView(HorizontalScrollView(svc).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(categoryRow)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, svc.dp(40))
                .apply { setMargins(0, svc.dp(2), 0, svc.dp(4)) }
        })

        val grid = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val scroll = ScrollView(svc).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(grid)
            // Same height as the keys it replaces, so the app below never jumps.
            val keysHeight = svc.keySizePx() * 4 + svc.dp(28) - svc.dp(86)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                keysHeight.coerceAtLeast(svc.dp(170))
            )
        }
        sheet.addView(scroll)
        svc.keyboardContainer.addView(sheet)

        var category = if (allStyles.any { catalog.isFavorite(it.id) }) Category.FAVORITES else Category.ALL
        var shown: List<DecorationStyle> = emptyList()
        var rendered = 0

        fun filtered(): List<DecorationStyle> = when (category) {
            Category.ALL -> allStyles
            Category.FAVORITES -> allStyles.filter { catalog.isFavorite(it.id) }
            Category.RECENT -> {
                val order = catalog.recentIds()
                allStyles.filter { it.id in order }.sortedBy { order.indexOf(it.id) }
            }
            Category.LETTERS -> allStyles.filter { it.categoryLabel != "frame" }
            Category.FRAMES -> allStyles.filter { it.categoryLabel == "frame" }
            Category.PREMIUM -> allStyles.filter { it.isPremium }
        }

        fun card(entry: DecorationStyle): View {
            val style = entry.style
            val unlocked = !entry.isPremium || AdManager.isPremiumStyleUnlocked(svc, style.name)
            val active = svc.activeStyle?.let { it.name == style.name && it.category == style.category } == true
            val favorite = catalog.isFavorite(entry.id)
            return LinearLayout(svc).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(svc.dp(8), svc.dp(6), svc.dp(8), svc.dp(6))
                val border = if (active) theme.primaryColor else theme.borderColor
                background = StateListDrawable().apply {
                    addState(
                        intArrayOf(android.R.attr.state_pressed),
                        renderer.rounded(theme.specialKeyBackground, svc.dp(12).toFloat(), theme.primaryColor)
                    )
                    addState(intArrayOf(), renderer.rounded(theme.keyBackground, svc.dp(12).toFloat(), border))
                }
                layoutParams = LinearLayout.LayoutParams(0, svc.dp(64), 1f)
                    .apply { setMargins(svc.dp(3), svc.dp(3), svc.dp(3), svc.dp(3)) }
                addView(TextView(svc).apply {
                    text = preview(style, entry.categoryLabel, sample)
                    textSize = 18f
                    setTextColor(theme.keyTextColor)
                    gravity = Gravity.CENTER
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                    textDirection = View.TEXT_DIRECTION_FIRST_STRONG
                })
                addView(TextView(svc).apply {
                    val badge = when {
                        !unlocked -> "🔒 "
                        favorite -> "★ "
                        active -> "✓ "
                        else -> ""
                    }
                    text = badge + entry.label
                    textSize = 11f
                    setTextColor(if (active) theme.primaryColor else theme.toolbarTextColor)
                    gravity = Gravity.CENTER
                    setSingleLine(true)
                    ellipsize = TextUtils.TruncateAt.END
                })
                contentDescription = entry.label + if (!unlocked) "، مقفلة" else ""
                setOnClickListener {
                    svc.tapFeedback(this)
                    if (unlocked) {
                        svc.setActiveDecorationStyle(style)
                        catalog.markRecent(entry.id)
                        closeSheet()
                    } else {
                        Toast.makeText(svc, "شاهد إعلاناً قصيراً لفتح هذه الزخرفة", Toast.LENGTH_SHORT).show()
                        svc.startActivity(Intent(svc, SettingsActivity::class.java).apply {
                            action = SettingsActivity.ACTION_UNLOCK_STYLE
                            putExtra("style_name", style.name)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    }
                }
                setOnLongClickListener {
                    svc.tapFeedback(this)
                    val nowFavorite = catalog.toggleFavorite(entry.id)
                    Toast.makeText(
                        svc,
                        if (nowFavorite) "أضيفت إلى المفضلة" else "أزيلت من المفضلة",
                        Toast.LENGTH_SHORT
                    ).show()
                    (parent as? ViewGroup)?.let { row ->
                        val position = row.indexOfChild(this)
                        row.removeViewAt(position)
                        row.addView(card(entry), position)
                    }
                    true
                }
            }
        }

        fun renderMore() {
            val end = minOf(shown.size, rendered + PAGE)
            var i = rendered
            while (i < end) {
                val row = LinearLayout(svc).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                }
                row.addView(card(shown[i]))
                if (i + 1 < shown.size) row.addView(card(shown[i + 1]))
                else row.addView(View(svc).apply { layoutParams = LinearLayout.LayoutParams(0, 0, 1f) })
                grid.addView(row)
                i += 2
            }
            rendered = i
        }

        fun renderCategories() {
            categoryRow.removeAllViews()
            Category.values().forEach { option ->
                if (option == Category.FAVORITES && allStyles.none { catalog.isFavorite(it.id) }) return@forEach
                if (option == Category.RECENT && catalog.recentIds().isEmpty()) return@forEach
                categoryRow.addView(renderer.suggestionChip(option.label, primary = option == category) {
                    category = option
                    renderCategories()
                    shown = filtered()
                    rendered = 0
                    grid.removeAllViews()
                    scroll.scrollTo(0, 0)
                    renderMore()
                    if (shown.isEmpty()) grid.addView(emptyMessage())
                })
            }
        }

        renderCategories()
        shown = filtered()
        renderMore()
        if (shown.isEmpty()) grid.addView(emptyMessage())
        scroll.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            if (rendered < shown.size && scrollY + scroll.height > grid.height - svc.dp(200)) renderMore()
        }
    }

    private fun preview(style: StyleMap, categoryLabel: String, sample: String): String = runCatching {
        when {
            categoryLabel == "frame" ->
                style.map[DecorationCatalog.FRAME_LEFT].orEmpty() + sample + style.map[DecorationCatalog.FRAME_RIGHT].orEmpty()
            categoryLabel.startsWith("en") -> ZakhrafaEngine.applyEnglishStyle(sample, style)
            else -> ZakhrafaEngine.mapChars(sample, style.map)
        }
    }.getOrDefault(sample)

    private fun emptyMessage() = TextView(svc).apply {
        text = "لا توجد زخارف هنا بعد"
        textSize = 14f
        setTextColor(svc.currentTheme.toolbarTextColor)
        gravity = Gravity.CENTER
        setPadding(0, svc.dp(24), 0, svc.dp(24))
    }

    private fun closeSheet() {
        svc.rebuildKeyboard()
    }

    private companion object {
        const val PAGE = 24
    }
}
