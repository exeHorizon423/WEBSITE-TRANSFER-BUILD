"""WEBSITE TRANSFER & BUILD - in-app Python runtime.

Runs user projects (Flask, plain scripts, static sites) inside the embedded
interpreter, one thread per session.  Everything the user's code prints is
routed into a per-session buffer which the Kotlin side drains via poll().

Public API (all return JSON strings so the Kotlin side has no Python-object
conversion to worry about):

    info()                                   -> runtime / package versions
    start_session(sid, directory, entry, port, mode)
    stop_session(sid)
    poll(sid)                                -> state, port, error, new log lines
    forget(sid)
"""
import collections
import ctypes
import io
import json
import os
import re
import runpy
import sys
import threading
import time
import traceback

HOST = "127.0.0.1"
_MAX_PENDING = 5000

_sessions = {}
_sessions_lock = threading.RLock()

_ERR_RE = re.compile(r"\b(ERROR|CRITICAL|Exception|Error)\b")


def _thread_obj():
    # Never call threading.current_thread() here: for threads that were not started by
    # `threading` (every Java thread that calls into Python) it creates a _DummyThread,
    # whose __init__ goes through our patched Thread.__init__ -> infinite recursion.
    return threading._active.get(threading.get_ident())


def _current_sid():
    t = _thread_obj()
    return getattr(t, "_wtb_sid", None) if t is not None else None


def _current_session():
    sid = _current_sid()
    if sid is None:
        return None
    return _sessions.get(sid)


class Session(object):
    def __init__(self, sid, directory, entry, port, mode):
        self.sid = sid
        self.directory = directory
        self.entry = entry
        self.port = int(port)
        self.mode = mode
        self.state = "starting"
        self.error = None
        self.server = None
        self.thread = None
        self.stopping = False
        self.lock = threading.RLock()
        self.pending = collections.deque(maxlen=_MAX_PENDING)
        self._partial = {"out": "", "err": ""}
        self._in_tb = False

    # ---- logging -------------------------------------------------------
    def emit(self, kind, text):
        with self.lock:
            self.pending.append((kind, text))

    def system(self, text):
        self.emit("sys", text)

    def feed(self, stream, data):
        with self.lock:
            buf = self._partial[stream] + data
            parts = buf.split("\n")
            self._partial[stream] = parts.pop()
            for line in parts:
                self.emit(self._classify(stream, line.rstrip("\r")), line.rstrip("\r"))
            if len(self._partial[stream]) > 8192:
                self.emit(self._classify(stream, self._partial[stream]), self._partial[stream])
                self._partial[stream] = ""

    def flush_partial(self):
        with self.lock:
            for stream in ("out", "err"):
                if self._partial[stream]:
                    self.emit(self._classify(stream, self._partial[stream]), self._partial[stream])
                    self._partial[stream] = ""

    def _classify(self, stream, line):
        if stream == "out":
            return "out"
        if line.startswith("Traceback (most recent call last)"):
            self._in_tb = True
            return "err"
        if self._in_tb:
            if line.startswith((" ", "\t")):
                return "err"
            self._in_tb = False
            return "err"
        if _ERR_RE.search(line):
            return "err"
        return "log"

    # ---- serving -------------------------------------------------------
    def serve_wsgi(self, app):
        from werkzeug.serving import make_server

        server = make_server(HOST, self.port, app, threaded=True)
        self.server = server
        self.state = "running"
        self.system("Serving on http://%s:%d" % (HOST, self.port))
        try:
            server.serve_forever()
        finally:
            try:
                server.server_close()
            except Exception:
                pass
            self.server = None

    def serve_static(self):
        import functools
        import http.server

        directory = self.directory
        session = self

        class Handler(http.server.SimpleHTTPRequestHandler):
            def log_message(self, fmt, *args):
                session.emit("log", "%s - %s" % (self.address_string(), fmt % args))

        handler = functools.partial(Handler, directory=directory)
        server = http.server.ThreadingHTTPServer((HOST, self.port), handler)
        server.daemon_threads = True
        self.server = server
        self.state = "running"
        self.system("Serving static files from %s on http://%s:%d" % (os.path.basename(directory), HOST, self.port))
        try:
            server.serve_forever()
        finally:
            try:
                server.server_close()
            except Exception:
                pass
            self.server = None


class _Router(object):
    """File-like object replacing sys.stdout / sys.stderr."""

    encoding = "utf-8"
    errors = "replace"

    def __init__(self, stream, fallback):
        self._stream = stream
        self._fallback = fallback

    def write(self, data):
        if isinstance(data, (bytes, bytearray)):
            data = bytes(data).decode("utf-8", "replace")
        elif not isinstance(data, str):
            data = str(data)
        sess = _current_session()
        if sess is None:
            if self._fallback is not None:
                try:
                    return self._fallback.write(data)
                except Exception:
                    return len(data)
            return len(data)
        sess.feed(self._stream, data)
        return len(data)

    def flush(self):
        if _current_session() is None and self._fallback is not None:
            try:
                self._fallback.flush()
            except Exception:
                pass

    def isatty(self):
        return False

    def writable(self):
        return True

    def readable(self):
        return False

    def seekable(self):
        return False

    def fileno(self):
        raise io.UnsupportedOperation("fileno")


_installed = False


def _install():
    global _installed
    if _installed:
        return
    _installed = True

    sys.stdout = _Router("out", sys.stdout)
    sys.stderr = _Router("err", sys.stderr)

    orig_init = threading.Thread.__init__

    def thread_init(self, *args, **kwargs):
        orig_init(self, *args, **kwargs)
        self._wtb_sid = _current_sid()

    threading.Thread.__init__ = thread_init
    _patch_flask()


