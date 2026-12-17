package com.zakhrafa.keyboard

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The whole key grid drawn by a single View.
 *
 * The previous keyboard inflated a FrameLayout + one or two TextViews per key
 * (~50 views) and threw them all away on every shift/page change. Drawing on one
 * canvas makes shift, page and theme changes a plain invalidate(), and owning the
 * touch stream lets fast two-thumb typing commit every key (a new finger landing
 * commits the key still held by the other one, like mainstream keyboards).
 */
internal class KeyboardView(private val svc: ZakhrafaKeyboardService) : View(svc) {

    internal enum class Kind { CHAR, SPACE, DELETE, SHIFT, ENTER, GLOBE, EMOJI, MODE }

    private class KeyBox(val spec: KeyboardLayouts.KeySpec, val kind: Kind, val rect: RectF)

    private class Pointer(val id: Int, var key: KeyBox, val downX: Float, val downY: Float) {
        var consumed = false
        var longPressed = false
        var spaceStep = 0
        var spaceMoved = false
        var slideDelete = false
    }

    private var rows: List<List<KeyboardLayouts.KeySpec>> = emptyList()
    private val keys = mutableListOf<KeyBox>()
    private val pointers = LinkedHashMap<Int, Pointer>()
    private val pressed = HashSet<KeyBox>()
    private val timer = Handler(Looper.getMainLooper())
    private var longPressRunnable: Runnable? = null
    private var deleteRunnable: Runnable? = null

    // Variant (long-press) popup state.
    private var variantWindow: PopupWindow? = null
    private var variantOwner: Pointer? = null
    private var variantChoices: List<Pair<TextView, String>> = emptyList()
    private var variantCols = 1
    private var variantCell = 0f
    private var variantLeft = 0f
    private var variantTop = 0f
    private var variantRows = 1
    private var variantSelected = 0

