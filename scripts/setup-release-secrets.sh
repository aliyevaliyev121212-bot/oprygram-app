#!/usr/bin/env bash
set -euo pipefail

# Генерирует release keystore (НЕ коммитится в git, т.к. *.jks/*.p12 в .gitignore)
# и загружает секреты сборки Android в GitHub Actions через gh CLI.
# Использование:
#   bash scripts/setup-release-secrets.sh [https://api.your-domain.com]

SERVER_URL="${1:-}"
KEYSTORE_PATH="${KEYSTORE_PATH:-$HOME/.oprygram-release.jks}"
KEY_ALIAS="${KEY_ALIAS:-oprygram}"
BACKUP_ENV="${BACKUP_ENV:-$HOME/.oprygram-release.env}"

command -v gh >/dev/null || { echo "Ошибка: нужен GitHub CLI (gh)." >&2; exit 1; }
command -v base64 >/dev/null || { echo "Ошибка: нужен base64." >&2; exit 1; }

rand_pass() {
  python3 -c 'import secrets; print(secrets.token_urlsafe(24))'
}

if [ -f "$KEYSTORE_PATH" ]; then
  echo "Файл $KEYSTORE_PATH уже существует — используйте существующие пароли или задайте другой KEYSTORE_PATH." >&2
  exit 1
fi

KEYSTORE_PASSWORD="${KEYSTORE_PASSWORD:-$(rand_pass)}"
KEY_PASSWORD="${KEY_PASSWORD:-$KEYSTORE_PASSWORD}"
CI_UPLOAD_TOKEN="${CI_UPLOAD_TOKEN:-$(rand_pass)}"

if command -v keytool >/dev/null; then
  keytool -genkeypair -v \
    -storetype PKCS12 \
    -keystore "$KEYSTORE_PATH" \
    -alias "$KEY_ALIAS" \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -storepass "$KEYSTORE_PASSWORD" \
    -keypass "$KEY_PASSWORD" \
    -dname "CN=FocusGram, O=FocusGram, C=US"
elif command -v openssl >/dev/null; then
  TMP_KEY="$(mktemp)"
  TMP_CERT="$(mktemp)"
  trap 'rm -f "$TMP_KEY" "$TMP_CERT"' EXIT
  openssl req -x509 -newkey rsa:2048 -nodes \
    -keyout "$TMP_KEY" -out "$TMP_CERT" -days 10000 \
    -subj "/CN=FocusGram/O=FocusGram/C=US"
  openssl pkcs12 -export \
    -in "$TMP_CERT" -inkey "$TMP_KEY" \
    -name "$KEY_ALIAS" -out "$KEYSTORE_PATH" \
    -passout "pass:$KEYSTORE_PASSWORD"
else
  echo "Ошибка: нужен keytool (openjdk-17) или openssl." >&2
  exit 1
fi

chmod 600 "$KEYSTORE_PATH"

KS_B64="$(base64 < "$KEYSTORE_PATH" | tr -d '\n')"
printf '%s' "$KS_B64" | gh secret set ANDROID_KEYSTORE_BASE64
printf '%s' "$KEYSTORE_PASSWORD" | gh secret set ANDROID_KEYSTORE_PASSWORD
printf '%s' "$KEY_ALIAS" | gh secret set ANDROID_KEY_ALIAS
printf '%s' "$KEY_PASSWORD" | gh secret set ANDROID_KEY_PASSWORD
printf '%s' "$CI_UPLOAD_TOKEN" | gh secret set CI_UPLOAD_TOKEN

if [ -n "$SERVER_URL" ]; then
  gh variable set SERVER_URL --body "${SERVER_URL%/}"
  echo "Установлена переменная SERVER_URL=${SERVER_URL%/}"
fi

umask 077
cat > "$BACKUP_ENV" <<EOF
KEYSTORE_PATH=$KEYSTORE_PATH
KEY_ALIAS=$KEY_ALIAS
KEYSTORE_PASSWORD=$KEYSTORE_PASSWORD
KEY_PASSWORD=$KEY_PASSWORD
CI_UPLOAD_TOKEN=$CI_UPLOAD_TOKEN
EOF
chmod 600 "$BACKUP_ENV"

cat <<EOF

Готово! Секреты загружены в GitHub Actions без вывода в терминал.
Резервная копия и CI_UPLOAD_TOKEN (для Render Environment) сохранены с правами 600 вне репозитория:
  Keystore: $KEYSTORE_PATH
  Env-файл: $BACKUP_ENV

Убедитесь, что значение CI_UPLOAD_TOKEN из $BACKUP_ENV совпадает с переменной CI_UPLOAD_TOKEN на Render.
EOF
