#!/usr/bin/env python3
"""Genera los activos de marca de Ondara a partir de la geometría de la marca «Espira» (ver `branding/BRAND.md`).

Fuente de verdad: las constantes `MARK_D` y `CENTER_D` de este archivo (copiadas de
`branding/concepts/r3-espira-final.svg` y `r3-espira-centerline.svg`, ronda 3). El script escribe:

- `branding/*.svg`: marca, logotipos (texto en contornos de Space Grotesk, OFL) y capas del ícono.
- `branding/social-preview.svg` (se rasteriza con `render_previews.py final`).
- Los vectores de Android (`app/src/.../res`, `playback/src/main/res`).

No forma parte del build de la app. Requiere fontTools (`python3 -m pip install fonttools`). Uso:

    python3 branding/scripts/build_brand.py
"""
from __future__ import annotations

import re
from pathlib import Path

from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer

REPO = Path(__file__).resolve().parents[2]
BRAND = REPO / "branding"
FONT = REPO / "core/designsystem/src/main/res/font/space_grotesk.ttf"

# Marca «Espira» en el lienzo de 108 u: envolvente de 48 u centrada en (54, 54).
MARK_D = (
    "M37.24 70.98 A22.75 22.75 0 1 1 77.28 50.96 A15.5 15.5 0 0 1 47.52 59.64 A5.25 5.25 0 0 1 57.6 56.7 "
    "A5 5 0 0 0 67.2 53.9 A12.25 12.25 0 1 0 45.64 64.68 A5.25 5.25 0 0 1 37.24 70.98 Z"
)
# Línea central de la banda (trazo de 10,5 u con remates redondos): coincide con MARK_D. Sirve para animar el trazado.
CENTER_D = "M41.44 67.83 A17.5 17.5 0 1 1 72.24 52.43 A10.25 10.25 0 0 1 52.56 58.17"
BAND = 10.5
CREST = 0.655505  # fracción del recorrido donde termina la subida (punto T)

PETROL = "#06222A"  # color de marca (texto del tema Ondara claro)
PETROL_DEEP = "#041A20"  # fondo del ícono: un paso más profundo para que la plata respire
SILVER = "#E8E8EC"  # acento del tema Ondara oscuro
MIST = "#F3F8F8"  # fondo del tema Ondara claro
INK = "#000000"
AMBER = "#FFD48C"  # variante de pruebas (color de aviso del tema Ondara oscuro)

WORD = "Ondara"
WEIGHT = 600
TRACKING = -0.02  # em


# ---------------------------------------------------------------------------------------------------------------
# Geometría
# ---------------------------------------------------------------------------------------------------------------

NUM = re.compile(r"-?\d+(?:\.\d+)?")


def transform_arc_path(d: str, scale: float, dx: float, dy: float) -> str:
    """Escala y traslada un path de comandos M/A/L/Z absolutos (los radios de los arcos solo se escalan)."""
    out = []
    for command, args in re.findall(r"([MALZ])([^MALZ]*)", d):
        values = [float(v) for v in NUM.findall(args)]
        if command in "ML":
            x, y = values
            out.append(f"{command}{fmt(x * scale + dx)} {fmt(y * scale + dy)}")
        elif command == "A":
            rx, ry, rot, large, sweep, x, y = values
            out.append(
                f"A{fmt(rx * scale)} {fmt(ry * scale)} {fmt(rot)} {int(large)} {int(sweep)} "
                f"{fmt(x * scale + dx)} {fmt(y * scale + dy)}"
            )
        else:
            out.append("Z")
    return " ".join(out)


def fmt(v: float) -> str:
    text = f"{v:.3f}".rstrip("0").rstrip(".")
    return "0" if text == "-0" else text


def mark_at(scale: float, cx: float, cy: float) -> str:
    """Marca escalada para que su centro (54, 54) caiga en (cx, cy)."""
    return transform_arc_path(MARK_D, scale, cx - 54 * scale, cy - 54 * scale)


# ---------------------------------------------------------------------------------------------------------------
# Texto en contornos
# ---------------------------------------------------------------------------------------------------------------

_font = None


def font() -> TTFont:
    global _font
    if _font is None:
        _font = instancer.instantiateVariableFont(TTFont(FONT), {"wght": WEIGHT})
    return _font


