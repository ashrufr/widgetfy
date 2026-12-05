package com.widgetfy

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Overlay view that lets the user draw and adjust a rectangular selection on top of
 * content. When [selectionMode] is false it does not consume touches, so the underlying
 * WebView can be scrolled.
 *
 * A selection stays editable while [selectionMode] is on: dragging a corner handle
 * resizes it and dragging inside it moves it. A drag that starts anywhere else draws a
 * new selection, as before.
 */
class RegionSelectorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface OnSelectionChangedListener {
        fun onSelectionChanged(selection: RectF)
    }

    init {
        isEnabled = false
    }

    var selectionMode: Boolean = false
        set(value) {
            field = value
            isEnabled = value
            activeHandle = NO_HANDLE
            moving = false
            invalidate()
        }

    var listener: OnSelectionChangedListener? = null

    private val selectionRect = RectF()
    private var startX = 0f
    private var startY = 0f

    /** Corner being resized, [NO_HANDLE] while drawing or moving the whole selection. */
    private var activeHandle = NO_HANDLE
    private var moving = false
    private var lastX = 0f
    private var lastY = 0f

    /** Radius of a drawn handle, in pixels. */
    private val handleRadius = 7f * resources.displayMetrics.density

    /** How close a touch has to be to a handle to grab it, in pixels. */
    private val handleReach = 24f * resources.displayMetrics.density

    /** A resized selection never shrinks below this, in pixels. */
    private val minSize = 12f * resources.displayMetrics.density

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF4081")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val dimPaint = Paint().apply {
        color = Color.parseColor("#66000000")
        style = Paint.Style.FILL
    }
    private val clearPaint = Paint().apply {
        color = Color.TRANSPARENT
        style = Paint.Style.FILL
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF4081")
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    fun getSelectionRect(): RectF = RectF(selectionRect)

    fun setSelectionRect(rect: RectF) {
        selectionRect.set(rect)
        activeHandle = NO_HANDLE
        moving = false
        invalidate()
    }

    fun hasSelection(): Boolean = selectionRect.width() > 4f && selectionRect.height() > 4f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasSelection()) return

        // Dim everything outside the selection.
        canvas.drawRect(0f, 0f, width.toFloat(), selectionRect.top, dimPaint)
        canvas.drawRect(0f, selectionRect.bottom, width.toFloat(), height.toFloat(), dimPaint)
        canvas.drawRect(0f, selectionRect.top, selectionRect.left, selectionRect.bottom, dimPaint)
        canvas.drawRect(selectionRect.right, selectionRect.top, width.toFloat(), selectionRect.bottom, dimPaint)

        // Keep inside clear.
        canvas.drawRect(selectionRect, clearPaint)
        canvas.drawRect(selectionRect, borderPaint)

        // Handles only show while they can be used, so a restored selection stays clean
        // until the user starts selecting.
        if (!selectionMode) return
        for (handle in 0 until HANDLE_COUNT) {
            val (x, y) = handlePoint(handle)
            canvas.drawCircle(x, y, handleRadius, handleFillPaint)
            canvas.drawCircle(x, y, handleRadius, handleStrokePaint)
        }
    }

    override fun performClick(): Boolean {
        // The selection gesture is the click; onTouchEvent calls this so accessibility
        // services still see a completed click.
        return super.performClick()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!selectionMode) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeHandle = handleAt(event.x, event.y)
                moving = activeHandle == NO_HANDLE && selectionRect.contains(event.x, event.y)
                if (activeHandle == NO_HANDLE && !moving) {
                    startX = event.x
                    startY = event.y
                    selectionRect.set(startX, startY, startX, startY)
                }
                lastX = event.x
                lastY = event.y
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                when {
                    activeHandle != NO_HANDLE -> resizeTo(activeHandle, event.x, event.y)
                    moving -> moveBy(event.x - lastX, event.y - lastY)
                    else -> selectionRect.set(
                        min(startX, event.x),
                        min(startY, event.y),
                        max(startX, event.x),
                        max(startY, event.y)
                    )
                }
                lastX = event.x
                lastY = event.y
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeHandle = NO_HANDLE
                moving = false
                invalidate()
                listener?.onSelectionChanged(RectF(selectionRect))
                // Keeps accessibility services informed of the completed gesture.
                performClick()
                return true
            }
        }
        return false
    }

    /** Corner handle under a touch, or [NO_HANDLE] when the touch is elsewhere. */
    private fun handleAt(x: Float, y: Float): Int {
        if (!hasSelection()) return NO_HANDLE
        for (handle in 0 until HANDLE_COUNT) {
            val (handleX, handleY) = handlePoint(handle)
            if (hypot(x - handleX, y - handleY) <= handleReach) return handle
        }
        return NO_HANDLE
    }

    /** Corner of the selection, clockwise from the top left. */
    private fun handlePoint(handle: Int): Pair<Float, Float> = when (handle) {
        TOP_LEFT -> selectionRect.left to selectionRect.top
        TOP_RIGHT -> selectionRect.right to selectionRect.top
        BOTTOM_RIGHT -> selectionRect.right to selectionRect.bottom
        else -> selectionRect.left to selectionRect.bottom
    }

    /**
     * Moves one corner to the touch, keeping the opposite corner put. The corner stops
     * at the opposite edge so the selection cannot turn inside out.
     */
    private fun resizeTo(handle: Int, x: Float, y: Float) {
        val left = selectionRect.left
        val top = selectionRect.top
        val right = selectionRect.right
        val bottom = selectionRect.bottom
        val touchX = x.coerceIn(0f, width.toFloat())
        val touchY = y.coerceIn(0f, height.toFloat())

        when (handle) {
            TOP_LEFT -> selectionRect.set(
                min(touchX, right - minSize),
                min(touchY, bottom - minSize),
                right,
                bottom
            )
            TOP_RIGHT -> selectionRect.set(
                left,
                min(touchY, bottom - minSize),
                max(touchX, left + minSize),
                bottom
            )
            BOTTOM_RIGHT -> selectionRect.set(
                left,
                top,
                max(touchX, left + minSize),
                max(touchY, top + minSize)
            )
            else -> selectionRect.set(
                min(touchX, right - minSize),
                top,
                right,
                max(touchY, top + minSize)
            )
        }
    }

    /** Slides the whole selection, stopping at the edges of the view. */
    private fun moveBy(dx: Float, dy: Float) {
        val left = (selectionRect.left + dx).coerceIn(0f, max(0f, width - selectionRect.width()))
        val top = (selectionRect.top + dy).coerceIn(0f, max(0f, height - selectionRect.height()))
        selectionRect.offsetTo(left, top)
    }

    private companion object {
        const val NO_HANDLE = -1
        const val TOP_LEFT = 0
        const val TOP_RIGHT = 1
        const val BOTTOM_RIGHT = 2
        const val HANDLE_COUNT = 4
    }
}
