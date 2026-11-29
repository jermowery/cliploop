# Contributing to ClipLoop

Thank you for helping improve **ClipLoop**!

## Requirements

1. **GPLv3 Compatibility:** All contributions must be licensed under `GPL-3.0-or-later`. Include `// SPDX-License-Identifier: GPL-3.0-or-later` at the top of every new Kotlin file.
2. **Privacy & Permissions:** ClipLoop must remain 100% offline with zero ads, zero analytics, zero telemetry, and no `INTERNET` or storage permissions.
3. **Pure-Kotlin / OS Media Stack:** Avoid bundling native C/C++ libraries so the app stays compact and automatically 16 KB page-size compliant.
4. **Accessibility:** Keep all interactive controls reachable via TalkBack, Switch Access, and Voice Access (`48dp+` touch targets, meaningful `contentDescription`/`stateDescription`, semantic headings, and large-font compatibility).
5. **Version Control:** This repository uses [Jujutsu (`jj`)](https://jj-vcs.github.io/jj/) in colocated mode (`.jj` + `.git`), though standard Git pull requests are also welcome.

## Local Setup & Verification

Prerequisites: JDK 21 and Android SDK (API 36).

```bash
./scripts/verify.sh
```

`scripts/verify.sh` checks SPDX headers, runs all unit/Robolectric/accessibility tests (`testDebugUnitTest`), runs Android lint (`lintDebug`), builds `assembleDebug` and `bundleRelease`, and verifies 16 KB ELF alignment and zero sensitive permissions.