def text_path(text: str, size: float, x: float, baseline: float, tracking: float = TRACKING) -> tuple[str, float]:
    """Devuelve (path SVG, ancho) del texto en Space Grotesk con el kerning básico del cmap (sin GPOS)."""
    f = font()
    upm = f["head"].unitsPerEm
    scale = size / upm
    glyphs = f.getGlyphSet()
    cmap = f.getBestCmap()
    hmtx = f["hmtx"]
    parts = []
    cursor = x
    for ch in text:
        name = cmap[ord(ch)]
        pen = SVGPathPen(glyphs)
        glyphs[name].draw(TransformPen(pen, (scale, 0, 0, -scale, cursor, baseline)))
        parts.append(pen.getCommands())
        cursor += hmtx[name][0] * scale + tracking * size
    width = cursor - x - tracking * size
    return " ".join(parts), width


def cap_height(size: float) -> float:
    f = font()
    os2 = f["OS/2"]
    return os2.sCapHeight * size / f["head"].unitsPerEm


# ---------------------------------------------------------------------------------------------------------------
# Archivos
# ---------------------------------------------------------------------------------------------------------------


def svg(w: float, h: float, body: str, title: str) -> str:
    return (
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {fmt(w)} {fmt(h)}" width="{fmt(w)}" height="{fmt(h)}">\n'
        f"  <title>{title}</title>\n{body}</svg>\n"
    )


def write(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text)
    print("escrito:", path.relative_to(REPO))


def brand_svgs() -> None:
    variants = {"": PETROL, "-mono": INK, "-inverted": SILVER}
    for suffix, color in variants.items():
        write(BRAND / f"ondara-mark{suffix}.svg",
              svg(108, 108, f'  <path fill="{color}" d="{MARK_D}"/>\n', "Ondara · marca"))

    # Horizontal: marca (alto = cap-height × 1,6) + palabra, separadas por 1,15 bandas de la marca.
    size = 64.0
    cap = cap_height(size)
    mark_scale = cap * 1.6 / 48
    mark_w = 48 * mark_scale
    pad = 8.0
    gap = BAND * mark_scale * 1.15
    word_x = pad + mark_w + gap
    height = pad * 2 + mark_w
    baseline = pad + mark_w / 2 + cap / 2
    word, word_w = text_path(WORD, size, word_x, baseline)
    width = word_x + word_w + pad
    for suffix, color in variants.items():
        body = (f'  <path fill="{color}" d="{mark_at(mark_scale, pad + mark_w / 2, pad + mark_w / 2)}"/>\n'
                f'  <path fill="{color}" d="{word}"/>\n')
        write(BRAND / f"ondara-logo-horizontal{suffix}.svg", svg(width, height, body, "Ondara · logotipo horizontal"))

    # Apilado: marca centrada sobre la palabra.
    size = 56.0
    cap = cap_height(size)
    mark_w = 96.0
    mark_scale = mark_w / 48
    word_probe, word_w = text_path(WORD, size, 0, 0)
    width = max(mark_w, word_w) + pad * 2
    gap = BAND * mark_scale * 1.6
    baseline = pad + mark_w + gap + cap
    word, _ = text_path(WORD, size, (width - word_w) / 2, baseline)
    height = baseline + pad + size * 0.08
    for suffix, color in variants.items():
        body = (f'  <path fill="{color}" d="{mark_at(mark_scale, width / 2, pad + mark_w / 2)}"/>\n'
                f'  <path fill="{color}" d="{word}"/>\n')
        write(BRAND / f"ondara-logo-stacked{suffix}.svg", svg(width, height, body, "Ondara · logotipo apilado"))

    # Capas del ícono adaptativo (108 u; la marca de 48 u queda dentro del círculo seguro de 66 u).
    write(BRAND / "ondara-icon-foreground.svg",
          svg(108, 108, f'  <path fill="{SILVER}" d="{MARK_D}"/>\n', "Ondara · ícono, primer plano"))
    write(BRAND / "ondara-icon-background.svg",
          svg(108, 108, f'  <rect width="108" height="108" fill="{PETROL_DEEP}"/>\n', "Ondara · ícono, fondo"))
    write(BRAND / "ondara-icon-monochrome.svg",
          svg(108, 108, f'  <path fill="{INK}" d="{MARK_D}"/>\n', "Ondara · ícono monocromo (Android 13+)"))
    write(BRAND / "ondara-icon-foreground-debug.svg",
          svg(108, 108, f'  <path fill="{PETROL}" d="{MARK_D}"/>\n', "Ondara Pruebas · primer plano"))
    write(BRAND / "ondara-icon-background-debug.svg",
          svg(108, 108, f'  <rect width="108" height="108" fill="{AMBER}"/>\n{debug_band_svg()}', "Ondara Pruebas · fondo"))

    # Vista previa social 1280 × 640: marca + palabra + lema, todo en contornos.
    w, h = 1280, 640
    mark_scale = 220 / 48
    tag_size = 30.0
    word_size = 120.0
    cap = cap_height(word_size)
    word_probe, word_w = text_path(WORD, word_size, 0, 0)
    tag_text = "Música sin anuncios · código abierto"
    tag_probe, tag_w = text_path(tag_text, tag_size, 0, 0, 0.0)
    block_w = 220 + 64 + max(word_w, tag_w + 4)
    x0 = (w - block_w) / 2
    word, _ = text_path(WORD, word_size, x0 + 220 + 64, h / 2 - 10 + cap / 2)
    tag, _ = text_path(tag_text, tag_size, x0 + 220 + 64 + 4, h / 2 - 10 + cap / 2 + 64, 0.0)
    body = (f'  <rect width="{w}" height="{h}" fill="{PETROL_DEEP}"/>\n'
            f'  <path fill="{SILVER}" d="{mark_at(mark_scale, x0 + 110, h / 2)}"/>\n'
            f'  <path fill="{SILVER}" d="{word}"/>\n'
            f'  <path fill="{SILVER}" fill-opacity="0.62" d="{tag}"/>\n')
    write(BRAND / "social-preview.svg", svg(w, h, body, "Ondara · vista previa social"))


