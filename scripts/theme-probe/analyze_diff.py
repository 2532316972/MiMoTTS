# -*- coding: utf-8 -*-
"""对比连拍帧与「稳定后的最后一帧」，按横向条带统计差异像素占比。

用来定位主题切换时到底是屏幕哪一块在慢半拍：修复正确时，点击后的第一帧就应与最终帧
基本一致（只允许 ripple 之类的小面积差异）。

用法：python analyze_diff.py <帧目录> [最后一帧序号，默认取最大序号]
"""
import os, sys
from PIL import Image, ImageChops

BANDS = 20


def load(d, idx):
    return Image.open(os.path.join(d, "f%03d.png" % idx)).convert("RGB")


def main():
    d = sys.argv[1]
    frames = sorted(int(f[1:4]) for f in os.listdir(d) if f.startswith("f") and f.endswith(".png"))
    last = int(sys.argv[2]) if len(sys.argv) > 2 else frames[-1]
    ref = load(d, last)
    w, h = ref.size
    band_h = h // BANDS
    print("ref f%03d  size %dx%d" % (last, w, h))
    for idx in frames:
        if idx >= last:
            continue
        im = load(d, idx)
        diff = ImageChops.difference(im, ref).convert("L").point(lambda v: 255 if v > 10 else 0)
        px = diff.load()
        rows = []
        total = 0
        for b in range(BANDS):
            y0, y1 = b * band_h, min(h, (b + 1) * band_h)
            c = 0
            for y in range(y0, y1, 4):
                for x in range(0, w, 4):
                    if px[x, y]:
                        c += 1
            c *= 16  # 采样还原成约数
            rows.append((b, c))
            total += c
        hot = ["%d:%d%%" % (b, round(100 * c / (w * band_h))) for b, c in rows if c > w * band_h * 0.01]
        print("f%03d diff=%d%%  hot bands(y=%d..%d): %s" % (
            idx, round(100 * total / (w * h)), 0, h, ", ".join(hot) or "-"))


main()