def _patch_flask():
    try:
        from flask import Flask
    except Exception:
        return
    if getattr(Flask, "_wtb_patched", False):
        return
    orig_init = Flask.__init__
    orig_run = Flask.run

    def init(self, import_name, *args, **kwargs):
        sess = _current_session()
        if (
            sess is not None
            and import_name == "__main__"
            and kwargs.get("root_path") is None
            and len(args) < 9
        ):
            kwargs["root_path"] = sess.directory
        orig_init(self, import_name, *args, **kwargs)

    def run(self, host=None, port=None, debug=None, load_dotenv=True, **options):
        sess = _current_session()
        if sess is None:
            return orig_run(self, host, port, debug, load_dotenv, **options)
        if (host not in (None, HOST)) or (port not in (None, sess.port)):
            sess.system(
                "app.run(host=%r, port=%r) intercepted: using %s:%d chosen for this session"
                % (host, port, HOST, sess.port)
            )
        if debug or options.get("use_reloader"):
            sess.system("debug mode / reloader are disabled inside the app runtime")
        sess.serve_wsgi(self)

    Flask.__init__ = init
    Flask.run = run
    Flask._wtb_patched = True


def _async_raise(thread_id, exc_type):
    try:
        res = ctypes.pythonapi.PyThreadState_SetAsyncExc(
            ctypes.c_ulong(thread_id), ctypes.py_object(exc_type)
        )
        if res > 1:
            ctypes.pythonapi.PyThreadState_SetAsyncExc(ctypes.c_ulong(thread_id), None)
            return False
        return res == 1
    except Exception:
        return False


def _is_wsgi(obj):
    return callable(obj) and not isinstance(obj, type)


def _thread_main(sess):
    threading.current_thread()._wtb_sid = sess.sid
    try:
        os.chdir(sess.directory)
        os.environ["PORT"] = str(sess.port)
        if sess.directory not in sys.path:
            sys.path.insert(0, sess.directory)
        sess.system("Starting %s (%s)" % (sess.entry or "static site", sess.mode))
        if sess.mode == "static":
            sess.serve_static()
        else:
            path = os.path.join(sess.directory, sess.entry)
            sys.argv = [path]
            globs = runpy.run_path(path, run_name="__main__")
            if sess.state == "starting" and not sess.stopping:
                app = globs.get("app") or globs.get("application")
                if app is not None and _is_wsgi(app):
                    sess.system("Script finished without app.run(); serving its WSGI app object")
                    sess.serve_wsgi(app)
                else:
                    sess.system("Script finished (no server was started)")
    except SystemExit as e:
        if not sess.stopping:
            if e.code not in (None, 0):
                sess.error = "Script exited with code %s" % (e.code,)
                sess.state = "error"
                sess.emit("err", sess.error)
            else:
                sess.system("Script exited")
    except BaseException:
        if not sess.stopping:
            sess.error = "Uncaught exception"
            sess.state = "error"
            sess.feed("err", traceback.format_exc())
    finally:
        sess.flush_partial()
        if sess.state != "error":
            sess.state = "stopped"
        try:
            sys.path.remove(sess.directory)
        except ValueError:
            pass


# ---- public API --------------------------------------------------------

def info():
    _install()
    versions = {}
    try:
        from importlib import metadata

        for name in ("flask", "werkzeug", "jinja2", "requests", "markupsafe"):
            try:
                versions[name] = metadata.version(name)
            except Exception:
                versions[name] = None
    except Exception:
        pass
    return json.dumps({"python": sys.version.split()[0], "packages": versions})


def start_session(sid, directory, entry, port, mode):
    _install()
    with _sessions_lock:
        old = _sessions.get(sid)
        if old is not None and old.thread is not None and old.thread.is_alive():
            return json.dumps({"ok": False, "error": "Session is already running"})
        for other in _sessions.values():
            if other.sid != sid and other.state in ("starting", "running") and other.port == int(port):
                return json.dumps({"ok": False, "error": "Port %s is used by another session" % port})
        sess = Session(sid, directory, entry, port, mode)
        _sessions[sid] = sess
        t = threading.Thread(target=_thread_main, args=(sess,), name="wtb-" + sid, daemon=True)
        sess.thread = t
        t.start()
    return json.dumps({"ok": True})


def stop_session(sid):
    sess = _sessions.get(sid)
    if sess is None:
        return json.dumps({"ok": True, "note": "not running"})
    sess.stopping = True
    note = None
    server = sess.server
    if server is not None:
        helper = threading.Thread(target=server.shutdown, daemon=True)
        helper.start()
        helper.join(3.0)
    thread = sess.thread
    if thread is not None and thread.is_alive():
        thread.join(2.0)
        if thread.is_alive():
            _async_raise(thread.ident, SystemExit)
            thread.join(2.0)
        if thread.is_alive():
            note = (
                "The script is blocked in code that cannot be interrupted; "
                "it will stop when that call returns."
            )
    if note:
        sess.system(note)
    sess.state = "stopped"
    sess.system("Stopped")
    return json.dumps({"ok": True, "note": note})


def poll(sid, max_lines=400):
    sess = _sessions.get(sid)
    if sess is None:
        return json.dumps({"state": "unknown", "port": 0, "error": None, "lines": []})
    lines = []
    with sess.lock:
        while sess.pending and len(lines) < max_lines:
            lines.append(sess.pending.popleft())
    return json.dumps(
        {"state": sess.state, "port": sess.port, "error": sess.error, "lines": lines}
    )


def forget(sid):
    stop_session(sid)
    with _sessions_lock:
        _sessions.pop(sid, None)
    return "{}"
