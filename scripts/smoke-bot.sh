#!/usr/bin/env bash
# Проверка единого Telegram-бота FocusGram (APK + AUTH) через локальный Mock Telegram Bot API и реальный сервер + PostgreSQL.
set -euo pipefail

DB_URL="${1:?jdbc db url}"
DB_USER="${2:?db user}"
DB_PASSWORD="${3:?db password}"
CI_TOKEN="${4:?ci upload token}"
SERVER_BIN="${5:-server/build/install/server/bin/server}"

PORT=8081
MOCK_PORT=18081
BASE="http://127.0.0.1:$PORT"
MOCK="http://127.0.0.1:$MOCK_PORT"
TMP_ROOT="$(mktemp -d)"
SERVER_PID=""
MOCK_PID=""

cleanup() {
  [ -n "$SERVER_PID" ] && kill "$SERVER_PID" 2>/dev/null || true
  [ -n "$MOCK_PID" ] && kill "$MOCK_PID" 2>/dev/null || true
  rm -rf "$TMP_ROOT"
}
trap cleanup EXIT

fail() {
  echo "FAIL: $*" >&2
  if [ -f "$TMP_ROOT/server.log" ]; then
    echo "--- bot-server.log ---" >&2
    cat "$TMP_ROOT/server.log" >&2
  fi
  exit 1
}

python3 - "$MOCK_PORT" > "$TMP_ROOT/mock_tg.log" 2>&1 <<'PY' &
import json, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

port = int(sys.argv[1])
lock = threading.Lock()
cond = threading.Condition(lock)
state = {
    "next_update_id": 100,
    "next_msg_id": 1,
    "next_file_id": 1,
    "queue": [],
    "commands": [],
    "messages": [],
    "documents": [],
    "callbacks": [],
}

def parse_multipart(ctype: str, body: bytes):
    boundary = None
    for part in ctype.split(";"):
        part = part.strip()
        if part.startswith("boundary="):
            boundary = part.split("=", 1)[1].strip('"')
    if not boundary:
        return {}, None, 0
    sep = ("--" + boundary).encode()
    fields = {}
    filename = None
    file_size = 0
    for chunk in body.split(sep):
        if not chunk or chunk in (b"--\r\n", b"--", b"\r\n"):
            continue
        if chunk.startswith(b"\r\n"):
            chunk = chunk[2:]
        if chunk.endswith(b"\r\n"):
            chunk = chunk[:-2]
        if b"\r\n\r\n" not in chunk:
            continue
        hdr_raw, content = chunk.split(b"\r\n\r\n", 1)
        hdrs = hdr_raw.decode("utf-8", errors="replace")
        name = None
        fname = None
        for line in hdrs.split("\r\n"):
            if "Content-Disposition:" in line:
                for token in line.split(";"):
                    token = token.strip()
                    if token.startswith("name="):
                        name = token.split("=", 1)[1].strip('"')
                    elif token.startswith("filename="):
                        fname = token.split("=", 1)[1].strip('"')
        if fname is not None:
            filename = fname
            file_size = len(content)
        elif name is not None:
            fields[name] = content.decode("utf-8", errors="replace")
    return fields, filename, file_size

