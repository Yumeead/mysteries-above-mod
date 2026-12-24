---
name: door-rework-plan
description: "Door rework (Seq. 9-5 and the Spirit World): plan written and approved 22.12.2026; phases 0-7 built; phases 5 (rework), 6 (Seq. 5) and 7 (creatures, 24.12.2026) not played yet; phase 4 (Seq. 6) built 23.12.2026; phases 2 and 3 played on two clients 23.12.2026; phase 4 too; the reworked Two Faces not confirmed"
metadata:
  node_type: memory
  type: project
  originSessionId: 883d2c01-755f-429b-9a41-b5cacf0a040a
  modified: 2026-12-22T15:54:56.960Z
---

Plan: `docs/pathways/door-rework-plan.md`, written 22.12.2026 at the user's request from the wiki pages they put in `docs/pathways/`
(Door abilities, Spirit World), in the form of [[visionary-rework-plan]].

**Why:** only Door Opening, Blink and the Traveller's Door were reworked (14.11.2026); the other ten powers are still the first port, and the
white Spirit World does not match the novel.

**How to apply:** all twelve decisions in §10 were approved as recommended on 22.12.2026; do not ask them again. Phase 0 (spikes) is done
the same day on `spike/door-phase0`: all seven answers are yes, results and the Spirit World recipe are in the plan's «Журнал» (§8). The spike
code is throwaway: `DoorSpike.kt` went with phase 3, `DoorSpikeClientGameTest` with phase 5.

Phase 1 was done the same day on the same branch; both are committed there, not merged or pushed. The user played it on two clients
the same day ([[in-game-verification-with-two-clients]]): all of it works. 
Phase 2 (Seq. 8) was asked for and built the same evening on the same branch; the user played it once and had the flash and the grease changed; replayed with phase 3 on 23.12.2026, no complaints. 
Phase 3 (Seq. 7, the ball, the star, the scars) was asked for and built on 23.12.2026, checked by frames, vanilla and Iris, and played on two clients the same day: "almost all good".
The one objection was that Two Faces had nothing to hold an already masked person against; it now takes the second face from those the
Astrologer has met (built the same day, not played yet). Phase 4 (Seq. 6, patterns, pages, the notebook ring) was asked for and built on 23.12.2026, checked by frames, vanilla and Iris, and played on two clients the same day:
"all super" but the closing of the sheet, which was rebuilt as bending paper (stiff halves turning edge-on were rejected).
Phase 5 (the Spirit World: sea, bearings, island, Eye, jellyfish, castle) was asked for and built on 23.12.2026, checked by frames, vanilla and
Iris. The user played it the same day and asked for: no skulls on the jellyfish, no figures at the edge of the eye (deleted), a voxel Reinette by
Blockbench's guide, castles off the villages, fast flight without lag, a longer stay. All reworked the same day (table in the plan's journal);
the rework is committed and not played yet.
Phase 6 (Seq. 5: three steps, chase, doors to a lodestone, the glass under a Prohibition, the Invisible Hand) was asked for and built on 23.12.2026,
checked by frames, vanilla and Iris; not played.
Phase 7 (the tricks in creatures' hands, Vulkan, two icons) was asked for and built on 24.12.2026; not played. The branch was merged into main the same day at the user's request.
The same day the copies of Record were made to follow the wiki: as strong as whoever showed the power, hard powers always weaker. The user was told that Wind Flight
grows dearer with the Sequence though its comment says cheaper, and chose to leave it for now. The phase closes only when the
user has played it and agreed.
Making the peephole a wheel mode instead of a crouch was offered and not taken up. What was decided on the way is in the plan's «Журнал».

The user rejected the first Spirit World look (pixel squares, sharp-edged sheets) the same day: it must be rendered like the Mind World's
northern lights, but on every side in space, not only in the sky. Rebuilt so (`SpiritSea`); the user has yet to judge it in play.
