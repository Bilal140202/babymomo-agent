# Babymomo Agent Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the unified **Babymomo** (`com.babymomo.agent`) Android AI phone-control app with a 3-tier free-running AI stack (Pollinations keyless → Free Cloud auto-fallback → On-device GGUF & MediaPipe), CLI/Intent/Shizuku/Termux fast-paths, Accessibility + VLM loop, floating overlay, voice, Telegram, and automations, packaged as a signed Release APK.

**Architecture:** Start from `MobileAgent`'s Material 3 structure, rebrand and refactor into `com.babymomo.agent`, add a `HybridLlmRouter` + `LocalLlmEngine` (Llamatik GGUF + MediaPipe GenAI), a 3-layer `TaskRouter` (JSON/CLI/Intent/Shizuku/Termux fast-path → `SkillMemory` → Accessibility+VLM `AgentLoop` with `RecoveryEngine`), `SafetyGate`, `OverlayService`, `VoiceService`, `NotificationAgentService`, `AutomationScheduler`, and a 1-tap Onboarding/Settings wizard.

**Tech Stack:** Kotlin 1.9+, Android Gradle Plugin 8.5+, Gradle 8.5+, `compileSdk 35`, `minSdk 26`, `targetSdk 35`, OkHttp 4.12, kotlinx.serialization, Material 3, Llamatik (`com.llamatik:library:0.12.0`), MediaPipe GenAI (`com.google.mediapipe:tasks-genai:0.10.35`), WorkManager, Shizuku reflection/binder, Termux `RUN_COMMAND`, JUnit 4 + MockWebServer for unit tests.

**Spec:** `docs/superpowers/specs/2026-12-28-babymomo-agent-design.md`

## Global Constraints
- Package / Application ID: `com.babymomo.agent`, App Name: `Babymomo`.
- `minSdk = 26`, `targetSdk = 35`, `compileSdk = 35`, Java 17, `arm64-v8a` ABI filter for release.
- Zero hardcoded personal API keys; Pollinations keyless endpoint works out of the box.
- Optional integrations (Shizuku, Termux, local GGUF/MediaPipe models) must degrade gracefully if missing.
- Signed Release APK built with `babymomo-release.jks` and exported to `/home/antigravity/babymomo-agent/Babymomo-release.apk`.

## Review Focus
- **Malformed/truncated LLM JSON or `<think>` reasoning tags:** `LlmJsonParser` must strip `<think>...</think>`, markdown fences, and repair/extract valid JSON objects without crashing.
- **Free-tier 429/timeout/empty response:** `HybridLlmRouter` must automatically mark the failing provider in cooldown and fall back to the next configured provider down to `LocalLlmEngine` without losing the user's task.
- **Missing Shizuku or Termux:** Fast-path CLI calls must check availability (`ShizukuBridge.isAvailable()`, `TermuxBridge.isAvailable()`) and fall back cleanly to Android Intents or Accessibility UI loop.
- **Destructive action in Autopilot vs. Smart Safety Gate:** Payments, deletions, sending SMS/calls, and shell/Termux commands must require confirmation unless Autopilot is explicitly enabled.
- **Model file missing / corrupted on-device model:** `LocalLlmEngine` must return a clear error and never crash the foreground service if a `.gguf` or `.task` path is invalid.

---

