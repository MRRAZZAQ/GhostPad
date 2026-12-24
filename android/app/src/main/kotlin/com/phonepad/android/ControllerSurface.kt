package com.phonepad.android

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.LinearGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import phonepad.input.GamepadInputState
import phonepad.settings.ControlPlacement
import phonepad.settings.ControllerPreferences
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/** PUBG-style drag and resize editor with persistent placements for each control. */
class ControllerSurface(
    context: Context,
    private val input: GamepadInputState,
    private val preferences: ControllerPreferences
) : View(context) {
    private enum class Target { LEFT_STICK, RIGHT_STICK, DPAD, A, B, X, Y, LB, RB, BACK, START, LT, RT, LEFT_CLICK, RIGHT_CLICK }
    private data class Point(val x: Float, val y: Float)

    private val defaults = linkedMapOf(
        Target.LEFT_STICK to Point(.17f, .69f),
        Target.RIGHT_STICK to Point(.63f, .69f),
        Target.DPAD to Point(.39f, .69f),
        Target.A to Point(.87f, .57f),
        Target.B to Point(.95f, .45f),
        Target.X to Point(.79f, .45f),
        Target.Y to Point(.87f, .33f),
        Target.LB to Point(.17f, .16f),
        Target.RB to Point(.83f, .16f),
        Target.BACK to Point(.45f, .15f),
        Target.START to Point(.55f, .15f),
        Target.LT to Point(.34f, .16f),
        Target.RT to Point(.66f, .16f),
        Target.LEFT_CLICK to Point(.28f, .90f),
        Target.RIGHT_CLICK to Point(.72f, .90f)
    )
    private val centers = mutableMapOf<Target, Point>()
    private val sizes = mutableMapOf<Target, Int>()
    private val hidden = mutableSetOf<Target>()
    private val pointers = mutableMapOf<Int, Target>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = mutableMapOf<Target, RectF>()
    private var leftPoint = Point(0f, 0f)
    private var rightPoint = Point(0f, 0f)
    private var leftTrigger = 0f
    private var rightTrigger = 0f
    private var editing = false
    private var selected: Target = Target.A
    private var editPointer = -1
    private var lastEditX = 0f
    private var lastEditY = 0f

    var onSelectionChanged: ((String, Int) -> Unit)? = null

    init {
        for ((target, point) in defaults) {
            val saved = preferences.readControlPlacement(target.name, point.x, point.y)
            centers[target] = Point(saved.x, saved.y)
            sizes[target] = saved.sizePercent
            if (!saved.visible) hidden.add(target)
        }
        isFocusable = true
        contentDescription = "Ghostpad multitouch game controller"
    }

    fun setLayoutEditing(enabled: Boolean) {
        if (editing == enabled) return
        if (!enabled) releaseAll()
        editing = enabled
        if (editing) notifySelection()
        postInvalidateOnAnimation()
    }

    fun isLayoutEditing(): Boolean = editing

    fun selectedLabel(): String = label(selected)

    fun selectedSizePercent(): Int = sizes[selected] ?: 100

    fun isSelectedVisible(): Boolean = !hidden.contains(selected)

    fun toggleSelectedVisibility() {
        if (hidden.contains(selected)) hidden.remove(selected) else hidden.add(selected)
        if (hidden.contains(selected)) releaseTarget(selected)
        persist(selected)
        postInvalidateOnAnimation()
        notifySelection()
    }

    fun layoutSnapshot(): Map<String, ControlPlacement> = defaults.keys.associate { target ->
        val point = centers.getValue(target)
        target.name to ControlPlacement(point.x, point.y, sizes[target] ?: 100, !hidden.contains(target))
    }

    fun reloadLayoutFromPreferences() {
        reset()
        hidden.clear()
        for ((target, point) in defaults) {
            val saved = preferences.readControlPlacement(target.name, point.x, point.y)
            centers[target] = Point(saved.x, saved.y)
            sizes[target] = saved.sizePercent
            if (!saved.visible) hidden.add(target)
        }
        postInvalidateOnAnimation()
        notifySelection()
    }

    fun setSelectedSizePercent(value: Int) {
        sizes[selected] = value.coerceIn(50, 200)
        persist(selected)
        postInvalidateOnAnimation()
        notifySelection()
    }

    fun resetLayout() {
        preferences.resetControlLayout(defaults.keys.map(Target::name))
        hidden.clear()
        for ((target, point) in defaults) {
            centers[target] = point
            sizes[target] = 100
            if (preferences.activeProfileName() != "Default") persist(target)
        }
        notifySelection()
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paint.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(),
            intArrayOf(0xFF080D16.toInt(), 0xFF101A28.toInt(), 0xFF080D16.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        val unit = min(width, height).toFloat()
        bounds.clear()
        drawStick(canvas, Target.LEFT_STICK, leftPoint, unit)
        drawStick(canvas, Target.RIGHT_STICK, rightPoint, unit)
        drawDpad(canvas, unit)
        drawButton(canvas, Target.A, "A", 0xFF65C86A.toInt(), .060f, unit)
        drawButton(canvas, Target.B, "B", 0xFFE66B6B.toInt(), .060f, unit)
        drawButton(canvas, Target.X, "X", 0xFF63A8E8.toInt(), .060f, unit)
        drawButton(canvas, Target.Y, "Y", 0xFFE7C65B.toInt(), .060f, unit)
        drawButton(canvas, Target.LB, "LB", 0xFF4D596B.toInt(), .076f, unit)
        drawButton(canvas, Target.RB, "RB", 0xFF4D596B.toInt(), .076f, unit)
        drawButton(canvas, Target.BACK, "BACK", 0xFF596577.toInt(), .061f, unit)
        drawButton(canvas, Target.START, "START", 0xFF596577.toInt(), .061f, unit)
        drawTrigger(canvas, Target.LT, "LT", unit)
        drawTrigger(canvas, Target.RT, "RT", unit)
        drawButton(canvas, Target.LEFT_CLICK, "L3", 0xFF77869A.toInt(), .047f, unit)
        drawButton(canvas, Target.RIGHT_CLICK, "R3", 0xFF77869A.toInt(), .047f, unit)
        if (editing) drawEditorOverlay(canvas, unit) else drawLabel(canvas, "Ghostpad • touch and hold to play", .5f, .96f, 12f)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (editing) {
            handleEditorTouch(event)
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                val id = event.getPointerId(index)
                hitTest(event.getX(index), event.getY(index))?.let { target ->
                    pointers[id] = target
                    applyPointer(target, event.getX(index), event.getY(index))
                }
            }
            MotionEvent.ACTION_MOVE -> for (index in 0 until event.pointerCount) {
                pointers[event.getPointerId(index)]?.let { applyPointer(it, event.getX(index), event.getY(index)) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> release(event.getPointerId(event.actionIndex))
            MotionEvent.ACTION_CANCEL -> releaseAll()
        }
        postInvalidateOnAnimation()
        return true
    }

    fun reset() {
        releaseAll()
        input.setDpad(0)
        input.setStick(true, 0f, 0f)
        input.setStick(false, 0f, 0f)
        input.setTrigger(true, 0f)
        input.setTrigger(false, 0f)
        for (bit in 0..9) input.setButton(1 shl bit, false)
        leftPoint = Point(0f, 0f)
        rightPoint = Point(0f, 0f)
        leftTrigger = 0f
        rightTrigger = 0f
        postInvalidateOnAnimation()
    }

    private fun handleEditorTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                editPointer = -1
                val unit = min(width, height).toFloat()
                val target = centers.keys.minByOrNull { distancePixels(event.x, event.y, centers.getValue(it)) }
                if (target != null && distancePixels(event.x, event.y, centers.getValue(target)) <= unit * .34f) {
                    selected = target
                    editPointer = event.getPointerId(0)
                    lastEditX = event.x
                    lastEditY = event.y
                    notifySelection()
                }
            }
            MotionEvent.ACTION_MOVE -> if (editPointer != -1) {
                val index = event.findPointerIndex(editPointer)
                if (index >= 0) {
                    val x = event.getX(index)
                    val y = event.getY(index)
                    val previous = centers.getValue(selected)
                    val scale = (sizes[selected] ?: 100) / 100f
                    val marginX = (min(width, height) * .11f * scale / width.coerceAtLeast(1)).coerceAtMost(.20f)
                    val marginY = (min(width, height) * .11f * scale / height.coerceAtLeast(1)).coerceAtMost(.20f)
                    centers[selected] = Point(
                        (previous.x + (x - lastEditX) / width.coerceAtLeast(1)).coerceIn(marginX, 1f - marginX),
                        (previous.y + (y - lastEditY) / height.coerceAtLeast(1)).coerceIn(marginY, 1f - marginY)
                    )
                    lastEditX = x
                    lastEditY = y
                    persist(selected)
                    postInvalidateOnAnimation()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> editPointer = -1
        }
    }

    private fun hitTest(x: Float, y: Float): Target? = bounds.entries
        .asSequence()
        .filter { it.value.contains(x, y) }
        .minByOrNull { distancePixels(x, y, centers.getValue(it.key)) }
        ?.key

    private fun applyPointer(target: Target, x: Float, y: Float) {
        val nx = x / width.coerceAtLeast(1)
        val ny = y / height.coerceAtLeast(1)
        val unit = min(width, height).toFloat()
        val scale = (sizes[target] ?: 100) / 100f
        when (target) {
            Target.LEFT_STICK, Target.RIGHT_STICK -> {
                val p = centers.getValue(target)
                val radius = unit * .09f * scale
                val sx = ((x - width * p.x) / radius).coerceIn(-1f, 1f)
                val sy = ((height * p.y - y) / radius).coerceIn(-1f, 1f)
                val knobPoint = Point(
                    (width * p.x + sx * radius) / width.coerceAtLeast(1),
                    (height * p.y - sy * radius) / height.coerceAtLeast(1)
                )
                if (target == Target.LEFT_STICK) { leftPoint = knobPoint; input.setStick(true, sx, sy) }
                else { rightPoint = knobPoint; input.setStick(false, sx, sy) }
            }
            Target.DPAD -> {
                val p = centers.getValue(target)
                val dx = x - width * p.x
                val dy = y - height * p.y
                val radius = unit * .20f * scale
                val deadZone = radius * .28f
                if (hypot(dx, dy) < deadZone) {
                    input.setDpad(0)
                } else if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                    input.setDpad(if (dx > 0f) 6 else 2) // right / left
                } else {
                    input.setDpad(if (dy > 0f) 4 else 8) // down / up
                }
            }
            Target.LT, Target.RT -> {
                val p = centers.getValue(target)
                val range = unit * .20f * scale
                val value = ((height * p.y + range / 2f - y) / range).coerceIn(0f, 1f)
                if (target == Target.LT) { leftTrigger = value; input.setTrigger(true, value) }
                else { rightTrigger = value; input.setTrigger(false, value) }
            }
            else -> buttonMask(target)?.let { input.setButton(it, true) }
        }
    }

    private fun release(id: Int) {
        val target = pointers.remove(id) ?: return
        when (target) {
            Target.LEFT_STICK -> { leftPoint = Point(0f, 0f); input.setStick(true, 0f, 0f) }
            Target.RIGHT_STICK -> { rightPoint = Point(0f, 0f); input.setStick(false, 0f, 0f) }
            Target.DPAD -> input.setDpad(0)
            Target.LT -> { leftTrigger = 0f; input.setTrigger(true, 0f) }
            Target.RT -> { rightTrigger = 0f; input.setTrigger(false, 0f) }
            else -> buttonMask(target)?.let { input.setButton(it, false) }
        }
    }

    private fun releaseTarget(target: Target) {
        pointers.entries.filter { it.value == target }.map { it.key }.forEach(::release)
    }

    private fun releaseAll() = pointers.keys.toList().forEach(::release)

    private fun buttonMask(target: Target): Int? = when (target) {
        Target.A -> 1 shl 0
        Target.B -> 1 shl 1
        Target.X -> 1 shl 2
        Target.Y -> 1 shl 3
        Target.LB -> 1 shl 4
        Target.RB -> 1 shl 5
        Target.BACK -> 1 shl 6
        Target.START -> 1 shl 7
        Target.LEFT_CLICK -> 1 shl 8
        Target.RIGHT_CLICK -> 1 shl 9
        else -> null
    }

    private fun shouldDraw(target: Target): Boolean = editing || !hidden.contains(target)
    private fun beginDraw(target: Target): Boolean {
        if (!shouldDraw(target)) return false
        paint.alpha = if (editing && hidden.contains(target)) 70 else 255
        return true
    }
    private fun endDraw() { paint.alpha = 255 }

    private fun drawStick(canvas: Canvas, target: Target, thumb: Point, unit: Float) {
        if (!beginDraw(target)) return
        val p = centers.getValue(target)
        val cx = width * p.x
        val cy = height * p.y
        val radius = unit * .16f * scale(target)
        paint.color = 0xAA02060B.toInt(); canvas.drawCircle(cx, cy + dp(5), radius * 1.04f, paint)
        paint.shader = LinearGradient(cx, cy - radius, cx, cy + radius,
            intArrayOf(0xFF354B62.toInt(), 0xFF1C2C3E.toInt(), 0xFF101A27.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, paint); paint.shader = null
        paint.color = 0xFF526B84.toInt(); paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(2).toFloat()
        canvas.drawCircle(cx, cy, radius - dp(1), paint); paint.style = Paint.Style.FILL
        paint.color = 0xFF0A1018.toInt(); canvas.drawCircle(cx, cy, radius * .59f, paint)
        val active = if (thumb.x == 0f && thumb.y == 0f) p else thumb
        val knobX = width * active.x
        val knobY = height * active.y
        val knobRadius = radius * .42f
        paint.color = 0xAA02060B.toInt(); canvas.drawCircle(knobX, knobY + dp(3), knobRadius, paint)
        paint.shader = LinearGradient(knobX, knobY - knobRadius, knobX, knobY + knobRadius,
            intArrayOf(0xFFD3E1EE.toInt(), 0xFF9BAFC2.toInt(), 0xFF52677C.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(knobX, knobY, knobRadius, paint); paint.shader = null
        bounds[target] = RectF(cx - radius * 1.1f, cy - radius * 1.1f, cx + radius * 1.1f, cy + radius * 1.1f)
        endDraw()
    }

    private fun drawDpad(canvas: Canvas, unit: Float) {
        if (!beginDraw(Target.DPAD)) return
        val p = centers.getValue(Target.DPAD)
        val scale = scale(Target.DPAD)
        val radius = unit * .20f * scale
        val cx = width * p.x
        val cy = height * p.y
        paint.color = 0xAA02060B.toInt(); canvas.drawCircle(cx, cy + dp(5), radius * 1.02f, paint)
        paint.shader = LinearGradient(cx, cy - radius, cx, cy + radius,
            intArrayOf(0xFF344A61.toInt(), 0xFF1D2D3F.toInt(), 0xFF101A27.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, paint); paint.shader = null
        val arm = radius * .78f
        val thick = radius * .28f
        paint.color = 0x9902060B.toInt()
        canvas.drawRoundRect(cx - thick, cy - arm + dp(4), cx + thick, cy + arm + dp(4), thick / 2, thick / 2, paint)
        canvas.drawRoundRect(cx - arm, cy - thick + dp(4), cx + arm, cy + thick + dp(4), thick / 2, thick / 2, paint)
        paint.shader = LinearGradient(cx, cy - arm, cx, cy + arm,
            intArrayOf(0xFFD1E0EE.toInt(), 0xFF8FA3B8.toInt(), 0xFF53677D.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(cx - thick, cy - arm, cx + thick, cy + arm, thick / 2, thick / 2, paint)
        canvas.drawRoundRect(cx - arm, cy - thick, cx + arm, cy + thick, thick / 2, thick / 2, paint)
        paint.shader = null
        // center pit to reduce accidental presses
        paint.color = 0xFF0A1018.toInt(); canvas.drawCircle(cx, cy, radius * .22f, paint)
        paint.color = 0x66FFFFFF.toInt(); paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(1).toFloat()
        canvas.drawCircle(cx, cy, radius - dp(1), paint); paint.style = Paint.Style.FILL
        bounds[Target.DPAD] = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
        endDraw()
    }

    private fun drawButton(canvas: Canvas, target: Target, text: String, color: Int, radiusFactor: Float, unit: Float) {
        if (!beginDraw(target)) return
        val p = centers.getValue(target)
        val radius = unit * radiusFactor * scale(target)
        val cx = width * p.x
        val pressed = !editing && pointers.values.contains(target)
        val cy = height * p.y + if (pressed) dp(2).toFloat() else 0f
        val depth = if (pressed) dp(2).toFloat() else dp(6).toFloat()
        bounds[target] = RectF(cx - radius * 1.42f, height * p.y - radius * 1.42f, cx + radius * 1.42f, height * p.y + radius * 1.42f)
        paint.color = 0xB9000308.toInt(); canvas.drawCircle(cx, cy + depth, radius * 1.06f, paint)
        paint.color = 0xFF080E17.toInt(); canvas.drawCircle(cx, cy + depth * .62f, radius * 1.03f, paint)
        paint.shader = LinearGradient(cx, cy - radius, cx, cy + radius,
            intArrayOf(lighten(color, if (pressed) 1.06f else 1.28f), color, darken(color, if (pressed) .83f else .69f)),
            floatArrayOf(0f, .48f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, paint)
        paint.shader = null
        paint.color = 0x88F5FBFF.toInt(); paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(1).toFloat()
        canvas.drawCircle(cx, cy, radius - dp(1), paint); paint.style = Paint.Style.FILL
        paint.color = 0x66FFFFFF.toInt(); paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(1).toFloat()
        canvas.drawArc(cx - radius * .72f, cy - radius * .76f, cx + radius * .72f, cy + radius * .62f, 205f, 130f, false, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFF8FBFF.toInt(); paint.textAlign = Paint.Align.CENTER; paint.textSize = radius * .72f
        paint.typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
        paint.setShadowLayer(dp(2).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
        canvas.drawText(text, cx, cy + paint.textSize * .34f, paint)
        paint.clearShadowLayer()
        endDraw()
    }

    private fun lighten(color: Int, factor: Float): Int {
        fun channel(shift: Int) = (((color shr shift) and 0xFF) * factor).toInt().coerceAtMost(255)
        return (color and -0x1000000) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun darken(color: Int, factor: Float): Int {
        fun channel(shift: Int) = (((color shr shift) and 0xFF) * factor).toInt().coerceAtLeast(0)
        return (color and -0x1000000) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun drawTrigger(canvas: Canvas, target: Target, text: String, unit: Float) {
        if (!beginDraw(target)) return
        val p = centers.getValue(target)
        val scale = scale(target)
        val halfWidth = unit * .055f * scale
        val halfHeight = unit * .10f * scale
        val top = height * p.y - halfHeight
        val bottom = height * p.y + halfHeight
        val left = width * p.x - halfWidth
        val right = width * p.x + halfWidth
        bounds[target] = RectF(left - unit * .025f, top - unit * .025f, right + unit * .025f, bottom + unit * .025f)
        paint.color = 0xFF263140.toInt(); canvas.drawRoundRect(left, top, right, bottom, unit * .025f, unit * .025f, paint)
        val value = if (target == Target.LT) leftTrigger else rightTrigger
        if (value > 0f) {
            paint.color = 0xFF75849A.toInt()
            canvas.drawRoundRect(left, bottom - (bottom - top) * value, right, bottom, unit * .025f, unit * .025f, paint)
        }
        paint.color = 0xFFE9EDF4.toInt(); paint.textAlign = Paint.Align.CENTER; paint.textSize = unit * .022f
        canvas.drawText(text, width * p.x, bottom + unit * .032f, paint)
        endDraw()
    }

    private fun drawEditorOverlay(canvas: Canvas, unit: Float) {
        paint.color = 0xFF4CC9F0.toInt()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(2).toFloat()
        paint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(6).toFloat(), dp(4).toFloat()), 0f)
        bounds[selected]?.let { rect ->
            val padded = RectF(rect).apply { inset(-dp(5).toFloat(), -dp(5).toFloat()) }
            canvas.drawRoundRect(padded, dp(10).toFloat(), dp(10).toFloat(), paint)
        }
        paint.pathEffect = null
        paint.style = Paint.Style.FILL
        drawLabel(canvas, "Drag controls to move them. Use the size bar above for each one.", .5f, .96f, 11f)
    }

    private fun notifySelection() {
        onSelectionChanged?.invoke(label(selected), sizes[selected] ?: 100)
    }

    private fun persist(target: Target) {
        val point = centers.getValue(target)
        preferences.saveControlPlacement(target.name, ControlPlacement(point.x, point.y, sizes[target] ?: 100, !hidden.contains(target)))
    }

    private fun scale(target: Target): Float = (sizes[target] ?: 100) / 100f

    private fun label(target: Target): String = when (target) {
        Target.LEFT_STICK -> "Left stick"
        Target.RIGHT_STICK -> "Right stick"
        Target.LEFT_CLICK -> "L3"
        Target.RIGHT_CLICK -> "R3"
        Target.DPAD -> "D-pad"
        Target.BACK -> "Back"
        Target.START -> "Start"
        Target.LT -> "Left trigger"
        Target.RT -> "Right trigger"
        else -> target.name
    }

    private fun drawLabel(canvas: Canvas, text: String, x: Float, y: Float, size: Float) {
        paint.style = Paint.Style.FILL
        paint.color = 0xFF738196.toInt(); paint.textAlign = Paint.Align.CENTER; paint.textSize = size * resources.displayMetrics.density
        canvas.drawText(text, width * x, height * y, paint)
    }

    private fun distancePixels(x: Float, y: Float, p: Point): Float = hypot(x - width * p.x, y - height * p.y)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
