#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""程序化生成 MiMoTTS 应用图标（不依赖外部 AI 图片 API）。"""

import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter

PROJECT_ROOT = Path(__file__).resolve().parent.parent
RES_ROOT = PROJECT_ROOT / "app" / "src" / "main" / "res"
OUTPUT_DIR = PROJECT_ROOT / "scripts" / "output"

CANVAS_SIZE = 1024
SAFE_ZONE = CANVAS_SIZE * 0.15  # Android 安全边距
CORNER_RADIUS = CANVAS_SIZE * 0.22

# 配色：极简白底 + 紫蓝渐变
BG_TOP = (250, 250, 253)       # 极淡蓝白
BG_BOTTOM = (243, 241, 255)    # 极淡紫白
ACCENT_START = (103, 80, 164)  # 紫色
ACCENT_END = (48, 120, 198)    # 蓝色
SHADOW_COLOR = (0, 0, 0, 38)

MIPMAP_SIZES = {
    "mipmap-mdpi": 48,
    "mipmap-hdpi": 72,
    "mipmap-xhdpi": 96,
    "mipmap-xxhdpi": 144,
    "mipmap-xxxhdpi": 192,
}


def interpolate_color(c1: tuple, c2: tuple, t: float) -> tuple:
    return tuple(int(c1[i] + (c2[i] - c1[i]) * t) for i in range(3))


def rounded_rectangle(
    draw: ImageDraw.Draw,
    xy: tuple,
    radius: float,
    fill=None,
    outline=None,
    width: int = 1,
):
    """绘制圆角矩形（兼容 Pillow 版本）。"""
    x1, y1, x2, y2 = xy
    r = int(radius)
    draw.rounded_rectangle(xy, radius=r, fill=fill, outline=outline, width=width)


def draw_gradient_background(img: Image.Image) -> None:
    """绘制垂直渐变背景。"""
    draw = ImageDraw.Draw(img)
    for y in range(CANVAS_SIZE):
        t = y / (CANVAS_SIZE - 1)
        color = interpolate_color(BG_TOP, BG_BOTTOM, t)
        draw.line([(0, y), (CANVAS_SIZE, y)], fill=color)


def draw_shadow(img: Image.Image) -> None:
    """在图标下方绘制柔和投影。"""
    shadow = Image.new("RGBA", (CANVAS_SIZE, CANVAS_SIZE), (0, 0, 0, 0))
    shadow_draw = ImageDraw.Draw(shadow)
    offset = CANVAS_SIZE * 0.03
    rounded_rectangle(
        shadow_draw,
        (
            SAFE_ZONE + offset,
            SAFE_ZONE + offset,
            CANVAS_SIZE - SAFE_ZONE + offset,
            CANVAS_SIZE - SAFE_ZONE + offset,
        ),
        CORNER_RADIUS,
        fill=SHADOW_COLOR,
    )
    shadow = shadow.filter(ImageFilter.GaussianBlur(radius=CANVAS_SIZE * 0.04))
    img.alpha_composite(shadow)


def draw_icon_shape(img: Image.Image) -> None:
    """绘制带渐变的主图标底板。"""
    shape = Image.new("RGBA", (CANVAS_SIZE, CANVAS_SIZE), (0, 0, 0, 0))
    shape_draw = ImageDraw.Draw(shape)

    # 先画一个比最终图标稍大的渐变层，再裁剪成圆角矩形
    mask = Image.new("L", (CANVAS_SIZE, CANVAS_SIZE), 0)
    mask_draw = ImageDraw.Draw(mask)
    rounded_rectangle(
        mask_draw,
        (SAFE_ZONE, SAFE_ZONE, CANVAS_SIZE - SAFE_ZONE, CANVAS_SIZE - SAFE_ZONE),
        CORNER_RADIUS,
        fill=255,
    )

    gradient = Image.new("RGBA", (CANVAS_SIZE, CANVAS_SIZE))
    grad_draw = ImageDraw.Draw(gradient)
    for y in range(CANVAS_SIZE):
        t = y / (CANVAS_SIZE - 1)
        # 从左上到右下的微妙渐变
        color = interpolate_color((255, 255, 255), (248, 246, 255), t)
        grad_draw.line([(0, y), (CANVAS_SIZE, y)], fill=color + (255,))

    shape.paste(gradient, (0, 0), mask)

    # 极细边框增加精致感
    shape_draw.rounded_rectangle(
        (SAFE_ZONE, SAFE_ZONE, CANVAS_SIZE - SAFE_ZONE, CANVAS_SIZE - SAFE_ZONE),
        radius=int(CORNER_RADIUS),
        outline=(230, 228, 240),
        width=int(CANVAS_SIZE * 0.003),
    )

    img.alpha_composite(shape)


