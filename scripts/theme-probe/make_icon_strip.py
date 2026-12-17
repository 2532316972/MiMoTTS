# -*- coding: utf-8 -*-
"""放大截取顶栏右上角主题按钮，拼成一行看图标切换过程（仅诊断用）。"""
import os
import sys

from PIL import Image, ImageDraw, ImageFont

SRC = sys.argv[1] if len(sys.argv) > 1 else "probe_anim_light2dark"
OUT = sys.argv[2] if len(sys.argv) > 2 else "theme_icon_frames.png"

# 按钮中心约 (1166, 252)，截 120x120 再放大 3 倍
BOX = (1106, 192, 1226, 312)
SCALE = 3
FONT_PATH = os.environ.get("THEME_PROBE_FONT", "")
FONT = ImageFont.truetype(FONT_PATH, 22) if FONT_PATH else ImageFont.load_default()

names = [n for n in sorted(os.listdir(SRC)) if n.startswith("f") and n.endswith(".png")]
crops = []
for name in names:
    im = Image.open(os.path.join(SRC, name)).convert("RGB").crop(BOX)
    crops.append((name.replace(".png", ""), im.resize((im.width * SCALE, im.height * SCALE), Image.LANCZOS)))

W = 18 + len(crops) * (crops[0][1].width + 12)
H = 18 + 34 + crops[0][1].height + 18
canvas = Image.new("RGB", (W, H), (250, 250, 252))
draw = ImageDraw.Draw(canvas)
x = 18
for label, crop in crops:
    canvas.paste(crop, (x, 18 + 34))
    draw.text((x + 6, 22), label, font=FONT, fill=(30, 30, 34))
    x += crop.width + 12
canvas.save(OUT)
print(OUT, canvas.size)
