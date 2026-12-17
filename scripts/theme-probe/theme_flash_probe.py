# -*- coding: utf-8 -*-
"""主题切换过渡探针（带分析）。

思路：把系统的「动画时长缩放」放大，让 320ms 的颜色过渡变慢到逐帧可观测（Compose 动画
时长受 animator_duration_scale 影响），再点击主题按钮连拍，逐帧打印顶栏平均色、整帧亮度
中位数、状态栏平均色，并把三者归一化成「进度」（0 = 全浅色，1 = 全深色）。

判据（当前设计是「整屏颜色一起渐变」）：
- 顶栏、页面、状态栏的进度应当**同帧同步**推进（差值 < 0.15），不能只有某一块在动；
- 进度应当单调推进到 1（或 0），不能先冲到 1 再回退（那是闪）。

用法：python theme_flash_probe.py <输出目录> [动画时长缩放，默认 10]
"""
import os, re, subprocess, sys, threading, time
from PIL import Image

ADB = os.environ.get("ADB", "adb")
CREATE_NO_WINDOW = 0x08000000 if os.name == "nt" else 0
PKG = "com.mimotts"
SCALE = sys.argv[2] if len(sys.argv) > 2 else "10"
OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)
# 清掉上次留下的帧：目录复用时不清理会让 f012 之类的旧帧混进这一次的分析
for name in os.listdir(OUT):
    if name.endswith(".png") or name.endswith(".xml"):
        os.remove(os.path.join(OUT, name))


def sh(*args):
    return subprocess.run([ADB, *args], capture_output=True, creationflags=CREATE_NO_WINDOW).stdout


def screencap():
    return subprocess.run([ADB, "exec-out", "screencap", "-p"], capture_output=True,
                          creationflags=0x08000000).stdout


def dump():
    for _ in range(3):
        sh("shell", "uiautomator", "dump", "/data/local/tmp/uiprobe.xml")
        out = sh("shell", "cat", "/data/local/tmp/uiprobe.xml")
        if out and b"<hierarchy" in out:
            return out.decode("utf-8", "replace")
        time.sleep(0.3)
    return ""


def bounds_of_prefix(xml, prefix):
    """按 content-desc 前缀找按钮中心（图标会随主题变成「切换到深色/浅色主题」两种文案）。"""
    for m in re.finditer(r"<node[^>]*>", xml):
        tag = m.group(0)
        mm = re.search(r'content-desc="([^"]*)"', tag)
        if mm and mm.group(1).startswith(prefix):
            bb = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
            if bb:
                x1, y1, x2, y2 = map(int, bb.groups())
                return (x1 + x2) // 2, (y1 + y2) // 2, mm.group(1)
    return None


def avg(im, box):
    r = im.crop(box).resize((8, 8))
    d = list(r.getdata())
    n = len(d)
    return tuple(round(sum(p[i] for p in d) / n) for i in range(3))


def report(path, w, h):
    im = Image.open(path).convert("RGB")
    # 顶栏右侧空白区（避开标题与图标）、状态栏
    bar = avg(im, (int(w * 0.45), int(h * 0.055), int(w * 0.75), int(h * 0.085)))
    st = avg(im, (int(w * 0.3), int(h * 0.01), int(w * 0.7), int(h * 0.025)))
    # 整帧亮度中位数：卡片、文字、背景全算进去，能反映「整屏是不是一起在变」
    gray = sorted(im.convert("L").resize((80, 176)).getdata())
    med = gray[len(gray) // 2]
    return bar, (med, med, med), st


sh("shell", "settings", "put", "global", "animator_duration_scale", SCALE)
sh("shell", "am", "force-stop", PKG)
time.sleep(0.8)
sh("shell", "am", "start", "-n", PKG + "/.MainActivity", "--ez", "extra_show_settings", "true")
time.sleep(3.0)

xml = dump()
# 图标描述随当前主题变化：浅色时是「切换到深色主题」，深色时是「切换到浅色主题」
pos = bounds_of_prefix(xml, "\u5207\u6362\u5230")
print("button:", pos, "scale:", SCALE, flush=True)
if not pos:
    open(os.path.join(OUT, "ui.xml"), "w", encoding="utf-8").write(xml)
    sh("shell", "settings", "put", "global", "animator_duration_scale", "1")
    raise SystemExit("no theme button")
cx, cy, btn_desc = pos

pre = screencap()
open(os.path.join(OUT, "pre.png"), "wb").write(pre)
w, h = Image.open(os.path.join(OUT, "pre.png")).size
bar, bg, st = report(os.path.join(OUT, "pre.png"), w, h)
print("pre       bar=%s bg=%s status=%s" % (bar, bg, st), flush=True)

stamps = []
samples = []   # (帧名, bar, bg, status)
samples.append(("pre", bar, bg, st))
t0 = time.time()


def tapper():
    sh("shell", "input", "tap", str(cx), str(cy))
    stamps.append(("tap", round(time.time() - t0, 3)))


threading.Thread(target=tapper, daemon=True).start()
i = 0
# 只拍动画期间那几秒：10 倍慢放下过渡约 3.2s，拍太久容易被用户切后台等外部事件污染
deadline = min(2.0 * float(SCALE), 6.0)
while time.time() - t0 < deadline:
    data = screencap()
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        p = os.path.join(OUT, "f%03d.png" % i)
        open(p, "wb").write(data)
        stamps.append((i, round(time.time() - t0, 3)))
        bar, bg, st = report(p, w, h)
        print("f%03d bar=%s bg=%s status=%s" % (i, bar, bg, st), flush=True)
        samples.append(("f%03d" % i, bar, bg, st))
        i += 1
sh("shell", "settings", "put", "global", "animator_duration_scale", "1")
print("frames:", i, "tap@", [s for s in stamps if s[0] == "tap"], flush=True)


def lum(c):
    return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]


print("\n--- 进度分析（0 = 全浅色，1 = 全深色，取每列亮度极值归一化）---", flush=True)
for name, idx in (("bar", 1), ("bg", 2), ("status", 3)):
    vals = [lum(s[idx]) for s in samples]
    lo, hi = min(vals), max(vals)
    if hi - lo < 1e-6:
        continue
    print("%-7s" % name, end="")
    for v in vals:
        print(" %5.2f" % ((v - lo) / (hi - lo)), end="")
    print(flush=True)
print("%-7s" % "frame", end="")
for s in samples:
    print(" %5s" % s[0].replace("f0", "").replace("pre", "P"), end="")
print(flush=True)
