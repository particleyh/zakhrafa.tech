package com.zakhrafa.keyboard

import android.content.Intent
import android.content.res.Configuration
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.inputmethodservice.InputMethodService
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.zakhrafa.engine.models.StyleMap
import com.zakhrafa.keyboard.core.KeyboardSettingsRepository
import com.zakhrafa.keyboard.core.DecorationCatalog
import com.zakhrafa.keyboard.core.KeyboardUiState
import com.zakhrafa.keyboard.core.KeyboardMode
import com.zakhrafa.keyboard.theme.KeyboardTheme
import com.zakhrafa.keyboard.theme.Themes

class ZakhrafaKeyboardService : InputMethodService() {

    enum class LayoutMode { ARABIC, ENGLISH, SYMBOLS, EMOJI }

    internal companion object {
        // First appearance after two days; each "لاحقاً" defers the next appearance
        // (1st hide → 3 days, 2nd+ hide → 7 days) until MAX_REVIEW_PROMPTS total.
        const val REVIEW_FIRST_SHOW_MS = 2L * 24 * 60 * 60 * 1000
        const val REVIEW_SNOOZE_FIRST_HIDE_MS = 3L * 24 * 60 * 60 * 1000
        const val REVIEW_SNOOZE_LATER_HIDE_MS = 7L * 24 * 60 * 60 * 1000
        const val MIN_REVIEW_SESSIONS = 10
        const val DOUBLE_SPACE_MS = 450L
        const val DOUBLE_TAP_MS = 350L
        const val MAX_REVIEW_PROMPTS = 3

        // Live handle so reward unlocks finished in SettingsActivity can apply the
        // style/theme to the keyboard immediately instead of waiting for the next
        // window show (which is what made watched ads look like they did nothing).
        var instance: ZakhrafaKeyboardService? = null
    }

    data class KeyboardPrefs(
        val keyHeightDp: Int = 46,
        val haptic: Boolean = true,
        val sound: Boolean = false,
        val numberRow: Boolean = true,
        val suggestionCount: Int = 18,
        val labelScale: Int = 100,
        val wideSpacebar: Boolean = true,
        val backgroundUri: String = "",
        val defaultLanguage: String = "ar",
        val showStyleSuggestions: Boolean = true
    )

    var mode = LayoutMode.ARABIC
        internal set
    var lastTextMode = LayoutMode.ARABIC
        internal set
    var englishShifted = false
        internal set
    var englishCapsLock = false
    private var lastShiftTap = 0L
    private var lastSpaceTap = 0L
    private var spaceAfterWord = false
    private var keyboardView: KeyboardView? = null

    /** While set, key presses type into an in-keyboard field (emoji search) instead of the app. */
    internal interface TypingRedirect {
        fun type(text: String)
        fun delete()
    }
    internal var typingRedirect: TypingRedirect? = null
    var symbolPage = 0
        internal set
    var currentWord = ""
        internal set
    var currentCommittedLength = 0
        internal set
    val currentOutputLengths = mutableListOf<Int>()
    var activeStyle: StyleMap? = null
        internal set
    var wordStartedWithStyle = false
        internal set
    var currentTheme: KeyboardTheme = Themes.pearl
        internal set
    var keyboardPrefs = KeyboardPrefs()
        internal set
    var uiState: KeyboardUiState = KeyboardUiState()
        private set

    internal lateinit var rootLayout: LinearLayout
    internal lateinit var suggestionStrip: LinearLayout
    internal lateinit var keyboardContainer: FrameLayout
    private lateinit var toolbarStrip: LinearLayout
    internal lateinit var idleControls: LinearLayout
    internal lateinit var suggestionsScroll: HorizontalScrollView

    internal lateinit var layouts: KeyboardLayouts
    internal lateinit var renderer: KeyRenderer
    internal lateinit var inputHandler: InputHandler
    internal lateinit var suggestions: SuggestionManager
    internal lateinit var stylePicker: StylePicker
    internal lateinit var clipboardManager: ClipboardManager
    internal lateinit var emojiPicker: EmojiPicker
    private lateinit var settingsRepository: KeyboardSettingsRepository
    private lateinit var decorationCatalog: DecorationCatalog

    private var lastBuiltThemeName = ""
    private var lastBuiltPrefsHash = 0
    private var lastBuiltMode: LayoutMode? = null
    private var utilitySheetOpen = false
    // True only while the clipboard sheet itself is showing, so incoming clip
    // changes can repaint it without disturbing other utility sheets.
    private var clipboardSheetOpen = false
    // Slim rating strip pinned above the keys once a user has typed for 3+ days.
    private var reviewBanner: LinearLayout? = null