class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        pass

    def send_json(self, code, payload):
        raw = json.dumps(payload).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def do_GET(self):
        if self.path == "/__test/state":
            with lock:
                snap = {
                    "commands": list(state["commands"]),
                    "messages": list(state["messages"]),
                    "documents": list(state["documents"]),
                    "callbacks": list(state["callbacks"]),
                }
            self.send_json(200, snap)
            return
        self.send_json(404, {"ok": False})

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(length) if length > 0 else b""
        if self.path == "/__test/enqueue":
            upd = json.loads(body.decode("utf-8"))
            with cond:
                upd["update_id"] = state["next_update_id"]
                state["next_update_id"] += 1
                state["queue"].append(upd)
                cond.notify_all()
            self.send_json(200, {"ok": True, "update_id": upd["update_id"]})
            return

        parts = self.path.strip("/").split("/")
        if len(parts) != 2 or not parts[0].startswith("bot"):
            self.send_json(404, {"ok": False})
            return
        method = parts[1]
        ctype = self.headers.get("Content-Type", "")

        if method == "getMe":
            self.send_json(200, {"ok": True, "result": {"id": 999, "is_bot": True, "username": "FocusGramUnifiedBot"}})
            return
        if method == "deleteWebhook":
            self.send_json(200, {"ok": True, "result": True})
            return
        if method == "setMyCommands":
            data = json.loads(body.decode("utf-8"))
            with lock:
                state["commands"] = data.get("commands", [])
            self.send_json(200, {"ok": True, "result": True})
            return
        if method == "answerCallbackQuery":
            data = json.loads(body.decode("utf-8"))
            with lock:
                state["callbacks"].append(data)
            self.send_json(200, {"ok": True, "result": True})
            return
        if method == "getUpdates":
            with cond:
                if not state["queue"]:
                    cond.wait(timeout=0.4)
                items = list(state["queue"])
                state["queue"].clear()
            self.send_json(200, {"ok": True, "result": items})
            return
        if method == "sendMessage":
            data = json.loads(body.decode("utf-8"))
            with lock:
                mid = state["next_msg_id"]
                state["next_msg_id"] += 1
                state["messages"].append(data)
            self.send_json(200, {"ok": True, "result": {"message_id": mid}})
            return
        if method == "sendDocument":
            if ctype.startswith("application/json"):
                data = json.loads(body.decode("utf-8"))
                with lock:
                    state["documents"].append({
                        "mode": "file_id",
                        "chat_id": str(data.get("chat_id")),
                        "document": data.get("document"),
                        "caption": data.get("caption", ""),
                    })
                self.send_json(200, {"ok": True, "result": {"document": {"file_id": data.get("document")}}})
                return
            fields, fname, fsize = parse_multipart(ctype, body)
            with lock:
                fid = f"tg-file-{state['next_file_id']}"
                state["next_file_id"] += 1
                state["documents"].append({
                    "mode": "upload",
                    "chat_id": fields.get("chat_id", ""),
                    "filename": fname,
                    "size_bytes": fsize,
                    "caption": fields.get("caption", ""),
                })
            self.send_json(200, {"ok": True, "result": {"document": {"file_id": fid}}})
            return
        self.send_json(400, {"ok": False, "error_code": 400, "description": f"Unknown method {method}"})

ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()
PY
MOCK_PID=$!

for _ in $(seq 1 30); do
  curl -fsS "$MOCK/__test/state" >/dev/null 2>&1 && break
  sleep 0.2
done

PORT="$PORT" \
DB_URL="$DB_URL" \
DB_USER="$DB_USER" \
DB_PASSWORD="$DB_PASSWORD" \
JWT_SECRET="bot-smoke-secret-bot-smoke-secret-1234" \
OWNER_USERNAME="owner" \
OWNER_PASSWORD="ci-owner-password-123" \
PUBLIC_BASE_URL="$BASE" \
STORAGE_DIR="$TMP_ROOT/files" \
RELEASES_DIR="$TMP_ROOT/releases" \
CI_UPLOAD_TOKEN="$CI_TOKEN" \
BOT_TOKEN="123456:test-shared-bot-token" \
BOT_USERNAME="FallbackBot" \
BOT_CHANNEL="@oprygram_releases" \
BOT_API_URL="$MOCK" \
BOT_MAX_SEND_BYTES="52428800" \
"$SERVER_BIN" > "$TMP_ROOT/server.log" 2>&1 &
SERVER_PID=$!

for _ in $(seq 1 40); do
  curl -fsS "$BASE/health" >/dev/null 2>&1 && break
  sleep 0.5
done

echo "B1. unified bot status (both apkBotEnabled and authBotEnabled must be true)"
curl -fsS "$BASE/api/system/status" | jq -e '.apkBotEnabled==true and .authBotEnabled==true and .botChannelConfigured==true' >/dev/null || fail "unified bot not enabled in system status"

wait_state() {
  local expr="$1"
  for _ in $(seq 1 40); do
    local s
    s=$(curl -fsS "$MOCK/__test/state")
    if echo "$s" | jq -e "$expr" >/dev/null 2>&1; then
      echo "$s"
      return 0
    fi
    sleep 0.2
  done
  echo "State dump on timeout:" >&2
  curl -fsS "$MOCK/__test/state" >&2 || true
  fail "timeout waiting for bot state: $expr"
}

echo "B2. bot registers both APK and AUTH commands via setMyCommands"
wait_state '(.commands | map(.command)) as $c | ($c | index("latest")) != null and ($c | index("number")) != null and ($c | index("code")) != null' >/dev/null

