---
paths:
  - "mod/src/**/mysteries/beyonder/**"
  - "mod/src/**/mysteries/pathways/sun/Oaths*"
  - "mod/src/**/mysteries/ability/runtime/PendingChoices*"
  - "mod/src/**/mysteries/client/screen/ChoiceScreen*"
  - "mod/src/**/mysteries/**/MysteriesCommand*"
---

# Збереження, команди, вибір посеред касту

## Стан лежить там, де його й так зберігає гра

Окремих файлів збереження немає, лише attachment'и на гравці, сутності або overworld.

| Стан | Де |
|---|---|
| Потойбічний (шлях, Посл., засвоєння, духовність, глузд, `Record`) | `BeyonderStore`, attachment `beyonder` на гравці |
| маріонетки, їхні речі, наказ, `stranded_until` | сама лялька в чанку; моб несе `puppet_of` |
| крадіжки, договори, відомі обличчя | overworld: `thefts`, `oaths`, `known_faces` |
| справи, побачені обличчя, паперові ляльки, `BodyStash`, `dream_return` | на гравці |
| слуги Смерті | моб із `servant_of` |

**Не зберігаються свідомо:** відкати, обрана здібність і режими, тогли, сесії, `DeathTraces`, `EvidenceLog`.

⚠ **Новий attachment**: `AttachmentRegistry.create` лише в `by lazy`, дотик у `install()`/`register()` під час ініціалізації.
Невідомий на мить завантаження гравця Fabric **мовчки викидає зі збереження**, а статичне створення валить юніт-тести.
⚠ **Тимчасова сутність** мітиться `Spirits.EPHEMERAL` **після** `addFreshEntity`: інакше власна подія завантаження її знищить.
Без мітки оболонка повернеться з диску.
⚠ `BeyonderStore.install()` реєструється **останнім**: на виході гравця `Marionettes` ще міняють Потойбічного.
⚠ Строк, що має пережити рестарт, — час світу (`overworld().levelData.gameTime`), не `tickCount`.

Клятва Сонця (`Oaths`): борг — це предмет, Золотий Сувій. Платять власникові **оригіналу** (присід + ПКМ), копія нічого не
стягує, Нотаріус-підписант стягує завжди. Кара боржника офлайн падає на вході.

Відома стеля: крах сервера посеред `TravellersDoor` лишає перенесену місцевість у білому світі.

## Команди `/mysteries`

`become`/`forget`, `mastery`, `sanity`, `potion`, `characteristic`, `creature spawn`, `status`, `abilities`, `select`, `cast`. Операторська гілка
закінчується необов'язковим `[targets]` (`EntityArgument.players()`), працює і з консолі. Невідомий шлях кидає
`CommandSyntaxException` один раз. Команда приїздить разом зі своєю механікою.

## Вибір посеред касту

`PendingChoices` → `CHOICE_OFFER` → `ChoiceScreen` → `CHOICE_ANSWER`. Сервер звіряє індекс зі своїм списком, `id` відсіює
запізнілу відповідь. Будь-який вихід без вибору — скасування, каст безкоштовний, гра не стає на паузу. Вибір, відомий **до**
касту, — режим, а не екран.
