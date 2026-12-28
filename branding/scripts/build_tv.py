#!/usr/bin/env python3
"""Recursos de marca de Ondara TV (sin dependencias de Python; necesita `rsvg-convert`).

- Copia a `tv/src/main/res` el ícono adaptativo y el ícono de notificación que `build_brand.py` genera para `app`
  (misma marca; `BrandAssetsTest` comprueba que no se desincronicen).
- Renderiza el banner de Android TV (320 × 180 px, drawable-xhdpi) desde `branding/tv/ondara-tv-banner.svg`.

Uso: python3 branding/scripts/build_tv.py
"""
from pathlib import Path
import shutil
import subprocess

REPO = Path(__file__).resolve().parents[2]
APP = REPO / "app/src/main/res"
TV = REPO / "tv/src/main/res"

COPIES = [
    "drawable/ic_launcher_foreground.xml",
    "drawable/ic_launcher_monochrome.xml",
    "drawable/media3_notification_small_icon.xml",
    "mipmap-anydpi/ic_launcher.xml",
    "mipmap-anydpi/ic_launcher_round.xml",
]


def main() -> None:
    for rel in COPIES:
        target = TV / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(APP / rel, target)
        print("copiado:", target.relative_to(REPO))
    banner = TV / "drawable-xhdpi/tv_banner.png"
    banner.parent.mkdir(parents=True, exist_ok=True)
    subprocess.run(
        ["rsvg-convert", "-w", "320", "-h", "180", str(REPO / "branding/tv/ondara-tv-banner.svg"), "-o", str(banner)],
        check=True,
    )
    print("escrito:", banner.relative_to(REPO))


if __name__ == "__main__":
    main()
