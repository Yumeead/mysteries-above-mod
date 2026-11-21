---
name: copy-frames-out-of-build
description: "Frames shown to the user go to mod/run/screenshots/<topic>/, not left in mod/build/run: any later gradle run wipes them"
metadata:
  node_type: memory
  type: feedback
  originSessionId: ceb8abc1-4712-4035-8a09-778dd731d629
  modified: 2026-11-20T21:26:08.305Z
---

After a client game test, copy the frames the user is meant to look at into `mod/run/screenshots/<topic>/` (ignored by
git, untouched by builds) and give that path. `mod/build/run/clientGameTest/screenshots` is wiped by the next gradle run,
even `runGameTest`.

**Why:** 20.11.2026 the user went to look at the Visionary phase 2 frames and found nothing: I had run the server game
tests after the client test, which cleared `mod/build/run`.

**How to apply:** copy right after the client test, before any other gradle task. Related: [[run-only-the-needed-game-test]].
