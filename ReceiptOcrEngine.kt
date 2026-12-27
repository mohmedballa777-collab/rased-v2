package com.future.rased

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.io.FileOutputStream

object ReceiptOcrEngine {

    @Volatile
    private var tessReady = false
    private val lock = Any()

    private fun ensureTessData(context: Context): String {
        val tessDir = File(context.filesDir, "tesseract")
        val dataDir = File(tessDir, "tessdata")
        if (!dataDir.exists()) dataDir.mkdirs()

        for (lang in listOf("ara", "eng")) {
            val outFile = File(dataDir, "$lang.traineddata")
            if (!outFile.exists() || outFile.length() < 10_000L) {
                context.assets.open("tessdata/$lang.traineddata").use { input ->
                    FileOutputStream(outFile).use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }
        tessReady = true
        return tessDir.absolutePath
    }

    private fun preprocess(src: Bitmap): Bitmap {
        // Upscale small screenshots for sharper OCR digits/Arabic letters
        val targetWidth = if (src.width < 1000) 1200 else src.width.coerceAtMost(1800)
        val scale = targetWidth.toFloat() / src.width.coerceAtLeast(1)
        val w = (src.width * scale).toInt().coerceAtLeast(1)
        val h = (src.height * scale).toInt().coerceAtLeast(1)

        val scaled = if (scale != 1f) Bitmap.createScaledBitmap(src, w, h, true) else src
        val out = Bitmap.createBitmap(scaled.width, scaled.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // Grayscale + mild contrast boost
        val contrast = 1.35f
        val translate = (-0.5f * contrast + 0.5f) * 255f
        val gray = ColorMatrix().apply { setSaturation(0f) }
        val cm = ColorMatrix(floatArrayOf(
            contrast, 0f, 0f, 0f, translate,
            0f, contrast, 0f, 0f, translate,
            0f, 0f, contrast, 0f, translate,
            0f, 0f, 0f, 1f, 0f
        ))
        gray.postConcat(cm)
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(gray) }
        canvas.drawBitmap(scaled, 0f, 0f, paint)
        return out
    }

    fun recognize(context: Context, bitmap: Bitmap): String {
        synchronized(lock) {
            val dataPath = ensureTessData(context)
            val prepared = preprocess(bitmap)

            val tess = TessBaseAPI()
            return try {
                val ok = tess.init(dataPath, "ara+eng")
                if (!ok) {
                    // Fallback to Arabic alone if combined init fails
                    tess.init(dataPath, "ara")
                }
                tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
                tess.setImage(prepared)
                val text = tess.utF8Text ?: ""
                text.trim()
            } finally {
                tess.recycle()
                if (prepared !== bitmap) prepared.recycle()
            }
        }
    }
}
