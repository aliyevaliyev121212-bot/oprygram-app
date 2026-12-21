# Полностью бесплатное развёртывание OpryGram (0 ₽ / \$0)

Этот стек **не требует** платных VPS, платных доменов, подписок и привязки банковской карты.

| Компонент | Бесплатный сервис | Адрес / лимиты | Без карты? |
| --- | --- | --- | --- |
| Ktor-сервер (Docker) | **Render Free Web Service** | `https://<name>.onrender.com`, авто-HTTPS, 750 ч/мес | Да |
| PostgreSQL (постоянная) | **Neon** (или **Supabase** / **Aiven**) | 0.5–1 ГБ, SSL, **без удаления через 30 дней** | Да |
| Сборка и подпись APK | **GitHub Actions** + **GitHub Secrets** | Бесплатный лимит минут, хранение артефактов | Да |
| Telegram APK Bot | `@BotFather` (`BOT_TOKEN`) | Бесплатно | Да |
| Telegram Auth Bot | `@BotFather` (`AUTH_BOT_TOKEN`) | Бесплатно | Да |

> [!WARNING]
> **Не используйте Render Free PostgreSQL** — она автоматически удаляется через 30 дней. Берите **Neon**, **Supabase** или **Aiven**.

---

## Шаг 1. Бесплатная PostgreSQL (Neon — рекомендуемый вариант)
1. Зарегистрируйтесь на https://neon.tech (через GitHub, карта не нужна).
2. Создайте проект `oprygram`.
3. Скопируйте строку подключения **Connection string** (вида `postgresql://user:pass@ep-xxxx.neon.tech/neondb?sslmode=require`).
4. Сервер OpryGram автоматически преобразует `DATABASE_URL` в JDBC (`jdbc:postgresql://...?sslmode=require`) — отдельные `DB_USER`/`DB_PASSWORD` не обязательны.
5. Миграции Flyway (`V1`–`V6`), создание `OWNER` и импорт 64 подарков (`CatalogSeeder`) выполнятся автоматически при первом запуске.

*(Альтернатива: **Supabase** — 500 МБ, засыпает после 7 дней простоя; **Aiven** — 1 ГБ, выключается при долгом простое.)*

## Шаг 2. Создание двух бесплатных Telegram-ботов
В Telegram откройте `@BotFather`:
1. **OPRYGRAM APK BOT**:
   - `/newbot` → задайте имя и username (например, `OpryGramApkBot`).
   - Скопируйте токен в переменную `BOT_TOKEN` (только в Render Dashboard — **не в git**!).
   - Команды (`/setcommands`):
     ```
     latest - Последняя версия APK
     versions - История версий
     verify - Проверить SHA-256 файла
     subscribe - Подписаться на релизы
     stop - Отключить уведомления
     ```
   - Создайте публичный или приватный канал релизов, добавьте бота администратором и укажите `@channel` (или `-100...`) в `BOT_CHANNEL`.
2. **OPRYGRAM AUTH BOT**:
   - `/newbot` → задайте отдельный бот (например, `OpryGramAuthBot`).
   - Скопируйте токен в `AUTH_BOT_TOKEN` (только в Render Dashboard).
   - Команды (`/setcommands`):
     ```
     number - Получить виртуальный номер OPRYGRAM
     code - Получить одноразовый код OPRYGRAM
     reset - Код сброса пароля
     status - Статус привязки аккаунта
     ```

## Шаг 3. Бесплатный Ktor-сервер на Render (`https://*.onrender.com`)
1. Зарегистрируйтесь на https://render.com через GitHub (карта не нужна).
2. **New → Blueprint** → выберите репозиторий `oprygram-app` (подхватится файл `render.yaml`).
3. В разделе **Environment** заполните секреты (значения хранятся только в Render):
   - `PUBLIC_BASE_URL` = выданный адрес `https://<your-service>.onrender.com` (без `/` в конце)
   - `DATABASE_URL` = строка подключения из Neon/Supabase/Aiven
   - `JWT_SECRET` = случайная строка ≥ 32 символов
   - `OWNER_USERNAME` = ваш логин владельца (например, `owner`)
   - `OWNER_PASSWORD` = надёжный пароль ≥ 12 символов
   - `CI_UPLOAD_TOKEN` = случайная строка ≥ 24 символов (та же пойдёт в GitHub Secrets)
   - `BOT_TOKEN`, `BOT_CHANNEL`, `AUTH_BOT_TOKEN` (можно оставить пустыми и добавить позже)
4. Нажмите **Deploy**. После старта проверьте:
   - `https://<your-service>.onrender.com/health` → `{"status":"ok",...}`
   - `https://<your-service>.onrender.com/api/system/status` → какие боты и CI-загрузка включены.

### Ограничения бесплатного тарифа Render
- **Сон после 15 мин простоя**: первый запрос после сна будит контейнер ~40–60 секунд. Пока контейнер спит, long-polling Telegram-боты ждут пробуждения.
- **Эфемерный локальный диск**: при перезапуске/пересборке контейнера `/data/files` и `/data/releases` очищаются.
  - Для **APK** это не проблема: `tg_file_id` кэшируется в PostgreSQL, и бот раздаёт APK напрямую из облака Telegram.
  - Для **загруженных фото/аватаров и импортированных картинок каталога**: при очистке диска файлы пропадают (`CatalogSeeder` сейчас пропускает импорт, если таблица `gift_models` уже заполнена). Для постоянного хранения медиа на бесплатном тарифе позже потребуется бесплатное объектное хранилище (например, Supabase Storage / Cloudflare R2) или доработка повторного сидирования картинок каталога.
  - *Бесплатная проверка без оплаты*: пока все данные аккаунтов, Stars, подарков, инвентаря, сообщений, групп, каналов, сессий, аудита и `tg_file_id` живут в постоянной PostgreSQL (Neon/Supabase/Aiven).

## Шаг 4. Подпись APK и GitHub Secrets (бесплатно)
1. На устройстве с `openssl` или `keytool` (JDK 17) выполните:
   ```bash
   bash scripts/setup-release-secrets.sh https://<your-service>.onrender.com
   ```
   Скрипт создаст `~/.oprygram-release.jks` (вне git!) и загрузит в GitHub:
   - `ANDROID_KEYSTORE_BASE64`
   - `ANDROID_KEYSTORE_PASSWORD`
   - `ANDROID_KEY_ALIAS`
   - `ANDROID_KEY_PASSWORD`
   - `CI_UPLOAD_TOKEN`
   - переменную `SERVER_URL`
2. Сохраните **офлайн-копию** keystore и паролей в менеджере паролей.
3. Убедитесь, что `CI_UPLOAD_TOKEN` в Render совпадает с секретом в GitHub.
4. Запустите workflow **Android APK → Telegram** (`workflow_dispatch`): соберётся подписанный `app-release.apk`, проверится `apksigner`, загрузится на сервер (`POST /api/ci/releases`), опубликуется в канале и уйдёт подписчикам `OPRYGRAM APK BOT`.

## Шаг 5. Резервная копия БД (бесплатно)
```bash
DATABASE_URL="postgresql://..." bash scripts/backup-db.sh ./backups
```
