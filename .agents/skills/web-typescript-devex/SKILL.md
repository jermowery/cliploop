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
   - Every `.ts` file in `web/src/` and `web/e2e/` (plus root `web/*.ts` configs) must begin with `// SPDX-License-Identifier: GPL-3.0-or-later`.
   - Enforced by `scripts/hooks/pre-commit`, `scripts/verify.sh`, and `.github/workflows/ci.yml` (`.d.ts` files are excluded).
2. **Strict TypeScript (`web/tsconfig.json`):**
   - `strict: true`, `noUnusedLocals: true`, `noUnusedParameters: true`, `noFallthroughCasesInSwitch: true`, `noUncheckedIndexedAccess: true`, `noImplicitOverride: true`.
   - Consumes `:shared` Kotlin/Wasm types via `@cliploop/shared` mapped to `../shared/build/dist/wasmJs/productionLibrary/cliploop-shared.d.ts` — build `:shared:wasmJsBrowserProductionLibraryDistribution` before running `tsc --noEmit`.
3. **Zero Runtime UI Frameworks & DRY Production Code:**
   - Keep `web/` dependency-light: zero runtime JS UI frameworks (`dependencies` stays empty/minimal; tooling lives in `devDependencies` under MIT/Apache-2.0).
   - Keep formatting, estimation, capability checks, and state updates DRY in dedicated modules (`src/ui/`, `src/media/`, `src/wasm/`).

## Formatting, Linting & Typecheck Gates

Run from `web/` (or via `./scripts/format.sh` and `./scripts/verify-web.sh` from repo root):

```bash
bun run format        # oxfmt --write . (2-space indent, singleQuote, semi, printWidth 100)
bun run format:check  # oxfmt --check .
bun run lint          # oxlint && stylelint "src/**/*.css"
bun run typecheck     # tsc --noEmit
```

- **Oxlint (`web/.oxlintrc.json`):** enables `typescript`, `unicorn`, and `oxc` plugins with `correctness: "error"`, `suspicious: "warn"`, `typescript/no-explicit-any: "error"`, `typescript/consistent-type-imports: "warn"`, and `no-console` restricted to `warn`/`error`.
- **Stylelint (`web/.stylelintrc.json`):** extends `stylelint-config-standard`.
- **VS Code Integration (`.vscode/settings.json`):** `oxc.oxc-vscode` formats and runs `source.fixAll.oxc` on save (`oxc.typeAware: true`) for TS/JS/CSS/HTML/JSON; `dbaeumer.vscode-eslint` and `esbenp.prettier-vscode` are unwanted.

## DAMP Unit Testing (`bun test` + Happy DOM + Testing Library)

- **Config (`web/bunfig.toml`):** sets `root = "./src/__tests__"` and `preload = ["./src/__tests__/test-setup.ts"]` (registers Happy DOM globals and `@testing-library/jest-dom` matchers).
- **DAMP Principle:** Keep each test in `web/src/__tests__/*.test.ts` explicit and self-contained with descriptive names (`getByRole`, `getByLabelText`, `getByText`). Avoid shared mutable fixtures or helper abstractions that hide test setup, and avoid loops/conditionals inside test assertions.
- **Mocking the Wasm Bridge:** Inject fake/stub implementations behind the `WasmBridge` TypeScript interface (`src/wasm/`) so UI and capability tests run purely in Bun without spawning a browser or loading `cliploop-shared.wasm`.

## Verification Commands

```bash
./scripts/verify-web.sh        # Builds :shared Wasm, runs format:check, lint, typecheck, bun test, vite build
./scripts/verify-web.sh --e2e  # Same + Playwright Chromium E2E tests
```
