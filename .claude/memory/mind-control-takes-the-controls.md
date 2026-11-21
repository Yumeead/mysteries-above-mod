---
name: mind-control-takes-the-controls
description: "A power that makes a player go somewhere must drive them (turn, walk, jump) as if the game took the controls, not pull or drift them; the player's own keys are resistance"
metadata:
  node_type: memory
  type: feedback
  originSessionId: 03d9e332-35ad-4b32-9337-2bffe8dab666
  modified: 2026-11-21T11:59:33.074Z
---

When a mind power makes a player move (Visionary cue «Іди», later Hypnosis «Іди за мною», Battle Hypnotism), the
player's own client drives them: the body turns to the place, walks at full step, jumps a ledge. A pull or soft drift
is wrong. Any key the player presses is resistance and wins while held.

**Why:** the user, 21.11.2026: «якщо це просто тягнення то це погано, якщо гравець не супротивиться, то він буквально
має йти (начебто гра перехватила управління)».

**How to apply:** route it through `Psyche.Sway` (`WALK`) and `client/input/PsycheInput`, not velocity on the server.
Same day: Appeasement must always work on oneself (frenzy, stupor, any loss of control) — `Ability.castsWhileRestrained`.
Related: [[visionary-rework-plan]], [[full-restraint-not-attributes]].
