"""Drive the installed debug APK on a clean English Android emulator via adb."""

import re
import subprocess
import time
import xml.etree.ElementTree as ET
from contextlib import suppress
from pathlib import Path

from PIL import Image, ImageChops

APP = "com.aistudio.magicposer.kqmzxv"
OUT = Path("evidence")
OUT.mkdir(exist_ok=True)
BODY = "Body mesh shape presets"
MESH = "Switch to WASM mesh renderer view"


def adb(*args):
    return subprocess.check_output(["adb", *map(str, args)], timeout=120)


def shell(*args):
    return adb("shell", *args).decode().strip()


def notice(msg):
    print("::notice::" + str(msg).replace("\n", " ")[:3300], flush=True)


def dump():
    # During activity changes Android can briefly have no accessibility root.
    # Require a fresh dump rather than reusing a previous screen.
    xml = "/data/local/tmp/mesh.xml"
    for _ in range(5):
        report = shell(f"rm -f {xml} && uiautomator dump {xml} && cat {xml} || true")
        if "<?xml" in report:
            data = report[report.index("<?xml"):]
            break
        time.sleep(1)
    else:
        raise RuntimeError(f"No UI hierarchy available: {report}")
    (OUT / "last.xml").write_text(data)
    result = []
    for node in ET.fromstring(data).iter("node"):
        label = node.get("content-desc") or node.get("text") or node.get("class").split(".")[-1]
        rect = tuple(map(int, re.findall(r"-?\d+", node.get("bounds"))))
        if node.get("class") == "android.widget.SeekBar":
            label = "SeekBar " + node.get("content-desc", "")
        result.append((label.strip(), rect))
    return result


def find(label, timeout=16):
    deadline = time.monotonic() + timeout
    while True:
        nodes = dump()
        if any("isn't responding" in text and "Pixel Launcher" not in text for text, _ in nodes):
            raise RuntimeError("Device reported an ANR: " + summary(nodes))
        if time.monotonic() < deadline and any(text.startswith("Pixel Launcher isn't responding") for text, _ in nodes):
            # A slow first boot can leave a launcher dialog over the app.
            # Only dismiss the system launcher dialog, never an app ANR.
            for text, (x, y, right, bottom) in nodes:
                if text == "Wait":
                    shell("input", "tap", (x + right) // 2, (y + bottom) // 2)
                    break
            time.sleep(2)
            continue
        for text, (x, y, right, bottom) in nodes:
            if text.startswith(label) and right > x and bottom > y:
                return (x + right) // 2, (y + bottom) // 2
        if any("Retry Mesh View" in text for text, _ in nodes):
            raise RuntimeError("Renderer failed: " + summary(nodes))
        if time.monotonic() >= deadline:
            raise RuntimeError(f"Missing {label}. Found {summary(nodes)}")
        time.sleep(1)


def summary(nodes):
    return " ".join(f"{text}@{x},{y}" for text, (x, y, _, _) in nodes
                    if text not in ("View", "FrameLayout", "LinearLayout", "ViewGroup"))


def tap(label):
    shell("input", "tap", *find(label))
    time.sleep(1)


def capture(name):
    time.sleep(2)
    print("Capturing " + name, flush=True)
    file = OUT / (name + ".png")
    file.write_bytes(adb("exec-out", "screencap", "-p"))
    image = Image.open(file).convert("RGB")
    w, h = image.size
    # Exclude the toolbars and the left panel, including the moving thumb.
    viewport = image.crop((w * 0.30, h * 0.16, w * 0.70, h * 0.86))
    if name != "failure" and sum(n > 0 for n in viewport.convert("L").histogram()) < 12:
        raise AssertionError(f"Blank viewport in {name}")
    return viewport


def changed(a, b):
    histogram = ImageChops.difference(a, b).convert("L").histogram()
    return sum(histogram[12:])


def slide(label, regional=False):
    nodes = dump()
    # The panel may also display this label in its undo history above the controls.
    y = next(((top + bottom) // 2 for text, (_, top, _, bottom) in reversed(nodes)
              if text == label), None)
    if y is None:
        raise RuntimeError(f"No label {label}. Found {summary(nodes)}")
    for text, (left, top, right, bottom) in nodes:
        if not text.startswith("SeekBar"):
            continue
        if regional and text != "SeekBar " + label:
            continue
        if not regional and not top <= y <= bottom:
            continue
        mid = (top + bottom) // 2
        shell("input", "swipe", (left + right) // 2, mid, left + 12 if regional else right - 12, mid, 550)
        time.sleep(1)
        return left - 15, mid
    raise RuntimeError(f"No slider for {label}. Found {summary(nodes)}")


def verify_change(label, before, name):
    # UI state may update before software GL has presented the next frame.
    deadline = time.monotonic() + 30
    while True:
        after = capture(name)
        count = changed(before, after)
        if count > 40 or time.monotonic() >= deadline:
            break
    if count > before.width * before.height * 0.4:
        raise AssertionError("Unexpected scene or dialog change during " + label)
    notice(f"{label} changed {count} viewport pixels")
    if count <= 40:
        raise AssertionError(f"Mesh did not respond to {label}")


def test():
    print(shell("dumpsys", "webviewupdate").splitlines()[:5])
    shell("am", "start", "-W", "-n", APP + "/com.example.MainActivity")
    find(BODY, 40)
    capture("native")
    tap(MESH)
    print("Opened Mesh View")
    time.sleep(25)
    tap(BODY)
    print("Opened Body")
    find("SeekBar Chest", 65)
    labels = [text for text, _ in dump()]
    assert not any("Lock target" in text or "Lock selected" in text for text in labels)
    baseline = capture("mesh-regional-before")
    slide("Chest", regional=True)
    verify_change("Mesh View percentage chest", baseline, "mesh-regional-after")

    tap("Sculpt")
    find("Muscle")
    # "Chest" remains visible in undo history. Count the actual controls.
    controls = [text for text, _ in dump()]
    assert "Body Part Morphs" not in controls and "SeekBar Chest" not in controls
    assert sum(text.startswith("SeekBar") for text in controls) == 3, summary(dump())
    notice("Body follows the selection without a second lock or duplicate chest control")
    before = capture("mesh-before")
    slide("Muscle")
    verify_change("Mesh View muscle", before, "mesh-muscle")
    tap("Close menu")
    tap(MESH)
    time.sleep(4)
    tap(BODY)
    find("SeekBar Shoulders")
    baseline = capture("native-before")
    slide("Shoulders", regional=True)
    verify_change("Native shoulders", baseline, "native-shoulders")


if __name__ == "__main__":
    try:
        test()
    except Exception as exc:
        notice(exc)
        if not isinstance(exc, subprocess.TimeoutExpired):
            with suppress(Exception):
                capture("failure")
        raise
    finally:
        # Keep the original assertion if the emulator also stops responding.
        with suppress(subprocess.SubprocessError):
            log = subprocess.check_output(["adb", "logcat", "-d", "-t", "4000"], timeout=15)
            (OUT / "logcat.txt").write_bytes(log)
            crash = rb"FATAL EXCEPTION[^\n]*\n[^\n]*" + re.escape(APP.encode())
            if f"ANR in {APP}".encode() in log or re.search(crash, log):
                raise RuntimeError("Android reported an app crash or ANR")
