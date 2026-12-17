Eres colaborador de diseño de marca para Ondara, app Android de música de código abierto. NO hagas commits ni push,
no toques nada fuera de `branding/`. Lee `branding/BRIEF.md` (obligatorio) y, si quieres, `DESIGN.md` y
`core/designsystem/src/main/assets/themes/ondara.json`.

Tarea (ronda 1): crea al menos 4 conceptos de logotipo REALMENTE distintos (idea distinta, no variaciones de color).
Para cada concepto N (1..4 o más) escribe:
- `branding/concepts/concepto-N-<slug>.svg`: SOLO la marca (símbolo), viewBox="0 0 108 108", pensada como capa
  foreground de un ícono adaptativo: lo esencial dentro del círculo central de 66 de diámetro (centro 54,54), con
  fondo transparente. Solo `<path>` rellenos (fill), sin stroke, sin filtros, sin máscaras, sin clipPath, sin
  texto, sin degradados. Un solo color de marca o dos como máximo. Geometría con intención: arcos de radio
  conocido, tangencias limpias, coordenadas razonables (máx. 2 decimales).
- `branding/concepts/concepto-N-<slug>-mono.svg`: la misma marca en un solo color #000000.
- En `branding/concepts/CONCEPTOS.md`: por concepto, un párrafo con la idea, la construcción geométrica (rejilla,
  radios), por qué es reconocible a 24 px, cómo se animaría (motivo de movimiento) y riesgos de parecido con otras
  marcas.

Los SVG deben ser válidos y renderizables con rsvg-convert (puedes comprobarlo con `rsvg-convert -w 48 archivo.svg -o /dev/null`).
Exige originalidad: nada de auriculares, notas, barras de ecualizador, círculo con arcos tipo Spotify, triángulo de
play, ni onda sinusoidal fina. Piensa en la «O» de Ondara y la onda que se propaga, pero busca ideas propias.
Al terminar, responde con un resumen breve de los conceptos.
