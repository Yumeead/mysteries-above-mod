---
name: launch-game
description: Use when the user asks to launch, start or restart the dev server or one, two or three Minecraft dev clients («запусти сервер», «запусти два клієнта», «запусти гру з фіксами»), or when a change has to be shown in the running game
---

# Launch the dev server and clients

Server and clients are separate long-lived gradle runs. Start each with `run_in_background: true` as its own command, from the
repository root, **without** a trailing `&` and without `sleep`: the harness reports when one exits.

| Task | Player | Game dir | Operator |
|---|---|---|---|
| `:mod:runServer` | | `mod/run` | |
| `:mod:runClient` | Tester1 | `mod/run` | yes |
| `:mod:runClient2` | Tester2 | `mod/run-client2` | yes |
| `:mod:runClient3` | Tester3 | `mod/run-client3` | no: `/op Tester3` from Tester1 |

If gradle answers "This build uses a Java 17 JVM", prefix **every** command below with
`export JAVA_HOME="$(ls -d "/c/Program Files/Eclipse Adoptium/"jdk-25* | tail -1)";`.

## Steps

1. **Is a server already up?** `netstat -ano | grep ":25565 .*LISTEN"`. If it is, it still runs the code it was started with, and
   a new packet reaches it without a receiver and vanishes silently. A server started in this session: stop it with `TaskStop`
   and start again. To see how old
   it is: `Get-CimInstance Win32_Process -Filter "name='java.exe'"`, the `KnotServer` line, `CreationDate`. One you did not start: ask the user to close it or allow you to; do not kill it.
2. **Compile first**, so an error shows once rather than in three logs: `./gradlew :mod:compileClientKotlin`.
3. **Server** (background), then wait for it:
   ```bash
   ./gradlew :mod:runServer > mod/run/server.out 2>&1 < /dev/null
   ```
   ```bash
   until grep -a -qE "Done \(|BUILD FAILED|FAILURE:" mod/run/server.out; do sleep 2; done; grep -a -E "Done \(|FAILED|went wrong" mod/run/server.out | head -5
   ```
4. **Clients, one after another.** Two gradle runs that compile at once collide, so each waits until the previous one has reached
   its own run task. Delete old `.out` files first, or the wait passes on a stale line.
   ```bash
   ./gradlew :mod:runClient > mod/run/client1.out 2>&1 < /dev/null
   ```
   ```bash
   until grep -a -q "> Task :mod:runClient" mod/run/client1.out 2>/dev/null; do sleep 2; done; ./gradlew :mod:runClient2 > mod/run/client2.out 2>&1 < /dev/null
   ```
5. **Confirm each client is up**: `Backend library` in its `.out` means the window is open. Only then say it is running.

`-Piris` adds the shader pack to clients 1 and 2 (client 3 gets Iris without the pack). Use it when asked, or when the change is a
custom shader or an emissive material.

Server and client 1 share `mod/run/logs/latest.log`: read the `.out` files instead. They are binary to grep, hence `-a`.

## What to tell the user

In Ukrainian, short: what is running, that they join through Multiplayer → `localhost`, and a checklist for what changed: exact
commands (`/mysteries become …`, `/mysteries mastery 100 Tester2`), who does what, what should be seen by whom, and the two or
three places most likely to break.
