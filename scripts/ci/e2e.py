#!/usr/bin/env python3
"""Uses the finished app on an emulator as a person would: sets up the Kobra X, opens a model, slices it and opens
Anycubic Cloud. It stops at Anycubic's login, so nothing is sent. Every step leaves a screenshot in e2e/.
"""
import pathlib, re, struct, subprocess, sys, time
import xml.etree.ElementTree as ET

PACKAGE = "app.orcinus.shadow.kobra"
OUT = pathlib.Path("e2e")
OUT.mkdir(exist_ok=True)
shots = 0


def adb(*args, check=True, binary=False):
    done = subprocess.run(["adb", *args], capture_output=True, timeout=120)
    if check and done.returncode:
        raise RuntimeError(f"adb {args}: {done.stderr.decode()[-400:]}")
    return done.stdout if binary else done.stdout.decode(errors="replace")


def shot(name):
    global shots
    shots += 1
    (OUT / f"{shots:02d}-{name}.png").write_bytes(adb("exec-out", "screencap", "-p", binary=True))
    print("screenshot", name, flush=True)


def nodes():
    for _ in range(5):
        adb("shell", "uiautomator", "dump", "/sdcard/ui.xml", check=False)
        text = adb("shell", "cat", "/sdcard/ui.xml", check=False)
        try:
            root = ET.fromstring(text[text.index("<?xml"):])
        except (ValueError, ET.ParseError):
            time.sleep(2)
            continue
        found = []
        for node in root.iter("node"):
            x0, y0, x1, y1 = map(int, re.findall(r"-?\d+", node.get("bounds")))
            found.append(dict(text=node.get("text") or "", desc=node.get("content-desc") or "", cls=node.get("class"),
                              enabled=node.get("enabled") == "true", x=(x0 + x1) // 2, y=(y0 + y1) // 2, box=(x0, y0, x1, y1)))
        return found
    return []


def find(pattern, cls=None):
    for node in nodes():
        if (cls is None or node["cls"].endswith(cls)) and (re.fullmatch(pattern, node["text"]) or re.fullmatch(pattern, node["desc"])):
            return node
    return None


def wait(pattern, seconds=60, cls=None):
    end = time.time() + seconds
    while time.time() < end:
        node = find(pattern, cls)
        if node:
            return node
        time.sleep(2)
    shot("missing")
    print("on screen:", sorted({n["text"] or n["desc"] for n in nodes()} - {""}), flush=True)
    sys.exit(f"{pattern!r} did not show")


def tap(pattern, seconds=60, cls=None):
    node = wait(pattern, seconds, cls)
    adb("shell", "input", "tap", str(node["x"]), str(node["y"]))
    print("tapped", pattern, flush=True)
    time.sleep(2)
    return node


def cube(path, size=15.0, height=3.0):
    v = [(x, y, z) for z in (0, height) for y in (0, size) for x in (0, size)]
    faces = [(0, 2, 1), (1, 2, 3), (4, 5, 6), (5, 7, 6), (0, 1, 4), (1, 5, 4), (2, 6, 3), (3, 6, 7), (0, 4, 2), (2, 4, 6), (1, 3, 5), (3, 7, 5)]
    data = b"\0" * 80 + struct.pack("<I", len(faces))
    for face in faces:
        data += struct.pack("<12fH", 0, 0, 0, *(c for i in face for c in v[i]), 0)
    pathlib.Path(path).write_bytes(data)


adb("shell", "settings", "put", "global", "hide_error_dialogs", "1")
adb("install", "-r", str(next(pathlib.Path("apk").glob("*.apk"))))
adb("shell", "pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS", check=False)
adb("shell", "am", "start", "-W", "-n", f"{PACKAGE}/app.orcinus.shadow.MainActivity")

wait("Printer Selection", 240)
tap("Anycubic")
tap(".*", cls="EditText")
adb("shell", "input", "text", "Kobra%sX")
time.sleep(3)
adb("shell", "input", "keyevent", "4")  # closes the keyboard
time.sleep(2)
shot("search")
for _ in range(8):
    card = next((n for n in nodes() if n["text"] == "Kobra X" and not n["cls"].endswith("EditText") and n["y"] < 2150), None)
    if card:
        break
    adb("shell", "input", "swipe", "540", "1700", "540", "1100", "400")
    time.sleep(1)
else:
    shot("missing")
    sys.exit("The Kobra X is not in the list")
adb("shell", "input", "tap", str(card["x"]), str(card["y"]))
time.sleep(2)
shot("printer")
for page in range(6):
    button = find("Finish") or find("Next") or find("Done")
    if not button or find("Printer Selection") and page:
        break
    adb("shell", "input", "tap", str(button["x"]), str(button["y"]))
    time.sleep(6)
    shot(f"wizard{page}")

cube("part.stl")
adb("push", "part.stl", "/sdcard/Download/part.stl")
adb("shell", "content", "call", "--uri", "content://media", "--method", "scan_volume", "--arg", "external_primary", check=False)
time.sleep(5)
row = adb("shell", "content query --uri content://media/external/file --projection _id --where \"_display_name='part.stl'\"")
media = re.search(r"_id=(\d+)", row)
print("media row:", row.strip(), flush=True)
adb("shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-t", "model/stl", "-d", f"content://media/external/file/{media[1]}",
    "--grant-read-uri-permission", "-n", f"{PACKAGE}/app.orcinus.shadow.MainActivity")
time.sleep(20)
shot("model")
log = open(OUT / "logcat.txt", "wb")
subprocess.Popen(["adb", "logcat", "-v", "time", "*:W", "OrcaSlicer:I", "ActivityManager:I"], stdout=log)
tap("Slice plate", 120)
# The emulator's software graphics may not survive the toolpaths, so the way there is kept as well.
for second in range(12):
    shot(f"slicing{second}")
    if find("Anycubic Cloud"):
        break
    time.sleep(3)
button = wait("Anycubic Cloud", 300)
shot("sliced")
for _ in range(30):
    button = find("Anycubic Cloud")
    if button and button["enabled"]:
        break
    time.sleep(5)
tap("Anycubic Cloud")
time.sleep(4)
shot("cloud")
wait("Sign in with the account of your Anycubic app.*", 120)
wait(".*", 90, cls="EditText")
time.sleep(3)
shot("login")
print("OK", flush=True)
