---
name: playwright-pwa-e2e
description: >-
  End-to-end Playwright browser testing patterns for ClipLoop's static Offline
  Web PWA against vite preview. Use when writing or debugging tests in web/e2e/
  involving synthetic test videos, Web Workers, file downloads, or Service
  Worker offline mode.
---

# Playwright PWA End-to-End Testing (`web/e2e/`)

ClipLoop's browser E2E suite verifies the **built production bundle** (`web/dist/`)
served by `vite preview`, exercising real Kotlin/Wasm (WasmGC) execution inside a
Web Worker, browser `<video>` / Canvas / WebCodecs media pipelines, file
downloads, Web App Manifest metadata, and Service Worker offline operation.

## Configuration & Commands (`web/playwright.config.ts`)

- **Browser:** Desktop Chrome (`chromium` project), `workers: 1`, `fullyParallel: false`, `acceptDownloads: true`, `launchOptions: process.env.CI ? { args: ['--no-sandbox'] } : {}` (required on Ubuntu 24.04 CI runners).
- **Web server & subpath parity:** `bunx vite preview --base /cliploop/app/ --host 127.0.0.1 --port 4173 --strictPort` with `baseURL: 'http://127.0.0.1:4173/cliploop/app/'` so E2E matches production GitHub Pages subpath routing.
- **Commands:**
  ```bash
  ./scripts/verify-web.sh --e2e   # Runs :shared:wasmJsBrowserTest, Wasm build, lint/typecheck/unit tests, vite build, then Playwright
  cd web && bun run test:e2e      # Runs bunx playwright test against built web/dist/
  ```
- **CI setup (`.github/workflows/ci.yml`):** installs Chromium via `bunx playwright install --with-deps chromium` and uploads `web/playwright-report/` and `web/test-results/` on failure.

## Key E2E Patterns & Invariants

1. **Zero Committed Binary Fixtures — Synthesize Videos In-Browser:**
   - Do not commit `.mp4`/`.webm` test fixtures to the repo.
   - Generate multi-frame synthetic test videos inside the browser context (drawing animated frames onto a `<canvas>` captured via `canvas.captureStream()`, optionally paired with an `AudioContext` `MediaStreamAudioDestinationNode` oscillator track for WebM audio E2E, recorded via `MediaRecorder`), and upload via `setInputFiles` or file chooser.
2. **Exercise Real Production Workers & WasmGC:**
   - Never mock away the Web Worker or `@cliploop/shared` Wasm module in E2E tests.
   - Because `vite preview` serves `web/dist/` without `COOP`/`COEP` headers, Playwright tests confirm that single-threaded WasmGC + Canvas + WebCodecs work on static hosting with no `SharedArrayBuffer`.
3. **Download, Magic-Byte & Media Assertions:**
   - Wait for `page.waitForEvent('download')`, inspect output bytes (`GIF89a` for GIF, `RIFF....WEBPVP8X` + `ANIM` for Animated WebP, EBML `0x1A 0x45 0xDF 0xA3` + `webm` DocType for WebM), and verify rendered dimensions/duration/playability (`<img>` decoded size, finite `<video>` duration & audio track, zero Lossless WebP toggle on Web).
4. **Cancel Dialog, Offline Service Worker, `POST ./share-target` & License Routes:**
   - Verify mid-conversion Cancel `<dialog>` stays clickable across live progress ticks and returns cleanly to Editor.
   - Wait for `navigator.serviceWorker.ready`, verify `manifest.webmanifest` declares `prefer_related_applications: true` and `related_applications` (`dev.mowery.cliploop`, `platform: "play"`), verify zero duplicate entries in `dist/sw.js` precache manifest, verify direct GETs to `./licenses/gpl_v3.txt` / `./licenses/WORKBOX-MIT.txt` return plain text (not `index.html`), and test `POST ./share-target` + video conversion under `context.setOffline(true)`.
5. **DAMP E2E Structure & Clean Paths:**
   - Keep each test scenario explicit and self-contained, start every `.ts` file with `// SPDX-License-Identifier: GPL-3.0-or-later`, and keep any optional screenshot capture strictly gated behind `process.env.CLIPLOOP_E2E_SCREENSHOT_DIR` (never commit hardcoded local paths).
