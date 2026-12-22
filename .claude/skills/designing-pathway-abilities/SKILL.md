---
name: designing-pathway-abilities
description: Use when designing, implementing, porting or reworking a Beyonder ability of any Pathway, or its look, animation or effect in the world (new power, «переробити здібність», «не подобається вигляд», a phase of a pathway rework plan)
---

# Designing Pathway Abilities

## Overview
A good ability is **lore-accurate**, **distinct** from its siblings, **balanced**, and **shown by the world**. The API is easy to copy from a sibling; the hard part is judgment.

**Never invent the sequence mapping or the lore from memory.** Derive both from the code, the reference and the wiki pages in `docs/pathways/`.

The user's standing demands on any ability are in `CLAUDE.md`, section «Якими мають бути здібності». They outrank a short diff.

## Porting from the plugin (most abilities here are ports)

The rule has two halves that pull in opposite directions. Keep both.

**Copy what the ability *is*.** Pathway, sequence, place in the roster, name, lore, and the
shape of the power come from the plugin as they are — that is the project's canon, and a port
has no licence to rewrite it. Read the plugin's file before writing anything.

**Rebuild what the ability *does*.** The plugin was written against Spigot, and much of its
implementation is not design — it is a workaround for something Spigot could not do. Ask it of
every mechanic: *is this form dictated by design, or by a limitation that no longer exists here?*
Where it is the second, build the real thing. The ported ability should end up **feeling more
interesting and more grounded in the world** than the original, not merely translated into Kotlin.

**Crutches are replaced, not carried across.** A chest GUI standing in for a choice, a polling
task standing in for an event, a private ledger standing in for state the game already keeps, a
number standing in for a shape, a teleport standing in for a journey — each of those is a debt
the plugin paid, not a decision it made. Pay it off here:

| Crutch in the plugin | What it should become in the mod |
|---|---|
| menu asking the player to pick | a parameter that exists **in the world** — item in hand, gaze, altar, lodestone compass |
| tick loop polling for a moment | the event itself (`context.events`), or a vanilla hook |
| own bookkeeping of state | vanilla state the game already stores (`lastHurtByMob`, heightmaps, attributes, tags) |
| effect approximated by particles | the real mechanic — real blocks, real light, real dimension |
| number where the fiction wants a shape | the shape (a door you walk through, an altar you light, a world you cross) |

Repeating the plugin's logic where it happened to work is not allowed either: inventing something better is part of the job. The cost of this rule is real and accepted: parity can no
longer be checked by diffing two files, so the roster and the names are what must match.

## The mapping trap (read this first)
Each pathway's factory stores its names in a list ordered **index 0 → 9 = Sequence 0 → 9**. The sequence level *is* the list index. Sequence 9 = weakest (first potion), Sequence 0 = strongest.

Real failure this skill exists to prevent: an agent asked for "Sequence 7 Visionary" built a **Hypnotist** ability — but in this plugin Sequence 7 is **Psychiatrist**; Hypnotist is Sequence 6. It guessed the mapping instead of reading it. The result was confidently lore-wrong.

→ **Always look up the target sequence's name in `pathways-reference.md` (and confirm against the live factory in `pathways/<pathway>/<Pathway>.kt`) before designing anything.**

## Process

1. **Resolve identity.** Exact name and theme for `<pathway>` at `<sequence>` from `pathways-reference.md` or the pathway's factory. If the user gave a name ("the Hypnotist"), translate it to its level.
2. **Read before designing.** The pathway's rule in `.claude/rules/`, its plan in `docs/pathways/` if there is one, the plugin's own file (`~/IdeaProjects/mysteries-above`), 2–3 sibling abilities. Unsure of a canonical power: search the LotM wiki, don't fabricate.
3. **Check for duplication** at this and nearby sequences. An overlap needs another verb, not another number.
4. **Spec first.** Name (Ukrainian), `identity`, base class, what it does, target and range, cost and cooldown, scaling, and the effect as **beats on a timeline**: wind-up, moment of action, aftermath, and what the caster, the target and a bystander each see. Present it and wait, **unless an approved plan already describes the ability or the user said to build it**: then go straight on.
5. **Implement** per `api-reference.md`. Look for the shape in the table of `.claude/rules/world-effects.md` before drawing a new one.
6. **Register** in the pathway's roster map at the right sequence.
7. **Creature kits.** They do not inherit player abilities. If the power is a combat one, add or adjust the matching `creature_skill` (`.claude/rules/creature-engine.md`), or say in the report that it was left out.
8. **Verify**: a server game test for behaviour, a client game test with a **series** of frames for the look (`.claude/rules/testing.md`), `-Piris` for custom shaders and emissive materials. Look at the frames and judge them as the user would.

## Judging the look

Reject your own frames if any of these is true; the user already has:

- it is hairlines, flat rectangles or a plain box ("просто коробка", "жахливо");
- it pops in or out instead of growing, moving and fading;
- it hangs in the air instead of coming from the hand, the body or the ground;
- it copies the player model, or its pieces come apart when it bends;
- it is a circle or a seal under the feet with no reason in the power;
- the caster's own screen is full of it;
- swapping its colour would make it fit any other ability.

## Writing the player-facing text
Rules and glossary: `.claude/rules/player-text.md`. Comments in the file are English; Ukrainian goes only into `displayName`, `description()` and player messages.

## Balance heuristics
- Cost/cooldown scale **down** as sequence strengthens: `base / SequenceScaler.calculateMultiplier(seq, ...)`.
- Effect magnitude scales **up**: `scale(base, seq, strategy)`. Signature powers → `DIVINE`/`STRONG`; utility → `WEAK`/`MODERATE`; drawbacks → `PENALTY_*`.
- Sanity-check cost/cooldown against sibling abilities at the same sequence, not against absolutes.
- Powerful control on other Beyonders → override `contestedTarget(context)` so higher sequences can resist.

## Red flags — STOP
- "Sequence 7 is the Hypnotist" (or any sequence→name from memory) → **read the table.**
- "I'll register it later" → unusable until registered; do it.
- "Particles/sound are optional" → juice is the point; add cast + resolve effects and two-sided feedback.
- "This is basically like \<existing ability\>" → that's a duplicate; pick another facet.
- "I'll just write the class" with no approved plan → write the spec first and confirm.
- A description that names a session, a tick, a packet or a service → rewrite it for the player.
- A Ukrainian comment → English. A calqued Ukrainian description → rewrite, do not translate.
- "The plugin does it this way, so I'll do the same" → the plugin is the **spec**, not the
  implementation. Copy what the ability *is*; rebuild what it *does* wherever Spigot's limit is
  the only reason it looked like that.
- "A menu / a polling tick / my own ledger worked there, keep it" → that is a crutch being
  carried across. Replace it with a parameter in the world, an event, or vanilla state.
- "Creature kits will pick this up automatically" → they won't; see step 7.

## Files
- `pathways-reference.md` — sequence↔name↔theme tables; for a pathway missing there, read its factory.
- `api-reference.md` — base classes, the `core`/`mod` split, outcomes, contexts, scaling, sessions, registration, juice checklist, build command.
