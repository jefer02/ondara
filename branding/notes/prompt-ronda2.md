Sigues como colaborador de diseño de Ondara. NO hagas commits ni push; escribe solo en `branding/`.
Lee `branding/BRIEF.md`, `branding/concepts/CONCEPTOS.md` y `branding/notes/critica-ronda1.md`.
Te adjunto las hojas de render de la ronda 1 de los dos conceptos que pasan (Espira y Desfase): tamaños 512→24 px en
claro y oscuro, el ícono adaptativo con tres máscaras y el 24 px ampliado.

Ronda 2: refina SOLO estos dos, con dos variantes cada uno como máximo (a y b), siguiendo estas críticas:

ESPIRA
- Escala: lo esencial debe caber en un círculo de 50–54 u de diámetro centrado en (54,54) (hoy ≈62 u: roza la
  máscara y se ve apretado). Centro óptico, no geométrico.
- Que se lea primero como ola/«O» que se enrolla y no como «@», oreja o caracol: prueba (a) una proporción de
  radios con lógica (p. ej. razón 1:φ o 2:3 entre el arco exterior y el retorno) y remates rectos o redondos
  coherentes; (b) una ligera inclinación o un remate exterior que sugiera la cresta de la ola.
- Grosor de banda constante; a 24 px el hueco interior debe seguir abierto (≥1,5 px).

DESFASE
- Sustituye los cortes rectos (que lo hacen leer como «sincronizar») por un corte con forma de onda: la «O» partida
  por una curva en S (arcos tangentes), con las dos mitades desplazadas en fase. Debe seguir leyéndose como una sola
  «O» con su hueco.
- Mismo límite de escala 50–54 u y hueco abierto a 24 px.

Para cada variante escribe `branding/concepts/r2-<concepto>-<a|b>.svg` (mismas reglas que la ronda 1: viewBox
0 0 108 108, solo `<path>` rellenos, un color #06222A, sin stroke/filtros/máscaras/clipPath/texto) y su
`-mono.svg`. Explica en `branding/concepts/RONDA2.md` la construcción geométrica exacta de cada una (centros, radios,
tangencias) y cómo se animaría (este motivo se usará en el splash, en la respuesta al toque y en la barra de
progreso). Comprueba que cada SVG renderiza con `rsvg-convert -w 48 <archivo> -o /dev/null`.
Al final, di cuál de las variantes recomiendas y por qué, con honestidad.
