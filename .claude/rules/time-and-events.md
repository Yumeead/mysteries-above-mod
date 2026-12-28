---
paths:
  - "mod/src/**/mysteries/ability/runtime/**"
  - "mod/src/**/mysteries/schedule/**"
  - "mod/src/**/mysteries/event/**"
  - "mod/src/**/mysteries/mixin/**"
  - "mod/src/**/*.mixins.json"
  - "mod/src/**/*.accesswidener"
---

# Час, сесії, події, міксини

## Час

- Міць наслідувача (`Potency`) їде за силою сама: планувальник запам'ятовує її в `submit`/`after`/`every`, тож діє й у сесіях. Її
  слухають шкода, тривалість ефекту й утримання. Що сила робить повз них (блоки, предмети, рух), міць не глушить.
- Тим самим шляхом їде, **чия** це сила (`Potency.from`): жертва може бути готова саме до неї (`Potency.guard`, зразок — `Insight`). Снаряд, що
  живе власною сутністю, а не планувальником, цього не несе: такому шкоду рахувати самому.
- `MODIFY_DROPS` кличе кожен кидок таблиці, і той, що нікого не вбивав (`Nature` міряє шанси на живому). Питати `isDeadOrDying`.

Годинник мода — **тік сервера**, не стінний час: на паузі стоїть усе. `TickScheduler` (`schedule`) не знає Minecraft і
перевіряється юніт-тестом; `delay(1.seconds)` у сесії — рівно 20 тіків. Стінний час лише в `TheftRegistry` і годиннику покинутої
маріонетки, навмисно.

```kotlin
context.session {                       // key: player + this ability
    try {
        val end = sustain(periodTicks = 2, upkeep = periodicCost) { player -> trail(player) }
        if (end == SessionEnd.EXHAUSTED) { /* … */ }
    } finally {
        owner?.removeEffect(MobEffects.SPEED)   // runs on every way out
    }
}
```

- Перекаст замінює сесію, активація замінює підписки: це робить реєстр, не здібність.
- **`finally` заміненої сесії біжить уже після старту нової.** Прибирання на кшталт «закрити фігуру», «погасити очі» гасить чуже: нове читання
  зникало, щойно його відкрито. Перевіряти `!isActive && scheduling.sessionOf(ownerId, IDENTITY) != null`. Зразок — `Reading`.
- Прибирання — у `finally`. Воно відпрацьовує **наступним тіком** після скасування.
- `owner` питає сервер щоразу: `ServerPlayer` між тактами не тримати.
- `payUpkeep`: списалось усе або нічого.
- **Періодичне в сесії рахувати кроками.** `ticksAlive % 10 == 0` з кроком 2 на непарному старті не спрацює ніколи.
- Період пасивки — `Ticking.tickPeriodTicks`, без лічильника в полі. `Ticking` додавати, лише коли події не існує.
- Кінець сесії бруднить стан клієнта (`onEnded` → `statePump::markDirty`), інакше HUD показує погаслу силу.
- Фонова робота — `withContext(Dispatchers.IO)` явно; усе інше й так на серверному потоці.

## Події

- ⚠ **Переносити гравця після входу — лише в `ServerPlayerEvents.JOIN`.** `ServerPlayConnectionEvents.JOIN` приходить раніше, ніж гра ставить
  гравця у світ: перенесений там опиняється у двох вимірах, і наступний перехід валить сервер (25.12.2026, тест `doorrejoin`).

Здібність слухає `context.events` (`on<IncomingDamage>` тощо), рантайм мода — Fabric напряму. Подія без жодної
здібності-підписника не потрібна.

- Підписка належить парі «гравець + здібність» і гасне з нею. Обробник тримає `UUID`, решту бере з події.
- `IncomingDamage`: число править `LivingEntityDamageMixin` у `HEAD` `hurtServer`, скасовує готовий `ALLOW_DAMAGE` Fabric.
- `AbilityCast` публікує `AbilityExecutor` після касту, що не повернув `Failed`. Прийом істоти з полем `power` — `CreatureCast`.
- Є ще `ProjectileLaunched`, `ProhibitionViolated`; весь список — `mysteries/event`.
- **Що шлях тримає у світі поза здібностями** (гачки Fabric, події для всіх, стан сервера) — в одному `WorldHooks` на об'єкті шляху
  (`install`, `onEvent`, `reset`); спільне для шляхів — `CommonHooks`. Під'єднує `AbilityServices.attach` у `MysteriesAboveMod`, порядок
  там важить (чат, вхід гравця). У самі `AbilityServices` імен шляхів не вписувати.
- ⚠ `server.tickCount` у новому світі того самого процесу починається з нуля, `scheduling.tick` біжить далі. Збережений строк у
  `tickCount` без `reset` не спливе ніколи. Стан у полі здібності скидає `cleanUp()`, його кличе `ModPathways.reset`.
- `AbilityServices`: поля, що посилаються одне на одне, мають явні типи, інакше рекурсія виведення.
- ⚠ Тривалі сили кінчаються на `SERVER_STOPPING` (`AbilityServices.windDown`), а не на `SERVER_STOPPED`: у закритому світі `getBlockState` чекає чанк вічно, і сервер не виходить.

## Міксини

Міксин — останній крок (порядок пошуку гачка — `CLAUDE.md`): поломку готового гачка чинить Fabric, поломку міксину — ми.

- Лише межа методу: `@Inject` у `HEAD`/`RETURN`, `@ModifyVariable` з `argsOnly = true`, `@Invoker`. Без `@Redirect`, `ordinal`, `slice`.
- Обов'язково `require = 1`: промах ін'єкції інакше тихий.
- У тілі — один виклик у Kotlin. Логіки в Java немає.
- Access widener міняє лише видимість і тому дешевший за міксин.