def debug_band_svg() -> str:
    # Banda diagonal en la esquina inferior derecha del área visible: sobrevive a las máscaras redondeadas.
    return f'  <path fill="{PETROL}" fill-opacity="0.16" d="M18 90 L90 18 L90 34 L34 90 Z"/>\n'


# ---------------------------------------------------------------------------------------------------------------
# Android
# ---------------------------------------------------------------------------------------------------------------

HEADER = '<?xml version="1.0" encoding="utf-8"?>\n<!-- Generado por branding/scripts/build_brand.py: no editar a mano. -->\n'


def vector(width: float, viewport: float, paths: str, tint: str | None = None) -> str:
    tint_attr = f'\n    android:tint="{tint}"' if tint else ""
    return (
        HEADER
        + '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        f'    android:width="{fmt(width)}dp" android:height="{fmt(width)}dp"\n'
        f'    android:viewportWidth="{fmt(viewport)}" android:viewportHeight="{fmt(viewport)}"{tint_attr}>\n'
        f"{paths}</vector>\n"
    )


def android() -> None:
    app = REPO / "app/src/main/res"
    debug = REPO / "app/src/debug/res"
    playback = REPO / "playback/src/main/res"
    path = lambda color, d=MARK_D: f'    <path android:fillColor="{color}" android:pathData="{d}" />\n'  # noqa: E731

    write(app / "drawable/ic_launcher_foreground.xml", vector(108, 108, path("@color/ic_launcher_mark")))
    write(app / "drawable/ic_launcher_monochrome.xml", vector(108, 108, path("#FF000000")))
    adaptive = (
        HEADER
        + '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <background android:drawable="@color/ic_launcher_background" />\n'
        '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n'
        '    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n'
        "</adaptive-icon>\n"
    )
    write(app / "mipmap-anydpi/ic_launcher.xml", adaptive)
    write(app / "mipmap-anydpi/ic_launcher_round.xml", adaptive)

    # Ondara Pruebas: fondo ámbar con banda diagonal y marca petróleo (mismo contorno, otra lectura).
    band = '    <path android:fillColor="#2906222A" android:pathData="M18,90 L90,18 L90,34 L34,90 Z" />\n'
    write(debug / "drawable/ic_launcher_background_debug.xml",
          vector(108, 108, f'    <path android:fillColor="{AMBER}" android:pathData="M0,0h108v108h-108z" />\n' + band))
    write(debug / "mipmap-anydpi/ic_launcher.xml", adaptive.replace(
        '<background android:drawable="@color/ic_launcher_background" />',
        '<background android:drawable="@drawable/ic_launcher_background_debug" />'))
    write(debug / "mipmap-anydpi/ic_launcher_round.xml", adaptive.replace(
        '<background android:drawable="@color/ic_launcher_background" />',
        '<background android:drawable="@drawable/ic_launcher_background_debug" />'))

    # Notificación (barra de estado y notificación multimedia de Media3): silueta blanca de 24 dp. La marca de 48 u
    # pasa a 20 u centrada en el lienzo de 24 (2 u de margen, como pide la guía de iconos de estado).
    small = transform_arc_path(MARK_D, 20 / 48, 12 - 54 * 20 / 48, 12 - 54 * 20 / 48)
    # Media3 declara su ícono pequeño como alias; solo el módulo `app` tiene prioridad sobre esa dependencia.
    media3 = vector(24, 24, path("#FFFFFFFF", small)).replace(
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    xmlns:tools="http://schemas.android.com/tools" tools:ignore="UnusedResources"',
    )
    write(app / "drawable/media3_notification_small_icon.xml", media3)
    write(playback / "drawable/ic_stat_ondara.xml", vector(24, 24, path("#FFFFFFFF", small)))

    # Splash. Android 12+: ícono animado (la banda se dibuja de la punta a la cresta y se enrolla; 820 ms).
    # El lienzo del splash es de 288 dp con un círculo seguro de 192 dp: la marca de 48 u en un viewport de
    # 108 u ocupa 128 dp, dentro del círculo. Anterior a 12: la marca estática sobre el fondo de la ventana.
    stroke = (
        '                <path android:name="banda" android:pathData="' + CENTER_D + '"\n'
        f'                    android:strokeColor="@color/splash_mark" android:strokeWidth="{BAND}"\n'
        '                    android:strokeLineCap="round" android:trimPathEnd="0" />\n'
    )
    splash_vector = (
        HEADER
        + '<animated-vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    xmlns:aapt="http://schemas.android.com/aapt">\n'
        '    <aapt:attr name="android:drawable">\n'
        '        <vector android:width="288dp" android:height="288dp" android:viewportWidth="108" android:viewportHeight="108">\n'
        '            <group android:name="marca" android:pivotX="54" android:pivotY="54" android:scaleX="0.96" android:scaleY="0.96">\n'
        + stroke
        + "            </group>\n"
        "        </vector>\n"
        "    </aapt:attr>\n"
        '    <target android:name="banda">\n'
        '        <aapt:attr name="android:animation">\n'
        '            <objectAnimator android:propertyName="trimPathEnd" android:duration="640"\n'
        '                android:valueFrom="0" android:valueTo="1" android:valueType="floatType"\n'
        '                android:interpolator="@android:interpolator/linear" />\n'
        "        </aapt:attr>\n"
        "    </target>\n"
        '    <target android:name="marca">\n'
        '        <aapt:attr name="android:animation">\n'
        '            <set>\n'
        '                <objectAnimator android:propertyName="scaleX" android:startOffset="640" android:duration="180"\n'
        '                    android:valueFrom="0.96" android:valueTo="1" android:valueType="floatType"\n'
        '                    android:interpolator="@android:interpolator/decelerate_cubic" />\n'
        '                <objectAnimator android:propertyName="scaleY" android:startOffset="640" android:duration="180"\n'
        '                    android:valueFrom="0.96" android:valueTo="1" android:valueType="floatType"\n'
        '                    android:interpolator="@android:interpolator/decelerate_cubic" />\n'
        "            </set>\n"
        "        </aapt:attr>\n"
        "    </target>\n"
        "</animated-vector>\n"
    )
    write(app / "drawable-v31/splash_mark_animated.xml", splash_vector)
    write(app / "drawable/splash_mark.xml", vector(128, 108, path("@color/splash_mark")))


def kotlin_constants() -> None:
    """Imprime la ruta de la marca para `OndaraBrand.kt` (se copia a mano si cambia la geometría)."""
    print("\nMARK_D =", MARK_D)
    print("CENTER_D =", CENTER_D, f"(banda {BAND}, cresta {CREST})")


if __name__ == "__main__":
    brand_svgs()
    android()
    kotlin_constants()
