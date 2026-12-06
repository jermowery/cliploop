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

- **Browser:** Desktop Chrome (`chromium` project), `workers: 1`, `fullyParallel: false`, `acceptDownloads: true`.
- **Web server:** `bun run preview --host 127.0.0.1 --port 4173 --strictPort` on `http://127.0.0.1:4173/`.
- **Commands:**
  ```bash
  ./scripts/verify-web.sh --e2e   # Builds :shared Wasm, unit tests, vite build, then runs Playwright
  cd web && bun run test:e2e      # Runs bunx playwright test against built web/dist/
  ```
- **CI setup (`.github/workflows/ci.yml`):** installs Chromium via `bunx playwright install --with-deps chromium` and uploads `web/playwright-report/` and `web/test-results/` on failure.

## Key E2E Patterns & Invariants

1. **Zero Committed Binary Fixtures — Synthesize Videos In-Browser:**
   - Do not commit `.mp4`/`.webm` test fixtures to the repo.
   - Generate multi-frame synthetic test videos inside the browser context (e.g., drawing animated frames onto a `<canvas>` captured via `canvas.captureStream()` + `MediaRecorder` producing a real `video/webm` `Blob`/`File`, and uploading it via `setInputFiles` or file chooser).
2. **Exercise Real Production Workers & WasmGC:**
   - Never mock away the Web Worker or `@cliploop/shared` Wasm module in E2E tests.
   - Because `vite preview` serves `web/dist/` without `COOP`/`COEP` headers, Playwright tests automatically confirm that single-threaded WasmGC + Canvas + WebCodecs work on static hosting with no `SharedArrayBuffer`.
3. **Download & Magic-Byte Verification:**
   - Wait for `page.waitForEvent('download')`, save or read the downloaded file stream, and assert exact binary headers (e.g., `GIF89a` for GIF, `RIFF....WEBPVP8X` + `ANIM` for Animated WebP, EBML `0x1A 0x45 0xDF 0xA3` + `webm` DocType for WebM) alongside live UI preview assertions (`<img>` / playable `<video>`).
4. **Offline Service Worker & Manifest Verification:**
   - Wait for `navigator.serviceWorker.ready` after loading the preview app, verify `manifest.webmanifest` declares `prefer_related_applications: true` and `related_applications` containing `dev.mowery.cliploop` (`platform: "play"`), then switch the Playwright context offline (`context.setOffline(true)`), reload the page, and assert a complete video conversion succeeds offline.
5. **DAMP E2E Structure:**
   - Keep each test scenario explicit and readable end-to-end (`editor_...`, `convertToGif_...`, `convertToWebp_...`, `convertToWebm_...`, `pwa_...`), with every E2E `.ts` file starting with `// SPDX-License-Identifier: GPL-3.0-or-later`.
