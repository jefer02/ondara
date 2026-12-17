#!/usr/bin/env python3
"""Regenera las vistas previas PNG de la identidad de Ondara a partir de los SVG de `branding/`.

No forma parte del build de la app. Requiere `rsvg-convert` (librsvg) en el PATH y Pillow
(`python3 -m pip install pillow`). Uso:

    python3 branding/scripts/render_previews.py concepts   # hojas de crítica de branding/concepts/*.svg
    python3 branding/scripts/render_previews.py final      # hoja de contacto del ícono final + social-preview

Las salidas van a `branding/preview/`.
"""
from __future__ import annotations

import subprocess
import sys
import tempfile
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
PREVIEW = ROOT / "preview"
SIZES = [512, 192, 96, 48, 24]
LIGHT_BG = (243, 248, 248, 255)
DARK_BG = (0, 0, 0, 255)


def render(svg: Path, size: int, width: int | None = None) -> Image.Image:
    """Rasteriza un SVG con rsvg-convert (sin dependencias de Python para SVG)."""
    with tempfile.NamedTemporaryFile(suffix=".png") as out:
        args = ["rsvg-convert", "-w", str(width or size), "-h", str(size), "-a", str(svg), "-o", out.name]
        subprocess.run(args, check=True)
        return Image.open(out.name).convert("RGBA").copy()


def tint(img: Image.Image, color: tuple) -> Image.Image:
    """Recolorea una marca de un solo color conservando su alfa (variante invertida para fondos oscuros)."""
    solid = Image.new("RGBA", img.size, color)
    solid.putalpha(img.getchannel("A"))
    return solid


