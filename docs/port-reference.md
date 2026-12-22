# Довідка порту

Читати за потреби. Щоденні правила — у `CLAUDE.md` і `.claude/rules/`; докладні обґрунтування до 22.12.2026 — в історії git
цих файлів (коміт `5f647cb`).

## Рішення і чому

1. **Клієнт-серверний мод.** Справжні екрани й рендер замість `sgui` і BetterModel.
2. **Міграції збережень немає.** Формати стану — під мод, а не під DTO плагіна.
3. **Усі 22 шляхи**, з них 13 заглушок (зілля, характеристики, кольори).
4. **Церкви й ордени не переносяться**: підсистему, ймовірно, переробимо з нуля. Поза скоупом: `domain.organizations`,
   `SecretOrderService`, `ChurchService`, дуелі ініціації, шрайни, кишенькові світи.
5. **Fabric, не NeoForge** (зважено 26.08.2026): 26.2 вийшла там раніше, Kotlin-адаптер у лок-степі, межу клієнт/сервер стереже
   компілятор, міксин — штатний інструмент, а верхні Послідовності переписують правила гри. Ціна — кілька міксинів замість подій.

## Плагін: `~/IdeaProjects/mysteries-above`

Заморожений 26.08.2026. Джерело правди для складу шляхів, балансу, лору, текстів. Лише читати. Його правила й доки сюди не
копіюються, доки в моді немає відповідної механіки; переносяться разом із нею.

| Потрібно | Читати в плагіні |
|---|---|
| загальна картина | `CLAUDE.md` |
| крадіжка сил (Error 6/5) | `.claude/rules/ability-theft.md` |
| душі, почет | `.claude/rules/lingering-souls.md`, `gatekeeper-door.md` |
| ритуали, форедж, ринок, контракти | `docs/ritual-magic.md`, `forage.md`, `market-gathering.md`, `contracts.md` |
| варіння | `potion-recipes.yml` |
| задум окремих Послідовностей | `docs/superpowers/specs/*.md`, `plans/*.md` |
| кольори шляхів | `domain/PathwayBranding.java` |

Неактуальне: `bettermodel-models.md`, `church-*`, `secret-orders.md`, `wiring.md`, `graph-tooling.md`, `domain-purity.md`.

## Плани й артефакти

| Що | Де |
|---|---|
| план порту, 17 фаз | https://claude.ai/code/artifact/79182c35-c186-4232-b3b3-773466c48901 |
| рушій явищ (Supernatural Rendering Engine) | https://claude.ai/artifact/BS6LZBxMymFbKNCbRMpUWH |
| Дурень і колесо: план переробки (зроблено) | https://claude.ai/artifact/4RLkvr5wxXZgEAK5xkRzKP |
| ефекти Justiciar (вигляд застарів, лор і механіка корисні) | https://claude.ai/artifact/3MmcvvuFaZxwwZzWxdRpUv |
| Колесо Потойбічного (зроблено) | https://claude.ai/code/artifact/40f5bea3-2fee-4040-b6d1-a121f5e4f6e8 |
| Провидець | `docs/pathways/visionary-rework-plan.md` |

## Нова машина: пам'ять Claude

Нотатки лежать у `.claude/memory/`, а харнес читає їх за іншим шляхом. З'єднати один раз:

```powershell
$h = "$env:USERPROFILE\.claude\projects\C--Users-$env:USERNAME-IdeaProjects-mysteries-above-mod\memory"
Remove-Item -Recurse -Force $h -ErrorAction SilentlyContinue
cmd /c mklink /J "$h" "$env:USERPROFILE\IdeaProjects\mysteries-above-mod\.claude\memory"
```

`Remove-Item` тут для **порожнього** каталогу нової машини. Якщо там уже є junction, він веде в репозиторій: не запускати.
База claude-mem (`~/.claude-mem/`) сюди не їде.
