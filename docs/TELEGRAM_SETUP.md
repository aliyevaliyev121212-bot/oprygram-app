# Настройка единого Telegram-бота DamonGram

Теперь для выдачи APK и одноразовых кодов авторизации достаточно **одного общего бота** (один токен `BOT_TOKEN`).

## 1. Создание единого бота в `@BotFather`
1. Откройте `@BotFather` → `/newbot` → задайте имя и username (например, `damongram_bot`).
2. Скопируйте токен в переменную `BOT_TOKEN` на сервере (Render Dashboard → Environment или `.env`), а `BOT_USERNAME` задайте без `@` (сервер также автоматически уточнит username через `getMe`).
3. Поле `AUTH_BOT_TOKEN` оставьте пустым — сервер автоматически объединит сценарии APK и AUTH в одном polling-цикле без конфликтов `409 Conflict`.
4. При запуске сервер сам вызовет `setMyCommands` и зарегистрирует меню команд:
   - APK: `/latest`, `/versions`, `/verify`, `/subscribe`, `/stop`
   - Авторизация: `/number`, `/code`, `/reset`, `/status`
5. *(Опционально)* Создайте канал релизов, добавьте бота администратором с правом публикации сообщений и укажите `BOT_CHANNEL=@your_channel` (или `-100...`).
6. Бот никогда не запрашивает пароль Telegram или коды входа Telegram.

## 2. Опциональный раздельный режим (два бота)
Если потребуется разделить ботов, задайте отдельный токен в `AUTH_BOT_TOKEN` и `AUTH_BOT_USERNAME`.

## 3. Подпись и ограничение размера APK для Telegram
- Workflow [android.yml](../.github/workflows/android.yml) использует секреты `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`, `CI_UPLOAD_TOKEN` и переменную `SERVER_URL`.
- Лимит Bot API Telegram на `sendDocument` — **50 МиБ (`52 428 800` байт)**; workflow и сервер проверяют его автоматически.
