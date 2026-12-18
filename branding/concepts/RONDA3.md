# Ondara · Espira final

[Marca petróleo](r3-espira-final.svg) · [Monocromo](r3-espira-final-mono.svg) · [Línea central para animación](r3-espira-centerline.svg)

La cresta sube hacia la derecha y se enrolla media vuelta. La banda pasa de 9,50 a **10,50 u** (+10,53 %). El objetivo aritmético era 10,45 u. Redondeé el semiancho de 5,225 a 5,25 u para que los dos remates y los encuentros con la cresta caigan exactamente en la rejilla de centésimas. A 24 px la banda ocupa 2,33 px en el lienzo completo y 3,50 px en la ventana adaptativa de 72 u.

## Construcción

Lienzo de 108 × 108 u, con la derecha en 0° y los ángulos positivos en sentido horario. Las coordenadas de la tabla usan punto decimal. Los ángulos son aproximaciones de lectura. Los vectores que definen los radios son exactos.

| Arco | Centro (x, y) | Radio del eje | Radio exterior | Radio interior | Barrido horario |
|---|---|---:|---:|---:|---:|
| Vuelta principal | C = (55.44, 57.33) | 17.5 | 22.75 | 12.25 | 143,13° a 343,74° |
| Retorno | D = (62.4, 55.3) | 10.25 | 15.5 | 5 | 343,74° a 523,74° |
| Remate inicial | P = (41.44, 67.83) | — | 5.25 | — | 323,13° a 503,13° |
| Remate final | Q = (52.56, 58.17) | — | 5.25 | — | 163,74° a 343,74° |

El radio inicial sigue **a = (−4, 3)/5**. El **eje de la cresta** sigue **b = (24, −7)/25**, con inclinación atan2(−7, 24) ≈ **−16,26°**. Ambos vectores son unitarios. El eje parte de P = C + 17.5a, pasa por T = (72.24, 52.43) y termina en Q = D − 10.25b.

Como D − C = 7.25b, se cumple C + (17.5 + s)b = D + (10.25 + s)b para los tres desplazamientos s = 0, +5.25 y −5.25. Los encuentros del borde exterior (77.28, 50.96) e interior (67.2, 53.9) comparten con T la dirección tangente perpendicular a b. El contorno recorre el exterior en sentido horario y vuelve por el interior en sentido antihorario. Los semicírculos de P y Q unen los bordes por diámetros paralelos a a y b respectivamente, con tangencia en los cuatro extremos.

### Centrado y aire

La envolvente de **48 u** está centrada en O = (54, 54). El retorno alcanza exactamente el radio 24 porque |D − O| = 8.5 y su radio exterior es 15.5. En la vuelta principal la dirección de O a C queda fuera del barrido, así que basta comprobar sus extremos. El eje queda a un máximo de 18,69 u de O en esa vuelta. Con el semiancho incluido, el remate inicial llega a 23,94 u como máximo. El remate final queda dentro del disco del retorno.

El centro de área queda aproximadamente en (54.32, 54.51). El desplazamiento de C hacia abajo compensa el peso del arco superior. La abertura entre el remate inicial y el retorno mide |P − D| − 10.25 − 10.5 ≈ 3,67 u, unos 1,22 px en el ícono adaptativo de 24 px.

## Recorrido y splash · 820 ms

La línea central es un solo recorrido abierto de P a Q. Su longitud es **93,47 u** sin contar los remates. La primera vuelta mide 17.5 × (π + atan2(3, 4) − atan2(7, 24)) ≈ 61,27 u y el retorno mide 10.25π ≈ 32,20 u. T cae en la fracción **0,655505** del recorrido.

En AnimatedVectorDrawable, usar el trazado de la línea central con extremos redondos, ancho 10.5 y color petróleo. Mantener `trimPathStart` en 0 y el pivote del grupo en (54, 54). Iniciar ambas escalas en 0,96.

| Fase | Intervalo | Duración | Propiedad y movimiento |
|---|---|---:|---|
| Subida | 0–420 ms | 420 ms | `trimPathEnd` de 0 a 0,655505, lineal desde la punta izquierda hasta T. |
| Giro | 420–640 ms | 220 ms | `trimPathEnd` de 0,655505 a 1, lineal hasta Q. |
| Asentamiento | 640–820 ms | 180 ms | Mantener el trazo completo. Animar `scaleX` y `scaleY` juntas de 0,96 a 1 con desaceleración. |

Para cruzar T a velocidad constante, implementar las primeras dos fases con **un solo animador lineal de 640 ms**. El paso por T ocurre a los 419,52 ms. Al terminar, la escala y el contorno coinciden con la marca estática.

## Comprobación

Los tres SVG pasan `rsvg-convert -w 48 "$archivo" > /dev/null`. El canal alfa de las dos versiones rellenas coincide a 24, 36, 48, 512 y 2160 px. Al comparar línea central y relleno, la suma de diferencias absolutas de alfa dividida por la cobertura del relleno es del 0,25 % a 24 px y del 0,50 % a 48 px.
