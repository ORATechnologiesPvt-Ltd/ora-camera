package com.zyvo.oracamera.video

import com.zyvo.oracamera.core.VideoModeOption

/**
 * Video mode helpers. Actual recording is handled by OraCameraEngine (Camera2 + MediaRecorder)
 * so preview+record surfaces stay in one session.
 */
object OraVideoEngine {
    fun stableForRecorder(option: VideoModeOption): VideoModeOption {
        // MediaRecorder path is most stable up to 60fps; high-speed modes require dedicated HS session.
        return if (option.isHighSpeed && option.fps > 120) option.copy(fps = 120) else option
    }
}
