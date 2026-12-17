# Brief creativo · Identidad visual de Ondara

## Marca
**Ondara.** Música sin anuncios, de código abierto (GPL-3.0), hecha con cuidado técnico: audio de calidad, DAC,
ruta bit a bit. El nombre evoca *onda*: sonido que se propaga, movimiento continuo y sereno.

## Objetivo
Una marca memorable, sobria y premium, con personalidad propia. Que el ícono se reconozca en un cajón de
aplicaciones lleno a 24–48 px y que el mismo motivo pueda moverse (splash, onboarding, transiciones).

## Evitar
- Auriculares, nota musical suelta, barras de ecualizador típicas.
- Degradados morado-azul genéricos, brillos o neón, efecto cristal.
- Cualquier parecido con los íconos de Spotify (círculo con tres arcos), YouTube Music (círculo con triángulo),
  Apple Music (nota sobre degradado), Tidal (rombos), Deezer (barras), SoundCloud (nube), Amazon Music, etc.
- Clipart o recursos de terceros sin licencia.
- La onda sinusoidal de trazo fino del ícono actual: es genérica y desaparece a 24 px.

## Buscar
- Una forma simple, construida con intención: rejilla, proporciones y curvas con lógica geométrica (arcos de
  radio conocido, tangencias limpias).
- Silueta reconocible incluso a 24–48 px; formas rellenas, nada de trazos finos.
- Que evoque onda o movimiento y conecte con el nombre (la «O» de Ondara, una onda que se propaga).
- Que funcione en claro y oscuro, en color y en monocromo (ícono temático de Android 13+, notificación blanca).
- Que el motivo pueda animarse: la identidad estática y el movimiento cuentan la misma historia.

## Color
Derivado del tema Ondara (`core/designsystem/src/main/assets/themes/ondara.json`):
- Oscuro: fondo `#000000`, superficie `#1C1C1E`, texto `#F5F5F7`, acento plata `#E8E8EC`.
- Claro: fondo `#F3F8F8`, texto `#06222A` (petróleo profundo), acento `#304D54`, contorno `#C3D6D9`.
- Ícono anterior: fondo `#071A20`.
Propuesta: un color de marca (petróleo profundo de la familia `#06222A`/`#304D54`) más neutros (negro, plata
`#E8E8EC`, blanco roto `#F3F8F8`). Variantes: color, monocromo e invertida. Un único acento cálido opcional solo
si aporta (no obligatorio).

## Tipografía del logotipo
Space Grotesk (la tipografía *display* del tema Ondara, SIL OFL 1.1, ya incluida en
`core/designsystem/src/main/res/font/space_grotesk.ttf`). El texto se convierte a contornos en los SVG y la
licencia queda registrada en `CREDITS.md`.

## Restricciones técnicas
- Ícono adaptativo (minSdk 26): lienzo 108 dp, lo esencial en el círculo seguro central de 66 dp.
- Capas `background`, `foreground` y `monochrome`; solo formas rellenas, sin filtros ni máscaras SVG
  (VectorDrawable no los soporta).
- Splash de Android 12+: lienzo 288 dp con círculo seguro de 192 dp.
- Notificación: vector blanco de 24 dp con silueta simple.
- Variante debug **Ondara Pruebas**: misma marca con distinción clara.
