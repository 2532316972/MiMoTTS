# -*- coding: utf-8 -*-
"""把主题过渡的逐帧截图拼成一张展示图（仅诊断用，不参与构建）。

用法：python make_theme_showcase.py [帧目录] [输出png]
默认读 probe_anim_light2dark/，按顶栏亮度算每帧的「过渡进度」（起点 0% = 纯起始色，
终点 100% = 纯目标色），从所有帧里等距挑 6 张，拼成一行带中文标注的对比条，方向
（浅→深 / 深→浅）按首末帧亮度自动判断。
"""
import os
import sys

from PIL import Image, ImageDraw, ImageFont

SRC = sys.argv[1] if len(sys.argv) > 1 else "probe_anim_light2dark"
OUT = sys.argv[2] if len(sys.argv) > 2 else "theme_transition_frames.png"

FONT_PATH = os.environ.get("THEME_PROBE_FONT", "")
FONT = ImageFont.truetype(FONT_PATH, 26) if FONT_PATH else ImageFont.load_default()
FONT_S = ImageFont.truetype(FONT_PATH, 20) if FONT_PATH else ImageFont.load_default()

THUMB_W = 236
GAP = 14
PAD = 26
CAPTION_H = 64
LABEL_H = 78


def bar_luma(path):
    """顶栏右侧空白区的亮度（与 theme_flash_probe.py 的采样点一致）。"""
    im = Image.open(path).convert("RGB")
    w, h = im.size
    box = (int(w * 0.45), int(h * 0.055), int(w * 0.75), int(h * 0.085))
    crop = im.crop(box).resize((8, 8)).convert("L")
    d = list(crop.getdata())
    return sum(d) / len(d)


names = sorted(n for n in os.listdir(SRC) if n.startswith("f") and n.endswith(".png"))
if len(names) < 2:
    raise SystemExit("帧太少：%s" % SRC)

lumas = [bar_luma(os.path.join(SRC, n)) for n in names]
start_l, end_l = lumas[0], lumas[-1]
if abs(end_l - start_l) < 1e-6:
    raise SystemExit("首末帧亮度相同，看不出过渡：%s" % SRC)
dark_to_light = end_l > start_l
start_label = "深色" if dark_to_light else "浅色"
end_label = "浅色" if dark_to_light else "深色"


def progress(i):
    return (lumas[i] - start_l) / (end_l - start_l)


picks = []
for target in (0.0, 0.25, 0.5, 0.75, 1.0):
    # 取进度最接近目标的帧；已选过的跳过，保证 5 张不重复
    best = min((i for i in range(len(names)) if i not in picks),
               key=lambda i: abs(progress(i) - target))
    picks.append(best)
labels = []
for k, idx in enumerate(picks):
    pct = max(0, min(100, round(progress(idx) * 100)))
    if k == 0:
        labels.append("起点\n%s" % start_label)
    elif k == len(picks) - 1:
        labels.append("稳定后\n%s" % end_label)
    else:
        labels.append("%s\n约 %d%%" % (names[idx].replace(".png", ""), pct))

thumbs = []
for idx, label in zip(picks, labels):
    im = Image.open(os.path.join(SRC, names[idx])).convert("RGB")
    scale = THUMB_W / im.width
    thumbs.append((im.resize((THUMB_W, int(im.height * scale)), Image.LANCZOS), label))

h = max(t.height for t, _ in thumbs)
W = PAD * 2 + len(thumbs) * THUMB_W + (len(thumbs) - 1) * GAP
H = PAD + CAPTION_H + LABEL_H + h + PAD
canvas = Image.new("RGB", (W, H), (245, 245, 247))
draw = ImageDraw.Draw(canvas)
title = "主题切换过渡：%s → %s，整屏同步渐变（真机 10 倍慢放逐帧）" % (start_label, end_label)
draw.text((PAD, PAD), title, font=FONT, fill=(24, 24, 27))

x = PAD
y = PAD + CAPTION_H
for thumb, label in thumbs:
    canvas.paste(thumb, (x, y))
    draw.multiline_text((x + 8, y + h + 10), label, font=FONT_S, fill=(60, 60, 66), spacing=4)
    x += THUMB_W + GAP

canvas.save(OUT)
print(OUT, canvas.size, "picked:", [(names[i], round(progress(i) * 100)) for i in picks])
