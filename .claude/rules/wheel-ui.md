---
paths:
  - "mod/src/**/mysteries/client/render/Wheel*"
  - "mod/src/**/mysteries/client/render/Book*"
  - "mod/src/**/mysteries/client/render/UiTheme*"
  - "mod/src/**/mysteries/client/render/GrimoireSkin*"
  - "mod/src/**/mysteries/client/render/InventorySkin*"
  - "mod/src/**/mysteries/client/render/Flask*"
  - "mod/src/**/mysteries/client/render/Spirituality*"
  - "mod/src/**/mysteries/client/screen/**"
  - "mod/src/**/mysteries/client/hud/**"
  - "mod/src/**/mysteries/client/input/**"
  - "mod/src/**/mysteries/client/ClientOptions*"
  - "mod/src/**/mysteries/client/beyonder/ClientAbilityState*"
  - "mod/src/**/mysteries/net/**"
  - "mod/src/gametest/**/WheelClientGameTest*"
---

# Колесо, книга, HUD

| Поверхня | Файл | Для чого |
|---|---|---|
| колесо, утримання **R** | `AbilityWheelScreen`, геометрія `WheelLayout`, вигляд `WheelSkin` | швидко **обрати**; кастує тап R |
| гримуар, **B** | `AbilityBookScreen` + `CasesPage`, `MemoryPage` | прочитати про себе, хоткеї, групи |
| HUD | `AbilityHud`, `SpiritualityHud`, `BottomHud`, `HintHud`, `DangerArrows` | стан зараз |
| налаштування | `HudSettingsScreen`, `HudEditorScreen`, `ClientOptions` | `config/mysteries_above_client.json` |

Палітра й примітиви — `UiTheme`. Колір шляху приходить ззовні й з'являється скупо. Деталі — на сітці пікселів GUI.

## Мої рішення

- Колесо лише обирає. Хоткеї й групи — в окремому меню. Тогл із хоткея обраного не заміщує.
- З відкритим колесом можна ходити; утримання 4 с його закріплює.
- Режими розкриваються дугою з наведеної картки **одразу**, без іконок і затримок. Присід + застосування лишається запасним
  перемиканням режиму.
- Опис наведеного — ліворуч, без жодних підказок про саме колесо. Нитки маріонеток — друге коло, стрілка праворуч.
- Сторінки Писаря й «Бібліотека» Полімата (імітації, латунна рамка) — теж своє коло (`Tab.NOTEBOOK`, `BookAbilityIcons.isCopy`): серед власних сил, у групах кола й під Z/X їх немає. Кіл може бути три, стрілка й Tab ведуть по колу.
- Номер Послідовності — звичайна цифра зовні картки.

## Дані

| Канал | Коли | Що |
|---|---|---|
| `ABILITY_ROSTER` | вхід, зілля, піднесення, `forget` | описи, ціни, іконки, режими |
| `ABILITY_STATE` | на зміну, не частіше разу на секунду | духовність, відкати, тогли, глузд |
| `ABILITY_ACTION` | дія гравця | намір + ідентичність (`null` = обране) + режим |

- Відкат їде **тіком кінця** (`readyAtTick`), клієнт відлічує сам. Клієнт не вирішує нічого: сервер перевіряє кожну дію.
- `AbilityStatePump` шле за брудним прапорцем; `pushNow` — одразу після дії гравця. Стан змінився поза кастом — `markDirty`.
- Новий пакет — лише через `ModChannels`. Клієнтський кеш чистити на `DISCONNECT`.
- Група зберігає сили, яких зараз немає в ростері, і лише ховає їх: тимчасова зміна не стирає розкладки.

## Пастки

- Рендер retained-mode: `extractRenderState` щокадру лише читає. Рядки й картки збирати в `tick()` і лише на зміну.
- Предмети малюються окремим проходом: тінь і текст поверх іконки — після **одного** `graphics.nextStratum()`.
- Розмиття — раз на кадр, а екран малюється після HUD: з HUD розмивати лише без відкритого екрана. Радіус бере з
  налаштування `menuBackgroundBlurriness`: колесо веде його й повертає в `removed()`.
- HUD — `HudElementRegistry`, не міксин. Ховається за відкритим екраном і F1.
- Прокрутка: `ClientHotbarScrollEvents.ALLOW` дає насічку до зміни слота, `false` лишає пояс на місці (зразок — `Crimes`). Нитки
  Маріонетиста ще міряють її старим способом, різницею слотів.
- Обидві кнопки миші собі: `ClientTickEvents.START_CLIENT_TICK`, вичерпати `consumeClick()` і `setDown(false)`. Так ловиться й клац
  порожньою рукою в повітря, якого `UseItemCallback` не бачить (зразок — `arts/Workshop`).
- Хоткеї груп — не `KeyMapping`: їх опитує `ModKeys.hotkeys` раз на тік. Тап коротший за тік губиться.
- Gson будує об'єкт повз конструктор: форма файла — `Dto` з нульовими полями, запис — через делегат `Persisted`.
- Іконка вкладки книги — маска 9×9 у `BookGlyphs`; без неї книга падає.
- `reducedMotion` і `hudScale` мають діяти й на новий елемент. Стан показувати не лише кольором.
- Сили за замовчуванням мають `ItemStack`-іконку; малюнки — `docs/ability-icons/README.md`.

Тести без гри: `WheelLayoutTest`, `AbilityGroupTest`, `AbilityCycleTest`, `BookGlyphsTest`. Кадри — `-Ponly=wheel`, `icons`.
