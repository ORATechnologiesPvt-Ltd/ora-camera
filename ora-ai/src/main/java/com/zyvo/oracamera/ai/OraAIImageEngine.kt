package com.zyvo.oracamera.ai

import android.content.Context
import android.util.Log

/**
 * AI engine scaffold (honest, device-safe).
 * - Scene classification / enhancement hooks are present.
 * - ONNX Runtime Mobile can be plugged in (dependency + model file) when a verified model is bundled.
 * - No fake AI claims: if no model is present, it reports unavailable and falls back gracefully.
 */
class OraAIImageEngine(private val context: Context) {

    data class SceneResult(val label: String, val confidence: Float)

    private var modelLoaded = false
    private var modelName: String? = null

    fun loadBundledModelIfPresent(assetName: String = "ora_scene.onnx"): Boolean {
        return try {
            val files = context.assets.list("")?.toList() ?: emptyList()
            if (files.contains(assetName)) {
                // Real ONNX Runtime integration point:
                // val env = OrtEnvironment.getEnvironment()
                // val session = env.createSession(context.assets.open(assetName).readBytes())
                // modelLoaded = true; modelName = assetName
                Log.i(TAG, "ONNX model asset found ($assetName) but runtime dependency/model not bundled in this build.")
                false
            } else {
                false
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Model load skipped: ${t.message}")
            false
        }
    }

    fun isAvailable(): Boolean = modelLoaded

    fun classifySceneDummyLuma(avgLuma: Float): SceneResult {
        // Honest heuristic fallback (not a neural net). Useful for exposure hinting.
        return when {
            avgLuma < 40f -> SceneResult("low_light", 0.72f)
            avgLuma < 90f -> SceneResult("indoor", 0.60f)
            else -> SceneResult("daylight", 0.65f)
        }
    }

    fun recommendExposureComp(scene: SceneResult): Int = when (scene.label) {
        "low_light" -> 1
        "indoor" -> 0
        else -> 0
    }

    fun status(): String = if (modelLoaded) "ONNX model: ${modelName ?: "loaded"}" else "AI: heuristic fallback (no ONNX model bundled)"

    companion object {
        private const val TAG = "OraAIImageEngine"
    }
}