    // Key preview bubble.
    private var previewWindow: PopupWindow? = null
    private var previewLabel: TextView? = null

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.RIGHT }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconPath = Path()
    private val tmpRect = RectF()
    private val textBounds = Rect()

    private val regularFace: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    private val mediumFace: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    private val a11y = KeyAccessibility()

    /** True when a photo sits behind the keys, so keys are drawn slightly translucent. */
    var hasBackgroundImage = false
        set(value) { field = value; invalidate() }

    init {
        ViewCompat.setAccessibilityDelegate(this, a11y)
        isHapticFeedbackEnabled = true
        setBackgroundColor(Color.TRANSPARENT)
    }

    fun setRows(newRows: List<List<KeyboardLayouts.KeySpec>>) {
        val heightChanged = newRows.size != rows.size
        rows = newRows
        dismissPopups()
        cancelTimers()
        pointers.clear()
        pressed.clear()
        if (width > 0) layoutKeys(width)
        if (heightChanged) requestLayout()
        a11y.invalidateRoot()
        invalidate()
    }

    // ─── Layout ─────────────────────────────────────────────────

    private fun slotHeight(): Int = svc.keySizePx() + svc.dp(4)
    private fun padTop(): Int = svc.dp(4)
    private fun padBottom(): Int = svc.dp(6)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = padTop() + rows.size * slotHeight() + padBottom()
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutKeys(w)
    }

    private fun kindOf(spec: KeyboardLayouts.KeySpec): Kind = when {
        spec.output == " " && spec.action == null -> Kind.SPACE
        spec.label == "⌫" -> Kind.DELETE
        spec.label == "⇧" -> Kind.SHIFT
        spec.label == "🌐" -> Kind.GLOBE
        spec.label == "😊" -> Kind.EMOJI
        spec.special && spec.label in ENTER_LABELS -> Kind.ENTER
        spec.action != null -> Kind.MODE
        else -> Kind.CHAR
    }

    private fun layoutKeys(width: Int) {
        keys.clear()
        if (width <= 0 || rows.isEmpty()) return
        val sidePad = svc.dp(3).toFloat()
        val available = width - sidePad * 2
        val hInset = svc.dp(3).toFloat()
        val vInset = svc.dp(3).toFloat()
        // Pure character rows that are slightly shorter than the widest one (QWERTY's
        // "asdf" row) keep the standard key width and are centred, instead of
        // stretching their keys wider than the rows around them.
        val charRowWeights = rows.filter { row -> row.none { it.special } }
            .map { row -> row.sumOf { it.weight.toDouble() }.toFloat() }
        val reference = charRowWeights.maxOrNull() ?: 0f
        var top = padTop().toFloat()
        val slot = slotHeight().toFloat()
        rows.forEach { row ->
            val total = row.sumOf { it.weight.toDouble() }.toFloat().coerceAtLeast(0.01f)
            val allChars = row.none { it.special }
            val allDigits = row.all { k -> k.label.length == 1 && k.label[0].isDigit() }
            val centred = allChars && !allDigits && reference - total in 0.01f..1.5f
            val unit = if (centred) available / reference else available / total
            var x = sidePad + if (centred) (available - unit * total) / 2f else 0f
            row.forEach { spec ->
                val w = unit * spec.weight
                keys += KeyBox(
                    spec,
                    kindOf(spec),
                    RectF(x + hInset, top + vInset, x + w - hInset, top + slot - vInset)
                )
                x += w
            }
            top += slot
        }
    }

    private fun keyAt(x: Float, y: Float): KeyBox? {
        keys.firstOrNull { it.rect.contains(x, y) }?.let { return it }
        // Gaps between keys belong to the nearest key on the same row band.
        var best: KeyBox? = null
        var bestDistance = Float.MAX_VALUE
        keys.forEach { key ->
            val dx = if (x < key.rect.left) key.rect.left - x else if (x > key.rect.right) x - key.rect.right else 0f
            val dy = if (y < key.rect.top) key.rect.top - y else if (y > key.rect.bottom) y - key.rect.bottom else 0f
            val d = dx * dx + dy * dy * 4f
            if (d < bestDistance) { bestDistance = d; best = key }
        }
        return best?.takeIf { bestDistance < svc.dp(24).let { it * it }.toFloat() }
    }

    // ─── Drawing ────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val theme = svc.currentTheme
        val radius = svc.dp(9).toFloat()
        val dark = isDark(theme.background)
        val shadow = if (dark) 0x66000000 else 0x24000000
        val shadowOffset = svc.dp(1).toFloat() * 1.4f
        val alpha = if (hasBackgroundImage) 0xE0 else 0xFF
        keys.forEach { key ->
            val r = key.rect
            val isPressed = key in pressed
            val base = when (key.kind) {
                Kind.ENTER -> theme.primaryColor
                Kind.CHAR, Kind.SPACE -> theme.keyBackground
                else -> theme.specialKeyBackground
            }
            val fill = when {
                !isPressed -> base
                key.kind == Kind.ENTER -> blend(base, if (dark) Color.WHITE else Color.BLACK, 0.18f)
                key.kind == Kind.CHAR || key.kind == Kind.SPACE -> theme.specialKeyBackground
                else -> blend(base, theme.primaryColor, 0.35f)
            }
            if (!isPressed) {
                fillPaint.color = shadow
                tmpRect.set(r.left, r.top + shadowOffset, r.right, r.bottom + shadowOffset)
                canvas.drawRoundRect(tmpRect, radius, radius, fillPaint)
            }
            fillPaint.color = withAlpha(fill, alpha)
            canvas.drawRoundRect(r, radius, radius, fillPaint)
            drawContent(canvas, key)
        }
    }

    private fun drawContent(canvas: Canvas, key: KeyBox) {
        val theme = svc.currentTheme
        val r = key.rect
        val cx = r.centerX()
        val cy = r.centerY()
        val iconSize = min(min(r.height(), r.width()) * 0.44f, svc.dp(22).toFloat())
        val specialColor = theme.toolbarTextColor
        iconPaint.strokeWidth = svc.dp(1).toFloat() * 1.9f
        when (key.kind) {
            Kind.DELETE -> drawDelete(canvas, cx, cy, iconSize, specialColor)
            Kind.SHIFT -> drawShift(canvas, cx, cy, iconSize, if (svc.englishShifted) theme.primaryColor else specialColor)
            Kind.GLOBE -> drawGlobe(canvas, cx, cy, iconSize * 0.92f, specialColor)
            Kind.EMOJI -> drawEmoji(canvas, cx, cy, iconSize * 0.92f, specialColor)
            Kind.ENTER -> drawEnter(canvas, key.spec.label, cx, cy, iconSize, contrastOn(theme.primaryColor))
            Kind.SPACE -> {
                textPaint.typeface = mediumFace
                textPaint.textSize = sp(12.5f)
                textPaint.color = withAlpha(theme.keyTextColor, 0x99)
                drawCenteredText(canvas, svc.spaceBarLabel(), cx, cy)
            }
            Kind.MODE -> {
                textPaint.typeface = mediumFace
                textPaint.textSize = sp(14f) * scale()
                textPaint.color = specialColor
                drawCenteredText(canvas, key.spec.label, cx, cy)
            }
            Kind.CHAR -> {
                val label = key.spec.label
                val single = label.codePointCount(0, label.length) == 1
                val digit = single && label[0].isDigit()
                val latin = single && (label[0] in 'a'..'z' || label[0] in 'A'..'Z')
                textPaint.typeface = regularFace
                textPaint.textSize = when {
                    digit -> sp(19f)
                    !single -> sp(16f)
                    latin -> sp(22f)
                    else -> sp(23f)
                } * scale()
                textPaint.color = theme.keyTextColor
                drawCenteredText(canvas, label, cx, cy)
                svc.layouts.longPressHint(key.spec)?.let { hint ->
                    hintPaint.typeface = regularFace
                    hintPaint.textSize = sp(10f)
                    hintPaint.color = withAlpha(theme.keyTextColor, 0x80)
                    canvas.drawText(hint, r.right - svc.dp(5), r.top + sp(10f) + svc.dp(2), hintPaint)
                }
            }
        }
    }

    private fun drawCenteredText(canvas: Canvas, text: String, cx: Float, cy: Float) {
        val fm = textPaint.fontMetrics
        canvas.drawText(text, cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
    }

    private fun drawDelete(c: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
        val w = s * 1.15f
        val h = s * 0.78f
        val left = cx - w / 2f
        iconPaint.color = color
        iconPaint.style = Paint.Style.STROKE
        iconPath.reset()
        iconPath.moveTo(left, cy)
        iconPath.lineTo(left + h / 2f, cy - h / 2f)
        iconPath.lineTo(cx + w / 2f, cy - h / 2f)
        iconPath.lineTo(cx + w / 2f, cy + h / 2f)
        iconPath.lineTo(left + h / 2f, cy + h / 2f)
        iconPath.close()
        c.drawPath(iconPath, iconPaint)
        val xc = cx + w * 0.12f
        val arm = h * 0.2f
        c.drawLine(xc - arm, cy - arm, xc + arm, cy + arm, iconPaint)
        c.drawLine(xc - arm, cy + arm, xc + arm, cy - arm, iconPaint)
    }

    private fun drawShift(c: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
        val half = s / 2f
        iconPaint.color = color
        iconPath.reset()
        iconPath.moveTo(cx, cy - half)
        iconPath.lineTo(cx + half, cy + half * 0.05f)
        iconPath.lineTo(cx + half * 0.45f, cy + half * 0.05f)
        iconPath.lineTo(cx + half * 0.45f, cy + half * 0.7f)
        iconPath.lineTo(cx - half * 0.45f, cy + half * 0.7f)
        iconPath.lineTo(cx - half * 0.45f, cy + half * 0.05f)
        iconPath.lineTo(cx - half, cy + half * 0.05f)
        iconPath.close()
        iconPaint.style = if (svc.englishShifted) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
        c.drawPath(iconPath, iconPaint)
        iconPaint.style = Paint.Style.STROKE
        if (svc.englishCapsLock) {
            c.drawLine(cx - half * 0.55f, cy + half * 1.05f, cx + half * 0.55f, cy + half * 1.05f, iconPaint)
        }
    }

    private fun drawGlobe(c: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
        val r = s / 2f
        iconPaint.color = color
        iconPaint.style = Paint.Style.STROKE
        c.drawCircle(cx, cy, r, iconPaint)
        tmpRect.set(cx - r * 0.45f, cy - r, cx + r * 0.45f, cy + r)
        c.drawOval(tmpRect, iconPaint)
        c.drawLine(cx - r, cy, cx + r, cy, iconPaint)
    }

    private fun drawEmoji(c: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
        val r = s / 2f
        iconPaint.color = color
        iconPaint.style = Paint.Style.STROKE
        c.drawCircle(cx, cy, r, iconPaint)
        fillPaint.color = color
        c.drawCircle(cx - r * 0.36f, cy - r * 0.22f, r * 0.11f, fillPaint)
        c.drawCircle(cx + r * 0.36f, cy - r * 0.22f, r * 0.11f, fillPaint)
        tmpRect.set(cx - r * 0.5f, cy - r * 0.35f, cx + r * 0.5f, cy + r * 0.55f)
        c.drawArc(tmpRect, 25f, 130f, false, iconPaint)
    }

    private fun drawEnter(c: Canvas, label: String, cx: Float, cy: Float, s: Float, color: Int) {
        val h = s / 2f
        iconPaint.color = color
        iconPaint.style = Paint.Style.STROKE
        when (label) {
            "➤" -> {
                iconPath.reset()
                iconPath.moveTo(cx - h, cy - h * 0.85f)
                iconPath.lineTo(cx + h, cy)
                iconPath.lineTo(cx - h, cy + h * 0.85f)
                iconPath.lineTo(cx - h * 0.55f, cy)
                iconPath.close()
                iconPaint.style = Paint.Style.FILL_AND_STROKE
                c.drawPath(iconPath, iconPaint)
            }
            "⌕" -> {
                c.drawCircle(cx - h * 0.2f, cy - h * 0.2f, h * 0.6f, iconPaint)
                c.drawLine(cx + h * 0.25f, cy + h * 0.25f, cx + h * 0.85f, cy + h * 0.85f, iconPaint)
            }
            "✓" -> {
                iconPath.reset()
                iconPath.moveTo(cx - h * 0.85f, cy)
                iconPath.lineTo(cx - h * 0.25f, cy + h * 0.6f)
                iconPath.lineTo(cx + h * 0.85f, cy - h * 0.55f)
                c.drawPath(iconPath, iconPaint)
            }
            "→" -> {
                c.drawLine(cx - h * 0.85f, cy, cx + h * 0.85f, cy, iconPaint)
                c.drawLine(cx + h * 0.85f, cy, cx + h * 0.3f, cy - h * 0.55f, iconPaint)
                c.drawLine(cx + h * 0.85f, cy, cx + h * 0.3f, cy + h * 0.55f, iconPaint)
            }
            else -> {
                // Return arrow ⏎
                iconPath.reset()
                iconPath.moveTo(cx + h * 0.85f, cy - h * 0.75f)
                iconPath.lineTo(cx + h * 0.85f, cy + h * 0.2f)
                iconPath.lineTo(cx - h * 0.85f, cy + h * 0.2f)
                c.drawPath(iconPath, iconPaint)
                c.drawLine(cx - h * 0.85f, cy + h * 0.2f, cx - h * 0.35f, cy - h * 0.3f, iconPaint)
                c.drawLine(cx - h * 0.85f, cy + h * 0.2f, cx - h * 0.35f, cy + h * 0.7f, iconPaint)
            }
        }
        iconPaint.style = Paint.Style.STROKE
    }

    // ─── Touch ──────────────────────────────────────────────────

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                val x = event.getX(index)
                val y = event.getY(index)
                val key = keyAt(x, y) ?: return true
                // A new finger landing finishes the key the other finger still holds,
                // so rolling two-thumb typing never drops or reorders letters.
                pointers.values.toList().forEach { other ->
                    if (!other.consumed && !other.longPressed && other.key.kind == Kind.CHAR) {
                        fire(other)
                        release(other)
                    }
                }
                val pointer = Pointer(event.getPointerId(index), key, x, y)
                pointers[pointer.id] = pointer
                press(pointer)
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until event.pointerCount) {
                    val pointer = pointers[event.getPointerId(i)] ?: continue
                    move(pointer, event.getX(i), event.getY(i))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val index = event.actionIndex
                val pointer = pointers[event.getPointerId(index)]
                if (pointer != null) {
                    up(pointer, event.getX(index), event.getY(index))
                    release(pointer)
                }
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    pointers.values.toList().forEach { release(it) }
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                pointers.values.toList().forEach { release(it) }
                dismissPopups()
            }
        }
        return true
    }

    private fun press(p: Pointer) {
        pressed += p.key
        invalidate()
        svc.tapFeedback(this)
        when (p.key.kind) {
            Kind.CHAR -> {
                showPreview(p.key)
                if (p.key.spec.longPress.isNotEmpty()) scheduleLongPress(p, LONG_PRESS_MS)
            }
            Kind.DELETE -> {
                // Delete fires on touch-down, then auto-repeats while held.
                svc.deleteOne()
                p.consumed = true
                startDeleteRepeat(p)
            }
            Kind.SPACE, Kind.GLOBE -> scheduleLongPress(p, SPACE_LONG_PRESS_MS)
            else -> Unit
        }
    }

    private fun move(p: Pointer, x: Float, y: Float) {
        if (variantOwner === p) {
            updateVariantSelection(x, y)
            return
        }
        when (p.key.kind) {
            Kind.SPACE -> {
                val step = ((x - p.downX) / svc.dp(14)).toInt()
                if (step != p.spaceStep) {
                    cancelKeyLongPress()
                    svc.moveCursor(step - p.spaceStep)
                    p.spaceStep = step
                    p.spaceMoved = true
                }
            }
            Kind.DELETE -> {
                if (!p.slideDelete && p.downX - x > svc.dp(36)) {
                    p.slideDelete = true
                    restartDeleteRepeat(p, 40L)
                }
            }
            Kind.CHAR -> {
                if (p.longPressed) return
                val now = keyAt(x, y)
                if (now != null && now !== p.key && now.kind == Kind.CHAR &&
                    (abs(x - p.downX) > svc.dp(8) || abs(y - p.downY) > svc.dp(8))
                ) {
                    // Finger slid to a neighbouring letter before lifting: type that one.
                    pressed -= p.key
                    p.key = now
                    pressed += now
                    cancelKeyLongPress()
                    showPreview(now)
                    if (now.spec.longPress.isNotEmpty()) scheduleLongPress(p, LONG_PRESS_MS)
                    invalidate()
                }
            }
            else -> Unit
        }
    }

    private fun up(p: Pointer, x: Float, y: Float) {
        if (variantOwner === p) {
            val value = variantChoices.getOrNull(variantSelected)?.second
            dismissPopups()
            if (value != null) svc.commitKey(value)
            p.consumed = true
            return
        }
        if (p.consumed || p.longPressed) return
        when (p.key.kind) {
            Kind.SPACE -> if (!p.spaceMoved) svc.onSpaceTap()
            Kind.SHIFT -> svc.onShiftTap()
            Kind.DELETE -> Unit
            else -> {
                val inside = p.key.rect.let { r ->
                    x >= r.left - svc.dp(20) && x <= r.right + svc.dp(20) &&
                        y >= r.top - svc.dp(30) && y <= r.bottom + svc.dp(30)
                }
                if (inside || p.key.kind == Kind.CHAR) fire(p)
            }
        }
        p.consumed = true
    }

    private fun fire(p: Pointer) {
        if (p.consumed) return
        p.consumed = true
        val spec = p.key.spec
        spec.action?.invoke() ?: svc.commitKey(spec.output)
    }

    private fun release(p: Pointer) {
        pointers.remove(p.id)
        pressed -= p.key
        if (variantOwner === p) {
            // Finger left without choosing; keep nothing half-open.
            dismissPopups()
        }
        if (pointers.isEmpty()) {
            cancelTimers()
            dismissPreview()
        } else if (p.key.kind == Kind.DELETE) {
            stopDeleteRepeat()
        }
        invalidate()
    }

    private fun scheduleLongPress(p: Pointer, delay: Long) {
        cancelKeyLongPress()
        longPressRunnable = Runnable {
            if (pointers[p.id] !== p || p.consumed) return@Runnable
            p.longPressed = true
            svc.tapFeedback(this)
            when (p.key.kind) {
                Kind.SPACE, Kind.GLOBE -> {
                    if (!p.spaceMoved) svc.showInputMethodPicker()
                    p.consumed = true
                }
                Kind.CHAR -> {
                    dismissPreview()
                    val variants = p.key.spec.longPress
                    if (variants.size == 1) {
                        svc.commitKey(variants.first())
                        p.consumed = true
                    } else if (!showVariants(p, variants)) {
                        svc.commitKey(variants.first())
                        p.consumed = true
                    }
                }
                else -> Unit
            }
        }
        timer.postDelayed(longPressRunnable!!, delay)
    }

    private fun cancelKeyLongPress() {
        longPressRunnable?.let { timer.removeCallbacks(it) }
        longPressRunnable = null
    }

    private fun startDeleteRepeat(p: Pointer) = restartDeleteRepeat(p, DELETE_REPEAT_START_MS)

    private fun restartDeleteRepeat(p: Pointer, initialDelay: Long) {
        stopDeleteRepeat()
        val startedAt = SystemClock.uptimeMillis()
        deleteRunnable = object : Runnable {
            override fun run() {
                if (pointers[p.id] !== p) return
                svc.deleteOne()
                // Accelerate the longer Backspace is held.
                val held = SystemClock.uptimeMillis() - startedAt
                val next = when {
                    p.slideDelete -> 35L
                    held > 1500 -> 35L
                    held > 700 -> 50L
                    else -> 70L
                }
                timer.postDelayed(this, next)
            }
        }
        timer.postDelayed(deleteRunnable!!, initialDelay)
    }

    private fun stopDeleteRepeat() {
        deleteRunnable?.let { timer.removeCallbacks(it) }
        deleteRunnable = null
    }

    private fun cancelTimers() {
        cancelKeyLongPress()
        stopDeleteRepeat()
    }

    // ─── Popups ─────────────────────────────────────────────────

    private fun showPreview(key: KeyBox) {
        if (!isAttachedToWindow) return
        val theme = svc.currentTheme
        val size = (key.rect.width() * 1.25f).toInt().coerceIn(svc.dp(46), svc.dp(70))
        val height = (key.rect.height() * 1.1f).toInt().coerceAtLeast(svc.dp(52))
        val label = previewLabel ?: TextView(svc).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            previewLabel = this
        }
        label.text = key.spec.label
        label.typeface = regularFace
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (key.spec.label.length > 1) 22f else 30f)
        label.setTextColor(theme.keyTextColor)
        label.background = svcRounded(theme.keyBackground, svc.dp(12).toFloat(), theme.borderColor)
        val window = previewWindow ?: PopupWindow(label, size, height, false).apply {
            isTouchable = false
            isOutsideTouchable = false
            isClippingEnabled = false
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = svc.dp(8).toFloat()
            previewWindow = this
        }
        val xOff = (key.rect.centerX() - size / 2f).toInt()
        val yOff = (key.rect.top - height - svc.dp(4) - this.height).toInt()
        try {
            if (window.isShowing) window.update(this, xOff, yOff, size, height)
            else window.showAsDropDown(this, xOff, yOff, Gravity.NO_GRAVITY)
        } catch (_: Exception) {}
    }

    private fun dismissPreview() {
        try { previewWindow?.dismiss() } catch (_: Exception) {}
    }

    private fun showVariants(p: Pointer, variants: List<String>): Boolean {
        if (!isAttachedToWindow) return false
        val theme = svc.currentTheme
        val diacritics = variants.all { it in ARABIC_DIACRITIC_VARIANTS }
        val cols = min(variants.size, if (diacritics) 3 else 6)
        val rowsCount = (variants.size + cols - 1) / cols
        val cell = svc.dp(if (diacritics) 52 else 46)
        val pad = svc.dp(6)
        val content = LinearLayout(svc).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(pad, pad, pad, pad)
            background = svcRounded(theme.surface, svc.dp(14).toFloat(), theme.borderColor)
        }
        val choices = mutableListOf<Pair<TextView, String>>()
        variants.chunked(cols).forEach { group ->
            content.addView(LinearLayout(svc).apply {
                orientation = LinearLayout.HORIZONTAL
                group.forEach { value ->
                    val tv = TextView(svc).apply {
                        text = if (diacritics) "◌$value" else value
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        typeface = regularFace
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (value.length > 1) 18f else 24f)
                        setTextColor(theme.keyTextColor)
                        layoutParams = LinearLayout.LayoutParams(cell, cell)
                    }
                    choices += tv to value
                    addView(tv)
                }
            })
        }
        val popupW = cols * cell + pad * 2
        val popupH = rowsCount * cell + pad * 2
        val left = (p.key.rect.centerX() - popupW / 2f).coerceIn(0f, max(0f, width - popupW.toFloat()))
        val top = p.key.rect.top - popupH - svc.dp(4)
        val window = PopupWindow(content, popupW, popupH, false).apply {
            isTouchable = false
            isClippingEnabled = false
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = svc.dp(10).toFloat()
        }
        return try {
            window.showAsDropDown(this, left.toInt(), (top - height).toInt(), Gravity.NO_GRAVITY)
            variantWindow = window
            variantOwner = p
            variantChoices = choices
            variantCols = cols
            variantRows = rowsCount
            variantCell = cell.toFloat()
            variantLeft = left + pad
            variantTop = top + pad
            // Start on the choice closest to the finger.
            updateVariantSelection(p.downX, p.key.rect.top)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun updateVariantSelection(x: Float, y: Float) {
        if (variantChoices.isEmpty()) return
        val col = ((x - variantLeft) / variantCell).toInt().coerceIn(0, variantCols - 1)
        val row = ((y - variantTop) / variantCell).toInt().coerceIn(0, variantRows - 1)
        val index = (row * variantCols + col).coerceIn(0, variantChoices.size - 1)
        if (index == variantSelected && variantChoices[index].first.background != null) return
        variantSelected = index
        val theme = svc.currentTheme
        variantChoices.forEachIndexed { i, (tv, _) ->
            if (i == index) {
                tv.background = svcRounded(theme.primaryColor, svc.dp(10).toFloat(), theme.primaryColor)
                tv.setTextColor(contrastOn(theme.primaryColor))
            } else {
                tv.background = null
                tv.setTextColor(theme.keyTextColor)
            }
        }
    }

    fun dismissPopups() {
        dismissPreview()
        try { variantWindow?.dismiss() } catch (_: Exception) {}
        variantWindow = null
        variantOwner = null
        variantChoices = emptyList()
    }

    override fun onDetachedFromWindow() {
        cancelTimers()
        dismissPopups()
        super.onDetachedFromWindow()
    }

    // ─── Accessibility ──────────────────────────────────────────

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        a11y.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    private inner class KeyAccessibility : ExploreByTouchHelper(this@KeyboardView) {
        override fun getVirtualViewAt(x: Float, y: Float): Int {
            val key = keyAt(x, y) ?: return ExploreByTouchHelper.INVALID_ID
            return keys.indexOf(key)
        }

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
            keys.indices.forEach { virtualViewIds.add(it) }
        }

        override fun onPopulateNodeForVirtualView(id: Int, node: AccessibilityNodeInfoCompat) {
            val key = keys.getOrNull(id)
            if (key == null) {
                node.contentDescription = ""
                node.setBoundsInParent(Rect(0, 0, 1, 1))
                return
            }
            node.contentDescription = describe(key)
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
            key.rect.round(textBounds)
            node.setBoundsInParent(Rect(textBounds))
        }

        override fun onPerformActionForVirtualView(id: Int, action: Int, arguments: Bundle?): Boolean {
            val key = keys.getOrNull(id) ?: return false
            if (action != AccessibilityNodeInfoCompat.ACTION_CLICK) return false
            when (key.kind) {
                Kind.SPACE -> svc.onSpaceTap()
                Kind.SHIFT -> svc.onShiftTap()
                Kind.DELETE -> svc.deleteOne()
                else -> key.spec.action?.invoke() ?: svc.commitKey(key.spec.output)
            }
            return true
        }
    }

    private fun describe(key: KeyBox): String = when (key.kind) {
        Kind.SPACE -> "مسافة"
        Kind.DELETE -> "حذف"
        Kind.SHIFT -> if (svc.englishCapsLock) "تثبيت الأحرف الكبيرة" else "Shift"
        Kind.GLOBE -> "تغيير اللغة"
        Kind.EMOJI -> "رموز ووجوه"
        Kind.ENTER -> when (key.spec.label) {
            "➤" -> "إرسال"
            "⌕" -> "بحث"
            "✓" -> "تم"
            "→" -> "التالي"
            else -> "إدخال"
        }
        else -> when (key.spec.label) {
            "ّ" -> "شدة"
            "َ" -> "فتحة"
            "ُ" -> "ضمة"
            "ِ" -> "كسرة"
            "ْ" -> "سكون"
            else -> key.spec.label
        }
    }

    // ─── Helpers ────────────────────────────────────────────────

    private fun scale(): Float = svc.keyboardPrefs.labelScale / 100f

    private fun sp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

    private fun svcRounded(color: Int, radius: Float, stroke: Int) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
            setStroke(svc.dp(1), stroke)
        }

    companion object {
        private const val LONG_PRESS_MS = 320L
        private const val SPACE_LONG_PRESS_MS = 550L
        private const val DELETE_REPEAT_START_MS = 380L
        private val ENTER_LABELS = setOf("⏎", "➤", "⌕", "✓", "→")

        fun isDark(color: Int): Boolean = luminance(color) < 0.45f

        fun luminance(color: Int): Float =
            (0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)) / 255f

        fun contrastOn(color: Int): Int =
            if (luminance(color) > 0.6f) Color.parseColor("#1B1F24") else Color.WHITE

        fun withAlpha(color: Int, alpha: Int): Int =
            Color.argb(alpha * Color.alpha(color) / 255, Color.red(color), Color.green(color), Color.blue(color))

        fun blend(a: Int, b: Int, t: Float): Int = Color.argb(
            Color.alpha(a),
            (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
        )
    }
}
