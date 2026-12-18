Ronda 2 terminada. Dejé los ocho SVG, las cuatro hojas de render y la [documentación geométrica y de movimiento](branding/concepts/RONDA2.md).

| Variante | Diámetro | Hueco a 24 px¹ |
|---|---:|---:|
| [Espira a](branding/preview/concepts/r2-espira-a.png) | 53,41 u | 2,35 px |
| [Espira b](branding/preview/concepts/r2-espira-b.png) | 53,64 u | 2,33 px |
| [Desfase a](branding/preview/concepts/r2-desfase-a.png) | ≤53 u | 2,33 px |
| [Desfase b](branding/preview/concepts/r2-desfase-b.png) | ≤53 u | 2,33 px |

¹ Ícono adaptativo. Las cuatro también superan los 1,5 px con el lienzo completo.

**Recomiendo Espira b.** La inclinación y la prolongación de la cresta refuerzan la lectura de una «O» que se enrolla. Tiene una silueta distintiva y funciona bien en pequeño. Todavía existe cierto riesgo de que recuerde a un caracol.

Desfase b me parece la alternativa más interesante por su relación con el audio, aunque a 24 px pierde parte de la ondulación y vuelve a parecer un disco partido.

Los ocho SVG renderizan correctamente a 48 px. Usé `> /dev/null` porque la versión instalada de librsvg rechaza `-o /dev/null`.

Todo quedó en `branding/`, sin commits ni push.