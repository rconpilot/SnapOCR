package com.snapocr.app

import android.graphics.Bitmap
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs

enum class Granularity { LINE, BLOCK }

data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val height: Int get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

data class TextRegion(val id: Int, val text: String, val box: Box, val granularity: Granularity)
data class OcrResult(val lines: List<TextRegion>, val blocks: List<TextRegion>, val fullText: String)

interface OcrEngine {
    fun recognize(bitmap: Bitmap, onSuccess: (OcrResult) -> Unit, onError: (Throwable) -> Unit)
    fun close()
    companion object {
        private val RTL = Regex("[\u0600-\u06FF\u0750-\u077F\uFB50-\uFDFF\uFE70-\uFEFF]")
        fun containsRtlScript(text: String): Boolean = RTL.containsMatchIn(text)
        fun sortForReadingOrder(regions: List<TextRegion>): List<TextRegion> {
            if (regions.size <= 1) return regions
            val isRtl = regions.any { containsRtlScript(it.text) }
            val tol = (regions.map { it.box.height.coerceAtLeast(1) }.average() * 0.6).coerceAtLeast(12.0)
            val rows = mutableListOf<MutableList<TextRegion>>()
            for (r in regions.sortedBy { it.box.top }) {
                val row = rows.lastOrNull { grp -> abs(r.box.centerY - grp.map { it.box.centerY }.average()) <= tol }
                if (row != null) row.add(r) else rows.add(mutableListOf(r))
            }
            return rows.flatMap { row -> if (isRtl) row.sortedByDescending { it.box.right } else row.sortedBy { it.box.left } }
        }
    }
}

class MlKitOcrEngine : OcrEngine {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    override fun recognize(bitmap: Bitmap, onSuccess: (OcrResult) -> Unit, onError: (Throwable) -> Unit) {
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { vt ->
                val lines = mutableListOf<TextRegion>()
                val blocks = mutableListOf<TextRegion>()
                var id = 0
                for (b in vt.textBlocks) {
                    b.boundingBox?.let { if (b.text.isNotBlank()) blocks.add(TextRegion(id++, b.text.trim(), Box(it.left, it.top, it.right, it.bottom), Granularity.BLOCK)) }
                    for (l in b.lines) {
                        l.boundingBox?.let { if (l.text.isNotBlank()) lines.add(TextRegion(id++, l.text.trim(), Box(it.left, it.top, it.right, it.bottom), Granularity.LINE)) }
                    }
                }
                onSuccess(OcrResult(lines, blocks, vt.text.trim()))
            }
            .addOnFailureListener(onError)
    }
    override fun close() = recognizer.close()
    companion object {
        fun isModelDownloading(e: Throwable): Boolean = e is MlKitException && e.errorCode == MlKitException.UNAVAILABLE
    }
}
