---
name: in-game-verification-with-two-clients
description: "The user verifies abilities by playing them on two dev clients and reports exact symptoms; give a checklist, and defer what the dev environment cannot show instead of building workarounds"
metadata:
  type: feedback
---

The user judges an ability by **playing** it, on two clients when another player is involved, and reports symptoms precisely and
separately ("tab name changed, chat name did not, skin did not"). Give a checklist per ability: exact commands, what each player
should see, and the two or three things most likely to break.

When the dev environment itself cannot show something (offline profiles carry no skins), the user prefers to **defer the check**
over a workaround built for the test rig.

**Why:** two phases were once closed "green" without the game ever starting.

**How to apply:** launch through the `launch-game` skill; say plainly what could not be checked. Pending two-client checks are
listed in each pathway's rule. Related: [[visionary-rework-plan]].
