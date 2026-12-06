# Local Audio-LLM Decision (`docs/local-audio-llm.md`)

Date: **2026-12-06**
Issue: `mixxermannipro/tapwing-keyboard#132`

---

## 1. Decision Summary

Tapwing selects **Google LiteRT-LM Android (`com.google.ai.edge.litertlm:litertlm-android:0.20.1`)** running **Gemma 4 E2B IT** (with **Gemma 4 E4B IT** optional for 8+ GB RAM devices) as its native on-device Audio-LLM runtime (`LocalAudioLlmEngine`), rather than `Llamatik` / `llama.cpp` `mtmd`.

---

## 2. Candidate Evaluation Matrix (Verified 2026-12-06)

| Criterion | LiteRT-LM `0.20.1` + Gemma 4 `.litertlm` | Llamatik (`1.10.1` / `2.x`) + `llama.cpp` `mtmd` |
|---|---|---|
| **Native Audio Input Support** | **Yes — Verified**: `EngineConfig(..., audioBackend = Backend.CPU())` and `Contents.of(Content.AudioFile(path), Content.Text(prompt))` verified directly in `litertlm-android-0.20.1.aar` bytecode. | **No public Kotlin Audio API**: Llamatik `1.10.1` exposes text (`LlamaBridge`) and Whisper (`WhisperBridge`); Llamatik `2.x` `MultimodalBridge` currently exposes image APIs (`analyzeImageBytesStream`), not Gemma 4 audio encoder inputs. |
| **Gemma 4 Edge Audio Weights** | **Verified & Ungated**: `litert-community/gemma-4-E2B-it-litert-lm` (`2,588,147,712` bytes, commit `2e12bfd869b2962984f97a1f2a26807316d534cc`) and `litert-community/gemma-4-E4B-it-litert-lm` (`3,659,530,240` bytes, commit `f254b5ba6e36f7d89cc7892e268e9877bc20f0a0`) include built-in USM-style audio encoders. | Requires separate GGUF + audio mmproj conversion and custom JNI bindings in `libmtmd`, increasing native maintenance & crash risk. |
| **Hardware Acceleration** | Built-in CPU (XNNPack) + optional GPU/NPU backends (`Backend.CPU()`, `Backend.GPU()`, `Backend.NPU`), plus memory-mapped embeddings and on-demand audio encoder loading. | CPU + Vulkan/OpenCL via custom native build; no prebuilt Kotlin Gemma 4 audio pipeline. |
| **APK / AAB Size Impact** | `litertlm-android-0.20.1.aar` is `10,069,733` bytes (~9.6 MiB) total; `jni/arm64-v8a/liblitertlm_jni.so` is `10.36 MiB` uncompressed (~4 MiB compressed in AAB). Model weights stay 100% downloadable on demand. | Already bundled (~34 MiB uncompressed), but adding `mtmd` audio support would require replacing/rebuilding native `.so` binaries or migrating to `2.x`. |
| **16 KB ELF Page Alignment** | **PASS (`16384`)**: Verified `PT_LOAD` segment alignments `[16384, 16384, 16384]` directly on `jni/arm64-v8a/liblitertlm_jni.so` inside `litertlm-android-0.20.1.aar`. | `libllama_jni.so` passes, but any custom `mtmd` build would require manual NDK r28+ 16-KB verification. |
| **License Compatibility** | **Apache-2.0** (`litertlm-android` POM & `gemma-4-E2B-it-litert-lm` / `gemma-4-E4B-it-litert-lm` Hugging Face model cards). Fully compatible with `GPL-3.0-or-later`. | MIT / Apache-2.0. |

---

## 3. Architecture & Resource Guardrails

1. **Zero Bundled Weights:** Both `gemma-4-E2B-it.litertlm` (2.41 GiB, min 6 GB RAM) and `gemma-4-E4B-it.litertlm` (3.41 GiB, min 8 GB RAM) are optional user-initiated downloads pinned by commit hash, exact byte size, and SHA-256 (`DownloadIntegrityVerifier`).
2. **Mutual Exclusion in RAM:** Before loading `LocalAudioLlmEngine`, `SherpaOnnxEngine`, `LocalInferenceEngine` (Whisper), and `LocalLlmEngine` (Llamatik GGUF) are unloaded first (`evictOtherHeavyModelsIfNeeded`), preventing OOM on 6–8 GB devices.
3. **Thermal & Idle Watchdogs:** `VoiceEngineTierSelector` automatically bypasses `LOCAL_AUDIO_LLM` when RAM `< 6 GB` or the device reports thermal throttling (`PowerManager.THERMAL_STATUS_SEVERE`+), falling back seamlessly to `LOCAL_PLUS` (`Sherpa + GGUF`) or `LOCAL_BASIC` (`Sherpa + rules`). All loaded engines unload on `ACTION_SCREEN_OFF` and after 60 s idle.
4. **R8 / ProGuard Compatibility:** `app/proguard-rules.pro` preserves `com.google.ai.edge.litertlm.**` so reflection/Gson/JNI hooks remain intact in release builds.
