---
paths:
  - "mod/src/**/*.kt"
  - "mod/src/**/*.java"
  - "**/*.gradle.kts"
  - "gradle.properties"
---

# Minecraft 26.2, збірка, Kotlin

## API: чого модель не пам'ятає

Кожен рядок колись не скомпілювався або мовчки зламав гру. Сигнатуру перевіряти `javap` (рецепт у `CLAUDE.md`).

| Було (1.21.x) | Стало на 26.2 |
|---|---|
| `ResourceLocation` | `net.minecraft.resources.Identifier` |
| `Minecraft.screen`, `setScreen(s)` | `Minecraft.gui.screen()`, `Minecraft.gui.setScreen(s)` |
| `render(GuiGraphics, …)` | `extractRenderState(GuiGraphicsExtractor, …)`, рендер retained-mode |
| `drawString` / `drawCenteredString` | `text(…)` / `centeredText(…)` |
| `partialTick` у `Screen` | це **тривалість кадру**; частка тіку — `minecraft.deltaTracker.getGameTimeDeltaPartialTick(false)` |
| `keyPressed(int, int, int)`, `onPress()` | `keyPressed(KeyEvent)`, `onPress(InputWithModifiers)` |
| `KeyMapping(name, key, "category")` | `KeyMapping(name, type, key, KeyMapping.Category)`, `Category.register(Identifier)`; підпис — `key.category.<ns>.<path>` |
| `KeyBindingHelper` | `KeyMappingHelper` (`…api.client.keymapping.v1`) |
| `ServerLevel.getEntity(UUID)` | `getEntityInAnyDimension(UUID)`, `getPlayerInAnyDimension` |
| `Level.getGameTime()` | `MinecraftServer.getTickCount()` (не зберігається) або `overworld().levelData.gameTime` (зберігається) |
| `hurt(source, amount)`, `isInvulnerableTo(source)` | `hurtServer(level, source, amount)`, `isInvulnerableTo(level, source)` |
| `displayClientMessage(c, overlay)` | `sendSystemMessage(c, overlay)`, `sendOverlayMessage(c)`; у здібностях — `context.messaging` |
| `hasPermission(2)` | `.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))` |
| `EntityType.LIGHTNING_BOLT` та інші константи | `net.minecraft.world.entity.EntityTypes` |
| `entityType.is(tag)` | `type.builtInRegistryHolder().is(tag)` |
| `ItemStack.is(TagKey)` | ``stack.typeHolder().`is`(ItemTags.…)`` |
| `Items.WHITE_BED`, `Blocks.RED_WOOL` | `Items.BED.white()`, `Blocks.WOOL.red()` (`ColorCollection`) |
| `ServerPlayer.server` | `player.level().server` |
| `Entity.tags` | приватне; `entityTags()` |
| `FlyingMob` | нема: `Ghast`, `Phantom`, `Bat` або `Mob` із `FlyingPathNavigation` |
| сетери `Display` | приватні: тег або access widener |

**Мовчазні пастки:**

- `BuiltInRegistries.ITEM.getValue(id)` для невідомого id віддає **повітря**. Брати `getOptional`.
- `teleportTo(x, y, z)` зберігає швидкість (`Relative.DELTA`), гравця виносить за точку, а сплячого будить. Ставити
  `connection.teleport(PositionMoveRotation(at, Vec3.ZERO, 0f, 0f), Relative.ROTATION)`.
- `Level.getHeight` у незавантаженому чанку віддає `sea_level + 1`. Для інших світів — `Otherworlds.surface`.
- `LivingEntity.doHurtTarget` нікого не б'є, шкоду завдає лише `Mob`.
- «Tags not bound»: тег блока чи рідини, запитаний під час bootstrap (міксин у `canStandOnFluid` тощо), валить запуск. Спершу перевіряти сутність, тоді тег.
- `Mob.getTarget()` відкидає творчого гравця, а на мирній складності й будь-якого.
- Світ без гравців вивантажується разом із сутностями: тримати квиток `addTicketWithRadius` і поновлювати.
- `ClientPlayConnectionEvents.DISCONNECT` приходить з мережевого потоку. Текстури звільняти через `Minecraft.execute`.
- Ванільні черги кліків порожніють усередині `Minecraft.tick()`: `consumeClick()` читати в `START_CLIENT_TICK`.

## Збірка

- ID плагіна — `net.fabricmc.fabric-loom`. Короткий `fabric-loom` вимагає `mappings`, а їх на 26.x **не має бути взагалі**.
- «Cannot find a Java installation … 25» — немає JDK 25; його викачує Foojay-резолвер із `settings.gradle.kts`.
- Міксини: `compatibilityLevel` `JAVA_25`; «No refMap loaded» — норма. Джерела — `src/main/java` і `src/client/java`.
- Access widener: перший рядок файла рівно `accessWidener v2 official`, коментарі лише під ним, простір імен `official`.
- Версії брати з `fabric-example-mod` гілки `26.2`, не з пам'яті.

## Kotlin

- Конструктор нормалізує вхід — звичайний клас, не `data class`: `copy()` пройшов би повз нормалізацію.
- `Optional<T>` → `T?`; стан перевіряє `check()`, аргументи — `require()`.
- Не змішувати `Int` і `Long` у `max`/`min`.
- **Член і верхньорівнева функція з одним ім'ям — рекурсія**: Kotlin обирає член. Імпортувати з псевдонімом (`flash as flashShape`).
- `/*` усередині KDoc (`Mobs/*.yml`) — вкладений коментар і «Unclosed comment» у кінці файла.
- Кодек, що містить сам себе, — через `Codec.lazyInitialized { … }`.
- Attachment — лише `by lazy`, дотик у `install()` під час ініціалізації. Подробиці — `state-commands-choices.md`.
- PowerShell-генератори: `[math]::Max(0, x)` округлює `x` (писати `0.0`); `F $v + $e` передає `+ $e` аргументами.
