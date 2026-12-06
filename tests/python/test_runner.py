"""Local tests for the in-app Python runtime (runs on a normal CPython)."""
import json
import os
import shutil
import socket
import sys
import tempfile
import time
import unittest
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "..", "app", "src", "main", "python"))
import runner  # noqa: E402


def free_port():
    s = socket.socket()
    s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]
    s.close()
    return p


def get(port, path="/"):
    with urllib.request.urlopen("http://127.0.0.1:%d%s" % (port, path), timeout=5) as r:
        return r.read().decode()


def wait_state(sid, wanted, timeout=8):
    end = time.time() + timeout
    lines = []
    state = None
    while time.time() < end:
        d = json.loads(runner.poll(sid))
        lines += d["lines"]
        state = d["state"]
        if state in wanted:
            return state, lines, d
        time.sleep(0.1)
    return state, lines, d


def project(files):
    d = tempfile.mkdtemp(prefix="wtb_")
    for name, content in files.items():
        p = os.path.join(d, name)
        os.makedirs(os.path.dirname(p), exist_ok=True)
        with open(p, "w") as f:
            f.write(content)
    return d


FLASK_APP = """
from flask import Flask, render_template
app = Flask(__name__)

@app.route("/")
def index():
    print("handling index")
    return render_template("index.html", name="%s")

if __name__ == "__main__":
    app.run(host="0.0.0.0", port=5000, debug=True)
"""


class RunnerTest(unittest.TestCase):
    def tearDown(self):
        for sid in list(runner._sessions):
            runner.forget(sid)

    def test_start_from_foreign_thread(self):
        """Java threads are unknown to `threading`; starting a session from one must not recurse."""
        import _thread
        d = project({"app.py": FLASK_APP % "F", "templates/index.html": "F:{{ name }}"})
        port = free_port()
        done = []

        def foreign():
            try:
                done.append(runner.info())
                done.append(runner.start_session("f", d, "app.py", port, "script"))
            except BaseException as e:  # noqa
                done.append(repr(e))

        _thread.start_new_thread(foreign, ())
        end = time.time() + 5
        while len(done) < 2 and time.time() < end:
            time.sleep(0.05)
        self.assertEqual(len(done), 2, done)
        self.assertTrue(json.loads(done[1])["ok"], done)
        self.assertEqual(wait_state("f", ("running", "error"))[0], "running")
        self.assertEqual(get(port), "F:F")
        # stop also from a foreign thread
        res = []
        _thread.start_new_thread(lambda: res.append(runner.stop_session("f")), ())
        end = time.time() + 6
        while not res and time.time() < end:
            time.sleep(0.05)
        self.assertTrue(res)

    def test_info(self):
        d = json.loads(runner.info())
        self.assertTrue(d["packages"]["flask"])

    def test_flask_project_with_templates_and_port_override(self):
        d = project({"app.py": FLASK_APP % "ONE", "templates/index.html": "<h1>Hello {{ name }}</h1>"})
        port = free_port()
        self.assertTrue(json.loads(runner.start_session("s1", d, "app.py", port, "script"))["ok"])
        state, lines, _ = wait_state("s1", ("running", "error", "stopped"))
        self.assertEqual(state, "running", lines)
        self.assertIn("Hello ONE", get(port))
        time.sleep(0.2)
        _, more, _ = wait_state("s1", ("zzz",), timeout=0.5)
        lines += more
        texts = [t for _, t in lines]
        self.assertTrue(any("handling index" in t for t in texts), texts)
        self.assertTrue(any("intercepted" in t for t in texts), texts)
        runner.stop_session("s1")
        state, _, _ = wait_state("s1", ("stopped",))
        self.assertEqual(state, "stopped")
        with self.assertRaises(Exception):
            get(port)

    def test_two_sessions_isolated_templates(self):
        d1 = project({"app.py": FLASK_APP % "AAA", "templates/index.html": "A:{{ name }}"})
        d2 = project({"app.py": FLASK_APP % "BBB", "templates/index.html": "B:{{ name }}"})
        p1, p2 = free_port(), free_port()
        runner.start_session("a", d1, "app.py", p1, "script")
        runner.start_session("b", d2, "app.py", p2, "script")
        self.assertEqual(wait_state("a", ("running",))[0], "running")
        self.assertEqual(wait_state("b", ("running",))[0], "running")
        self.assertEqual(get(p1), "A:AAA")
        self.assertEqual(get(p2), "B:BBB")
        runner.stop_session("a")
        self.assertEqual(get(p2), "B:BBB")
        runner.stop_session("b")

    def test_port_conflict_between_sessions(self):
        d1 = project({"app.py": FLASK_APP % "x", "templates/index.html": "x"})
        port = free_port()
        runner.start_session("a", d1, "app.py", port, "script")
        wait_state("a", ("running",))
        res = json.loads(runner.start_session("b", d1, "app.py", port, "script"))
        self.assertFalse(res["ok"])

    def test_error_goes_to_error_log(self):
        d = project({"bad.py": "print('before')\nraise ValueError('boom')\n"})
        runner.start_session("e", d, "bad.py", free_port(), "script")
        state, lines, data = wait_state("e", ("error", "stopped"))
        self.assertEqual(state, "error")
        errs = [t for k, t in lines if k == "err"]
        self.assertTrue(any("ValueError: boom" in t for t in errs), lines)
        self.assertTrue(any(k == "out" and t == "before" for k, t in lines))

    def test_static_mode(self):
        d = project({"index.html": "<p>static ok</p>"})
        port = free_port()
        runner.start_session("st", d, "", port, "static")
        self.assertEqual(wait_state("st", ("running",))[0], "running")
        self.assertIn("static ok", get(port))
        runner.stop_session("st")

    def test_wsgi_app_without_run(self):
        d = project({"app.py": "from flask import Flask\napp = Flask(__name__)\n@app.route('/')\ndef i():\n    return 'wsgi ok'\n"})
        port = free_port()
        runner.start_session("w", d, "app.py", port, "script")
        self.assertEqual(wait_state("w", ("running", "error", "stopped"))[0], "running")
        self.assertEqual(get(port), "wsgi ok")
        runner.stop_session("w")

    def test_stop_busy_loop_script(self):
        d = project({"loop.py": "import time\nwhile True:\n    time.sleep(0.05)\n"})
        runner.start_session("l", d, "loop.py", free_port(), "script")
        time.sleep(0.5)
        runner.stop_session("l")
        t = runner._sessions["l"].thread
        t.join(3)
        self.assertFalse(t.is_alive())

    def test_address_in_use_reports_error(self):
        blocker = socket.socket()
        blocker.bind(("127.0.0.1", 0))
        blocker.listen(1)
        port = blocker.getsockname()[1]
        d = project({"app.py": FLASK_APP % "x", "templates/index.html": "x"})
        runner.start_session("u", d, "app.py", port, "script")
        state, lines, _ = wait_state("u", ("error", "stopped"))
        blocker.close()
        self.assertEqual(state, "error", lines)


if __name__ == "__main__":
    unittest.main(verbosity=2)