def mask(kind: str, size: int) -> Image.Image:
    """Máscaras de lanzador: círculo, cuadrado redondeado (squircle aproximado) y gota."""
    m = Image.new("L", (size * 4, size * 4), 0)
    d = ImageDraw.Draw(m)
    s = size * 4
    if kind == "circulo":
        d.ellipse((0, 0, s - 1, s - 1), fill=255)
    elif kind == "redondeado":
        d.rounded_rectangle((0, 0, s - 1, s - 1), radius=int(s * 0.22), fill=255)
    else:  # gota: tres esquinas redondas y la inferior derecha casi recta
        d.rounded_rectangle((0, 0, s - 1, s - 1), radius=s // 2, fill=255)
        d.rectangle((s // 2, s // 2, s - 1, s - 1), fill=255)
        d.pieslice((s // 2 - s // 8, s // 2 - s // 8, s - 1, s - 1), 0, 90, fill=255)
    return m.resize((size, size), Image.LANCZOS)


def adaptive(foreground: Path, background: Path | tuple, size: int, kind: str, ink: tuple | None = None) -> Image.Image:
    """Compone un ícono adaptativo: lienzo de 108 dp visto a través de una máscara de 72 dp (recorte 1/6)."""
    full = int(size * 108 / 72)
    if isinstance(background, tuple):
        base = Image.new("RGBA", (full, full), background)
    else:
        base = render(background, full)
    front = render(foreground, full)
    base.alpha_composite(tint(front, ink) if ink else front)
    crop = (full - size) // 2
    icon = base.crop((crop, crop, crop + size, crop + size))
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(icon, (0, 0), mask(kind, size))
    return out


def label(draw: ImageDraw.ImageDraw, xy, text: str, fill) -> None:
    try:
        font = ImageFont.truetype("DejaVuSans.ttf", 14)
    except OSError:
        font = ImageFont.load_default()
    draw.text(xy, text, fill=fill, font=font)


def sheet_for_mark(svg: Path, out: Path) -> None:
    """Tamaños sobre claro (petróleo) y oscuro (plata) + tres máscaras + 24 px ampliado ×4 (legibilidad)."""
    petrol, silver = (6, 34, 42, 255), (232, 232, 236, 255)
    width = sum(SIZES) + 40 * len(SIZES) + 40
    row_h = 30 + 512 + 50 + 192 + 30
    img = Image.new("RGBA", (max(width, 4 * 232 + 60), 2 * row_h), (255, 255, 255, 255))
    draw = ImageDraw.Draw(img)
    for row, (bg, ink, icon_bg, icon_ink) in enumerate([(LIGHT_BG, petrol, petrol, silver), (DARK_BG, silver, silver, petrol)]):
        y0 = row * row_h
        draw.rectangle((0, y0, img.width, y0 + row_h), fill=bg)
        text = (0, 0, 0) if bg == LIGHT_BG else (255, 255, 255)
        x = 20
        for size in SIZES:
            img.alpha_composite(tint(render(svg, size), ink), (x, y0 + 30))
            label(draw, (x, y0 + 8), f"{size}px", text)
            x += size + 40
        x0, ym = 20, y0 + 30 + 512 + 50
        for kind in ["circulo", "redondeado", "gota"]:
            img.alpha_composite(adaptive(svg, icon_bg, 192, kind, icon_ink), (x0, ym))
            label(draw, (x0, ym - 22), f"ícono · {kind}", text)
            x0 += 232
        small = adaptive(svg, icon_bg, 24, "circulo", icon_ink).resize((96, 96), Image.NEAREST)
        img.alpha_composite(small, (x0, ym))
        label(draw, (x0, ym - 22), "24px ×4", text)
    img.convert("RGB").save(out)


def concepts() -> None:
    PREVIEW.mkdir(parents=True, exist_ok=True)
    out_dir = PREVIEW / "concepts"
    out_dir.mkdir(exist_ok=True)
    for svg in sorted((ROOT / "concepts").glob(sys.argv[2] if len(sys.argv) > 2 else "*.svg")):
        if svg.stem.endswith("-mono"):
            continue
        sheet_for_mark(svg, out_dir / f"{svg.stem}.png")
        print("hoja:", out_dir / f"{svg.stem}.png")


def final() -> None:
    PREVIEW.mkdir(parents=True, exist_ok=True)
    fg = ROOT / "ondara-icon-foreground.svg"
    bg = ROOT / "ondara-icon-background.svg"
    mono = ROOT / "ondara-icon-monochrome.svg"
    debug_bg = ROOT / "ondara-icon-background-debug.svg"
    rows = [
        ("Color · claro", fg, bg, LIGHT_BG),
        ("Color · oscuro", fg, bg, DARK_BG),
        ("Monocromo (Android 13+)", mono, (214, 232, 234, 255), LIGHT_BG),
        ("Monocromo oscuro", mono, (32, 52, 56, 255), DARK_BG),
        ("Ondara Pruebas (debug)", ROOT / "ondara-icon-foreground-debug.svg", debug_bg, DARK_BG),
    ]
    kinds = ["circulo", "redondeado", "gota"]
    sizes = [192, 96, 48, 24]
    width = 300 + len(kinds) * (sum(sizes) + 24 * len(sizes)) + 40
    img = Image.new("RGBA", (width, 60 + len(rows) * 240), (255, 255, 255, 255))
    draw = ImageDraw.Draw(img)
    for r, (name, front, back, page) in enumerate(rows):
        y = 40 + r * 240
        draw.rectangle((0, y - 20, width, y + 220), fill=page)
        ink = (0, 0, 0) if page == LIGHT_BG else (255, 255, 255)
        label(draw, (20, y + 90), name, ink)
        x = 300
        for kind in kinds:
            for size in sizes:
                img.alpha_composite(adaptive(front, back, size, kind), (x, y + (192 - size) // 2))
                x += size + 24
    img.convert("RGB").save(PREVIEW / "icono-hoja-de-contacto.png")
    print("hoja:", PREVIEW / "icono-hoja-de-contacto.png")
    social = ROOT / "social-preview.svg"
    if social.exists():
        render(social, 640, 1280).convert("RGB").save(ROOT / "social-preview.png")
        print("social:", ROOT / "social-preview.png")
    for name in ["ondara-logo-horizontal", "ondara-logo-stacked", "ondara-mark"]:
        svg = ROOT / f"{name}.svg"
        if svg.exists():
            render(svg, 256, None).save(PREVIEW / f"{name}.png")


if __name__ == "__main__":
    {"concepts": concepts, "final": final}[sys.argv[1] if len(sys.argv) > 1 else "final"]()
