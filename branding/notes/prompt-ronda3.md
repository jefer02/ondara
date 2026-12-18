Sigues como colaborador de diseño de Ondara. NO hagas commits ni push; escribe solo en `branding/`.
Lee `branding/notes/critica-ronda1.md` (incluye la crítica de la ronda 2) y `branding/concepts/RONDA2.md`.
Te adjunto la hoja de render de Espira b (ganadora).

Ronda 3 (final): produce la versión definitiva de la marca a partir de Espira b.
1. Banda un 10 % más gruesa que en r2-espira-b (que a 24 px se mantenga sólida), mismo carácter inclinado de cresta.
2. Geometría cerrada y documentada: todos los arcos con centro y radio explícitos, tangencias exactas, coordenadas
   con 2 decimales como máximo. Remates redondos (semicírculos) en ambos extremos.
3. Entrega dos archivos con viewBox 0 0 108 108, un único `<path>` relleno (fill-rule nonzero), sin stroke, filtros,
   máscaras, clipPath ni transform:
   - `branding/concepts/r3-espira-final.svg`: marca centrada ópticamente en (54,54) con diámetro envolvente de 48 u
     (escala de capa foreground del ícono adaptativo), color #06222A.
   - `branding/concepts/r3-espira-final-mono.svg`: igual en #000000.
4. Describe en `branding/concepts/RONDA3.md`: construcción final (tabla de centros/radios), el «eje de la cresta»
   (ángulo de la inclinación) y la longitud del recorrido de la banda (para animar su trazado de 0 a 1), y propón la
   animación del splash en 3 fases con duraciones (≤ 1000 ms en total) que pueda hacerse en AnimatedVectorDrawable
   (trimPathEnd sobre la línea central de la banda o escala/rotación de grupos).
   Añade también la línea central de la banda como un `<path>` de trazo en `branding/concepts/r3-espira-centerline.svg`
   (viewBox 0 0 108 108, stroke #06222A, stroke-width igual al grosor de banda, stroke-linecap round, fill none): al
   dibujarse con ese trazo debe coincidir visualmente con la marca rellena (lo usaré para animar el trazado).
Comprueba que todo renderiza con `rsvg-convert -w 48 archivo > /dev/null`.
