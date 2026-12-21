#!/usr/bin/env bash
set -euo pipefail

# Бесплатное резервное копирование PostgreSQL (Neon / Supabase / Aiven / локальный Postgres).
# Использование:
#   DATABASE_URL="postgresql://user:pass@host/db?sslmode=require" bash scripts/backup-db.sh [out_dir]

OUT_DIR="${1:-./backups}"
DB_URI="${DATABASE_URL:?Задайте переменную DATABASE_URL}"

command -v pg_dump >/dev/null || { echo "Ошибка: нужен pg_dump (postgresql-client)." >&2; exit 1; }

mkdir -p "$OUT_DIR"
STAMP="$(date -u +%Y%m%dT%H%M%SZ)"
OUT_FILE="$OUT_DIR/oprygram-$STAMP.sql.gz"

pg_dump --no-owner --no-privileges "$DB_URI" | gzip -9 > "$OUT_FILE"
chmod 600 "$OUT_FILE"
echo "Бэкап создан: $OUT_FILE ($(du -h "$OUT_FILE" | cut -f1))"
