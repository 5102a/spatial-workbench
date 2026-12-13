"""Generate four 2048x1024 equirectangular 360-degree panoramic environment maps.

Outputs lightweight JPEG textures into apps/agent-workbench/app/src/main/assets/environments/
for PICO Spatial SDK SkySphere + StageEnvironmentLightingComponent (IBL).
"""

from __future__ import annotations

import math
import os
from pathlib import Path
import random

from PIL import Image, ImageDraw, ImageFilter


WIDTH = 2048
HEIGHT = 1024


def clamp(v: float, lo: float = 0.0, hi: float = 255.0) -> int:
    return int(max(lo, min(hi, v)))


def lerp_rgb(c1: tuple[int, int, int], c2: tuple[int, int, int], t: float) -> tuple[int, int, int]:
    t = max(0.0, min(1.0, t))
    return (
        clamp(c1[0] + (c2[0] - c1[0]) * t),
        clamp(c1[1] + (c2[1] - c1[1]) * t),
        clamp(c1[2] + (c2[2] - c1[2]) * t),
    )


def vertical_gradient(stops: list[tuple[float, tuple[int, int, int]]]) -> Image.Image:
    img = Image.new("RGB", (WIDTH, HEIGHT))
    px = img.load()
    for y in range(HEIGHT):
        v = y / float(HEIGHT - 1)
        color = stops[-1][1]
        for i in range(len(stops) - 1):
            p0, c0 = stops[i]
            p1, c1 = stops[i + 1]
            if p0 <= v <= p1:
                t = (v - p0) / max(1e-6, (p1 - p0))
                color = lerp_rgb(c0, c1, t)
                break
        for x in range(WIDTH):
            px[x, y] = color
    return img


def draw_stars(draw: ImageDraw.ImageDraw, seed: int, count: int, max_y_frac: float = 0.48) -> None:
    rng = random.Random(seed)
    for _ in range(count):
        x = rng.randint(0, WIDTH - 1)
        y = rng.randint(12, int(HEIGHT * max_y_frac))
        b = rng.randint(155, 255)
        r = 1 if rng.random() < 0.8 else 2
        tint = (clamp(b * 0.9), clamp(b * 0.96), b)
        draw.ellipse([x - r, y - r, x + r, y + r], fill=tint)


def draw_seamless_ridge(
    draw: ImageDraw.ImageDraw,
    base_y: int,
    amp: float,
    color: tuple[int, int, int],
    phase: float,
    freq1: int,
    freq2: int,
) -> None:
    pts: list[tuple[int, int]] = [(0, HEIGHT)]
    for x in range(0, WIDTH + 4, 4):
        ang = (x / float(WIDTH)) * 2.0 * math.pi
        h = (
            math.sin(ang * freq1 + phase) * amp
            + math.cos(ang * freq2 - phase * 0.7) * (amp * 0.45)
            + math.sin(ang * (freq1 + freq2) + phase * 1.4) * (amp * 0.22)
        )
        pts.append((x, int(base_y - abs(h))))
    pts.append((WIDTH, HEIGHT))
    draw.polygon(pts, fill=color)


