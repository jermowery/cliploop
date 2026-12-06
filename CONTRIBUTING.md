# Contributing to ClipLoop

Thank you for helping improve **ClipLoop**!

## Requirements

1. **GPLv3 Compatibility (`SPDX`):** All contributions must be licensed under `GPL-3.0-or-later`. Include `// SPDX-License-Identifier: GPL-3.0-or-later` at the top of every new `.kt` and `.ts` file (or `# SPDX-License-Identifier: GPL-3.0-or-later` for `.sh` and `.py` scripts), verified by `scripts/check-spdx-headers.py`. Do not introduce GPLv3-incompatible dependencies, and update `OpenSourceCatalog` + `THIRD_PARTY_LICENSES.md` if runtime dependencies change.
2. **Code Formatting & Static Analysis:**
   - **Kotlin / Android (`:shared`, `:app`):** Deterministic formatting with **Spotless (`ktfmt`, Kotlinlang style)**, static analysis with **Detekt + Compose Rules** (`config/detekt/detekt.yml`), and strict **Android Lint** (`warningsAsErrors = true`).
   - **Web PWA (`web/`):** Deterministic formatting with **Oxfmt** (`oxfmt`), type-aware linting with **Oxlint** (`oxlint --type-aware --deny-warnings` + `oxlint-tsgolint`) and **Stylelint** (`stylelint-config-standard`), and strict **TypeScript** (`tsc` across isolated app, worker, Service Worker, test, and node configs).
3. **DRY Production / DAMP Tests:** Keep production code in `:shared`, `:app`, and `web/src/` DRY (shared encoders, geometry, estimators, and helpers — never duplicate encoder logic across targets). Keep unit and E2E tests DAMP (Descriptive And Meaningful Phrases): explicit, self-contained, readable without hidden shared test harnesses or control-flow branching inside test bodies.
4. **Privacy & Offline Invariants:**
   - Both Android and the Web PWA must remain 100% offline with zero ads, zero analytics, zero cookies, zero telemetry, and zero uploads.
   - Android must keep zero `INTERNET` and zero media/storage permissions.
   - The Web PWA must remain static-hostable (GitHub Pages compatible) with **zero `SharedArrayBuffer` or `COOP`/`COEP` header requirements** (WasmGC runs single-threaded inside a Web Worker) and zero runtime JS UI frameworks.
   - Android Play Store promotion from the Web PWA uses the native Web App Manifest `prefer_related_applications: true` + `related_applications` entry for `dev.mowery.cliploop` rather than custom promo banners/buttons.
5. **Pure-Kotlin / Platform Media Stack:** Avoid bundling custom native C/C++ media libraries (no FFmpeg `.so`/Wasm binaries) so Android stays compact and 16 KB page-size compliant (only AndroidX Compose's 16 KB-aligned `libandroidx.graphics.path.so` is permitted in release builds) and the Web PWA stays lightweight.
6. **Accessibility:** Keep all interactive controls reachable via screen readers, keyboard, Switch Access, and Voice Access (`48dp+` / `44px+` touch targets, meaningful labels/descriptions, semantic headings, and responsive text sizing).
7. **Version Control:** This repository uses [Jujutsu (`jj`)](https://jj-vcs.github.io/jj/) in colocated mode (`.jj` + `.git`), though standard Git pull requests are also welcome.

## Local Setup & Verification

Prerequisites: **JDK 21**, **Android SDK (API 36)**, and **Bun 1.4+**.

Install the pre-commit hook (checks SPDX headers, staged Kotlin Spotless formatting, and staged Web Oxfmt/Oxlint/`tsc` checks):

```bash
./scripts/install-hooks.sh
```

Format and verify all targets:

```bash
./scripts/format.sh
./scripts/verify.sh --e2e
```

Or run Web + `:shared` Wasm verification alone via `./scripts/verify-web.sh --e2e` (pass `--skip-wasm-browser-test` only if no Chrome/Chromium binary is available locally).

- `scripts/verify.sh` checks SPDX headers (`scripts/check-spdx-headers.py` across `app/src`, `shared/src`, `web/*.ts`, `web/src`, `web/e2e`, `scripts/`), checks for hardcoded Android UI strings (`scripts/check-hardcoded-strings.py`), runs `spotlessCheck`, `detekt`, `:shared:jvmTest`, `testDebugUnitTest`, `lintDebug`, `assembleDebug`, `bundleRelease`, verifies 16 KB ELF alignment and zero sensitive permissions in the release AAB (`scripts/check-aab-compliance.py`), and runs `./scripts/verify-web.sh` (forwarding `--e2e`).
- `scripts/verify-web.sh --e2e` runs `:shared:wasmJsBrowserTest` + `:shared:wasmJsBrowserProductionLibraryDistribution` and runs `format:check`, `lint`, `typecheck`, `bun test` (Happy DOM + `@testing-library/dom`), `vite build`, and Playwright Chromium E2E tests against `vite preview --base /cliploop/app/`.
