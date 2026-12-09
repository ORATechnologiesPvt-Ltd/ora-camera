package com.zyvo.oracamera.hdr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import kotlin.math.max
import kotlin.math.min

/**
 * Baseline multi-frame HDR merge (exposure fusion style).
 * Real capture happens in OraCameraEngine (AE bracket). This merges frames safely.
 * Not a fake "HDR filter" — returns original when only one frame is available.
 */
object OraHdrProcessor {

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
        // Simple luminance-weighted exposure fusion (per-pixel average with highlight/shadow bias)
        val row = IntArray(w)
        val tmp = IntArray(w)
        val accR = IntArray(w)
        val accG = IntArray(w)
        val accB = IntArray(w)
        val accW = FloatArray(w)
        for (y in 0 until h) {
            java.util.Arrays.fill(accR, 0)
            java.util.Arrays.fill(accG, 0)
            java.util.Arrays.fill(accB, 0)
            java.util.Arrays.fill(accW, 0f)
            for ((idx, bmp) in scaled.withIndex()) {
                bmp.getPixels(row, 0, w, 0, y, w, 1)
                val exposureBias = when (idx) {
                    0 -> 1.0f      // normal
                    1 -> 0.9f      // darker frame helps highlights
                    else -> 1.1f   // brighter frame helps shadows
                }
                for (x in 0 until w) {
                    val c = row[x]
                    val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
                    val l = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
                    // weight favors well-exposed pixels (mid luminance)
                    val wMid = 1f - kotlin.math.abs(l - 0.5f) * 1.6f
                    val weight = max(0.05f, wMid) * exposureBias
                    accR[x] += (r * weight).toInt()
                    accG[x] += (g * weight).toInt()
                    accB[x] += (b * weight).toInt()
                    accW[x] += weight
                }
            }
            for (x in 0 until w) {
                val wv = max(0.0001f, accW[x])
                val r = (accR[x] / wv).toInt().coerceIn(0, 255)
                val g = (accG[x] / wv).toInt().coerceIn(0, 255)
                val b = (accB[x] / wv).toInt().coerceIn(0, 255)
                // gentle local contrast/tonemap
                tmp[x] = Color.rgb(tone(r), tone(g), tone(b))
            }
            out.setPixels(tmp, 0, w, 0, y, w, 1)
        }

        // slight sharpening overlay (natural, not overdone)
        val finalBmp = unsharp(out)
        val baos = java.io.ByteArrayOutputStream()
        finalBmp.compress(Bitmap.CompressFormat.JPEG, 95, baos)
        val result = baos.toByteArray()
        scaled.forEach { if (!it.isRecycled) it.recycle() }
        if (finalBmp != out && !out.isRecycled) out.recycle()
        if (!finalBmp.isRecycled) finalBmp.recycle()
        return result
    }

    private fun tone(v: Int): Int {
        // mild S-curve
        val x = v / 255f
        val y = when {
            x < 0.5f -> 0.5f * (2f * x) * (2f * x)
            else -> 1f - 0.5f * (2f * (1f - x)) * (2f * (1f - x))
        }
        val mixed = x * 0.35f + y * 0.65f
        return (mixed * 255f).toInt().coerceIn(0, 255)
    }

    private fun unsharp(src: Bitmap): Bitmap {
        // lightweight unsharp: blend original with slightly blurred copy
        val small = Bitmap.createScaledBitmap(src, max(1, src.width / 2), max(1, src.height / 2), true)
        val blur = Bitmap.createScaledBitmap(small, src.width, src.height, true)
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val w = src.width; val h = src.height
        val a = IntArray(w); val b = IntArray(w); val o = IntArray(w)
        val amount = 0.18f
        for (y in 0 until h) {
            src.getPixels(a, 0, w, 0, y, w, 1)
            blur.getPixels(b, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val ar = Color.red(a[x]); val ag = Color.green(a[x]); val ab = Color.blue(a[x])
                val br = Color.red(b[x]); val bg = Color.green(b[x]); val bb = Color.blue(b[x])
                o[x] = Color.rgb(
                    (ar + (ar - br) * amount).toInt().coerceIn(0, 255),
                    (ag + (ag - bg) * amount).toInt().coerceIn(0, 255),
                    (ab + (ab - bb) * amount).toInt().coerceIn(0, 255)
                )
            }
            out.setPixels(o, 0, w, 0, y, w, 1)
        }
        small.recycle(); blur.recycle()
        return out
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
