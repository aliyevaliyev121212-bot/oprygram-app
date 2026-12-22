# Архитектура FocusGram

```
Android (Jetpack Compose, 20 экранов)
   ├── HTTPS / REST JSON ───────────► Ktor Server ──► PostgreSQL (Flyway V1..V5, Exposed, HikariCP)
   ├── WebSocket /ws/chat ──────────► ChatHub     ──► Приватное и публичное хранилище /data/files
   │
   └── Telegram API (Server Polling)
         ├── FocusGram APK BOT  ──► /data/releases (подписанные APK + SHA-256)
         └── FocusGram AUTH BOT ──► auth_bot_numbers + auth_codes (одноразовые коды FocusGram)
```

## Ключевые инварианты
- **Атомарная экономика**: все изменения балансов проходят через `changeStars` с `SELECT ... FOR UPDATE`, запретом отрицательного баланса и записью в `star_ledger`.
- **Единократный бонус 1000 STARS**: `grantWelcomeBonusIfEligible` проверяет флаг `welcome_bonus_claimed` и `star_ledger` в транзакции создания аккаунта; привязка `telegram_user_id` блокирует повторную регистрацию через AUTH BOT.
- **Идемпотентность**: критические денежные операции (`stars_transfer`, `gifts_buy`, `client_msg_id`) поддерживают ключи идемпотентности.
- **Безопасность файлов**: определение типа по magic bytes (`sniffType`), блокировка HTML/SVG, публичный доступ к `/files/*` только для каталога/аватаров и строгая проверка участия в чате для `/api/media/*`.
- **RBAC**: права `OWNER` и `ADMIN` проверяются по БД при каждом HTTP-запросе. `ADMIN` имеет только права из `admin_permissions` (ban/unban/grant_stars/grant_gift); OWNER назначает их в панели. Блокировка `is_banned` и отзыв токенов по `jti` (`user_sessions`) действуют сразу.
- **Каталог**: `CatalogSeeder` импортирует 64 подарка из `catalog/gifts.json` и `assets/gifts` при первом запуске. Цены внутренние, не Telegram.
- **NFT-орбита**: `NftOrbit.kt` вращает оригинальные SVG из `app/src/main/assets/nft` вокруг аватара; число спутников берётся из инвентаря.

## Выбор технической основы

| Направление | Что изучено | Решение для FocusGram |
| --- | --- | --- |
| Сервер | OwpenGram Server, opengram, gramsrv/telesrv (исследование), локальный Ktor+PostgreSQL стек | За основу взят локальный Ktor+PostgreSQL стек: он уже реализует регистрацию, сообщения, группы/каналы через чаты, экономику, подарки, маркет и OWNER-панель. OwpenGram рассматривается как ориентир по многосерверной архитектуре; прямое копирование без проверки лицензии не производится. |
| Клиент | DrKLO/Telegram, exteraGram, локальный Compose-клиент | За основу взят локальный Compose-клиент с Material 3: знакомая навигация, список чатов, профили и аватарки. Идеи exteraGram (Material You, настройки, плагины) остаются расширениями, а не скопированным кодом. |
| Подарки | `YUST777/GiftCatalog`, локальный `opryup_nft_gift_sources.zip` | Реальные изображения подарков и оригинальные SVG-значки скопированы как ассеты. Никакие ID/цены Telegram не выдаются за официальные. |

Подробности по лицензиям — `docs/licenses/`. Исторический README взятой за основу стеки сохранён в `docs/BASE_STACK_README.md`.

## Ограничения текущего этапа

- Сборка APK требует JDK 17, Gradle и Android SDK; в текущем окружении их нет.
- Реальные сервер, домен, БД и токены ботов предоставляются владельцем; секреты хранятся только в окружении.
- FocusGram — независимая сеть. Регистрация, аватарки, Stars, подарки и NFT живут в её собственной БД и не используют аккаунт Telegram.
