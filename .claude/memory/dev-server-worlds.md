---
name: dev-server-worlds
description: which world the dev server opens (polygon or the old flat world), what is switched off in it and how to switch back
metadata:
  type: project
---

Since 29.12.2026 `mod/run/server.properties` has `level-name=polygon`, `level-type=minecraft\:normal`: a normal-terrain test world the user asked for (plains at spawn, forest and ocean near). The old flat world is untouched in `mod/run/world` (`level-name=world`, `level-type=minecraft\:flat`).

**Why:** the user wants to test abilities on real terrain without mobs in the way. In polygon `spawn_mobs`, `spawner_blocks_work`, `raids` and `mysteries_above:creature_ambient_chance` / `creature_structure_chance` are off, `keep_inventory` is on.

**How to apply:** Spirit World dwellers obey `spawn_mobs`, so "nobody swims there" in polygon is not a bug: `/gamerule spawn_mobs true` for that test. The mod's ambient creatures do not obey `spawn_mobs`, only their own rules. `mod/run` is not in git, so another machine has no polygon. See [[in-game-verification-with-two-clients]].