    private val repeatHandler = Handler(Looper.getMainLooper())
    private var deleteRepeater: Runnable? = null
    private var deleteStartX = 0f
    private var isSlideDeleting = false
    private var deleteRepeated = false
    private var editorForcedSymbols = false
    private val extractedTextRequest = ExtractedTextRequest().apply {
        token = 53
        hintMaxChars = 2048
        hintMaxLines = 10
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        // Warm the style catalogue and emoji index off the main thread so the very
        // first keyboard frame never pays that cost — slow first-show work is what
        // lines up with the framework's early window-show races.
        Thread({
            runCatching {
                val catalog = DecorationCatalog(this)
                catalog.stylesFor(KeyboardMode.ARABIC)
                catalog.stylesFor(KeyboardMode.ENGLISH)
            }
            runCatching { EmojiNames.names(this) }
        }, "zakhrafa-prewarm").apply { isDaemon = true }.start()
    }

    override fun onCreateInputView(): View {
        // Never initialize MobileAds here: binder work against GMS on the IME
        // hot path contributed to ANRs (bqft.c). The preload lives in
        // ZakhrafaApp at process birth instead.
        loadSettings(applyDefaultLanguage = true)
        settingsRepository = KeyboardSettingsRepository(this)
        uiState = uiState.copy(mode = mode.toCoreMode(), lastTextMode = lastTextMode.toCoreMode())
        initHelpers()
        restoreActiveStyleForMode()
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // The keyboard chooses direction per row. Never inherit a device locale
            // here, otherwise QWERTY and utility buttons reverse on RTL phones.
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        rebuildKeyboard()
        return rootLayout
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        loadSettings(applyDefaultLanguage = false)
        adaptModeToEditor(attribute)
        restoreActiveStyleForMode()
        if (::inputHandler.isInitialized) inputHandler.resetCurrentWord()
        maybeRebuild()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        loadSettings(applyDefaultLanguage = false)
        adaptModeToEditor(info)
        restoreActiveStyleForMode()
        if (::inputHandler.isInitialized) inputHandler.resetCurrentWord()
        clearSuggestions()
        if (::clipboardManager.isInitialized) {
            // Listen whenever the editor is not a password field — clipboard history
            // must also work in search/number boxes, which supportsSuggestions()
            // excludes (TYPE_NULL etc.), and that made history look dead to users.
            if (isSensitiveEditor()) clipboardManager.stop() else clipboardManager.start()
        }
        // Rebuild only when a utility sheet replaced the keys; otherwise a full
        // rebuild on every editor focus caused main-thread ANRs (Unsafe.park).
        if (::rootLayout.isInitialized && ::renderer.isInitialized) {
            if (utilitySheetOpen) rebuildKeyboard() else maybeRebuild()
        }
        beginEditorMonitoring()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::rootLayout.isInitialized && ::renderer.isInitialized) rebuildKeyboard()
    }

    override fun onFinishInput() {
        if (::inputHandler.isInitialized) inputHandler.resetCurrentWord()
        clearSuggestions()
        super.onFinishInput()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (::inputHandler.isInitialized) inputHandler.onEditorSelectionChanged(newSelStart, newSelEnd)
    }

    override fun onUpdateExtractedText(token: Int, text: ExtractedText?) {
        super.onUpdateExtractedText(token, text)
        if (::inputHandler.isInitialized) inputHandler.onEditorTextChanged(text?.text)
    }

    override fun onUpdateCursorAnchorInfo(cursorAnchorInfo: CursorAnchorInfo) {
        super.onUpdateCursorAnchorInfo(cursorAnchorInfo)
        if (::inputHandler.isInitialized) {
            inputHandler.onEditorSelectionChanged(
                cursorAnchorInfo.selectionStart,
                cursorAnchorInfo.selectionEnd
            )
        }
    }

    override fun onWindowShown() {
        super.onWindowShown()
        loadSettings(applyDefaultLanguage = false)
        if (::clipboardManager.isInitialized && !isSensitiveEditor()) {
            clipboardManager.start()
        }
        maybeRebuild()
        updateSuggestions()
        bumpReviewSession()
        val prefs = getSharedPreferences("keyboard_settings", MODE_PRIVATE)
        val pickerRequestedAt = prefs.getLong("open_style_picker_requested_at", 0L)
        // Remove both the v52 boolean and the v53 timestamp. Values are already read
        // above; apply() updates this process's in-memory prefs synchronously, so the
        // next show reads the cleared state — no disk commit and no throwaway thread
        // (both were needless work on every window show).
        prefs.edit()
            .remove("open_style_picker_once")
            .remove("open_style_picker_requested_at")
            .apply()
        val requestIsFresh = pickerRequestedAt > 0L &&
            System.currentTimeMillis() - pickerRequestedAt in 0L..120_000L
        val requestCameFromOurSetupField = currentInputEditorInfo?.packageName == packageName
        if (requestIsFresh && requestCameFromOurSetupField) {
            rootLayout.post {
                if (currentInputEditorInfo?.packageName == packageName &&
                    ::keyboardContainer.isInitialized &&
                    keyboardContainer.isAttachedToWindow
                ) {
                    utilitySheetOpen = true
                    stylePicker.showStylePicker()
                }
            }
        }
    }

    override fun onWindowHidden() {
        if (::clipboardManager.isInitialized) clipboardManager.stop()
        if (::inputHandler.isInitialized) inputHandler.resetCurrentWord()
        clearSuggestions()
        // Clear a leftover utility sheet for the next show; skip the rebuild when
        // the normal keyboard is already showing.
        if (utilitySheetOpen && ::rootLayout.isInitialized && ::renderer.isInitialized) {
            rebuildKeyboard()
        }
        super.onWindowHidden()
    }

    private fun beginEditorMonitoring() {
        val connection = currentInputConnection ?: return
        runCatching {
            val extracted = connection.getExtractedText(
                extractedTextRequest,
                InputConnection.GET_EXTRACTED_TEXT_MONITOR
            )
            inputHandler.onEditorTextChanged(extracted?.text)
        }
        runCatching {
            connection.requestCursorUpdates(
                InputConnection.CURSOR_UPDATE_IMMEDIATE or InputConnection.CURSOR_UPDATE_MONITOR
            )
        }
    }

    private fun initHelpers() {
        layouts = KeyboardLayouts(this)
        renderer = KeyRenderer(this)
        inputHandler = InputHandler(this)
        suggestions = SuggestionManager(this, renderer)
        stylePicker = StylePicker(this, renderer)
        clipboardManager = ClipboardManager(this)
        emojiPicker = EmojiPicker(this, renderer)
        decorationCatalog = DecorationCatalog(this)
    }

    private fun needsRebuild(): Boolean {
        if (!::rootLayout.isInitialized) return false
        if (!::renderer.isInitialized) return false
        val prefsHash = keyboardPrefs.hashCode()
        if (lastBuiltThemeName == currentTheme.name && lastBuiltPrefsHash == prefsHash && lastBuiltMode == mode) return false
        return true
    }

    private fun maybeRebuild() {
        if (needsRebuild()) rebuildKeyboard()
    }

    internal fun rebuildKeyboard() {
        rootLayout.removeAllViews()
        rootLayout.setBackgroundColor(currentTheme.background)

        toolbarStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(4), dp(5), dp(4))
            setBackgroundColor(currentTheme.toolbarBackground)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
            )
        }

        idleControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        if (isSensitiveEditor()) {
            idleControls.addView(renderer.controlButton("🔒  وضع خاص", widthDp = 128) {})
        } else {
            idleControls.addView(renderer.controlButton("📋", widthDp = 40) { openClipboard() })
            idleControls.addView(renderer.controlButton("⚙", widthDp = 40) {
                runCatching {
                    startActivity(android.content.Intent(this, SettingsActivity::class.java)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            })
            if (activeStyle != null) {
                idleControls.addView(renderer.controlButton(activeStyleDisplayName(), widthDp = 150) {
                    utilitySheetOpen = true
                    stylePicker.showStylePicker()
                })
                idleControls.addView(renderer.controlButton("إلغاء", widthDp = 66) {
                    setActiveDecorationStyle(null)
                    rebuildKeyboard()
                })
            } else {
                idleControls.addView(renderer.controlButton("✦  اختر زخرفة", widthDp = 150) {
                    utilitySheetOpen = true
                    stylePicker.showStylePicker()
                })
            }
        }

        suggestionStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        suggestionsScroll = HorizontalScrollView(this@ZakhrafaKeyboardService).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(suggestionStrip)
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f
            )
            visibility = View.GONE
        }

        // Keep decoration controls and prediction chips in one compact rail.
        // Suggestions share the row rather than pushing controls into a second strip.
        toolbarStrip.addView(idleControls)
        toolbarStrip.addView(suggestionsScroll)
        rootLayout.addView(toolbarStrip)

        reviewBanner = null

        keyboardContainer = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        rootLayout.addView(keyboardContainer)

        renderKeys()
        maybeShowReviewBanner()
        updateSuggestions()
        lastBuiltThemeName = currentTheme.name
        lastBuiltPrefsHash = keyboardPrefs.hashCode()
        lastBuiltMode = mode
    }

    // ─── Review prompt ─────────────────────────────────────────
    // Once a user has actually used the keyboard for 3 days, pin a one-line
    // rating strip above the keys. It stays until acted on and never blocks
    // typing. Tapping "قيّم" deep-links to the Play listing; "لاحقاً" hides it
    // and re-arms for 14 days so we never nag.

    private fun maybeShowReviewBanner() {
        if (!::rootLayout.isInitialized || !::renderer.isInitialized) return
        if (reviewBanner != null) return
        if (currentInputEditorInfo?.packageName == packageName) return
        val prefs = getSharedPreferences("keyboard_settings", MODE_PRIVATE)
        if (prefs.getBoolean("review_rated", false)) return
        val now = System.currentTimeMillis()
        val firstOpen = prefs.getLong("review_first_open_at", 0L)
        if (firstOpen == 0L) {
            prefs.edit().putLong("review_first_open_at", now).apply()
            return
        }
        if (now - firstOpen < REVIEW_FIRST_SHOW_MS) return
        if (prefs.getInt("review_sessions", 0) < MIN_REVIEW_SESSIONS) return
        val shown = prefs.getInt("review_shown_count", 0)
        if (shown >= MAX_REVIEW_PROMPTS) return
        val snoozedUntil = prefs.getLong("review_snoozed_until", 0L)
        if (now < snoozedUntil) return
        rootLayout.addView(buildReviewBanner(), 0)
    }

    private fun buildReviewBanner(): LinearLayout {
        val prefs = getSharedPreferences("keyboard_settings", MODE_PRIVATE)
        prefs.edit().putInt("review_shown_count", prefs.getInt("review_shown_count", 0) + 1).apply()
        val theme = currentTheme
        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(10), dp(5), dp(6), dp(5))
            setBackgroundColor(theme.toolbarBackground)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val message = TextView(this).apply {
            text = "هل أعجبك الكيبورد؟ قم بتقييمنا لنستمر في التحسينات وتقديم الأفضل!"
            textSize = 12f
            setTextColor(theme.toolbarTextColor)
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        banner.addView(message)
        banner.addView(reviewChip("قيّم ⭐", prominent = true) {
            prefs.edit().putBoolean("review_rated", true).apply()
            dismissReviewBanner()
            openPlayListing()
        })
        banner.addView(reviewChip("لاحقاً", prominent = false) {
            val hides = prefs.getInt("review_hide_count", 0) + 1
            val snoozeMs = if (hides == 1) REVIEW_SNOOZE_FIRST_HIDE_MS else REVIEW_SNOOZE_LATER_HIDE_MS
            prefs.edit()
                .putInt("review_hide_count", hides)
                .putLong("review_snoozed_until", System.currentTimeMillis() + snoozeMs)
                .apply()
            dismissReviewBanner()
        })
        reviewBanner = banner
        return banner
    }

    private fun reviewChip(label: String, prominent: Boolean, onClick: () -> Unit): TextView {
        val theme = currentTheme
        return TextView(this).apply {
            text = label
            textSize = 12f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(if (prominent) 0xFFFFFFFF.toInt() else theme.toolbarTextColor)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(if (prominent) theme.primaryColor else theme.surface)
            }
            setPadding(dp(8), dp(3), dp(8), dp(3))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(3), 0, 0, 0) }
            setOnClickListener {
                tapFeedback(this)
                onClick()
            }
        }
    }

    private fun dismissReviewBanner() {
        val banner = reviewBanner ?: return
        reviewBanner = null
        (banner.parent as? ViewGroup)?.removeView(banner)
    }

    private fun openPlayListing() {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$packageName"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(market)
        } catch (_: Exception) {
            val web = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("https://play.google.com/store/apps/details?id=$packageName")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(web) }
        }
    }

    private fun bumpReviewSession() {
        val prefs = getSharedPreferences("keyboard_settings", MODE_PRIVATE)
        prefs.edit().putInt("review_sessions", prefs.getInt("review_sessions", 0) + 1).apply()
    }

    private fun renderKeys() {
        typingRedirect = null
        keyboardContainer.removeAllViews()

        if (mode == LayoutMode.EMOJI) {
            utilitySheetOpen = true
            emojiPicker.showEmojiPicker()
            return
        }
        utilitySheetOpen = false
        clipboardSheetOpen = false

        val frame = CroppedBackgroundFrame(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setBackgroundColor(currentTheme.background)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        if (keyboardPrefs.backgroundUri.isNotBlank()) {
            try {
                val image = ImageView(this).apply {
                    setImageURI(Uri.parse(keyboardPrefs.backgroundUri))
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    alpha = 0.34f
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                if (image.drawable != null) {
                    frame.backgroundView = image
                    frame.addView(image)
                }
            } catch (_: Exception) {
                getSharedPreferences("keyboard_settings", MODE_PRIVATE).edit().remove("background_uri").apply()
                keyboardPrefs = keyboardPrefs.copy(backgroundUri = "")
            }
        }
        val keys = KeyboardView(this).apply {
            // Key arrays already describe physical left-to-right positions.
            layoutDirection = PHYSICAL_KEY_ROW_DIRECTION
            hasBackgroundImage = frame.backgroundView != null
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setRows(layouts.keyRows(mode))
        }
        keyboardView = keys
        frame.addView(keys)
        keyboardContainer.addView(frame)
    }

    /** Re-labels the keys (shift, symbol page) without rebuilding any views. */
    private fun refreshKeys() {
        val view = keyboardView
        if (view != null && view.isAttachedToWindow && mode != LayoutMode.EMOJI) {
            view.setRows(layouts.keyRows(mode))
        } else if (::keyboardContainer.isInitialized) {
            renderKeys()
        }
    }

    internal fun spaceBarLabel(): String {
        val english = mode == LayoutMode.ENGLISH ||
            (mode != LayoutMode.ARABIC && lastTextMode == LayoutMode.ENGLISH)
        val language = if (english) "English" else "العربية"
        return if (activeStyle != null && !isSensitiveEditor()) "✦ $language" else language
    }

    internal fun onSpaceTap() {
        val now = android.os.SystemClock.uptimeMillis()
        val ic = currentInputConnection
        if (typingRedirect == null && spaceAfterWord && now - lastSpaceTap < DOUBLE_SPACE_MS &&
            ic != null && !isSensitiveEditor()
        ) {
            // Double-space after a word types a full stop, like mainstream keyboards.
            ic.beginBatchEdit()
            ic.deleteSurroundingText(1, 0)
            ic.commitText(". ", 1)
            ic.endBatchEdit()
            spaceAfterWord = false
            lastSpaceTap = 0L
            return
        }
        val afterWord = currentWord.isNotEmpty()
        commitKey(" ")
        spaceAfterWord = afterWord
        lastSpaceTap = now
    }

    internal fun onShiftTap() {
        if (mode != LayoutMode.ENGLISH) return
        val now = android.os.SystemClock.uptimeMillis()
        when {
            englishCapsLock -> { englishCapsLock = false; englishShifted = false }
            englishShifted && now - lastShiftTap < DOUBLE_TAP_MS -> englishCapsLock = true
            else -> englishShifted = !englishShifted
        }
        lastShiftTap = now
        refreshKeys()
    }

    internal fun showInputMethodPicker() {
        (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
            ?.let { runCatching { it.showInputMethodPicker() } }
    }

    internal fun updateSuggestions() {
        if (!::suggestionStrip.isInitialized) return
        suggestions.updateSuggestions(suggestionStrip)
    }

    internal fun commitKey(raw: String) {
        typingRedirect?.let { it.type(raw); return }
        if (raw != " ") spaceAfterWord = false
        inputHandler.commitKey(raw)
        if (mode == LayoutMode.ENGLISH && englishShifted && !englishCapsLock &&
            raw.length == 1 && raw[0].isLetter()
        ) {
            englishShifted = false
            // Only key labels change on auto-unshift: one invalidate, no views rebuilt.
            refreshKeys()
        }
    }

    internal fun deleteOne() {
        typingRedirect?.let { it.delete(); return }
        inputHandler.deleteOne()
    }

    internal fun enter() = inputHandler.enter()

    internal fun enterKeyLabel(): String {
        if (shouldInsertNewline()) return "⏎"
        return when (currentInputEditorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION)) {
            EditorInfo.IME_ACTION_SEND -> "➤"
            EditorInfo.IME_ACTION_SEARCH -> "⌕"
            EditorInfo.IME_ACTION_DONE -> "✓"
            EditorInfo.IME_ACTION_NEXT, EditorInfo.IME_ACTION_GO -> "→"
            else -> "⏎"
        }
    }

    internal fun shouldInsertNewline(): Boolean {
        val info = currentInputEditorInfo ?: return false
        return shouldInsertNewlineForEditor(info.inputType, info.imeOptions)
    }

    internal fun moveCursor(steps: Int) {
        if (steps == 0) return
        val keyCode = if (steps < 0) android.view.KeyEvent.KEYCODE_DPAD_LEFT else android.view.KeyEvent.KEYCODE_DPAD_RIGHT
        repeat(kotlin.math.abs(steps).coerceAtMost(8)) {
            currentInputConnection?.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, keyCode))
            currentInputConnection?.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, keyCode))
        }
    }

    internal fun resetCurrentWord() = inputHandler.resetCurrentWord()

    internal fun scheduleSuggestions() = suggestions.scheduleSuggestions()

    internal fun clearSuggestions() {
        if (!::suggestions.isInitialized) return
        suggestions.cancelAndClear()
        if (!::suggestionStrip.isInitialized || !::idleControls.isInitialized || !::suggestionsScroll.isInitialized) return
        suggestionStrip.removeAllViews()
        if (::clipboardManager.isInitialized && supportsSuggestions() &&
            clipboardManager.pendingLinkSuggestion() != null
        ) {
            suggestions.updateSuggestions(suggestionStrip)
            return
        }
        idleControls.visibility = View.VISIBLE
        suggestionsScroll.visibility = View.GONE
    }

    internal fun toggleLanguage() {
        switchMode(when (lastTextMode) {
            LayoutMode.ARABIC -> LayoutMode.ENGLISH
            else -> LayoutMode.ARABIC
        })
    }

    internal fun toggleEnglishShift() {
        if (mode != LayoutMode.ENGLISH) return
        englishShifted = !englishShifted
        englishCapsLock = false
        refreshKeys()
    }

    internal fun toggleSymbolPage() {
        if (mode != LayoutMode.SYMBOLS) return
        symbolPage = 1 - symbolPage
        refreshKeys()
    }

    internal fun switchMode(nextMode: LayoutMode) {
        mode = nextMode
        symbolPage = 0
        if (nextMode == LayoutMode.ARABIC || nextMode == LayoutMode.ENGLISH) lastTextMode = nextMode
        if (nextMode != LayoutMode.ENGLISH) {
            englishShifted = false
            englishCapsLock = false
        }
        restoreActiveStyleForMode()
        uiState = uiState.copy(
            mode = nextMode.toCoreMode(),
            lastTextMode = lastTextMode.toCoreMode(),
            utilityPanel = com.zakhrafa.keyboard.core.UtilityPanel.None
        )
        rebuildKeyboard()
    }

    internal fun setActiveDecorationStyle(style: StyleMap?) {
        activeStyle = style
        val prefs = getSharedPreferences("keyboard_settings", MODE_PRIVATE)
        val key = activeStylePreferenceKey()
        if (style == null) {
            prefs.edit().remove(key).apply()
        } else {
            prefs.edit().putString(key, "${style.category}|${style.name}").apply()
        }
        uiState = uiState.copy(activeStyle = style)
    }

    private fun activeStylePreferenceKey(): String =
        if (effectiveTextMode() == LayoutMode.ENGLISH) "active_style_en" else "active_style_ar"

    private fun effectiveTextMode(): LayoutMode = when (mode) {
        LayoutMode.ENGLISH -> LayoutMode.ENGLISH
        LayoutMode.ARABIC -> LayoutMode.ARABIC
        else -> lastTextMode
    }

    private fun restoreActiveStyleForMode() {
        if (!::decorationCatalog.isInitialized) return
        val stored = getSharedPreferences("keyboard_settings", MODE_PRIVATE)
            .getString(activeStylePreferenceKey(), null)
        if (stored.isNullOrBlank()) {
            activeStyle = null
            return
        }
        val coreMode = if (effectiveTextMode() == LayoutMode.ENGLISH) {
            KeyboardMode.ENGLISH
        } else {
            KeyboardMode.ARABIC
        }
        activeStyle = decorationCatalog.stylesFor(coreMode)
            .firstOrNull { entry ->
                "${entry.style.category}|${entry.style.name}" == stored &&
                    (!entry.isPremium || AdManager.isPremiumStyleUnlocked(this, entry.style.name))
            }
            ?.style
    }

    private fun activeStyleDisplayName(): String {
        val name = activeStyle?.name.orEmpty()
        return when {
            name.startsWith("Ar Style ") -> "زخرفة عربية ${name.removePrefix("Ar Style ")}"
            name.startsWith("En Style ") -> "زخرفة إنجليزية ${name.removePrefix("En Style ")}"
            else -> name
        }
    }

    /**
     * Reward unlocks are granted in SettingsActivity while the picker sheet is
     * gone. Persist the style into its per-language slot and repaint right away so
     * the keyboard shows it active the moment the ad closes — no second trip
     * through "اختر زخرفة".
     */
    internal fun applyUnlockedStyle(styleName: String) {
        val catalog = if (::decorationCatalog.isInitialized) {
            decorationCatalog
        } else {
            DecorationCatalog(this).also { decorationCatalog = it }
        }
        val entry = catalog.stylesFor(KeyboardMode.ARABIC).firstOrNull { it.style.name == styleName }
            ?: catalog.stylesFor(KeyboardMode.ENGLISH).firstOrNull { it.style.name == styleName }
            ?: return
        catalog.markRecent(entry.id)
        val englishStyle = entry.style.name.startsWith("En Style")
        val modeMatches = (englishStyle && effectiveTextMode() == LayoutMode.ENGLISH) ||
            (!englishStyle && effectiveTextMode() == LayoutMode.ARABIC)
        if (modeMatches) {
            setActiveDecorationStyle(entry.style)
            if (::rootLayout.isInitialized && ::renderer.isInitialized) rebuildKeyboard()
        } else {
            // Typing in the other language right now: park it in that slot so it is
            // active as soon as they switch languages.
            getSharedPreferences("keyboard_settings", MODE_PRIVATE).edit()
                .putString(
                    if (englishStyle) "active_style_en" else "active_style_ar",
                    "${entry.style.category}|${entry.style.name}"
                )
                .apply()
        }
    }

    /** Re-reads the just-unlocked theme from prefs and repaints the open keyboard. */
    internal fun applyUnlockedTheme() {
        loadSettings(applyDefaultLanguage = false)
        if (::rootLayout.isInitialized && ::renderer.isInitialized) rebuildKeyboard()
    }

    private fun adaptModeToEditor(info: EditorInfo?) {
        val inputClass = info?.inputType?.and(InputType.TYPE_MASK_CLASS) ?: return
        val needsSymbols = inputClass == InputType.TYPE_CLASS_NUMBER ||
            inputClass == InputType.TYPE_CLASS_PHONE ||
            inputClass == InputType.TYPE_CLASS_DATETIME
        if (needsSymbols && !editorForcedSymbols) {
            if (mode == LayoutMode.ARABIC || mode == LayoutMode.ENGLISH) lastTextMode = mode
            mode = LayoutMode.SYMBOLS
            symbolPage = 0
            englishShifted = false
            editorForcedSymbols = true
        } else if (!needsSymbols && editorForcedSymbols) {
            mode = lastTextMode
            symbolPage = 0
            editorForcedSymbols = false
        }
    }

    internal fun isSensitiveEditor(): Boolean {
        val inputType = currentInputEditorInfo?.inputType ?: return false
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return (inputClass == InputType.TYPE_CLASS_TEXT && variation in setOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        )) || (inputClass == InputType.TYPE_CLASS_NUMBER &&
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    internal fun supportsSuggestions(): Boolean {
        val inputType = currentInputEditorInfo?.inputType ?: return true
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        return (inputClass == InputType.TYPE_CLASS_TEXT || inputClass == InputType.TYPE_NULL) &&
            !isSensitiveEditor()
    }

    private fun LayoutMode.toCoreMode(): KeyboardMode = when (this) {
        LayoutMode.ARABIC -> KeyboardMode.ARABIC
        LayoutMode.ENGLISH -> KeyboardMode.ENGLISH
        LayoutMode.SYMBOLS -> KeyboardMode.SYMBOLS
        LayoutMode.EMOJI -> KeyboardMode.EMOJI
    }

    internal fun tapFeedback(view: View) {
        if (keyboardPrefs.haptic) runCatching { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
        if (keyboardPrefs.sound) {
            (getSystemService(AUDIO_SERVICE) as? AudioManager)?.let { audio ->
                runCatching { audio.playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD, -1f) }
            }
        }
    }

    internal fun attachRepeatingDelete(view: View) {
        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    deleteStartX = event.rawX
                    isSlideDeleting = false
                    deleteRepeated = false
                    startDeleteRepeat(360)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!isSlideDeleting && deleteStartX - event.rawX > dp(30)) {
                        isSlideDeleting = true
                        deleteRepeater?.let { repeatHandler.removeCallbacks(it) }
                        startDeleteRepeat(50)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val shouldClick = !deleteRepeated
                    stopDeleteRepeat()
                    if (shouldClick) view.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    stopDeleteRepeat()
                    true
                }
                else -> false
            }
        }
    }

    private fun startDeleteRepeat(initialDelay: Long) {
        deleteRepeater = object : Runnable {
            override fun run() {
                deleteRepeated = true
                deleteOne()
                repeatHandler.postDelayed(this, 50)
            }
        }
        deleteRepeater?.let { repeatHandler.postDelayed(it, initialDelay) }
    }

    private fun stopDeleteRepeat() {
        deleteRepeater?.let { repeatHandler.removeCallbacks(it) }
        deleteRepeater = null
        isSlideDeleting = false
    }

    internal fun isWordCharacter(c: Char): Boolean = inputHandler.isWordCharacter(c)

    internal fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    fun keySizePx(): Int {
        val screenHeight = resources.displayMetrics.heightPixels
        val toolbar = dp(56)
        val rows = when (mode) {
            LayoutMode.ARABIC, LayoutMode.ENGLISH -> if (keyboardPrefs.numberRow) 5 else 4
            LayoutMode.SYMBOLS -> 5
            LayoutMode.EMOJI -> 4
        }
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val screenFraction = if (isLandscape) 0.36 else 0.43
        val adaptive = ((screenHeight * screenFraction).toInt() - toolbar) / rows
        val configured = dp(keyboardPrefs.keyHeightDp)
        val minimum = if (isLandscape) dp(32) else dp(40)
        return configured.coerceIn(minimum, adaptive.coerceAtLeast(minimum))
    }

    internal fun openClipboard() {
        if (isSensitiveEditor()) {
            android.widget.Toast.makeText(this, "الحافظة مخفية في حقول كلمات المرور", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        utilitySheetOpen = true
        clipboardSheetOpen = true
        keyboardContainer.removeAllViews()
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(currentTheme.background)
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }

        sheet.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(renderer.controlButton("📋  الحافظة", weight = 1f) {})
            addView(renderer.controlButton("إغلاق", widthDp = 72) { rebuildKeyboard() })
        })
        sheet.addView(TextView(this).apply {
            text = "تُحفظ النسخ محلياً على جهازك فقط — اضغط مطولاً على عنصر لحذفه"
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(currentTheme.toolbarTextColor)
            setPadding(0, 0, 0, dp(4))
        })
        sheet.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(renderer.controlButton("تحديد الكل", weight = 1f) {
                currentInputConnection?.performContextMenuAction(android.R.id.selectAll)
            })
            addView(renderer.controlButton("نسخ", weight = 1f) {
                currentInputConnection?.performContextMenuAction(android.R.id.copy)
                // The system clip listener repaints the sheet when the change lands;
                // this delayed refresh also covers editors that never fire it, so the
                // fresh copy shows up instead of a stale sheet.
                keyboardContainer.postDelayed({ refreshClipboardSheetIfOpen() }, 300)
            })
            addView(renderer.controlButton("قص", weight = 1f) {
                currentInputConnection?.performContextMenuAction(android.R.id.cut)
                keyboardContainer.postDelayed({ refreshClipboardSheetIfOpen() }, 300)
            })
            addView(renderer.controlButton("لصق", weight = 1f) {
                val pasted = pasteEntry(
                    clipboardManager.latestText() ?: clipboardManager.getHistory().firstOrNull(),
                    allowSystemFallback = true
                )
                if (pasted) rebuildKeyboard() else openClipboard()
            })
        })

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val latestClipboard = clipboardManager.latestText()
        val history = clipboardManager.getHistory().filterNot { it == latestClipboard }

        latestClipboard?.let { latest ->
            grid.addView(renderer.sheetItem("📌  آخر نسخة: ${clipboardManager.preview(latest, 34)}") {
                if (pasteEntry(clipboardManager.latestText(), allowSystemFallback = true)) {
                    rebuildKeyboard()
                }
            })
        }

        if (history.isNotEmpty()) {
            grid.addView(renderer.sheetItem("🗑  مسح السجل") {
                clipboardManager.clearHistory()
                openClipboard()
            })
            history.take(30).chunked(2).forEach { pair ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                }
                pair.forEach { entry ->
                    val cell = renderer.sheetItem(clipboardManager.preview(entry, 20)) {
                        if (pasteEntry(entry, allowSystemFallback = false)) rebuildKeyboard()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                            setMargins(dp(2), dp(2), dp(2), dp(2))
                        }
                    }
                    cell.setOnLongClickListener {
                        tapFeedback(cell)
                        clipboardManager.removeEntry(entry)
                        openClipboard()
                        true
                    }
                    tapFeedback(cell)
                    row.addView(cell)
                }
                if (pair.size == 1) {
                    row.addView(android.view.View(this@ZakhrafaKeyboardService).apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
                    })
                }
                grid.addView(row)
            }
        } else if (latestClipboard == null) {
            grid.addView(TextView(this).apply {
                text = "لا يوجد نسخ محفوظة"
                textSize = 14f
                setTextColor(currentTheme.toolbarTextColor)
                gravity = Gravity.CENTER
                setPadding(0, dp(16), 0, dp(16))
            })
        }

        val scrollView = android.widget.ScrollView(this).apply {
            addView(grid)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                minOf(dp(310), (resources.displayMetrics.heightPixels * 0.42f).toInt())
            )
        }
        sheet.addView(scrollView)
        keyboardContainer.addView(sheet)
    }

    /**
     * Pastes [text] with a clear failure path. History entries may never fall back
     * to the system paste — that could silently paste a different clip than the one
     * the user tapped — while the "paste" buttons may, because their intent is the
     * current system clipboard anyway.
     */
    private fun pasteEntry(text: String?, allowSystemFallback: Boolean): Boolean {
        if (text != null && clipboardManager.pasteFromHistory(text)) return true
        if (allowSystemFallback) {
            val viaSystem = runCatching {
                currentInputConnection?.performContextMenuAction(android.R.id.paste) == true
            }.getOrDefault(false)
            if (viaSystem) return true
        }
        android.widget.Toast.makeText(this, "تعذر اللصق", android.widget.Toast.LENGTH_SHORT).show()
        return false
    }

    /** Repaints the clipboard sheet after a clip change without touching other sheets. */
    internal fun refreshClipboardSheetIfOpen() {
        if (!clipboardSheetOpen || !::rootLayout.isInitialized) return
        rootLayout.post {
            if (clipboardSheetOpen && ::keyboardContainer.isInitialized && ::renderer.isInitialized) {
                openClipboard()
            }
        }
    }

    private fun loadSettings(applyDefaultLanguage: Boolean) {
        val settings = if (::settingsRepository.isInitialized) settingsRepository.read()
        else KeyboardSettingsRepository(this).read()
        val requestedTheme = settings.theme()
        // Older builds exposed Royal without a reward gate. Do not silently keep a
        // rewarded theme selected after the five-theme catalogue migration.
        currentTheme = if (requestedTheme.isRewarded && !AdManager.isPremiumThemeUnlocked(this, requestedTheme.name)) {
            Themes.pearl
        } else {
            requestedTheme
        }
        keyboardPrefs = KeyboardPrefs(
            keyHeightDp = settings.keyHeightDp,
            haptic = settings.haptic,
            sound = settings.sound,
            numberRow = settings.numberRow,
            suggestionCount = settings.suggestionCount,
            labelScale = settings.labelScale,
            wideSpacebar = settings.wideSpacebar,
            backgroundUri = settings.backgroundUri,
            defaultLanguage = settings.defaultLanguage,
            showStyleSuggestions = settings.showStyleSuggestions
        )
        if (applyDefaultLanguage) {
            mode = if (keyboardPrefs.defaultLanguage == "en") LayoutMode.ENGLISH else LayoutMode.ARABIC
            lastTextMode = mode
        }
    }

    override fun onDestroy() {
        stopDeleteRepeat()
        repeatHandler.removeCallbacksAndMessages(null)
        if (::suggestions.isInitialized) suggestions.close()
        if (::clipboardManager.isInitialized) clipboardManager.stop()
        if (instance === this) instance = null
        super.onDestroy()
    }
}
