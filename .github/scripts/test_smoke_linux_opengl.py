"""Check the packaged smoke's renderer verdict at the log and window boundaries."""

import importlib.util
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch


spec = importlib.util.spec_from_file_location(
    "smoke_linux_opengl", Path(__file__).with_name("smoke-linux-opengl.py")
)
assert spec is not None and spec.loader is not None
smoke = importlib.util.module_from_spec(spec)
spec.loader.exec_module(smoke)

OPENGL = "[SKIKO] info: Renderer info:\n GraphicsApi: OPENGL\n"
SOFTWARE = "[SKIKO] info: Renderer info:\n GraphicsApi: SOFTWARE_FAST\n"


class OpenGLSmokeTest(unittest.TestCase):
    def run_smoke(self, initial, while_mapping=""):
        def launch(*args, stdout, **kwargs):
            stdout.write(initial.encode())
            stdout.flush()
            return app

        def mapped_window(*args):
            nonlocal probes
            probes += 1
            if probes == 2 and while_mapping:
                with log.open("a") as output:
                    output.write(while_mapping)
            return "0x1234"

        probes = 0
        with tempfile.TemporaryDirectory() as scratch:
            root = Path(scratch)
            log = root / "launcher.log"
            with (
                patch.dict(os.environ, {"DISPLAY": ":90", "XAUTHORITY": str(root / "xauth")}),
                patch.object(smoke.subprocess, "Popen", side_effect=launch) as popen,
                patch.object(smoke, "mapped_window", side_effect=mapped_window),
                patch.object(smoke.time, "monotonic", side_effect=[0, 1, 2, 3, 5]),
                patch.object(smoke.time, "sleep"),
                patch("builtins.print"),
            ):
                app = popen.return_value
                app.pid = 1234
                app.poll.return_value = None
                smoke.smoke(root / "AniBeaver", root)

    def test_stable_opengl_passes(self):
        self.run_smoke(OPENGL)

    def test_draw_failure_cannot_pass_on_earlier_opengl_report(self):
        with self.assertRaises(RuntimeError):
            self.run_smoke(OPENGL + "[SKIKO] error: Exception in draw scope\n")

    def test_software_report_cannot_pass_on_earlier_opengl_report(self):
        with self.assertRaises(RuntimeError):
            self.run_smoke(OPENGL + SOFTWARE)

    def test_fallback_during_last_window_probe_is_rejected(self):
        with self.assertRaises(RuntimeError):
            self.run_smoke(OPENGL, while_mapping=SOFTWARE)


if __name__ == "__main__":
    unittest.main()
