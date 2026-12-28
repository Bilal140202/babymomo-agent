# Babymomo Agent — Design Specification

**Date:** 2026-12-28  
**App Name:** Babymomo  
**Package / Application ID:** `com.babymomo.agent`  
**Repository:** `/home/antigravity/babymomo-agent`  

## 1. Intent & Why
Build the definitive, all-in-one Android AI phone agent APK (**Babymomo**) that can control virtually anything on a modern 64-bit Android 13–16 (`arm64-v8a`) phone — combining instant CLI/Intent/Shizuku/Termux fast-paths with a full Accessibility + Vision multi-step UI loop — while running **100% free** via a zero-setup keyless tier, automatic free-cloud-provider failover, and true offline on-device LLM inference.

## 2. Foundation & Architecture
- **Base Codebase:** Starts from `MobileAgent`'s Material 3 UI, ViewBinding, clean `AgentLoop`/`ActionExecutor`/`ScreenCapture` structure, and ports in all advanced services from `jarvis-agent`:
  - Two-Tier + Fast-Path Action Router
  - Shizuku ADB Bridge (auto-detected, no root required)
  - Termux `RUN_COMMAND` CLI Backend (auto-detected, optional)
  - VLM Screenshot Fallback
  - Floating Overlay Bubble
  - Voice In (STT) & Voice Out (TTS)
  - Notification Reader & Actions
  - Skill Memory & Recovery Engine
  - Telegram Remote Control
  - Scheduled / Notification-Triggered Automations
- **Target SDK:** `minSdk = 26`, `targetSdk = 35`, `compileSdk = 35`, ABI filter `arm64-v8a` for release builds, Java 17.
- **Packaging:** Signed Release APK (`babymomo-release.jks`) exported as `Babymomo-release.apk`.

## 3. Completely Free-Running Hybrid AI Stack
Every LLM call flows through `HybridLlmRouter`, which implements automatic rate-limit (`429`/`5xx`/timeout/quota) failover:
1. **Tier 0 — Zero-Setup Keyless Cloud:** Pollinations OpenAI-compatible endpoint (`https://text.pollinations.ai/openai`), works out of the box with zero API keys.
2. **Tier 1 — Free Cloud Auto-Fallback Chain (No Credit Card):**
   - **Google Gemini Free** (AI Studio, OpenAI-compatible endpoint `https://generativelanguage.googleapis.com/v1beta/openai/` — also powers **Vision / VLM** screenshot analysis)
   - **Groq Free** (`https://api.groq.com/openai/v1`)
   - **OpenRouter `:free`** (`https://openrouter.ai/api/v1`)
   - **Cloudflare Workers AI** (`https://api.cloudflare.com/client/v4/accounts/{accountId}/ai/v1`)
   - Paired with a **1-Tap Free Key Setup Wizard** in Onboarding and Settings with direct links & auto-model presets.
3. **Tier 2 — 100% On-Device Offline Inference (`LocalLlmEngine`):**
   - **GGUF Engine (`LlamaCppEngine` via Llamatik):** Downloads recommended quantized GGUF models (e.g., Qwen2.5-1.5B/3B, Llama-3.2-1B, Gemma-2-2B Q4_K_M) in-app from HuggingFace, plus a local `.gguf` file picker from device storage.
   - **LiteRT-LM / MediaPipe GenAI Engine (`MediaPipeLlmEngine` via `com.google.mediapipe:tasks-genai`):** Supports `.task` / `.litertlm` on-device models via local file picker or download URL.
   - **Optional Custom NDK/JNI Hook:** Clean `LocalLlmEngine` abstraction so NDK-compiled `llama.cpp` or custom runtimes drop in seamlessly.

## 4. "Do Everything on Phone" Execution & CLI Fast-Paths
To maximize speed and reliability, `TaskRouter` executes a **3-Layer Cascade**:
1. **Layer 1 — Instant JSON / CLI Fast-Path (< 100ms, zero UI tapping):**
   - **Android Intents & System APIs:** `open_app` (fuzzy package match), `open_url`, `search_web`, `make_call`, `send_sms`, `search_contact`, `set_alarm`, `set_timer`, `set_volume`, `set_brightness`, `media_control`, `read_notifications`, `share_text`, `clipboard_get/set`.
   - **Shizuku ADB CLI (when Shizuku is running & authorized):** `am start`, `am force-stop`, `pm list packages`, `svc wifi enable/disable`, `svc data enable/disable`, `cmd bluetooth_manager`, `input keyevent/text/tap/swipe`, `settings put`, `dumpsys`, arbitrary shell commands returning stdout.
   - **Termux CLI Backend (when Termux is installed with `RUN_COMMAND` permission):** Executes `com.termux.RUN_COMMAND` intents for fast headless tasks (`python`, `curl`, `yt-dlp`, `ffmpeg`, `termux-battery-status`, `termux-clipboard-*`, `termux-wifi-connectioninfo`, file/git/script automation) and reads structured JSON/stdout results.
2. **Layer 2 — Skill Memory Replay:** Checks `SkillMemory` for a previously successful action sequence matching the goal and replays it with recovery checks.
3. **Layer 3 — Multi-Step Accessibility + VLM Agent Loop:**
   - Captures Accessibility UI tree (`ScreenCapture`), optionally enriched with `VlmService` screenshot analysis when the UI tree is sparse (games, canvas, WebViews, unlabeled icons).
   - Executes gestures (`click_text`, `click_at`, `long_press`, `type_text`, `scroll`, `swipe`, `press_back`, `press_home`, `press_recents`, `press_enter`, `wait`, `done`).
   - `RecoveryEngine` detects stuck screens/loops and auto-recovers (back, scroll, VLM fallback).

## 5. Smart Safety Gate & User Interfaces
- **Smart Safety Gate:** Auto-executes safe navigation/reads/app-launches. Pauses for user confirmation before destructive or external actions (payments, deletions, sending SMS/calls, `am force-stop`/`pm clear`, arbitrary shell/Termux commands). Includes a toggleable **Autopilot Mode** in Settings/Overlay.
- **Interfaces:**
  - **Main Material 3 App:** Chat/task input, live execution log, provider health badge, 1-tap Onboarding Wizard, Local Model Manager, Automation & Rules screen, Settings.
  - **Floating Overlay Bubble (`OverlayService`):** Draggable bubble over any app with quick voice/text input, live step status, and emergency Stop button.
  - **Voice (`VoiceService`):** Continuous/push-to-talk Android STT + TTS spoken responses.
  - **Telegram Remote (`TelegramBotManager`):** Issue tasks, get screenshots/status, and approve gated actions remotely.
  - **Automations (`AutomationScheduler` + `NotificationListener`):** Cron/interval scheduled tasks and notification-triggered rules via `WorkManager` / `AlarmManager`.

## 6. Goals, Non-Goals, Anti-Goals
- **Goals:** Compiles cleanly to a signed `arm64-v8a` Release APK; works out-of-the-box with zero API keys (Pollinations) and offline (GGUF/MediaPipe); instant CLI/Intent fast-paths; full Accessibility + VLM fallback; clean unit tests for JSON routing, fallback chain, safety gate, and skill memory.
- **Non-Goals:** Play Store compliance (uses `AccessibilityService`, `SYSTEM_ALERT_WINDOW`, `QUERY_ALL_PACKAGES`); bundling multi-GB model weights inside the APK.
- **Anti-Goals:** Hardcoded personal API keys; crashing when Shizuku, Termux, or local models are absent; silent failures on rate-limited free APIs without falling back.
