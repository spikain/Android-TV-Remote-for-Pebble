"""Chaquopy bridge around androidtvremote2.

This module is called from Kotlin (see TvRemoteBridge.kt) via
com.chaquo.python.Python. It exists so the Android app can lean on the
real, maintained androidtvremote2 implementation of the Android TV Remote
v2 protocol (TLS pairing handshake + key-event protocol) instead of a
hand-rolled port of that crypto/wire format.

All androidtvremote2 calls are asyncio coroutines. Since Chaquopy calls
from Kotlin are synchronous, we run a single dedicated event loop on a
background thread for the lifetime of the process, and every function
below schedules a coroutine onto that loop with
asyncio.run_coroutine_threadsafe(...) and blocks (from the Kotlin caller's
background thread - never call these from Android's main thread) until it
completes.
"""

import asyncio
import os
import threading

from androidtvremote2 import AndroidTVRemote

_loop = None
_thread = None
_remote = None
_lock = threading.Lock()


def _ensure_loop():
    global _loop, _thread
    with _lock:
        if _loop is None:
            _loop = asyncio.new_event_loop()
            _thread = threading.Thread(target=_loop.run_forever, daemon=True)
            _thread.start()


def _run(coro, timeout=20):
    _ensure_loop()
    future = asyncio.run_coroutine_threadsafe(coro, _loop)
    return future.result(timeout=timeout)


def init(cert_dir, host, client_name="Android TV Remote for Pebble"):
    """Create (or re-create) the AndroidTVRemote client for `host`.

    cert_dir: app-private directory (e.g. context.filesDir) to persist the
    self-signed client cert/key generated on first pairing, so we don't
    have to re-pair every time the app restarts.
    """
    global _remote
    _ensure_loop()
    os.makedirs(cert_dir, exist_ok=True)
    certfile = os.path.join(cert_dir, "cert.pem")
    keyfile = os.path.join(cert_dir, "key.pem")
    _remote = AndroidTVRemote(
        client_name=client_name,
        certfile=certfile,
        keyfile=keyfile,
        host=host,
        loop=_loop,
    )
    _run(_remote.async_generate_cert_if_missing())
    return True


def start_pairing():
    """Kick off pairing; the TV should display a 6-digit PIN."""
    if _remote is None:
        raise RuntimeError("init() must be called before start_pairing()")
    _run(_remote.async_start_pairing())
    return True


def finish_pairing(pin_code):
    """Complete pairing with the PIN code shown on the TV."""
    if _remote is None:
        raise RuntimeError("init() must be called before finish_pairing()")
    _run(_remote.async_finish_pairing(pin_code))
    return True


def connect():
    """Open the persistent remote-control connection (after pairing)."""
    if _remote is None:
        raise RuntimeError("init() must be called before connect()")
    _run(_remote.async_connect())
    # keep_reconnecting() is NOT a coroutine - it's a plain function that
    # internally does self._loop.create_task(...) itself and returns None.
    # That means two things:
    #  1. It must be called as _remote.keep_reconnecting(), not awaited/
    #     wrapped in run_coroutine_threadsafe (which requires an actual
    #     coroutine object - that mismatch was the "TypeError: A coroutine
    #     object is required" crash).
    #  2. Because it does self._loop.create_task(...) itself, that call has
    #     to happen ON _loop's own thread (create_task isn't safe to call
    #     from a different thread). So we hand it to the loop via
    #     call_soon_threadsafe rather than calling it directly here (this
    #     function runs on whatever Kotlin background thread called us).
    _loop.call_soon_threadsafe(_remote.keep_reconnecting)
    return True


def send_key(key_code, direction="SHORT"):
    """Send a single key event, e.g. send_key("KEYCODE_DPAD_UP")."""
    if _remote is None:
        return False
    _remote.send_key_command(key_code, direction)
    return True


def send_text(text):
    """Send a full text string to whatever field is currently focused on
    the TV (e.g. a search box), via the same IME-injection messages the
    official Google TV remote app's virtual keyboard uses - not simulated
    per-character D-pad presses. See androidtvremote2's AndroidTVRemote.
    send_text() / remotemessage.proto's RemoteImeKeyInject for the actual
    wire format; we're just forwarding to it here."""
    if _remote is None:
        return False
    _remote.send_text(text)
    return True


def send_launch_app(package_name):
    """Launches an app on the TV by its Android package name (e.g.
    "com.netflix.ninja"), resolved server-side by the TV itself via
    PackageManager/getLeanbackLaunchIntentForPackage - not something we
    have to know how to look up ourselves. See androidtvremote2's
    AndroidTVRemote.send_launch_app_command() / remotemessage.proto's
    RemoteAppLinkLaunchRequest for the actual wire format."""
    if _remote is None:
        return False
    _remote.send_launch_app_command(package_name)
    return True


def is_on():
    if _remote is None:
        return None
    return _remote.is_on
