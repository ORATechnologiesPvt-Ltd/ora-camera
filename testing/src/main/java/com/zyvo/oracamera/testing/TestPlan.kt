package com.zyvo.oracamera.testing

/**
 * Physical-device test checklist (cannot be auto-run in CI for camera hardware).
 */
object TestPlan {
    val checklist = listOf(
        "Preview starts and shows real camera frames",
        "Preview FPS badge reflects measured frames, not guessed",
        "Pinch zoom smooth; no jumps across lens switch thresholds",
        "Photo capture saves JPEG to gallery",
        "RAW/DNG saves only on supported devices",
        "HDR burst captures bracketed frames and saves merged photo",
        "Night burst captures and saves merged photo",
        "Video record start/stop saves MP4",
        "Pro ISO/Shutter/Focus/EV apply on supported devices",
        "Front/back switch works"
    )
}
