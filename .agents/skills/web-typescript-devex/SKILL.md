---
name: web-typescript-devex
description: >-
  Web frontend toolchain, formatting, linting, strict TypeScript, and Bun +
  Happy DOM unit testing standards for ClipLoop's web/ PWA. Use when editing
  TypeScript, CSS, HTML, or unit tests under web/.
---

# Web TypeScript DevEx & Unit Testing (`web/`)

ClipLoop's Web PWA uses a Bun-first, zero-framework toolchain built on strict
TypeScript, Oxc (`oxlint` + `oxfmt`), Stylelint, and `bun test` with Happy DOM
and `@testing-library/dom`.

## Required File & Code Conventions

1. **SPDX Header (Non-Negotiable):**
   - Every `.ts` file in `web/` (root config `.ts` files, `web/src/`, and `web/e2e/`, excluding `.d.ts`/`.d.mts`) must begin with `// SPDX-License-Identifier: GPL-3.0-or-later`.
   - Enforced by `scripts/check-spdx-headers.py` (invoked from `scripts/hooks/pre-commit`, `scripts/verify.sh`, `.github/workflows/ci.yml`, and `.github/workflows/release.yml`).
2. **Isolated Strict TypeScript (`web/tsconfig*.json`):**
   - `web/tsconfig.json` references 5 isolated project configs: `tsconfig.app.json` (browser DOM, no worker/test globals), `tsconfig.sw.json` (`webworker`), `src/worker/tsconfig.json` (`WebWorker`), `src/__tests__/tsconfig.json` (`bun` + `@testing-library/jest-dom`), and `tsconfig.node.json` (`vite.config.ts`, `playwright.config.ts`).
   - Strict options (`strict`, `noUnusedLocals`, `noUnusedParameters`, `noFallthroughCasesInSwitch`, `noUncheckedIndexedAccess`, `noImplicitOverride`) consume `:shared` Kotlin/Wasm types via `@cliploop/shared` mapped to `../shared/build/dist/wasmJs/productionLibrary/cliploop-shared.d.mts` — build `:shared:wasmJsBrowserProductionLibraryDistribution` before running `bun run typecheck`.
3. **Zero Runtime UI Frameworks & DRY Production Code:**
   - Keep `web/` dependency-light: zero runtime JS UI frameworks (only Workbox SW runtime `workbox-precaching` + `workbox-routing` ships in `sw.js`; dev tooling lives in `devDependencies` under MIT/Apache-2.0).
   - Keep formatting, estimation, capability checks, and state updates DRY in dedicated modules (`src/ui/`, `src/media/`, `src/wasm/`, `src/worker/`).

## Formatting, Linting & Typecheck Gates

Run from `web/` (or via `./scripts/format.sh` and `./scripts/verify-web.sh` from repo root):

```bash
bun run format        # oxfmt --write . (2-space indent, singleQuote, semi, printWidth 100)
bun run format:check  # oxfmt --check .
bun run lint          # oxlint --type-aware --deny-warnings && stylelint "src/**/*.css"
bun run typecheck     # tsc --noEmit across all 5 project tsconfigs
```

- **Oxlint (`web/.oxlintrc.json` + `oxlint-tsgolint`):** enables `typescript`, `unicorn`, and `oxc` plugins with `correctness: "error"`, `suspicious: "warn"`, `typescript/no-explicit-any: "error"`, `typescript/consistent-type-imports: "warn"`, `typescript/no-floating-promises: "error"`, `typescript/no-misused-promises`, `typescript/await-thenable: "error"`, and `no-console` restricted to `warn`/`error` (`--deny-warnings` treats all warnings as failures).
- **Stylelint (`web/.stylelintrc.json`):** extends `stylelint-config-standard`.
- **VS Code Integration (`.vscode/settings.json`):** `oxc.oxc-vscode` formats and runs `source.fixAll.oxc` on save (`oxc.typeAware: true`) for TS/JS/CSS/HTML/JSON; `dbaeumer.vscode-eslint` and `esbenp.prettier-vscode` are unwanted.

## DAMP Unit Testing (`bun test` + Happy DOM + Testing Library)

- **Config (`web/bunfig.toml`):** sets `root = "./src/__tests__"` and `preload = ["./src/__tests__/test-setup.ts"]` (registers Happy DOM globals and `@testing-library/jest-dom` matchers).
- **Test Suites (`web/src/__tests__/`):** `appController.test.ts`, `appUi.test.ts`, `capabilities.test.ts`, `encoderWorker.test.ts`, `formatters.test.ts`, `videoExtractor.test.ts`, and `wasmBridge.test.ts`.
- **DAMP Principle:** Keep each test explicit and self-contained with descriptive names (`getByRole`, `getByLabelText`, `getByText`). Avoid shared mutable fixtures or helper abstractions that hide test setup, and avoid loops/conditionals inside test assertions.
- **Mocking the Wasm Bridge:** Inject fake/stub implementations behind the `ClipLoopCore` interface (`src/wasm/wasmBridge.ts`) so UI, worker, and extractor tests run purely in Bun without spawning a browser or loading `cliploop-shared.wasm`.

## Verification Commands

```bash
./scripts/verify-web.sh        # Runs :shared:wasmJsBrowserTest + Wasm build, format:check, lint, typecheck, bun test, vite build
./scripts/verify-web.sh --e2e  # Same + Playwright Chromium E2E tests (pass --skip-wasm-browser-test only if no Chrome binary exists)
```