def build_aurora_alpine() -> Image.Image:
    img = vertical_gradient([
        (0.00, (5, 11, 28)),
        (0.28, (10, 26, 56)),
        (0.47, (22, 62, 92)),
        (0.51, (38, 92, 118)),
        (0.56, (16, 36, 58)),
        (0.76, (9, 20, 36)),
        (1.00, (5, 10, 20)),
    ])
    draw = ImageDraw.Draw(img, "RGBA")
    draw_stars(draw, seed=101, count=460, max_y_frac=0.45)

    # Flowing 360-degree emerald and violet aurora curtains
    ribbon = Image.new("RGBA", (WIDTH, HEIGHT), (0, 0, 0, 0))
    rdraw = ImageDraw.Draw(ribbon, "RGBA")
    for band, col, y_center, amp, freq in (
        (0, (36, 232, 168, 96), int(HEIGHT * 0.27), 56, 3),
        (1, (82, 180, 255, 78), int(HEIGHT * 0.23), 42, 4),
        (2, (168, 92, 246, 66), int(HEIGHT * 0.19), 34, 2),
    ):
        for x in range(0, WIDTH, 6):
            ang = (x / float(WIDTH)) * 2.0 * math.pi
            yc = y_center + int(math.sin(ang * freq + band) * amp + math.cos(ang * (freq + 1)) * 18)
            h = 72 + int(24 * math.sin(ang * 2 + band))
            rdraw.line([(x, yc - h), (x, yc + h // 2)], fill=col, width=7)
    ribbon = ribbon.filter(ImageFilter.GaussianBlur(radius=14))
    img = Image.alpha_composite(img.convert("RGBA"), ribbon).convert("RGB")

    draw = ImageDraw.Draw(img)
    draw_seamless_ridge(draw, int(HEIGHT * 0.56), 92, (14, 30, 52), 0.3, 3, 7)
    draw_seamless_ridge(draw, int(HEIGHT * 0.59), 68, (22, 44, 70), 1.9, 5, 11)
    draw_seamless_ridge(draw, int(HEIGHT * 0.63), 38, (10, 20, 34), 3.1, 4, 9)
    # Subtle icy horizon reflection band
    draw.rectangle([0, int(HEIGHT * 0.63), WIDTH, int(HEIGHT * 0.64)], fill=(30, 74, 96))
    return img


def build_cyber_metropolis() -> Image.Image:
    img = vertical_gradient([
        (0.00, (6, 6, 20)),
        (0.32, (16, 12, 44)),
        (0.47, (38, 20, 76)),
        (0.51, (18, 108, 148)),
        (0.55, (14, 16, 40)),
        (0.75, (8, 10, 26)),
        (1.00, (4, 5, 14)),
    ])
    draw = ImageDraw.Draw(img)
    draw_stars(draw, seed=202, count=280, max_y_frac=0.40)

    # 360-degree futuristic city skyline
    rng = random.Random(2026)
    horizon_y = int(HEIGHT * 0.54)
    x = 0
    while x < WIDTH:
        bw = rng.randint(28, 72)
        bh = rng.randint(55, 210)
        top = horizon_y - bh
        body_col = (14 + rng.randint(0, 12), 16 + rng.randint(0, 16), 38 + rng.randint(0, 22))
        draw.rectangle([x, top, min(WIDTH, x + bw - 3), horizon_y + 18], fill=body_col)
        accent = (34, 211, 238) if rng.random() < 0.6 else (236, 72, 153)
        draw.line([(x, top), (min(WIDTH, x + bw - 3), top)], fill=accent, width=2)
        # Lit window rows
        for wy in range(top + 10, horizon_y - 6, 14):
            for wx in range(x + 6, min(WIDTH - 4, x + bw - 8), 10):
                if rng.random() < 0.52:
                    wcol = accent if rng.random() < 0.25 else (165, 243, 252)
                    draw.rectangle([wx, wy, wx + 4, wy + 6], fill=wcol)
        x += bw

    # Perspective neon deck grid on lower hemisphere
    for gy in range(horizon_y + 22, HEIGHT, 28):
        fade = 1.0 - (gy - horizon_y) / float(HEIGHT - horizon_y)
        col = lerp_rgb((12, 22, 44), (34, 211, 238), fade * 0.55)
        draw.line([(0, gy), (WIDTH, gy)], fill=col, width=1)
    for gx in range(0, WIDTH, 64):
        draw.line([(gx, horizon_y + 18), (gx, HEIGHT)], fill=(20, 46, 76), width=1)
    return img


def build_sunset_atelier() -> Image.Image:
    img = vertical_gradient([
        (0.00, (24, 34, 68)),
        (0.24, (68, 66, 108)),
        (0.41, (168, 96, 88)),
        (0.49, (238, 158, 94)),
        (0.53, (176, 108, 72)),
        (0.62, (64, 44, 36)),
        (0.80, (36, 25, 20)),
        (1.00, (22, 15, 12)),
    ])
    # Warm sun glow on front horizon
    glow = Image.new("RGBA", (WIDTH, HEIGHT), (0, 0, 0, 0))
    gdraw = ImageDraw.Draw(glow, "RGBA")
    sx, sy = WIDTH // 2, int(HEIGHT * 0.47)
    for rad, alpha in ((180, 42), (110, 74), (56, 130)):
        gdraw.ellipse([sx - rad, sy - rad, sx + rad, sy + rad], fill=(255, 214, 146, alpha))
    # Soft clouds wrapping 360 degrees
    rng = random.Random(303)
    for _ in range(38):
        cx = rng.randint(0, WIDTH)
        cy = rng.randint(int(HEIGHT * 0.22), int(HEIGHT * 0.46))
        cw = rng.randint(90, 240)
        ch = rng.randint(14, 34)
        gdraw.ellipse([cx - cw, cy - ch, cx + cw, cy + ch], fill=(255, 196, 148, 52))
    glow = glow.filter(ImageFilter.GaussianBlur(radius=16))
    img = Image.alpha_composite(img.convert("RGBA"), glow).convert("RGB")

    draw = ImageDraw.Draw(img)
    draw_seamless_ridge(draw, int(HEIGHT * 0.56), 74, (86, 54, 48), 0.8, 3, 6)
    draw_seamless_ridge(draw, int(HEIGHT * 0.60), 48, (54, 34, 28), 2.4, 5, 8)
    return img


def build_deep_nebula_cinema() -> Image.Image:
    img = vertical_gradient([
        (0.00, (3, 5, 12)),
        (0.35, (6, 10, 22)),
        (0.50, (10, 16, 32)),
        (0.65, (6, 9, 18)),
        (1.00, (3, 4, 8)),
    ])
    nebula = Image.new("RGBA", (WIDTH, HEIGHT), (0, 0, 0, 0))
    ndraw = ImageDraw.Draw(nebula, "RGBA")
    for cx, cy, rw, rh, col in (
        (int(WIDTH * 0.25), int(HEIGHT * 0.30), 320, 110, (56, 189, 248, 34)),
        (int(WIDTH * 0.52), int(HEIGHT * 0.26), 380, 130, (99, 102, 241, 36)),
        (int(WIDTH * 0.78), int(HEIGHT * 0.34), 300, 100, (16, 185, 129, 28)),
    ):
        ndraw.ellipse([cx - rw, cy - rh, cx + rw, cy + rh], fill=col)
    nebula = nebula.filter(ImageFilter.GaussianBlur(radius=28))
    img = Image.alpha_composite(img.convert("RGBA"), nebula).convert("RGB")
    draw = ImageDraw.Draw(img)
    draw_stars(draw, seed=404, count=520, max_y_frac=0.62)
    # Subtle dark cinema floor ring
    draw.rectangle([0, int(HEIGHT * 0.55), WIDTH, int(HEIGHT * 0.555)], fill=(22, 34, 58))
    return img


def generate_all(output_dir: Path) -> list[Path]:
    output_dir.mkdir(parents=True, exist_ok=True)
    builders = {
        "aurora_alpine.jpg": build_aurora_alpine,
        "cyber_metropolis.jpg": build_cyber_metropolis,
        "sunset_atelier.jpg": build_sunset_atelier,
        "deep_nebula_cinema.jpg": build_deep_nebula_cinema,
    }
    written: list[Path] = []
    for filename, fn in builders.items():
        target = output_dir / filename
        fn().save(target, format="JPEG", quality=86, optimize=True)
        written.append(target)
    return written


def main() -> int:
    repo_root = Path(__file__).resolve().parent.parent
    out = repo_root / "apps" / "agent-workbench" / "app" / "src" / "main" / "assets" / "environments"
    paths = generate_all(out)
    for p in paths:
        print(f"Generated {p.name} ({os.path.getsize(p)} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
