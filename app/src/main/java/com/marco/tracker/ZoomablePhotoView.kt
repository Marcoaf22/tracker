package com.marco.tracker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.ImageView
import kotlin.math.min

class ZoomablePhotoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ImageView(context, attrs, defStyleAttr) {

    private val drawMatrix = Matrix()
    private val bitmapRect = RectF()
    private var baseScale = 1f
    private var currentScale = 1f
    private var rotationDegrees = 0f

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (drawable == null) return false
                val newScale = (currentScale * detector.scaleFactor)
                    .coerceIn(MIN_SCALE, MAX_SCALE)
                val factor = newScale / currentScale
                if (factor == 1f) return false
                drawMatrix.postScale(
                    factor,
                    factor,
                    detector.focusX,
                    detector.focusY
                )
                currentScale = newScale
                clampTranslation()
                setImageMatrix(drawMatrix)
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onScroll(
                e1: MotionEvent?,
                e2: MotionEvent,
                distanceX: Float,
                distanceY: Float
            ): Boolean {
                if (scaleDetector.isInProgress || currentScale <= 1.001f) return false
                drawMatrix.postTranslate(-distanceX, -distanceY)
                clampTranslation()
                setImageMatrix(drawMatrix)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (drawable == null) return false
                if (currentScale > 1.01f) {
                    fitToView()
                } else {
                    zoomTo(DOUBLE_TAP_SCALE, e.x, e.y)
                }
                return true
            }
        }
    ).apply {
        setIsLongpressEnabled(false)
    }

    init {
        scaleType = ScaleType.MATRIX
        setBackgroundColor(Color.BLACK)
    }

    fun setBitmap(bitmap: Bitmap) {
        super.setImageBitmap(bitmap)
        fitToView()
    }

    fun rotate90() {
        rotationDegrees = (rotationDegrees + 90f) % 360f
        fitToView()
    }

    fun resetToFit() {
        fitToView()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) fitToView()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        return true
    }

    private fun fitToView() {
        val d = drawable ?: return
        val bitmapWidth = d.intrinsicWidth.toFloat()
        val bitmapHeight = d.intrinsicHeight.toFloat()
        if (bitmapWidth <= 0f || bitmapHeight <= 0f || width <= 0 || height <= 0) return
        val rotated = (rotationDegrees % 180f) != 0f
        val fitWidth = if (rotated) bitmapHeight else bitmapWidth
        val fitHeight = if (rotated) bitmapWidth else bitmapHeight
        baseScale = min(width / fitWidth, height / fitHeight)
        drawMatrix.reset()
        drawMatrix.postTranslate(-bitmapWidth / 2f, -bitmapHeight / 2f)
        drawMatrix.postRotate(rotationDegrees)
        drawMatrix.postScale(baseScale, baseScale)
        drawMatrix.postTranslate(width / 2f, height / 2f)
        currentScale = 1f
        setImageMatrix(drawMatrix)
    }

    private fun zoomTo(targetScale: Float, focusX: Float, focusY: Float) {
        val newScale = targetScale.coerceIn(MIN_SCALE, MAX_SCALE)
        val factor = newScale / currentScale
        drawMatrix.postScale(factor, factor, focusX, focusY)
        currentScale = newScale
        clampTranslation()
        setImageMatrix(drawMatrix)
    }

    private fun clampTranslation() {
        val d = drawable ?: return
        bitmapRect.set(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        drawMatrix.mapRect(bitmapRect)
        var dx = 0f
        var dy = 0f
        if (bitmapRect.width() <= width) {
            dx = width / 2f - bitmapRect.centerX()
        } else {
            if (bitmapRect.left > 0f) dx = -bitmapRect.left
            else if (bitmapRect.right < width) dx = width - bitmapRect.right
        }
        if (bitmapRect.height() <= height) {
            dy = height / 2f - bitmapRect.centerY()
        } else {
            if (bitmapRect.top > 0f) dy = -bitmapRect.top
            else if (bitmapRect.bottom < height) dy = height - bitmapRect.bottom
        }
        if (dx != 0f || dy != 0f) drawMatrix.postTranslate(dx, dy)
    }

    private companion object {
        const val MIN_SCALE = 1f
        const val MAX_SCALE = 5f
        const val DOUBLE_TAP_SCALE = 2.5f
    }
}
