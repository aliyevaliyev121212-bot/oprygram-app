import importlib.util
import io
import json
import os
import traceback
from contextlib import redirect_stdout, redirect_stderr


def _load_module(path: str):
    name = "opry_plugin_" + os.path.splitext(os.path.basename(path))[0]
    spec = importlib.util.spec_from_file_location(name, path)
    if spec is None or spec.loader is None:
        raise ImportError(f"Cannot load plugin spec: {path}")
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def inspect_plugin(path: str) -> str:
    try:
        mod = _load_module(path)
        meta = getattr(mod, "__plugin__", {})
        if not isinstance(meta, dict):
            meta = {}
        return json.dumps({
            "ok": True,
            "name": str(meta.get("name") or os.path.basename(path)),
            "version": str(meta.get("version") or "1.0"),
            "author": str(meta.get("author") or "Community"),
            "description": str(meta.get("description") or "Python-плагин FocusGram"),
            "hasOutgoingHook": callable(getattr(mod, "on_outgoing_message", None)),
            "hasIncomingHook": callable(getattr(mod, "on_incoming_message", None)),
            "error": None,
        }, ensure_ascii=False)
    except Exception:
        return json.dumps({
            "ok": False,
            "name": os.path.basename(path),
            "version": "—",
            "author": "—",
            "description": "Ошибка загрузки плагина",
            "hasOutgoingHook": False,
            "hasIncomingHook": False,
            "error": traceback.format_exc(),
        }, ensure_ascii=False)


def test_plugin(path: str, sample_text: str = "/shrug Привет") -> str:
    buf = io.StringIO()
    try:
        with redirect_stdout(buf), redirect_stderr(buf):
            mod = _load_module(path)
            ctx = {"app": "FocusGram", "chat": "Sandbox"}
            if callable(getattr(mod, "on_load", None)):
                mod.on_load(ctx)
            transformed = sample_text
            hook = getattr(mod, "on_outgoing_message", None)
            if callable(hook):
                res = hook(sample_text, "Sandbox")
                if isinstance(res, str):
                    transformed = res
        return json.dumps({
            "ok": True,
            "output": buf.getvalue().strip(),
            "transformed": transformed,
            "error": None,
        }, ensure_ascii=False)
    except Exception:
        return json.dumps({
            "ok": False,
            "output": buf.getvalue().strip(),
            "transformed": sample_text,
            "error": traceback.format_exc(),
        }, ensure_ascii=False)


def apply_outgoing(paths_json: str, text: str, chat_title: str = "") -> str:
    paths = json.loads(paths_json)
    current = text
    for path in paths:
        if not os.path.isfile(path):
            continue
        try:
            mod = _load_module(path)
            hook = getattr(mod, "on_outgoing_message", None)
            if callable(hook):
                res = hook(current, chat_title)
                if isinstance(res, str):
                    current = res
        except Exception:
            continue
    return current
