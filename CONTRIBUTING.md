# Contributing to ClipLoop

Thank you for helping improve **ClipLoop**!

## Requirements

1. **GPLv3 Compatibility:** All contributions must be licensed under `GPL-3.0-or-later`. Include `// SPDX-License-Identifier: GPL-3.0-or-later` at the top of every new Kotlin file (or `# SPDX-License-Identifier: GPL-3.0-or-later` for scripts).
2. **Code Formatting & Static Analysis:** ClipLoop enforces deterministic formatting with **Spotless (`ktfmt`, Kotlinlang style)**, Kotlin & Compose static analysis with **Detekt + Compose Rules** (`config/detekt/detekt.yml`), and strict **Android Lint** (`warningsAsErrors = true`).
3. **Privacy & Permissions:** ClipLoop must remain 100% offline with zero ads, zero analytics, zero telemetry, and no `INTERNET` or storage permissions.
4. **Pure-Kotlin / OS Media Stack:** Avoid bundling custom native C/C++ media libraries so the app stays compact and 16 KB page-size compliant (only AndroidX Compose's 16 KB-aligned `libandroidx.graphics.path.so` is permitted in release builds).
5. **Accessibility:** Keep all interactive controls reachable via TalkBack, Switch Access, and Voice Access (`48dp+` touch targets, meaningful `contentDescription`/`stateDescription`, semantic headings, and large-font compatibility).
6. **Version Control:** This repository uses [Jujutsu (`jj`)](https://jj-vcs.github.io/jj/) in colocated mode (`.jj` + `.git`), though standard Git pull requests are also welcome.

## Local Setup & Verification

Prerequisites: JDK 21 and Android SDK (API 36).

```bash
./scripts/format.sh
./scripts/verify.sh
```

`scripts/verify.sh` checks SPDX headers, verifies formatting (`spotlessCheck`), runs Detekt with Compose rules (`detekt`), runs all unit/Robolectric/accessibility tests (`testDebugUnitTest`), runs strict Android lint (`lintDebug`), builds `assembleDebug` and `bundleRelease`, and verifies 16 KB ELF alignment and zero sensitive permissions.