enqueue_msg() {
  local uid="$1" text="$2"
  curl -fsS -H 'Content-Type: application/json' -d "{\"message\":{\"message_id\":1,\"from\":{\"id\":$uid},\"chat\":{\"id\":$uid,\"type\":\"private\"},\"text\":\"$text\"}}" "$MOCK/__test/enqueue" >/dev/null
}

enqueue_cb() {
  local uid="$1" data="$2"
  curl -fsS -H 'Content-Type: application/json' -d "{\"callback_query\":{\"id\":\"cb-$RANDOM\",\"from\":{\"id\":$uid},\"message\":{\"message_id\":1,\"chat\":{\"id\":$uid,\"type\":\"private\"}},\"data\":\"$data\"}}" "$MOCK/__test/enqueue" >/dev/null
}

TG_UID=777001

echo "B3. /start shows unified welcome with APK + AUTH buttons"
enqueue_msg "$TG_UID" "/start"
S=$(wait_state '(.messages | length) >= 1')
echo "$S" | jq -e '.messages[-1].reply_markup.inline_keyboard | flatten | (map(.callback_data) | (index("dl:latest") != null) and (index("auth:regions") != null) and (index("auth:code") != null))' >/dev/null || fail "unified /start buttons missing"

echo "B4. AUTH scenario: /number -> select +1 -> request-code -> verify-code -> 1000 STARS"
enqueue_msg "$TG_UID" "/number"
S=$(wait_state '(.messages | length) >= 2')
echo "$S" | jq -e '.messages[-1].reply_markup.inline_keyboard | flatten | any(.callback_data=="auth:num:+1")' >/dev/null || fail "+1 region button missing"

enqueue_cb "$TG_UID" "auth:num:+1"
S=$(wait_state '(.messages | length) >= 3')
VNUM=$(echo "$S" | jq -r '.messages[-1].text' | grep -oE '\+1[0-9]{6,12}' | head -n1)
[ -n "$VNUM" ] || fail "did not receive virtual number from bot"

REQ_RESP=$(curl -fsS -H 'Content-Type: application/json' -d "{\"virtualNumber\":\"$VNUM\",\"purpose\":\"REGISTER\"}" "$BASE/api/auth/request-code")
echo "$REQ_RESP" | jq -e '.message | contains("@FocusGramUnifiedBot")' >/dev/null || fail "expected @FocusGramUnifiedBot in request-code response: $REQ_RESP"
S=$(wait_state '(.messages | length) >= 4')
OTP=$(echo "$S" | jq -r '.messages[-1].text' | grep -oE '<code>[0-9]{6}</code>' | tr -cd '0-9')
[ "${#OTP}" -eq 6 ] || fail "did not receive 6-digit OTP from bot"

TUSER="tguser_$RANDOM"
VER_RESP=$(curl -fsS -H 'Content-Type: application/json' -d "{\"virtualNumber\":\"$VNUM\",\"code\":\"$OTP\",\"username\":\"$TUSER\",\"password\":\"tg-pass-12345\"}" "$BASE/api/auth/verify-code")
echo "$VER_RESP" | jq -e '.welcomeBonusAwarded==true and .user.stars==1000' >/dev/null || fail "verify-code registration failed: $VER_RESP"

echo "B5. AUTH scenario: /status and Telegram password reset"
enqueue_msg "$TG_UID" "/status"
S=$(wait_state '(.messages | length) >= 5')
echo "$S" | jq -e ".messages[-1].text | contains(\"$TUSER\") and contains(\"1000 STARS\")" >/dev/null || fail "/status mismatch"

REC_RESP=$(curl -fsS -H 'Content-Type: application/json' -d "{\"login\":\"$TUSER\"}" "$BASE/api/auth/recover/telegram/request")
echo "$REC_RESP" | jq -e '.message | contains("@FocusGramUnifiedBot")' >/dev/null || fail "expected @FocusGramUnifiedBot in recover response"
S=$(wait_state '(.messages | length) >= 6')
ROTP=$(echo "$S" | jq -r '.messages[-1].text' | grep -oE '<code>[0-9]{6}</code>' | tr -cd '0-9')
[ "${#ROTP}" -eq 6 ] || fail "did not receive 6-digit reset OTP"

