# Crítica de la ronda 1 (Claude)

Render: `python3 branding/scripts/render_previews.py concepts` → `branding/preview/concepts/`. Cada hoja muestra
512/192/96/48/24 px sobre claro (petróleo) y oscuro (plata), el ícono adaptativo con máscara circular, cuadrada
redondeada y de gota, y el 24 px ampliado ×4.

Puntuación 1–5 (silueta · legibilidad a 24 px · originalidad · coherencia con la app · monocromo):

| Concepto | Sil. | 24 px | Orig. | Coher. | Mono | Total | Veredicto |
|---|---|---|---|---|---|---|---|
| 1 Espira | 4 | 4 | 4 | 4 | 5 | **21** | Pasa. Se lee como una ola que rompe sobre sí misma y como «O» que se enrolla. Riesgo: «@», oreja o caracol. Demasiado grande en el lienzo (≈62 u de ancho): rozaría la máscara. |
| 2 Desfase | 4 | 4 | 2 | 3 | 5 | **18** | Pasa con condiciones. La idea de fase es buena y propia del audio, pero con cortes rectos se lee como «sincronizar/actualizar» o como dos eslabones. |
| 3 Resonancia | 4 | 3 | 3 | 2 | 5 | 17 | Descartado. Engranaje, hueso o flor; no transmite onda. El hueco se cierra a 24 px. |
| 4 Rebote | 3 | 2 | 2 | 3 | 5 | 15 | Descartado. Se lee como el ícono genérico de «usuario» o de «ubicación». A 24 px la gota es un punto. |

Pasan a la ronda 2: **Espira** y **Desfase**.

# Crítica de la ronda 2 (Claude)

Hojas: `branding/preview/concepts/r2-*.png`.

| Variante | Sil. | 24 px | Orig. | Coher. | Mono | Total | Veredicto |
|---|---|---|---|---|---|---|---|
| Espira a | 4 | 4 | 3 | 4 | 5 | 20 | Limpia, pero en vertical vuelve a leerse como oreja o caracol. |
| **Espira b** | 5 | 4 | 4 | 5 | 5 | **23** | **Gana.** La inclinación convierte el giro en la cresta de una ola: se lee «O» que rompe. Banda algo fina a 24 px. |
| Desfase a | 3 | 3 | 3 | 3 | 5 | 17 | El corte ondulado es demasiado pequeño: parece una costura o una «pokébola». |
| Desfase b | 3 | 3 | 3 | 3 | 5 | 17 | Mejor ritmo que la a, pero a 24 px queda en un disco partido (lo reconoce el propio Codex). |

Ronda 3: solo Espira b. Banda ≈10 % más gruesa (legibilidad a 24 px), remates con la misma lógica, geometría
cerrada y escala final del primer plano del ícono ≈46–48 u para dejar aire dentro de la máscara.
