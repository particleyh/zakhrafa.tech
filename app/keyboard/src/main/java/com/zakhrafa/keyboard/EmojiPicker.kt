package com.zakhrafa.keyboard

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

internal class EmojiPicker(
    private val svc: ZakhrafaKeyboardService,
    private val renderer: KeyRenderer
) {
    private var currentCategoryIndex = 0
    private var gridContainer: GridLayout? = null
    private var categoryButtons = mutableListOf<TextView>()
    private var searchQuery = ""
    private var emojiCellSizePx = 0

    private companion object {
        const val MAX_SEARCH_RESULTS = 120
    }

    fun showEmojiPicker() {
        svc.typingRedirect = null
        svc.keyboardContainer.removeAllViews()
        categoryButtons.clear()
        emojiCellSizePx = ((svc.resources.displayMetrics.widthPixels - svc.dp(8)) / 7)
            .coerceIn(svc.dp(40), svc.dp(56))

        val root = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setBackgroundColor(svc.currentTheme.background)
            setPadding(svc.dp(4), svc.dp(4), svc.dp(4), svc.dp(0))
        }

        val header = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            setPadding(svc.dp(4), 0, svc.dp(4), svc.dp(4))
        }

        // A field inside the keyboard window can't receive this keyboard's own typing,
        // so search opens a compact letter keyboard that types into the query instead.
        header.addView(TextView(svc).apply {
            text = "🔍  بحث عن إيموجي"
            textSize = 13f
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setTextColor(svc.currentTheme.toolbarTextColor)
            setPadding(svc.dp(12), 0, svc.dp(12), 0)
            background = GradientDrawable().apply {
                setColor(svc.currentTheme.surface)
                cornerRadius = svc.dp(18).toFloat()
                setStroke(svc.dp(1), svc.currentTheme.borderColor)
            }
            layoutParams = LinearLayout.LayoutParams(0, svc.dp(36), 1f)
            isClickable = true
            setOnClickListener {
                svc.tapFeedback(this)
                showEmojiSearch()
            }
        })

        val lettersLabel = if (svc.lastTextMode == ZakhrafaKeyboardService.LayoutMode.ARABIC) "أبجد" else "ABC"
        header.addView(renderer.controlButton(lettersLabel, widthDp = if (lettersLabel == "أبجد") 64 else 52) {
            svc.switchMode(svc.lastTextMode)
        })
        root.addView(header)

        val categoryBar = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER
            setPadding(0, svc.dp(2), 0, svc.dp(2))
        }

        val categories = EmojiData.categories
        categories.forEachIndexed { index, cat ->
            val btn = TextView(svc).apply {
                text = cat.icon
                textSize = 18f
                gravity = Gravity.CENTER
                setPadding(svc.dp(8), svc.dp(4), svc.dp(8), svc.dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setOnClickListener {
                    currentCategoryIndex = index
                    updateCategorySelection()
                    showCategoryEmojis(index)
                }
            }
            categoryButtons.add(btn)
            categoryBar.addView(btn)
        }

        val catScroll = HorizontalScrollView(svc).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(categoryBar)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        root.addView(catScroll)

        val recentBtn = TextView(svc).apply {
            text = "⏱️"
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(svc.dp(12), svc.dp(6), svc.dp(12), svc.dp(6))
            setOnClickListener {
                currentCategoryIndex = -1
                updateCategorySelection()
                showRecentEmojis()
            }
        }
        categoryBar.addView(recentBtn, 0)

        gridContainer = GridLayout(svc).apply {
            columnCount = 8
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(svc.dp(2), svc.dp(2), svc.dp(2), svc.dp(2))
        }

        val gridScroll = android.widget.ScrollView(svc).apply {
            addView(gridContainer)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                svc.dp(184)
            )
            isVerticalScrollBarEnabled = false
        }
        root.addView(gridScroll)

        val bottomRow = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            setPadding(svc.dp(4), svc.dp(4), svc.dp(4), svc.dp(4))
            setBackgroundColor(svc.currentTheme.toolbarBackground)
        }

        bottomRow.addView(renderer.controlButton("⌫", widthDp = 48) { svc.deleteOne() })

        val spaceBtn = renderer.controlButton("مسافة", weight = 3f) {
            svc.commitKey(" ")
        }
        bottomRow.addView(spaceBtn)

        bottomRow.addView(renderer.controlButton(svc.enterKeyLabel(), widthDp = 48) { svc.enter() })
        root.addView(bottomRow)

        svc.keyboardContainer.addView(root)
        updateCategorySelection()
        showCategoryEmojis(0)
    }

    private fun updateCategorySelection() {
        categoryButtons.forEachIndexed { index, btn ->
            val isSelected = index == currentCategoryIndex
            btn.background = if (isSelected) {
                GradientDrawable().apply {
                    setColor(svc.currentTheme.primaryColor)
                    cornerRadius = svc.dp(8).toFloat()
                }
            } else {
                null
            }
            btn.setTextColor(if (isSelected) Color.WHITE else svc.currentTheme.toolbarTextColor)
        }
    }

    private fun showCategoryEmojis(index: Int) {
        clearSearchWithoutFiltering()
        EmojiData.categories.getOrNull(index)?.let { addEmojiGrid(it.emojis) }
    }

    private fun showRecentEmojis() {
        clearSearchWithoutFiltering()
        val recent = EmojiData.getRecent(svc)
        if (recent.isEmpty()) {
            val empty = TextView(svc).apply {
                text = "لا يوجد إيموجي مستخدم مؤخراً"
                textSize = 14f
                setTextColor(svc.currentTheme.toolbarTextColor)
                gravity = Gravity.CENTER
                layoutParams = GridLayout.LayoutParams().apply {
                    columnSpec = GridLayout.spec(0, 8)
                    setPadding(0, svc.dp(30), 0, 0)
                }
            }
            gridContainer?.addView(empty)
        } else {
            addEmojiGrid(recent)
        }
    }

    private fun clearSearchWithoutFiltering() {
        searchQuery = ""
    }

    private fun searchMatches(query: String): List<String> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return EmojiData.getRecent(svc).filter { EmojiData.rendersOnDevice(it) }
        val names = EmojiNames.names(svc)
        val all = EmojiData.categories.flatMap { it.emojis }
        // Names that start with the query first ("cat" → 🐱 before "education").
        val words = all.filter { emoji ->
            names[emoji]?.split(' ')?.any { it.startsWith(needle) } == true
        }
        val rest = all.filter { emoji ->
            emoji !in words && names[emoji]?.contains(needle) == true
        }
        return (words + rest).filter { EmojiData.rendersOnDevice(it) }.take(MAX_SEARCH_RESULTS)
    }

    private fun showEmojiSearch() {
        val theme = svc.currentTheme
        svc.keyboardContainer.removeAllViews()
        searchQuery = ""

        val root = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setBackgroundColor(theme.background)
            setPadding(svc.dp(4), svc.dp(4), svc.dp(4), 0)
        }
        val field = TextView(svc).apply {
            textSize = 15f
            hint = "اكتب بالإنجليزية: heart, cat, smile…"
            setHintTextColor(theme.toolbarTextColor)
            setTextColor(theme.keyTextColor)
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            textDirection = View.TEXT_DIRECTION_LTR
            setSingleLine(true)
            setPadding(svc.dp(12), 0, svc.dp(12), 0)
            background = GradientDrawable().apply {
                setColor(theme.surface)
                cornerRadius = svc.dp(18).toFloat()
                setStroke(svc.dp(1), theme.primaryColor)
            }
            layoutParams = LinearLayout.LayoutParams(0, svc.dp(38), 1f)
        }
        root.addView(LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(svc.dp(4), 0, svc.dp(4), svc.dp(2))
            addView(field)
            addView(renderer.controlButton("إلغاء", widthDp = 64) { showEmojiPicker() })
        })

        val results = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val resultsScroll = HorizontalScrollView(svc).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(results)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, svc.dp(50))
        }
        root.addView(resultsScroll)

        fun refresh() {
            field.text = searchQuery
            results.removeAllViews()
            val matches = searchMatches(searchQuery)
            if (matches.isEmpty()) {
                results.addView(TextView(svc).apply {
                    text = if (searchQuery.isBlank()) "اكتب للبحث" else "لا توجد نتائج"
                    textSize = 13f
                    setTextColor(theme.toolbarTextColor)
                    setPadding(svc.dp(12), 0, svc.dp(12), 0)
                })
            }
            matches.forEach { emoji ->
                results.addView(TextView(svc).apply {
                    text = emoji
                    textSize = 26f
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(svc.dp(48), svc.dp(48))
                    isClickable = true
                    setOnClickListener {
                        svc.tapFeedback(this)
                        EmojiData.addRecent(svc, emoji)
                        // Insert into the app, not into the search query.
                        val redirect = svc.typingRedirect
                        svc.typingRedirect = null
                        svc.commitKey(emoji)
                        svc.typingRedirect = redirect
                    }
                })
            }
            resultsScroll.scrollTo(0, 0)
        }

        fun letters(row: String) = row.map { KeyboardLayouts.KeySpec(it.toString()) }
        val keys = KeyboardView(svc).apply {
            layoutDirection = PHYSICAL_KEY_ROW_DIRECTION
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setRows(listOf(
                letters("qwertyuiop"),
                letters("asdfghjkl"),
                letters("zxcvbnm") + KeyboardLayouts.KeySpec("⌫", special = true, weight = 1.5f, action = { svc.deleteOne() }),
                listOf(
                    KeyboardLayouts.KeySpec("😊", special = true, weight = 1.5f, action = { showEmojiPicker() }),
                    KeyboardLayouts.KeySpec("space", " ", special = true, weight = 5f),
                    KeyboardLayouts.KeySpec("إلغاء", special = true, weight = 1.5f, action = { showEmojiPicker() })
                )
            ))
        }
        root.addView(keys)
        svc.keyboardContainer.addView(root)

        svc.typingRedirect = object : ZakhrafaKeyboardService.TypingRedirect {
            override fun type(text: String) {
                if (searchQuery.length >= 30) return
                searchQuery += text
                refresh()
            }
            override fun delete() {
                if (searchQuery.isEmpty()) return
                searchQuery = searchQuery.dropLast(1)
                refresh()
            }
        }
        refresh()
    }

    private fun renderRecentEmojis() {
        gridContainer?.removeAllViews()
        val recent = EmojiData.getRecent(svc)
        if (recent.isEmpty()) {
            val empty = TextView(svc).apply {
                text = "لا يوجد إيموجي مستخدم مؤخراً"
                textSize = 14f
                setTextColor(svc.currentTheme.toolbarTextColor)
                gravity = Gravity.CENTER
                layoutParams = GridLayout.LayoutParams().apply {
                    columnSpec = GridLayout.spec(0, 8)
                    setPadding(0, svc.dp(30), 0, 0)
                }
            }
            gridContainer?.addView(empty)
        } else {
            addEmojiGrid(recent)
        }
    }

    private fun addEmojiGrid(emojis: List<String>) {
        gridContainer?.removeAllViews()
        // Hide emojis the device font can't draw (blank "tofu" squares).
        val visible = emojis.filter { EmojiData.rendersOnDevice(it) }
        if (visible.isEmpty()) {
            gridContainer?.addView(TextView(svc).apply {
                text = "لا توجد نتائج"
                textSize = 14f
                setTextColor(svc.currentTheme.toolbarTextColor)
                gravity = Gravity.CENTER
                layoutParams = GridLayout.LayoutParams().apply {
                    columnSpec = GridLayout.spec(0, 8)
                    setPadding(0, svc.dp(30), 0, 0)
                }
            })
            return
        }
        val size = emojiCellSizePx.takeIf { it > 0 } ?: svc.dp(42)
        visible.forEach { emoji ->
            val btn = TextView(svc).apply {
                text = emoji
                textSize = 26f
                gravity = Gravity.CENTER
                layoutParams = GridLayout.LayoutParams().apply {
                    width = size
                    height = size
                    setMargins(0, 0, 0, 0)
                }
                setOnClickListener {
                    EmojiData.addRecent(svc, emoji)
                    svc.commitKey(emoji)
                }
                setOnLongClickListener {
                    val variants = EmojiData.skinToneVariants(emoji)
                    if (variants.isNotEmpty()) showSkinTonePopup(this, emoji, variants)
                    true
                }
            }
            gridContainer?.addView(btn)
        }
    }

    private fun showSkinTonePopup(anchor: View, baseEmoji: String, variants: List<String>) {
        val row = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(svc.dp(6), svc.dp(6), svc.dp(6), svc.dp(6))
            background = GradientDrawable().apply {
                setColor(svc.currentTheme.surface)
                cornerRadius = svc.dp(12).toFloat()
                setStroke(svc.dp(1), svc.currentTheme.borderColor)
            }
        }

        val popup = android.widget.PopupWindow(
            row,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            isOutsideTouchable = true
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            elevation = svc.dp(10).toFloat()
        }

        (listOf(baseEmoji) + variants).distinct().take(6).forEach { variant ->
            row.addView(TextView(svc).apply {
                text = variant
                textSize = 24f
                gravity = Gravity.CENTER
                setPadding(svc.dp(8), svc.dp(4), svc.dp(8), svc.dp(4))
                setOnClickListener {
                    try { popup.dismiss() } catch (_: Exception) {}
                    EmojiData.addRecent(svc, variant)
                    svc.commitKey(variant)
                }
            })
        }

        try {
            if (anchor.isAttachedToWindow) {
                popup.showAsDropDown(anchor, 0, -anchor.height - svc.dp(50), Gravity.CENTER)
            }
        } catch (_: Exception) {}
    }
}

object EmojiNames {
    @Volatile
    private var cached: Map<String, String>? = null

    /** Emoji → English name index, loaded once from assets/emoji_names.tsv. */
    fun names(context: android.content.Context): Map<String, String> {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val loaded = HashMap<String, String>(4096)
            try {
                context.assets.open("emoji_names.tsv").bufferedReader(Charsets.UTF_8).use { reader ->
                    reader.forEachLine { line ->
                        val tab = line.indexOf('\t')
                        if (tab > 0) loaded[line.substring(0, tab)] = line.substring(tab + 1)
                    }
                }
            } catch (_: Exception) {
                // Search simply narrows to the emoji itself when the asset is missing.
            }
            cached = loaded
            return loaded
        }
    }

    fun nameFor(context: android.content.Context, emoji: String): String = names(context)[emoji].orEmpty()
}
