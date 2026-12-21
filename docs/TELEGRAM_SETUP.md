# Настройка Telegram-ботов OPRYGRAM

## 1. OPRYGRAM APK BOT (`BOT_TOKEN`)
1. Создайте бота в `@BotFather`, скопируйте токен в `BOT_TOKEN` в `.env`, задайте `BOT_USERNAME=OpryGramApkBot`.
2. Команды: `/latest`, `/versions`, `/verify`, `/subscribe`, `/stop`.
3. Добавьте бота администратором в канал релизов и укажите `BOT_CHANNEL=@your_channel`.

## 2. OPRYGRAM AUTH BOT (`AUTH_BOT_TOKEN`)
1. Создайте второго бота в `@BotFather`, скопируйте токен в `AUTH_BOT_TOKEN` в `.env`, задайте `AUTH_BOT_USERNAME=OpryGramAuthBot`.
2. Установите команды в `@BotFather`:
   ```
   number - Получить виртуальный номер OPRYGRAM
   code - Получить одноразовый код OPRYGRAM
   status - Проверить привязку аккаунта
   ```
3. Бот никогда не запрашивает пароль Telegram или коды входа Telegram.

## 3. Подпись релизов Android
Смотрите workflow `.github/workflows/android.yml` и секреты `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`, `CI_UPLOAD_TOKEN`.
