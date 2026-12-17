"""Run the packaged Linux launcher under xvfb-run and require Skiko OpenGL."""

import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time


RENDERER_REPORT = re.compile(r"(?m)^[ \t]*GraphicsApi:[ \t]*(\S+)[ \t]*\r?$")
RENDER_FAILURES = ("UnsatisfiedLinkError", "Fallback to next API", "Exception in draw scope")


def opengl_active(log, app):
    if app.poll() is not None:
        raise RuntimeError(f"OpenGL startup launcher exited: {app.returncode}")
    text = log.read_text(errors="replace")
    for failure in RENDER_FAILURES:
        if failure in text:
            raise RuntimeError(f"OpenGL startup failed: {failure}")
    apis = RENDERER_REPORT.findall(text)
    if any(api != "OPENGL" for api in apis):
        raise RuntimeError(f"Expected only OpenGL renderer reports; got {apis}")
    return bool(apis)


def x11(env, *args):
    return subprocess.run(args, env=env, capture_output=True, text=True, timeout=3).stdout


def mapped_window(env, pid):
    tree = x11(env, "xwininfo", "-root", "-tree")
    for xid in re.findall(r'(?m)^\s*(0x[0-9a-f]+) "AniBeaver":', tree):
        owner = x11(env, "xprop", "-id", xid, "_NET_WM_PID")
        if re.search(rf"=\s*{pid}\s*$", owner):
            if "Map State: IsViewable" in x11(env, "xwininfo", "-id", xid):
                return xid
    return None


def smoke(launcher, root):
    # No inherited renderer or JVM overrides, desktop profile, or account settings.
    env = {
        "PATH": os.defpath,
        "LANG": "C.UTF-8",
        "DISPLAY": os.environ["DISPLAY"],
        "XAUTHORITY": os.environ["XAUTHORITY"],
        "DBUS_SESSION_BUS_ADDRESS": "unix:path=/dev/null",
        # Mesa CPU OpenGL, not Skiko software rendering. Skiko rejects llvmpipe.
        "LIBGL_ALWAYS_SOFTWARE": "1",
        "GALLIUM_DRIVER": "softpipe",
        "JAVA_TOOL_OPTIONS": (
            f'"-Duser.home={root / "home"}" "-Djava.io.tmpdir={root / "tmp"}" '
            '-Dskiko.hardwareInfo.enabled=true "-XX:ErrorFile=./hs_err_pid%p.log"'
        ),
    }
    for variable, folder in (
        ("HOME", "home"), ("XDG_CONFIG_HOME", "config"), ("XDG_DATA_HOME", "data"),
        ("XDG_CACHE_HOME", "cache"), ("XDG_STATE_HOME", "state"),
        ("XDG_RUNTIME_DIR", "runtime"), ("TMPDIR", "tmp"),
    ):
        (root / folder).mkdir(mode=0o700)
        env[variable] = str(root / folder)

    # Keep X11 tooling lookup separate from the packaged process environment.
    x11_env = {**env, "PATH": os.environ.get("PATH", os.defpath)}
    log = root / "launcher.log"
    with log.open("wb") as output:
        app = subprocess.Popen([launcher], cwd=root, env=env, stdout=output, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 25
            ready_since = None
            while time.monotonic() < deadline:
                active = opengl_active(log, app)
                window = mapped_window(x11_env, app.pid)
                if window and active:
                    now = time.monotonic()
                    ready_since = ready_since or now
                    # The probe above can take time. Do not pass on a stale renderer report.
                    if now - ready_since >= 3 and opengl_active(log, app):
                        print(f"Skiko OpenGL stayed active in mapped window {window} (PID {app.pid})")
                        return
                else:
                    ready_since = None
                time.sleep(0.2)
            raise TimeoutError("No stable, mapped AniBeaver window using Skiko OpenGL")
        finally:
            if app.poll() is None:
                app.terminate()
                try:
                    app.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    app.kill()
                    app.wait(timeout=5)
            print(log.read_text(errors="replace"), end="", flush=True)


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="anibeaver-opengl-") as scratch:
        smoke(Path(sys.argv[1]).resolve(strict=True), Path(scratch))