curl -fsS -H 'Content-Type: application/json' -d "{\"login\":\"$TUSER\",\"code\":\"$ROTP\",\"newPassword\":\"tg-pass-new-678\"}" "$BASE/api/auth/recover/telegram/confirm" >/dev/null
curl -fsS -H 'Content-Type: application/json' -d "{\"username\":\"$TUSER\",\"password\":\"tg-pass-new-678\"}" "$BASE/api/auth/login" | jq -er .token >/dev/null || fail "login after telegram password reset failed"

echo "B6. APK scenario: CI upload -> channel publish + subscriber notify -> /latest (cached file_id) -> /versions -> /verify"
python3 - "$TMP_ROOT/test.apk" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w") as z:
    z.writestr("AndroidManifest.xml", "manifest-data")
    z.writestr("classes.dex", "dex-data")
PY
APK_SHA=$(sha256sum "$TMP_ROOT/test.apk" | cut -d' ' -f1)
PREV_META=$(curl -s "$BASE/api/releases/latest" || true)
PREV_CODE=$(echo "$PREV_META" | jq -r '.versionCode // 0' 2>/dev/null || echo 0)
PREV_CERT=$(echo "$PREV_META" | jq -r '.certSha256 // empty' 2>/dev/null || true)
VCODE=$((PREV_CODE + 100))
CERT="${PREV_CERT:-$(printf 'c%.0s' $(seq 64))}"
curl -fsS -H "X-CI-Token: $CI_TOKEN" \
  -F "apk=@$TMP_ROOT/test.apk" \
  -F "versionName=0.9.$VCODE" \
  -F "versionCode=$VCODE" \
  -F "certSha256=$CERT" \
  --form-string "notes=Unified bot test build" \
  "$BASE/api/ci/releases" >/dev/null

# Ожидаем публикацию в канал (upload) и уведомление подписчику 777001
S=$(wait_state '(.documents | length) >= 1 and (.messages | length) >= 7')
echo "$S" | jq -e '.documents[0].mode=="upload" and .documents[0].chat_id=="@oprygram_releases"' >/dev/null || fail "channel announce mismatch"
echo "$S" | jq -e '.messages[-1].chat_id==777001 and (.messages[-1].text | contains("Вышла версия"))' >/dev/null || fail "subscriber notification mismatch"

enqueue_msg "$TG_UID" "/latest"
S=$(wait_state '(.documents | length) >= 2')
echo "$S" | jq -e '.documents[1].mode=="file_id" and .documents[1].chat_id=="777001" and .documents[1].document=="tg-file-1"' >/dev/null || fail "/latest did not reuse cached file_id"

enqueue_msg "$TG_UID" "/versions"
S=$(wait_state '(.messages | length) >= 8')
echo "$S" | jq -e '.messages[-1].reply_markup.inline_keyboard | flatten | any(.callback_data | startswith("dl:"))' >/dev/null || fail "/versions buttons missing"

enqueue_msg "$TG_UID" "/verify $APK_SHA"
S=$(wait_state '(.messages | length) >= 9')
echo "$S" | jq -e '.messages[-1].text | contains("✅")' >/dev/null || fail "/verify valid sha failed"

echo "B7. Telegram 50 MiB limit guard: oversized APK (>52428800 bytes) must not be uploaded to Telegram"
python3 - "$TMP_ROOT/oversize.apk" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w", compression=zipfile.ZIP_STORED) as z:
    z.writestr("AndroidManifest.xml", "manifest-data")
    z.writestr("classes.dex", "dex-data")
    z.writestr("assets/pad.bin", b"\x00" * 52500000)
PY
VCODE2=$((VCODE + 1))
curl -fsS -H "X-CI-Token: $CI_TOKEN" \
  -F "apk=@$TMP_ROOT/oversize.apk" \
  -F "versionName=0.9.$VCODE2" \
  -F "versionCode=$VCODE2" \
  -F "certSha256=$CERT" \
  --form-string "notes=Oversized APK" \
  "$BASE/api/ci/releases" >/dev/null

enqueue_msg "$TG_UID" "/latest"
S=$(wait_state '(.messages | length) >= 10')
echo "$S" | jq -e 'any(.messages[]; (.text | (contains("больше лимита") or contains("слишком большой"))))' >/dev/null || fail "oversized APK guard message missing"
DOC_COUNT=$(echo "$S" | jq '.documents | length')
[ "$DOC_COUNT" = "2" ] || fail "oversized APK should not be sent to Telegram (documents=$DOC_COUNT)"

echo "BOT UNIFIED E2E OK"