### Task 1: Scaffold `babymomo-agent` Project, Signing Key & Core Config

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/wrapper/*`, `gradlew`, `app/build.gradle.kts`, `app/proguard-rules.pro`, `app/babymomo-release.jks`
- Create: `app/src/main/AndroidManifest.xml`, `app/src/main/res/xml/accessibility_service_config.xml`, `app/src/main/res/xml/network_security_config.xml`, `app/src/main/res/values/strings.xml`, `app/src/main/res/values/colors.xml`, `app/src/main/res/values/themes.xml`
- Create: `app/src/main/java/com/babymomo/agent/BabymomoApp.kt`, `app/src/main/java/com/babymomo/agent/data/Prefs.kt`, `app/src/main/java/com/babymomo/agent/data/AgentLog.kt`

**Interfaces:**
- Produces: `BabymomoApp`, `Prefs` (provider configs, free-tier keys, local model path/type, autopilot flag, Telegram token, Termux/Shizuku preferences), `AgentLog`.

- [ ] **Step 1: Initialize Gradle project structure from `MobileAgent` wrapper and configure `com.babymomo.agent`**
  Copy Gradle wrapper from `/home/antigravity/MobileAgent`, configure `compileSdk = 35`, `targetSdk = 35`, `minSdk = 26`, `abiFilters += "arm64-v8a"`, dependencies (`okhttp`, `kotlinx-serialization-json`, `material`, `work-runtime-ktx`, `com.llamatik:library:0.12.0`, `com.google.mediapipe:tasks-genai:0.10.35`, `junit`, `mockwebserver`).
- [ ] **Step 2: Generate release keystore `app/babymomo-release.jks` with `keytool` and configure `signingConfigs.create("release")`**
- [ ] **Step 3: Create `AndroidManifest.xml` with all required permissions** (`INTERNET`, `SYSTEM_ALERT_WINDOW`, `RECORD_AUDIO`, `CALL_PHONE`, `SEND_SMS`, `READ_CONTACTS`, `QUERY_ALL_PACKAGES`, `WRITE_SETTINGS`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `com.termux.permission.RUN_COMMAND`, `moe.shizuku.manager.permission.API_V23`) and service declarations (`AgentAccessibilityService`, `AgentForegroundService`, `OverlayService`, `NotificationAgentService`).
- [ ] **Step 4: Implement `BabymomoApp.kt`, `Prefs.kt`, `AgentLog.kt`**
- [ ] **Step 5: Verify Gradle sync & compile (`./gradlew testDebugUnitTest`)**
  Run: `cd /home/antigravity/babymomo-agent && ./gradlew testDebugUnitTest`
  Expected: `BUILD SUCCESSFUL`
- [ ] **Step 6: Commit**

---

### Task 2: Free-Running Hybrid AI Stack (`HybridLlmRouter` + Keyless + Cloud Fallback + On-Device `LlamaCpp` & `MediaPipe`)

**Files:**
- Create: `app/src/main/java/com/babymomo/agent/llm/ProviderConfig.kt`
- Create: `app/src/main/java/com/babymomo/agent/llm/LlmJsonParser.kt`
- Create: `app/src/main/java/com/babymomo/agent/llm/CloudLlmClient.kt`
- Create: `app/src/main/java/com/babymomo/agent/llm/LocalLlmEngine.kt`
- Create: `app/src/main/java/com/babymomo/agent/llm/LlamaCppEngine.kt`
- Create: `app/src/main/java/com/babymomo/agent/llm/MediaPipeLlmEngine.kt`
- Create: `app/src/main/java/com/babymomo/agent/llm/ModelDownloader.kt`
- Create: `app/src/main/java/com/babymomo/agent/llm/HybridLlmRouter.kt`
- Test: `app/src/test/java/com/babymomo/agent/llm/LlmJsonParserTest.kt`
- Test: `app/src/test/java/com/babymomo/agent/llm/HybridLlmRouterTest.kt`

**Interfaces:**
- Consumes: `Prefs`
- Produces: `HybridLlmRouter.chat(messages, imageBase64?) -> LlmResult`, `LlmJsonParser.extractJson(raw) -> String?`, `ModelDownloader`, `LocalLlmEngine`.

- [ ] **Step 1: Write failing unit tests for `LlmJsonParserTest` (`<think>` tag stripping, fenced JSON, malformed trailing text) and `HybridLlmRouterTest` (429 rate-limit failover using `MockWebServer` from provider 1 → provider 2 → local fallback)**
- [ ] **Step 2: Run tests to verify they fail**
  Run: `./gradlew testDebugUnitTest --tests "com.babymomo.agent.llm.*"`
- [ ] **Step 3: Implement `ProviderConfig`, `LlmJsonParser`, `CloudLlmClient`, `LocalLlmEngine` (`LlamaCppEngine` + `MediaPipeLlmEngine`), `ModelDownloader`, and `HybridLlmRouter`**
  Include built-in presets: Pollinations (`https://text.pollinations.ai/openai`, keyless), Gemini Free (`https://generativelanguage.googleapis.com/v1beta/openai/`), Groq (`https://api.groq.com/openai/v1`), OpenRouter `:free` (`https://openrouter.ai/api/v1`), Cloudflare Workers AI.
- [ ] **Step 4: Run tests to verify they pass**
  Run: `./gradlew testDebugUnitTest --tests "com.babymomo.agent.llm.*"`
  Expected: PASS
- [ ] **Step 5: Commit**

---

### Task 3: Device Control Bridges (Accessibility, Intents, Shizuku ADB, Termux CLI, Notification Reader)

**Files:**
- Create: `app/src/main/java/com/babymomo/agent/service/AgentAccessibilityService.kt`
- Create: `app/src/main/java/com/babymomo/agent/service/ShizukuBridge.kt`
- Create: `app/src/main/java/com/babymomo/agent/service/TermuxBridge.kt`
- Create: `app/src/main/java/com/babymomo/agent/service/IntentControlService.kt`
- Create: `app/src/main/java/com/babymomo/agent/service/NotificationAgentService.kt`
- Create: `app/src/main/java/com/babymomo/agent/service/VlmService.kt`
- Create: `app/src/main/java/com/babymomo/agent/agent/ScreenCapture.kt`

**Interfaces:**
- Consumes: `HybridLlmRouter`, `Prefs`
- Produces: `AgentAccessibilityService.instance`, `ShizukuBridge.runCommand(cmd)`, `TermuxBridge.runCommand(cmd, args)`, `IntentControlService`, `NotificationAgentService.getRecentNotifications()`, `VlmService.analyzeScreenshot(bitmap, goal)`.

- [ ] **Step 1: Implement `AgentAccessibilityService` and `ScreenCapture`** (UI tree dump + gesture dispatch + Android 11+ `takeScreenshot` for VLM).
- [ ] **Step 2: Implement `ShizukuBridge`** (availability check, `am`, `pm`, `svc`, `input`, `settings`, `dumpsys` with graceful fallback).
- [ ] **Step 3: Implement `TermuxBridge`** (`com.termux.RUN_COMMAND` intent dispatch + background stdout/JSON capture via `ResultReceiver`/`PendingIntent` service + availability check).
- [ ] **Step 4: Implement `IntentControlService`** (fuzzy app launcher, call, SMS, contacts, alarm/timer, volume, brightness, URL/search, clipboard, media keys).
- [ ] **Step 5: Implement `NotificationAgentService` and `VlmService`**
- [ ] **Step 6: Verify compilation (`./gradlew compileDebugKotlin`) and commit**

---

### Task 4: 3-Layer `TaskRouter`, `SafetyGate`, `SkillMemory`, `RecoveryEngine` & `AgentLoop`

**Files:**
- Create: `app/src/main/java/com/babymomo/agent/agent/AgentAction.kt`
- Create: `app/src/main/java/com/babymomo/agent/agent/SafetyGate.kt`
- Create: `app/src/main/java/com/babymomo/agent/agent/SkillMemory.kt`
- Create: `app/src/main/java/com/babymomo/agent/agent/RecoveryEngine.kt`
- Create: `app/src/main/java/com/babymomo/agent/agent/ActionExecutor.kt`
- Create: `app/src/main/java/com/babymomo/agent/agent/TaskRouter.kt`
- Create: `app/src/main/java/com/babymomo/agent/agent/AgentLoop.kt`
- Create: `app/src/main/java/com/babymomo/agent/service/AgentForegroundService.kt`
- Test: `app/src/test/java/com/babymomo/agent/agent/SafetyGateTest.kt`
- Test: `app/src/test/java/com/babymomo/agent/agent/TaskRouterTest.kt`
- Test: `app/src/test/java/com/babymomo/agent/agent/SkillMemoryTest.kt`

**Interfaces:**
- Consumes: `HybridLlmRouter`, `IntentControlService`, `ShizukuBridge`, `TermuxBridge`, `VlmService`, `AgentAccessibilityService`
- Produces: `TaskRouter.executeGoal(goal, onLog, onConfirmRequired)`, `AgentForegroundService`.

- [ ] **Step 1: Write failing unit tests for `SafetyGateTest` (blocks payments/deletions/SMS/shell when Autopilot=false, allows when Autopilot=true), `TaskRouterTest` (parses fast-path JSON actions for CLI/Intent/Termux/Shizuku), and `SkillMemoryTest` (saves and matches learned goal sequences)**
- [ ] **Step 2: Run tests to verify failure**
  Run: `./gradlew testDebugUnitTest --tests "com.babymomo.agent.agent.*"`
- [ ] **Step 3: Implement `AgentAction`, `SafetyGate`, `SkillMemory`, `RecoveryEngine`, `ActionExecutor`, `TaskRouter`, `AgentLoop`, and `AgentForegroundService`**
- [ ] **Step 4: Run tests to verify pass**
  Run: `./gradlew testDebugUnitTest --tests "com.babymomo.agent.agent.*"`
  Expected: PASS
- [ ] **Step 5: Commit**

---

### Task 5: Voice, Floating Overlay, Telegram Remote & Scheduled/Triggered Automations

**Files:**
- Create: `app/src/main/java/com/babymomo/agent/voice/VoiceService.kt`
- Create: `app/src/main/java/com/babymomo/agent/service/OverlayService.kt`
- Create: `app/src/main/java/com/babymomo/agent/telegram/TelegramBotManager.kt`
- Create: `app/src/main/java/com/babymomo/agent/automation/AutomationRule.kt`
- Create: `app/src/main/java/com/babymomo/agent/automation/AutomationWorker.kt`
- Create: `app/src/main/java/com/babymomo/agent/automation/AutomationScheduler.kt`

**Interfaces:**
- Consumes: `TaskRouter`, `AgentForegroundService`, `Prefs`
- Produces: `VoiceService` (STT + TTS), `OverlayService` (draggable bubble + mini prompt + stop button), `TelegramBotManager`, `AutomationScheduler`.

- [ ] **Step 1: Implement `VoiceService` (STT + TTS)**
- [ ] **Step 2: Implement `OverlayService` (floating bubble + quick command dialog + live status)**
- [ ] **Step 3: Implement `TelegramBotManager` (remote task execution + confirmation replies)**
- [ ] **Step 4: Implement `AutomationRule`, `AutomationWorker`, `AutomationScheduler` (WorkManager periodic/one-off + notification trigger dispatch)**
- [ ] **Step 5: Verify compilation (`./gradlew compileDebugKotlin`) and commit**

---

### Task 6: Material 3 UI, 1-Tap Free-Key Onboarding, Local Model Manager & Final Signed Release APK

**Files:**
- Create: `app/src/main/java/com/babymomo/agent/ui/MainActivity.kt`
- Create: `app/src/main/java/com/babymomo/agent/ui/OnboardingActivity.kt`
- Create: `app/src/main/java/com/babymomo/agent/ui/SettingsActivity.kt`
- Create: `app/src/main/java/com/babymomo/agent/ui/LocalModelsActivity.kt`
- Create: `app/src/main/java/com/babymomo/agent/ui/AutomationsActivity.kt`
- Create: `app/src/main/java/com/babymomo/agent/ui/LogAdapter.kt`
- Create: `app/src/main/res/layout/*.xml`, `app/src/main/res/drawable/*.xml`, `app/src/main/res/mipmap-*/*`

**Interfaces:**
- Consumes: `TaskRouter`, `HybridLlmRouter`, `ModelDownloader`, `AutomationScheduler`, `Prefs`
- Produces: Full Material 3 app UI + signed Release APK `Babymomo-release.apk`.

- [ ] **Step 1: Create Material 3 layouts, launcher icons, and `LogAdapter`**
- [ ] **Step 2: Implement `MainActivity` (command bar, quick-action chips, live AI tier badge, Shizuku/Termux/Accessibility status pills, live logs, confirmation dialog)**
- [ ] **Step 3: Implement `OnboardingActivity` (permissions checklist + 1-tap Free Key Setup Wizard for Gemini/Groq/OpenRouter/Cloudflare + Pollinations zero-key default)**
- [ ] **Step 4: Implement `SettingsActivity`, `LocalModelsActivity` (HuggingFace GGUF downloader + `.gguf`/`.task` file picker), and `AutomationsActivity`**
- [ ] **Step 5: Run full unit test suite & build signed Release APK**
  Run: `cd /home/antigravity/babymomo-agent && ./gradlew testDebugUnitTest assembleRelease`
  Copy `app/build/outputs/apk/release/app-release.apk` to `/home/antigravity/babymomo-agent/Babymomo-release.apk` and verify APK signature with `apksigner verify`.
- [ ] **Step 6: Commit**