def draw_sound_wave(img: Image.Image) -> None:
    """绘制中心声波/语音可视化图形。"""
    center_x = CANVAS_SIZE // 2
    center_y = CANVAS_SIZE // 2
    max_bar_h = CANVAS_SIZE * 0.28
    bar_width = CANVAS_SIZE * 0.055
    gap = CANVAS_SIZE * 0.025
    bar_count = 5

    # 各柱高度（中间高，两边低）
    heights = [0.45, 0.75, 1.0, 0.75, 0.45]
    total_width = bar_count * bar_width + (bar_count - 1) * gap
    start_x = center_x - total_width / 2 + bar_width / 2

    for i, h_ratio in enumerate(heights):
        x = start_x + i * (bar_width + gap)
        h = max_bar_h * h_ratio

        # 绘制带圆角的渐变柱
        final_bar = Image.new("RGBA", (int(bar_width), int(h)), (0, 0, 0, 0))
        final_draw = ImageDraw.Draw(final_bar)
        for yy in range(int(h)):
            t = yy / (int(h) - 1) if int(h) > 1 else 0
            color = interpolate_color(ACCENT_START, ACCENT_END, t)
            final_draw.line([(0, yy), (int(bar_width), yy)], fill=color + (255,))

        top_mask = Image.new("L", (int(bar_width), int(h)), 0)
        top_mask_draw = ImageDraw.Draw(top_mask)
        top_mask_draw.rounded_rectangle(
            (0, 0, int(bar_width), int(h)),
            radius=int(bar_width * 0.5),
            fill=255,
        )
        final_bar.putalpha(top_mask)

        paste_x = int(x - bar_width / 2)
        paste_y = int(center_y - h / 2)
        img.alpha_composite(final_bar, (paste_x, paste_y))


def generate_source() -> Image.Image:
    """生成 1024x1024 源图。"""
    img = Image.new("RGBA", (CANVAS_SIZE, CANVAS_SIZE), (255, 255, 255, 255))
    draw_gradient_background(img)
    draw_shadow(img)
    draw_icon_shape(img)
    draw_sound_wave(img)
    return img


def save_all_sizes(source: Image.Image) -> None:
    """输出各分辨率 mipmap 图标。"""
    OUTPUT_DIR.mkdir(parents=True, exist_ok=True)

    # 源图
    source_path = OUTPUT_DIR / "ic_launcher_source.png"
    source.save(source_path, "PNG")
    print(f"保存源图: {source_path}")

    # Play Store
    play_store = source.resize((512, 512), Image.Resampling.LANCZOS)
    play_store_path = OUTPUT_DIR / "ic_launcher_playstore.png"
    play_store.save(play_store_path, "PNG")
    print(f"保存 Play Store 图标: {play_store_path}")

    # 各 mipmap
    for folder, px in MIPMAP_SIZES.items():
        out_dir = RES_ROOT / folder
        out_dir.mkdir(parents=True, exist_ok=True)
        resized = source.resize((px, px), Image.Resampling.LANCZOS)
        out_path = out_dir / "ic_launcher.png"
        resized.save(out_path, "PNG")
        print(f"生成 {out_path}")


def main() -> int:
    try:
        source = generate_source()
        save_all_sizes(source)
        print("\n图标生成完成。")
        return 0
    except Exception as e:
        print(f"生成失败: {e}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
