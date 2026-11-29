package com.snapocr.app

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

class OcrOverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private var imgW = 0; private var imgH = 0
    private var regions: List<TextRegion> = emptyList()
    private val selectedIds = LinkedHashSet<Int>()
    private var scale = 1f; private var offX = 0f; private var offY = 0f
    private val d = resources.displayMetrics.density
    private val rect = RectF()
    private val fillN = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(42, 255, 255, 255); style = Paint.Style.FILL }
    private val strokeN = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(190, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = 1.5f * d }
    private val fillS = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(95, 56, 189, 248); style = Paint.Style.FILL }
    private val strokeS = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(14, 165, 233); style = Paint.Style.STROKE; strokeWidth = 2.5f * d }

    var onSelectionChanged: ((List<TextRegion>) -> Unit)? = null

    fun setOcrData(w: Int, h: Int, list: List<TextRegion>) {
        imgW = w; imgH = h; regions = list; selectedIds.clear()
        updateTransform(); invalidate(); onSelectionChanged?.invoke(emptyList())
    }
    fun clearSelection() {
        if (selectedIds.isEmpty()) return
        selectedIds.clear(); invalidate(); onSelectionChanged?.invoke(emptyList())
    }
    fun getSelectedRegions(): List<TextRegion> = OcrEngine.sortForReadingOrder(regions.filter { it.id in selectedIds })

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); updateTransform() }
    private fun updateTransform() {
        if (width <= 0 || height <= 0 || imgW <= 0 || imgH <= 0) { scale = 1f; offX = 0f; offY = 0f; return }
        scale = min(width.toFloat() / imgW, height.toFloat() / imgH)
        offX = (width - imgW * scale) / 2f; offY = (height - imgH * scale) / 2f
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (regions.isEmpty() || imgW <= 0 || imgH <= 0) return
        for (r in regions) {
            val b = r.box
            rect.set(offX + b.left * scale, offY + b.top * scale, offX + b.right * scale, offY + b.bottom * scale)
            val sel = r.id in selectedIds
            canvas.drawRoundRect(rect, 6f * d, 6f * d, if (sel) fillS else fillN)
            canvas.drawRoundRect(rect, 6f * d, 6f * d, if (sel) strokeS else strokeN)
        }
    }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (regions.isEmpty() || scale <= 0f) return false
        if (event.action == MotionEvent.ACTION_DOWN) return true
        if (event.action == MotionEvent.ACTION_UP) {
            val ix = (event.x - offX) / scale; val iy = (event.y - offY) / scale; val pad = (8f * d) / scale
            var best: TextRegion? = null; var bestD = Float.MAX_VALUE
            for (r in regions) {
                val b = r.box
                if (ix >= b.left - pad && ix <= b.right + pad && iy >= b.top - pad && iy <= b.bottom + pad) {
                    val dist = hypot((ix - b.centerX).toDouble(), (iy - b.centerY).toDouble()).toFloat()
                    if (dist < bestD) { bestD = dist; best = r }
                }
            }
            if (best != null) {
                if (!selectedIds.remove(best.id)) selectedIds.add(best.id)
                performClick(); invalidate(); onSelectionChanged?.invoke(getSelectedRegions())
            } else if (selectedIds.isNotEmpty()) clearSelection()
            return true
        }
        return super.onTouchEvent(event)
    }
    override fun performClick(): Boolean = super.performClick()
}
