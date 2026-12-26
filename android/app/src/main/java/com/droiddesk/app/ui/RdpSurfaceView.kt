package com.droiddesk.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** 触摸操作模式。 */
enum class TouchMode(val label: String, val shortLabel: String) {
    /** 直接在画面上点按/拖动，点哪就是哪。 */
    DIRECT("直接触摸", "直接触摸"),

    /** 触控板：手指滑动移动鼠标指针，轻点 = 左键。 */
    TRACKPAD("触控板", "触控板"),

    /** 鼠标指针（加速）：在触控板基础上按滑动速度加速，适合精细操作和大屏移动。 */
    POINTER("鼠标指针（加速）", "鼠标加速")
}

/**
 * 渲染远程桌面位图并处理全部触摸 / 手写笔 / 外接鼠标手势。
 * 手势只通过 [Callback] 上报 FreeRDP 的鼠标标志，不直接依赖 JNI。
 */
class RdpSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    interface Callback {
        fun onPointer(x: Int, y: Int, flags: Int)
        fun onWheel(amount: Int, horizontal: Boolean, x: Int, y: Int)
        /** 三指轻点：用于显示/隐藏工具栏。 */
        fun onThreeFingerTap() {}
    }

    companion object {
        const val PTR_MOVE = 0x0800
        const val PTR_DOWN = 0x8000
        const val PTR_LEFT = 0x1000
        const val PTR_RIGHT = 0x2000
        const val PTR_MIDDLE = 0x4000
        const val PTR_WHEEL = 0x0200
        const val PTR_WHEEL_NEG = 0x0100
        const val PTR_HWHEEL = 0x0400

        private const val G_UNDECIDED = 0
        private const val G_ZOOM = 1
        private const val G_SCROLL = 2
        private const val G_PAN = 3
    }

    var callback: Callback? = null
    var invertScroll: Boolean = false

    /** 指针灵敏度倍率（0.5x~2.5x），对触控板与鼠标加速两种模式生效。 */
    var pointerSensitivity: Float = 1f

    /** 单指方向锁定：滑动时锁定主方向，把次方向位移压低，减少斜向误触（参考 Vento 的 axis locking）。 */
    var axisLock: Boolean = true

    var mode: TouchMode = TouchMode.DIRECT
        set(value) {
            if (field == value) return
            field = value
            cancelGestureInternal()
            invalidate()
        }

    // ---- 桌面位图与变换 ----
    @Volatile
    private var surfaceBitmap: Bitmap? = null
    private var deskW = 0
    private var deskH = 0
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private var scale = 1f
    private var offsetX = 0f
    private var offsetY = 0f

    // 被工具栏 / 底部按键条占用的区域（像素）。桌面画面只在剩余可见区域内适应显示，避免被遮挡。
    private var insetLeft = 0
    private var insetTop = 0
    private var insetRight = 0
    private var insetBottom = 0
    private val viewMatrix = Matrix()
    private val invMatrix = Matrix()

    // ---- 鼠标指针 ----
    private var cursorX = 0f
    private var cursorY = 0f
    private var mouseActive = false

    // ---- 触摸状态 ----
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val wheelNotch = 26f * density
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var leftDown = false
    private var dragArmed = false
    private var multi = false
    private var gesture = G_UNDECIDED
    private var twoDownTime = 0L
    private var twoFingerMoved = false
    private var middleSent = false
    private var ignoreUntilUp = false
    private var startCentroidX = 0f
    private var startCentroidY = 0f
    private var prevCentroidX = 0f
    private var prevCentroidY = 0f
    private var initSpan = 1f
    private var zoomLastSpan = 1f
    private var scrollAccX = 0f
    private var scrollAccY = 0f
    // 单指方向锁：0=未锁定，1=水平，2=垂直
    private var axisLockedDir = 0
    private var lastTapUpTime = 0L
    private var lastTapDownX = 0f
    private var lastTapDownY = 0f
    private var threeTapTime = 0L
    private var threeMoved = false

    // ---- 外接物理鼠标 ----
    private var mouseButtonsDown = 0
    private var mouseHeldPrimary = false

    private val cursorPath = Path()
    private val cursorFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
    private val cursorStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        strokeJoin = Paint.Join.ROUND
    }

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        cursorPath.apply {
            moveTo(0f, 0f)
            lineTo(0f, 16.5f)
            lineTo(4.1f, 12.6f)
            lineTo(7.2f, 19.2f)
            lineTo(10.1f, 17.8f)
            lineTo(7.0f, 11.3f)
            lineTo(12.5f, 11.3f)
            close()
        }
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    private val longPressRunnable = Runnable {
        if (surfaceBitmap == null || multi || moved || leftDown || gesture != G_UNDECIDED) return@Runnable
        if (mode == TouchMode.DIRECT) {
            val (dx, dy) = clampViewToDesktop(lastX, lastY)
            cursorX = dx.toFloat()
            cursorY = dy.toFloat()
            moved = true
            pressLeft(dx, dy)
            leftDown = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            invalidate()
        } else {
            moved = true
            pressLeft(cursorXi(), cursorYi())
            leftDown = true
            dragArmed = false
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }
    }

    private val twoLongPressRunnable = Runnable {
        if (!multi || gesture != G_UNDECIDED || twoFingerMoved || middleSent || ignoreUntilUp) return@Runnable
        middleSent = true
        val (dx, dy) = if (mode == TouchMode.DIRECT) clampViewToDesktop(startCentroidX, startCentroidY)
        else cursorXi() to cursorYi()
        if (mode == TouchMode.DIRECT) {
            cursorX = dx.toFloat()
            cursorY = dy.toFloat()
        }
        click(PTR_MIDDLE, dx, dy)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    // ---------------------------------------------------------------------------------------
    // 供会话页调用
    // ---------------------------------------------------------------------------------------

    /** 更换桌面位图（主线程调用）。[resetZoom] 为 true 时恢复适应屏幕。 */
    fun setSurface(bitmap: Bitmap?, resetZoom: Boolean = true) {
        val sizeChanged = bitmap != null && (bitmap.width != deskW || bitmap.height != deskH)
        surfaceBitmap = bitmap
        deskW = bitmap?.width ?: 0
        deskH = bitmap?.height ?: 0
        if (resetZoom || sizeChanged) {
            zoom = 1f
            panX = 0f
            panY = 0f
        }
        if (deskW > 0 && deskH > 0) {
            cursorX = (deskW / 2).toFloat()
            cursorY = (deskH / 2).toFloat()
        }
        recompute()
        invalidate()
    }

    /** 位图内容已更新（任意线程均可调用）。 */
    fun notifyContentUpdated() {
        postInvalidateOnAnimation()
    }

    fun resetZoom() {
        zoom = 1f
        panX = 0f
        panY = 0f
        recompute()
        invalidate()
    }

    fun desktopSize(): Pair<Int, Int> = deskW to deskH

    /** 设置被顶部栏 / 底部按键条占用的像素区域（主线程调用），桌面画面将只在剩余区域内完整显示。 */
    fun setContentInsets(left: Int, top: Int, right: Int, bottom: Int) {
        val l = left.coerceAtLeast(0)
        val t = top.coerceAtLeast(0)
        val r = right.coerceAtLeast(0)
        val b = bottom.coerceAtLeast(0)
        if (l == insetLeft && t == insetTop && r == insetRight && b == insetBottom) return
        insetLeft = l
        insetTop = t
        insetRight = r
        insetBottom = b
        recompute()
        invalidate()
    }

    // ---------------------------------------------------------------------------------------
    // 坐标变换
    // ---------------------------------------------------------------------------------------

    private fun availLeft(): Float = (paddingLeft + insetLeft).toFloat()
    private fun availTop(): Float = (paddingTop + insetTop).toFloat()
    private fun availWidth(): Float {
        val w = width - paddingLeft - paddingRight - insetLeft - insetRight
        return if (w < 1) 1f else w.toFloat()
    }

    private fun availHeight(): Float {
        val h = height - paddingTop - paddingBottom - insetTop - insetBottom
        return if (h < 1) 1f else h.toFloat()
    }

    private fun contentCenter(): Pair<Float, Float> {
        return Pair(availLeft() + availWidth() / 2f, availTop() + availHeight() / 2f)
    }

    private fun fitScale(): Float {
        val vw = availWidth()
        val vh = availHeight()
        if (deskW <= 0 || deskH <= 0 || width <= 0 || height <= 0) return 1f
        return min(vw / deskW, vh / deskH)
    }

    private fun recompute() {
        val vw = availWidth()
        val vh = availHeight()
        if (deskW <= 0 || deskH <= 0 || width <= 0 || height <= 0) {
            scale = 1f
            offsetX = 0f
            offsetY = 0f
            viewMatrix.reset()
            invMatrix.reset()
            return
        }
        val s = fitScale() * zoom
        val scaledW = deskW * s
        val scaledH = deskH * s
        panX = if (scaledW <= vw) 0f else panX.coerceIn(-(scaledW - vw) / 2f, (scaledW - vw) / 2f)
        panY = if (scaledH <= vh) 0f else panY.coerceIn(-(scaledH - vh) / 2f, (scaledH - vh) / 2f)
        val (cx, cy) = contentCenter()
        val tx = cx - scaledW / 2f + panX
        val ty = cy - scaledH / 2f + panY
        scale = s
        offsetX = tx
        offsetY = ty
        viewMatrix.setScale(s, s)
        viewMatrix.postTranslate(tx, ty)
        viewMatrix.invert(invMatrix)
    }

    private fun zoomAt(focusX: Float, focusY: Float, wantedZoom: Float) {
        if (deskW <= 0 || deskH <= 0 || scale <= 0f) return
        val newZoom = wantedZoom.coerceIn(1f, 5f)
        val dx = (focusX - offsetX) / scale
        val dy = (focusY - offsetY) / scale
        val newS = fitScale() * newZoom
        val (cx, cy) = contentCenter()
        zoom = newZoom
        panX = (focusX - dx * newS) - (cx - deskW * newS / 2f)
        panY = (focusY - dy * newS) - (cy - deskH * newS / 2f)
        recompute()
    }

    private fun clampViewToDesktop(vx: Float, vy: Float): Pair<Int, Int> {
        if (deskW <= 0 || deskH <= 0 || scale <= 0f) return 0 to 0
        val dx = ((vx - offsetX) / scale).roundToInt().coerceIn(0, deskW - 1)
        val dy = ((vy - offsetY) / scale).roundToInt().coerceIn(0, deskH - 1)
        return dx to dy
    }

    private fun cursorXi(): Int = cursorX.roundToInt().coerceIn(0, max(0, deskW - 1))
    private fun cursorYi(): Int = cursorY.roundToInt().coerceIn(0, max(0, deskH - 1))

    // ---------------------------------------------------------------------------------------
    // 底层事件发送（任何按钮 / 滚轮事件之前都先发 MOVE 定位）
    // ---------------------------------------------------------------------------------------

    private fun sendMove(x: Int, y: Int) {
        callback?.onPointer(x, y, PTR_MOVE)
    }

    private fun click(buttonFlag: Int, x: Int, y: Int) {
        sendMove(x, y)
        callback?.onPointer(x, y, buttonFlag or PTR_DOWN)
        callback?.onPointer(x, y, buttonFlag)
    }

    private fun pressLeft(x: Int, y: Int) {
        sendMove(x, y)
        callback?.onPointer(x, y, PTR_LEFT or PTR_DOWN)
    }

    private fun releaseLeft(x: Int, y: Int) {
        callback?.onPointer(x, y, PTR_LEFT)
    }

    private fun sendWheel(notches: Int, horizontal: Boolean, x: Int, y: Int) {
        if (notches == 0) return
        sendMove(x.coerceAtLeast(0), y.coerceAtLeast(0))
        callback?.onWheel(if (notches > 0) 120 else -120, horizontal, x.coerceAtLeast(0), y.coerceAtLeast(0))
    }

    private fun moveCursorBy(dx: Float, dy: Float) {
        cursorX = (cursorX + dx).coerceIn(0f, max(0, deskW - 1).toFloat())
        cursorY = (cursorY + dy).coerceIn(0f, max(0, deskH - 1).toFloat())
        sendMove(cursorXi(), cursorYi())
        invalidate()
    }

    // ---------------------------------------------------------------------------------------
    // 触摸事件
    // ---------------------------------------------------------------------------------------

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (deskW <= 0 || deskH <= 0 || surfaceBitmap == null) return false
        if (event.isFromSource(InputDevice.SOURCE_MOUSE) || event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE) {
            return handleMouseTouch(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> onDown(event)
            MotionEvent.ACTION_POINTER_DOWN -> onPointerDown(event)
            MotionEvent.ACTION_MOVE -> onMove(event)
            MotionEvent.ACTION_POINTER_UP -> onPointerUp(event)
            MotionEvent.ACTION_UP -> onUp(event)
            MotionEvent.ACTION_CANCEL -> { cancelGestureInternal(); mouseHeldPrimary = false }
        }
        return true
    }

    private fun onDown(event: MotionEvent) {
        activePointerId = event.getPointerId(0)
        downX = event.x
        downY = event.y
        lastX = downX
        lastY = downY
        downTime = SystemClock.uptimeMillis()
        moved = false
        multi = false
        ignoreUntilUp = false
        middleSent = false
        twoFingerMoved = false
        gesture = G_UNDECIDED
        leftDown = false
        dragArmed = false
        mouseActive = false
        threeMoved = false
        scrollAccX = 0f
        scrollAccY = 0f
        axisLockedDir = 0
        val now = SystemClock.uptimeMillis()
        if (mode != TouchMode.DIRECT && now - lastTapUpTime in 0..320 &&
            hypot(downX - lastTapDownX, downY - lastTapDownY) < 3f * slop
        ) {
            // 触控板双击并按住 = 按住左键拖动
            dragArmed = true
            leftDown = true
            lastTapUpTime = 0L
            pressLeft(cursorXi(), cursorYi())
            invalidate()
        } else {
            postDelayed(longPressRunnable, longPressTimeout)
        }
    }

    private fun onPointerDown(event: MotionEvent) {
        removeCallbacks(longPressRunnable)
        removeCallbacks(twoLongPressRunnable)
        multi = true
        twoFingerMoved = false
        middleSent = false
        dragArmed = false
        if (event.pointerCount >= 3) {
            // 三指拖动 = 平移放大后的画面；三指轻点 = 回调给会话页切换工具栏
            gesture = G_PAN
            ignoreUntilUp = false
            if (event.pointerCount == 3) {
                threeTapTime = SystemClock.uptimeMillis()
                threeMoved = false
            }
            if (leftDown) {
                releaseLeft(cursorXi(), cursorYi())
                leftDown = false
            }
            val c = allPointerCentroid(event)
            prevCentroidX = c.first
            prevCentroidY = c.second
            return
        }
        ignoreUntilUp = false
        gesture = G_UNDECIDED
        if (leftDown) {
            releaseLeft(cursorXi(), cursorYi())
            leftDown = false
        }
        val cx = (event.getX(0) + event.getX(1)) / 2f
        val cy = (event.getY(0) + event.getY(1)) / 2f
        initSpan = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1)).coerceAtLeast(1f)
        zoomLastSpan = initSpan
        startCentroidX = cx
        startCentroidY = cy
        prevCentroidX = cx
        prevCentroidY = cy
        twoDownTime = SystemClock.uptimeMillis()
        scrollAccX = 0f
        scrollAccY = 0f
        postDelayed(twoLongPressRunnable, 460L)
    }

    private fun onMove(event: MotionEvent) {
        if (multi) {
            if (gesture == G_PAN && event.pointerCount >= 3) {
                val c = allPointerCentroid(event)
                val pdx = c.first - prevCentroidX
                val pdy = c.second - prevCentroidY
                if (hypot(pdx, pdy) > 2f) threeMoved = true
                panX += pdx
                panY += pdy
                prevCentroidX = c.first
                prevCentroidY = c.second
                if (threeMoved) {
                    recompute()
                    invalidate()
                }
            } else if (event.pointerCount >= 2) {
                handleTwoFingerMove(event)
            }
            return
        }
        var idx = event.findPointerIndex(activePointerId)
        if (idx < 0) idx = 0
        val x = event.getX(idx)
        val y = event.getY(idx)
        if (ignoreUntilUp) {
            lastX = x
            lastY = y
            return
        }
        when (mode) {
            TouchMode.DIRECT -> {
                if (leftDown) {
                    val (dx, dy) = clampViewToDesktop(x, y)
                    cursorX = dx.toFloat()
                    cursorY = dy.toFloat()
                    sendMove(dx, dy)
                } else if (zoom > 1.01f) {
                    // 放大状态下，单指拖动用于平移画面
                    val dxv = x - lastX
                    val dyv = y - lastY
                    if (!moved && hypot(x - downX, y - downY) > slop) {
                        moved = true
                        removeCallbacks(longPressRunnable)
                    }
                    if (moved) {
                        panX += dxv
                        panY += dyv
                        recompute()
                        invalidate()
                    }
                } else if (!moved && hypot(x - downX, y - downY) > slop) {
                    // 直接触摸模式下未长按就滑动：不做点击，也不移动鼠标
                    moved = true
                    removeCallbacks(longPressRunnable)
                }
            }
            TouchMode.TRACKPAD, TouchMode.POINTER -> {
                val dxv = x - lastX
                val dyv = y - lastY
                if (!moved && !leftDown && hypot(x - downX, y - downY) > slop) {
                    moved = true
                    removeCallbacks(longPressRunnable)
                }
                if (moved || leftDown) {
                    var mx = dxv
                    var my = dyv
                    if (axisLock) {
                        if (axisLockedDir == 0) {
                            val tx = x - downX
                            val ty = y - downY
                            if (hypot(tx, ty) > slop * 1.6f) {
                                if (abs(tx) > abs(ty) * 1.6f) axisLockedDir = 1
                                else if (abs(ty) > abs(tx) * 1.6f) axisLockedDir = 2
                            }
                        }
                        // 锁定主方向后，次方向只保留 20% 位移：手感接近纯平移动，又保留斜向微调能力
                        if (axisLockedDir == 1) my *= 0.2f
                        else if (axisLockedDir == 2) mx *= 0.2f
                    }
                    val s = scale.coerceAtLeast(0.01f)
                    val sens = pointerSensitivity.coerceIn(0.5f, 2.5f)
                    val gain = if (mode == TouchMode.TRACKPAD) 1.35f * sens else accelGain(dxv, dyv) * sens
                    moveCursorBy(mx / s * gain, my / s * gain)
                }
            }
        }
        lastX = x
        lastY = y
    }

    private fun allPointerCentroid(event: MotionEvent): Pair<Float, Float> {
        var sx = 0f
        var sy = 0f
        val n = event.pointerCount
        for (i in 0 until n) {
            sx += event.getX(i)
            sy += event.getY(i)
        }
        return Pair(sx / n, sy / n)
    }

    private fun accelGain(dx: Float, dy: Float): Float {
        val speed = hypot(dx, dy)
        return (0.9f + speed * 0.085f).coerceIn(0.9f, 2.8f)
    }

    private fun handleTwoFingerMove(event: MotionEvent) {
        if (ignoreUntilUp) return
        val x0 = event.getX(0)
        val y0 = event.getY(0)
        val x1 = event.getX(1)
        val y1 = event.getY(1)
        val cx = (x0 + x1) / 2f
        val cy = (y0 + y1) / 2f
        val span = hypot(x1 - x0, y1 - y0).coerceAtLeast(1f)
        val dcx = cx - prevCentroidX
        val dcy = cy - prevCentroidY
        prevCentroidX = cx
        prevCentroidY = cy
        val movedTotal = hypot(cx - startCentroidX, cy - startCentroidY)
        when (gesture) {
            G_UNDECIDED -> {
                val spanChange = abs(span - initSpan)
                if (spanChange > slop * 1.5f || movedTotal > slop) {
                    twoFingerMoved = true
                    removeCallbacks(twoLongPressRunnable)
                    if (spanChange > movedTotal * 1.15f && spanChange > slop) {
                        gesture = G_ZOOM
                        zoomLastSpan = initSpan
                    } else {
                        gesture = G_SCROLL
                        scrollAccX = 0f
                        scrollAccY = 0f
                    }
                }
            }
            G_ZOOM -> {
                if (zoomLastSpan > 1f && span > 1f) {
                    zoomAt(cx, cy, zoom * (span / zoomLastSpan))
                    zoomLastSpan = span
                    invalidate()
                }
            }
            G_SCROLL -> {
                scrollAccY += dcy
                scrollAccX += dcx
                val sign = if (invertScroll) -1 else 1
                var guard = 0
                while (scrollAccY >= wheelNotch && guard++ < 8) {
                    scrollAccY -= wheelNotch
                    emitWheel(-sign, false, cx, cy)
                }
                while (scrollAccY <= -wheelNotch && guard++ < 8) {
                    scrollAccY += wheelNotch
                    emitWheel(sign, false, cx, cy)
                }
                while (scrollAccX >= wheelNotch && guard++ < 8) {
                    scrollAccX -= wheelNotch
                    emitWheel(-sign, true, cx, cy)
                }
                while (scrollAccX <= -wheelNotch && guard++ < 8) {
                    scrollAccX += wheelNotch
                    emitWheel(sign, true, cx, cy)
                }
                scrollAccX = scrollAccX.coerceIn(-wheelNotch, wheelNotch)
                scrollAccY = scrollAccY.coerceIn(-wheelNotch, wheelNotch)
            }
        }
    }

    private fun emitWheel(direction: Int, horizontal: Boolean, cx: Float, cy: Float) {
        val (wx, wy) = if (mode == TouchMode.DIRECT) clampViewToDesktop(cx, cy) else cursorXi() to cursorYi()
        sendWheel(direction, horizontal, wx, wy)
    }

    private fun onPointerUp(event: MotionEvent) {
        if (!multi) return
        // 两指松开其中一根后，剩余手指不再产生任何点按
        if (event.pointerCount - 1 <= 1) ignoreUntilUp = true
    }

    private fun onUp(event: MotionEvent) {
        removeCallbacks(longPressRunnable)
        removeCallbacks(twoLongPressRunnable)
        val now = SystemClock.uptimeMillis()
        if (multi) {
            if (gesture == G_UNDECIDED && !twoFingerMoved && !middleSent) {
                // 双指轻点 = 右键
                val (dx, dy) = if (mode == TouchMode.DIRECT) {
                    val p = clampViewToDesktop(startCentroidX, startCentroidY)
                    cursorX = p.first.toFloat()
                    cursorY = p.second.toFloat()
                    p
                } else cursorXi() to cursorYi()
                click(PTR_RIGHT, dx, dy)
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            } else if (gesture == G_PAN && !threeMoved && now - threeTapTime < 420) {
                callback?.onThreeFingerTap()
            }
            cancelGestureInternal()
            return
        }
        val dur = now - downTime
        if (leftDown) {
            if (mode == TouchMode.DIRECT) {
                val (dx, dy) = clampViewToDesktop(event.x, event.y)
                cursorX = dx.toFloat()
                cursorY = dy.toFloat()
                releaseLeft(dx, dy)
            } else {
                releaseLeft(cursorXi(), cursorYi())
            }
            leftDown = false
            dragArmed = false
            lastTapUpTime = 0L
        } else if (!moved && dur < longPressTimeout + 150 && !ignoreUntilUp) {
            // 轻点 = 左键单击
            when (mode) {
                TouchMode.DIRECT -> {
                    val (dx, dy) = clampViewToDesktop(downX, downY)
                    cursorX = dx.toFloat()
                    cursorY = dy.toFloat()
                    click(PTR_LEFT, dx, dy)
                }
                else -> {
                    click(PTR_LEFT, cursorXi(), cursorYi())
                    lastTapUpTime = now
                    lastTapDownX = downX
                    lastTapDownY = downY
                }
            }
        }
        cancelGestureInternal()
    }

    private fun cancelGestureInternal() {
        removeCallbacks(longPressRunnable)
        removeCallbacks(twoLongPressRunnable)
        if (leftDown) {
            releaseLeft(cursorXi(), cursorYi())
            leftDown = false
        }
        multi = false
        moved = false
        dragArmed = false
        gesture = G_UNDECIDED
        twoFingerMoved = false
        ignoreUntilUp = false
        axisLockedDir = 0
        activePointerId = MotionEvent.INVALID_POINTER_ID
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        return super.dispatchTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    // ---------------------------------------------------------------------------------------
    // 外接物理鼠标
    // ---------------------------------------------------------------------------------------

    private fun buttonFlagFromAndroid(button: Int): Int = when (button) {
        MotionEvent.BUTTON_PRIMARY -> PTR_LEFT
        MotionEvent.BUTTON_SECONDARY -> PTR_RIGHT
        MotionEvent.BUTTON_TERTIARY -> PTR_MIDDLE
        else -> 0
    }

    private fun handleMouseTouch(event: MotionEvent): Boolean {
        val (dx, dy) = clampViewToDesktop(event.x, event.y)
        cursorX = dx.toFloat()
        cursorY = dy.toFloat()
        mouseActive = true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                sendMove(dx, dy)
                val pressed = event.buttonState
                val b1 = pressed and (MotionEvent.BUTTON_PRIMARY or MotionEvent.BUTTON_SECONDARY or MotionEvent.BUTTON_TERTIARY)
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    for ((androidBtn, flag) in listOf(
                        MotionEvent.BUTTON_PRIMARY to PTR_LEFT,
                        MotionEvent.BUTTON_SECONDARY to PTR_RIGHT,
                        MotionEvent.BUTTON_TERTIARY to PTR_MIDDLE
                    )) {
                        if (pressed and androidBtn != 0) {
                            callback?.onPointer(dx, dy, flag or PTR_DOWN)
                            mouseButtonsDown = mouseButtonsDown or flag
                        }
                    }
                    if (pressed and MotionEvent.BUTTON_PRIMARY != 0) mouseHeldPrimary = true
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                sendMove(dx, dy)
                for (flag in listOf(PTR_LEFT, PTR_RIGHT, PTR_MIDDLE)) {
                    if (mouseButtonsDown and flag != 0) {
                        callback?.onPointer(dx, dy, flag)
                        mouseButtonsDown = mouseButtonsDown and flag.inv()
                    }
                }
                mouseHeldPrimary = false
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                for (flag in listOf(PTR_LEFT, PTR_RIGHT, PTR_MIDDLE)) {
                    if (mouseButtonsDown and flag != 0) {
                        callback?.onPointer(dx, dy, flag)
                    }
                }
                mouseButtonsDown = 0
                mouseHeldPrimary = false
                return true
            }
        }
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (deskW <= 0 || deskH <= 0 || surfaceBitmap == null) return super.onGenericMotionEvent(event)
        if (!event.isFromSource(InputDevice.SOURCE_MOUSE)) return super.onGenericMotionEvent(event)
        val (dx, dy) = clampViewToDesktop(event.x, event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE -> {
                cursorX = dx.toFloat()
                cursorY = dy.toFloat()
                mouseActive = true
                sendMove(dx, dy)
                invalidate()
                return true
            }
            MotionEvent.ACTION_HOVER_ENTER -> {
                mouseActive = true
                cursorX = dx.toFloat()
                cursorY = dy.toFloat()
                invalidate()
                return true
            }
            MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE -> {
                val flag = buttonFlagFromAndroid(event.actionButton)
                cursorX = dx.toFloat()
                cursorY = dy.toFloat()
                mouseActive = true
                if (flag != 0) {
                    sendMove(dx, dy)
                    if (event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS) {
                        callback?.onPointer(dx, dy, flag or PTR_DOWN)
                        mouseButtonsDown = mouseButtonsDown or flag
                    } else {
                        callback?.onPointer(dx, dy, flag)
                        mouseButtonsDown = mouseButtonsDown and flag.inv()
                    }
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_SCROLL -> {
                val v = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                val h = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
                cursorX = dx.toFloat()
                cursorY = dy.toFloat()
                mouseActive = true
                sendMove(dx, dy)
                val sign = if (invertScroll) -1 else 1
                if (v != 0f) {
                    var n = v.roundToInt().coerceIn(-8, 8)
                    if (n == 0) n = if (v > 0) 1 else -1
                    val dir = if (n > 0) sign else -sign
                    repeat(abs(n)) { sendWheel(dir, false, dx, dy) }
                }
                if (h != 0f) {
                    var n = h.roundToInt().coerceIn(-8, 8)
                    if (n == 0) n = if (h > 0) 1 else -1
                    val dir = if (n > 0) sign else -sign
                    repeat(abs(n)) { sendWheel(dir, true, dx, dy) }
                }
                invalidate()
                return true
            }
        }
        return super.onGenericMotionEvent(event)
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        // 悬停事件（无按键移动）在部分设备上由此派发
        if (deskW > 0 && deskH > 0 && surfaceBitmap != null &&
            event.isFromSource(InputDevice.SOURCE_MOUSE) && event.actionMasked == MotionEvent.ACTION_HOVER_MOVE
        ) {
            val (dx, dy) = clampViewToDesktop(event.x, event.y)
            cursorX = dx.toFloat()
            cursorY = dy.toFloat()
            mouseActive = true
            sendMove(dx, dy)
            invalidate()
            return true
        }
        return super.onHoverEvent(event)
    }

    // ---------------------------------------------------------------------------------------
    // 绘制
    // ---------------------------------------------------------------------------------------

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recompute()
    }

    @SuppressLint("DrawAllocation")
    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.BLACK)
        val bmp = surfaceBitmap
        if (bmp != null && !bmp.isRecycled && !viewMatrix.isIdentity) {
            try {
                canvas.drawBitmap(bmp, viewMatrix, null)
            } catch (_: Exception) {
                // 位图正在被替换的瞬间，跳过这一帧即可
            }
        }
        val showCursor = bmp != null && (mode != TouchMode.DIRECT || mouseActive)
        if (showCursor && scale > 0f) {
            val vx = offsetX + cursorX * scale
            val vy = offsetY + cursorY * scale
            val k = 1.15f * density
            canvas.save()
            canvas.translate(vx, vy)
            canvas.scale(k, k)
            canvas.drawPath(cursorPath, cursorFill)
            canvas.drawPath(cursorPath, cursorStroke)
            canvas.restore()
        }
    }
}