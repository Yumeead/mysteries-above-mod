---
name: visionary-recall-needs-live-body
description: "Good Memory's Recall draws the memory double from the live entity's model, so far/dead/unloaded bodies are not recalled and the pose is today's; revisit in Visionary phase 7"
metadata:
  node_type: memory
  type: project
  originSessionId: ceb8abc1-4712-4035-8a09-778dd731d629
  modified: 2026-11-20T21:24:30.659Z
---

Known flaw of Good Memory's «Пригадати» (Visionary Seq. 9, phase 2, 20.11.2026): the memory double is `Lashes.double` of
the **live** entity on the client (`client/render/Echoes`, replays). So a kept body the client no longer tracks (walked
past tracking range, died, unloaded chunk) is silently not recalled, even if the last-seen spot is near; and the replay
uses the body's **current** pose (a villager asleep now walks its old path lying down).

**Decision (user, 20.11.2026):** leave as is until phase 7 (two-client play), then judge whether it shows in play.

**How to apply:** raised again at phase 7 (26.11.2026), waiting for the user's verdict after two-client play. Fix options offered: (1) client snapshots the look (type, skin, pose per
tick) with the tape, honest, about a day of client work; (2) server sends type and skin, client builds a temporary copy,
cheaper, pose stays default. Recommended (1) if fixed at all. Related: [[visionary-rework-plan]].
