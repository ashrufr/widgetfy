package com.widgetfy

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * Overlay view that lets the user draw a rectangular selection on top of content.
 * When [selectionMode] is false it does not consume touches, so the underlying
 * WebView can be scrolled.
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
            invalidate()
        }

    var listener: OnSelectionChangedListener? = null

    private val selectionRect = RectF()
    private var startX = 0f
    private var startY = 0f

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

    fun getSelectionRect(): RectF = RectF(selectionRect)

    fun setSelectionRect(rect: RectF) {
        selectionRect.set(rect)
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
                startX = event.x
                startY = event.y
                selectionRect.set(startX, startY, startX, startY)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val left = minOf(startX, event.x)
                val top = minOf(startY, event.y)
                val right = maxOf(startX, event.x)
                val bottom = maxOf(startY, event.y)
                selectionRect.set(left, top, right, bottom)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                invalidate()
                listener?.onSelectionChanged(RectF(selectionRect))
                // Keeps accessibility services informed of the completed gesture.
                performClick()
                return true
            }
        }
        return false
    }
}
