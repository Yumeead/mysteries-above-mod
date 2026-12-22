---
name: visionary-rework-plan
description: "Visionary rework plan (20.11.2026): docs/pathways/visionary-rework-plan.md; phases 0–6 built on branch spike/visionary-phase0 (§8.1–8.8), §10 approved"
metadata:
  node_type: memory
  type: project
  originSessionId: d5e586b3-85df-4adb-94fa-4109d6f75fff
  modified: 2026-11-21T12:00:00.000Z
---

Plan for reworking all Visionary abilities and effects, written 20.11.2026 on request as a markdown file (the user said
no new artifact, no code): `docs/pathways/visionary-rework-plan.md`. Based on the rendering-engine artifact
(BS6LZBxMymFbKNCbRMpUWH) and the wiki pages in `docs/pathways/`.

Core of it: Seq 9–8 visuals are caster-only, 7–6 victim-only (own fullscreen pass `MindLens` + HUD twin under Iris),
Seq 5 lives in a new dimension `mysteries_above:mind_world` (dream bubbles over sleeping players and villagers, grey Sea,
Sky of Spirituality; dream scenes via Door's `carve`). Roster: merges (ScanGaze+passive, IntentReader+DangerSense), new
Awe at Seq 7, Cue becomes Hypnosis at Seq 6 (same identity), Dragon Scale becomes a trait. Seven phases, spikes first.

**Status (26.11.2026):** all ten §10 decisions approved as recommended. Phases 0–6 and the Mental Dragon rework are
committed on `spike/visionary-phase0` (user: phase 1 and later go on that branch). Phase 7 started 26.11: rules moved to
`.claude/rules/visionary-pathway.md`, `-Piris` flag added, 96 frames each on OpenGL/Vulkan/Iris in
`mod/run/screenshots/visionary-phase7/`, Iris fix (no emissive dragon/signs under a pack) — uncommitted. Two-client play (26.11) found overlapping private texts
(fixed in `PrivateSight`) and that Telepathy's info is useless as shown. **User decisions 26.11:** Visionary gets its own book
tab «Пам'ять» (Dossiers mechanism, own look); Telepathy fills person cards with home, grave, dearest item, pathway emblem,
day trail (30 min, server samples positions per minute), fear (last attacker); places as torn vanilla-map fragments plus a
compass rose, no numbers; pinning a place spawns a private dream-mote trail toward it. Plan §8.10. **Built 27.11.2026**
(uncommitted): Recollections/Whereabouts/MemoryMaps, MemoryPage, DreamThread, DreamMiniature (roofless tilted home globe in
a WAKE bubble), frames in mod/run/screenshots/visionary-memory/. Recall verdict still pending ([[visionary-recall-needs-live-body]]).

**How to apply:** before implementing, read the doc and check which §10 decisions the user made. Related:
[[immersive-abilities-direction]], [[spirit-world-dimension]], [[full-restraint-not-attributes]], [[justiciar-effects-design]].
