package com.zyvo.oracamera.night

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import kotlin.math.max
import kotlin.math.min

/**
 * Baseline Night merge: averages multiple frames for noise reduction + mild lift.
 * Real capture is multi-frame burst in engine. Returns original if only one frame.
 */
object OraNightProcessor {

    fun mergeJpegFrames(frames: List<ByteArray>): ByteArray {
        if (frames.isEmpty()) return ByteArray(0)
        if (frames.size == 1) return frames[0]
        val bitmaps = frames.mapNotNull { decodeSmall(it) }
        if (bitmaps.size <= 1) {
            bitmaps.forEach { if (!it.isRecycled) it.recycle() }
            return frames.first()
        }
        val w = bitmaps.minOf { it.width }
        val h = bitmaps.minOf { it.height }
        val scaled = bitmaps.map { if (it.width == w && it.height == h) it else Bitmap.createScaledBitmap(it, w, h, true) }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val row = IntArray(w)
        val accR = IntArray(w); val accG = IntArray(w); val accB = IntArray(w)
        val outRow = IntArray(w)
        for (y in 0 until h) {
            java.util.Arrays.fill(accR, 0); java.util.Arrays.fill(accG, 0); java.util.Arrays.fill(accB, 0)
            for (bmp in scaled) {
                bmp.getPixels(row, 0, w, 0, y, w, 1)
                for (x in 0 until w) {
                    val c = row[x]
                    accR[x] += Color.red(c); accG[x] += Color.green(c); accB[x] += Color.blue(c)
                }
            }
            val n = scaled.size
            for (x in 0 until w) {
                val r = (accR[x] / n)
                val g = (accG[x] / n)
                val b = (accB[x] / n)
                outRow[x] = Color.rgb(lift(r), lift(g), lift(b))
            }
            out.setPixels(outRow, 0, w, 0, y, w, 1)
        }
        val baos = java.io.ByteArrayOutputStream()
        out.compress(Bitmap.CompressFormat.JPEG, 95, baos)
        val result = baos.toByteArray()
        scaled.forEach { if (!it.isRecycled) it.recycle() }
        if (!out.isRecycled) out.recycle()
        return result
    }

    private fun lift(v: Int): Int {
        // gentle shadow lift + mild contrast, bounded
        val x = v / 255f
        val lifted = x + (1f - x) * 0.08f
        val contrasted = (lifted - 0.5f) * 1.06f + 0.5f
        return (contrasted.coerceIn(0f, 1f) * 255f).toInt()
    }

    private fun decodeSmall(bytes: ByteArray): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        val maxDim = 1920
        var sample = 1
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) sample *= 2
        val o2 = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o2)
    }
}
