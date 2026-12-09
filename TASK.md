# ORA CAMERA - TASK

## GOAL
Build "ORA CAMERA" (com.zyvo.oracamera) — an advanced Android computational photography app (Camera2 + Kotlin + Compose + NDK C++) per OK.txt spec, build via GitHub Actions, deliver APK link.

## PLAN (phases mapped to OK.txt)
- Phase 1: Inspect env + repo skeleton + Gradle/CI + modular architecture
- Phase 2: Working Camera2 engine (preview, photo capture, video capture)
- Phase 3: DeviceCapabilityManager (real capability probing)
- Phase 4: SmoothZoomController (pinch/slider, lens switch hysteresis, zoom ratio/crop region)
- Phase 5: Preview FPS optimization + real FPS meter (display vs camera vs video FPS)
- Phase 6: RAW/DNG capture path (when supported)
- Phase 7: Multi-frame HDR pipeline (aligned merge, graceful fallback)
- Phase 8: Night mode (multi-frame, motion-aware merge)
- Phase 9: Pro video (res/fps modes, bitrate/codec, stabilization hooks)
- Phase 10: AI engine scaffold (ONNX-ready, scene/exposure hooks, no fake claims)
- Phase 11: Performance/thermal/battery guards
- Phase 12: Test/verify build on CI, fix errors
- Phase 13: Release APK link

## TODO
- [x] Read OK.txt spec
- [x] Load apk skill + confirm GitHub creds (ORATechnologiesPvt-Ltd)
- [x] Show 3 UI design options (preview gate) and get user pick (user chose 1: Pro Dark + Amber)
- [ ] Scaffold multi-module project (app,camera-core,camera2-engine,imaging-engine,ora-hdr,ora-night,ora-raw,ora-colour,ora-zoom,ora-video,ora-ai,device-capabilities,gallery,benchmark,testing)
- [ ] Implement DeviceCapabilityManager (real CameraCharacteristics probing)
- [ ] Implement Camera2 preview engine (TextureView) + real FPS counter
- [ ] Implement SmoothZoomController (zoom ratio / crop region, hysteresis, animated)
- [ ] Implement photo capture (JPEG) + RAW/DNG when supported
- [ ] Implement video recording (MediaRecorder/Camera2) with mode options
- [ ] Implement ORA colour profiles (Natural/Vivid/Cinematic) + basic processing
- [ ] Implement HDR/Night multi-frame scaffolds with real capture + graceful fallback
- [ ] Implement Pro controls (ISO/shutter/focus/WB/EV) when supported
- [ ] Implement gallery + settings basics
- [ ] Native C++ imaging-engine (JNI) basic processing hooks
- [ ] GitHub Actions workflow + push + green build
- [ ] Verify APK artifact and deliver download link

## DECISIONS
- Package: com.zyvo.oracamera, App name: ORA CAMERA, repo: ora-camera (public)
- Build on GitHub Actions (no local gradle). Token from ~/.git-credentials.
- Real capabilities only; no fake FPS/zoom/HDR claims.
- UI: Jetpack Compose + Material3, dark pro camera look (user picked 1: Pro Dark + Amber, accent #FF9F0A).
- Modular packages/modules per spec; keep buildable on AGP 8.5 / JDK17.

## NOW
Scaffolding project and implementing core camera engine.
