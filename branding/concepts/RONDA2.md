# Ondara · Ronda 2

**Recomiendo Espira b.** La punta izquierda baja lo suficiente para completar visualmente la «O», y el giro hacia dentro sugiere una cresta. A 24 px se distingue por el contorno incluso cuando se pierde detalle. Todavía puede parecer un caracol. En Desfase b se entiende mejor la idea de fase en grande, pero de lejos la onda se aplana y queda un disco partido.

## Escala y lectura

Cada nombre abre su hoja en claro y oscuro con las tres máscaras. El diámetro es el del círculo centrado en O = (54, 54) que contiene la tinta, redondeado hacia arriba a centésimas o acotado por las circunferencias completas. El paso es la abertura más estrecha entre vueltas o mitades. Los valores en píxeles son geométricos, antes del suavizado.

| Variante | Diámetro (u) | Paso (u) | 24 px sobre 108 u | 24 px adaptativo sobre 72 u |
|---|---:|---:|---:|---:|
| [Espira a](../preview/concepts/r2-espira-a.png) | 53,41 | 7,043 | 1,57 px | 2,35 px |
| [Espira b](../preview/concepts/r2-espira-b.png) | 53,64 | 6,976 | 1,55 px | 2,33 px |
| [Desfase a](../preview/concepts/r2-desfase-a.png) | ≤ 53 | 7 | 1,56 px | 2,33 px |
| [Desfase b](../preview/concepts/r2-desfase-b.png) | ≤ 53 | 7 | 1,56 px | 2,33 px |

Coordenadas SVG en unidades de la rejilla de 108, con punto decimal y ángulos horarios desde la derecha. Los SVG redondean a seis decimales. Los pares petróleo y negro comparten exactamente los mismos contornos.

## Espira · Una banda continua

Sea u(t) = (cos t, sen t). El eje recorre un arco de centro C y radio R desde α hasta β en sentido horario. Sigue media vuelta en ese mismo sentido alrededor de D = C + (R − r) u(β), con radio r. En la unión C + R u(β) = D + r u(β), ambos radios tienen la misma dirección y la tangente común es perpendicular a u(β).

Los bordes usan radios R ± h y r ± h. Dos semicírculos de radio h centrados en P = C + R u(α) y Q = D − r u(β) cierran la banda de ancho constante 2h con tangencia en ambos bordes. Desplacé C hacia abajo y a la izquierda para compensar el arco superior y la masa del retorno derecho. El extremo más alejado de O está en el remate de P, a distancia |P − O| + h.

### a · Retorno áureo

C = (53, 57), R = 21, r = 21/φ con φ = (1 + √5)/2, h = 4.5, α = 180°, β = 360°. D ≈ (61.021286, 57). Los dos remates quedan a la misma altura y el paso mide |P − Q| − 9. La abertura horizontal deja más presente la lectura de oreja.

- **Splash** · Dibujar la banda desde P hasta Q en 520 ms, a velocidad uniforme por longitud de arco y con frenado al final.
- **Toque** · Retraer el retorno 12° y devolverlo en 160 ms, conservando el remate circular.
- **Progreso** · Usar el arco superior como cabeza de la barra. El borde de la zona reproducida recorre media vuelta según la fracción de pista.

### b · Cresta inclinada

C = (53.5, 55.8), R = 20.5, r = 12, h = 4.75, α = 140°, β = 344°. D ≈ (61.670724, 53.457082). El eje se inclina −16° y el arco exterior gana 24° por la izquierda. El paso crítico está entre P y el flanco del retorno, a |P − D| − r − 2h. Medir solo entre puntas daría 7.861 u y sobreestimaría el aire disponible.

- **Splash** · Desplegar los 204° exteriores en 320 ms y enrollar el retorno en 200 ms. Mantener la velocidad al cruzar la tangencia.
- **Toque** · Acortar la cresta moviendo α de 140° a 150° y volver en 180 ms. El retorno permanece fijo.
- **Progreso** · Hacer que la línea reproducida termine en una cresta con el mismo giro de 204°. Al arrastrar, abrirla hasta 194° y soltarla como en el toque. El centro del control sigue la posición real.

## Desfase · Una onda en el vacío

Cada mitad parte de una corona de radios R y 11. La superior tiene centro T y la inferior, 2O − T. La mitad inferior completa se obtiene girando la superior 180° alrededor de O. Esto equilibra el peso de las dos piezas.

En el lado derecho, la línea media de la S une dos arcos con centros A y B, radio L = |B − A|/2 y tangencia en M = (A + B)/2. Sea v = (B − A)/(2L). El borde superior usa primero el centro A con radio L + 3.5 y luego B con radio L − 3.5, desde el hueco hacia fuera. El inferior intercambia los radios. Las uniones están en M + 3.5v y M − 3.5v, respectivamente. En ambas la tangente es perpendicular a v. Las dos curvas quedan separadas 7 u por la normal.

Para recortar cada borde se toma la intersección del arco de A con el círculo interior de su mitad y la del arco de B con el exterior, eligiendo en cada caso la solución más próxima a M. Se usan los arcos cortos hasta la tangencia. El corte izquierdo se obtiene por el mismo giro de 180°, intercambiando arriba y abajo. Los encuentros con la corona forman esquinas deliberadas. La tangencia se da dentro de la S.

### a · Fase horizontal

T = (52.5, 54), R = 25. La mitad inferior se adelanta 3 u a la derecha. A = (66, 62), B = (78, 46), M = (72, 54), L = 10. Radios del corte de 13.5 y 6.5. El hueco contiene un círculo de diámetro 19 centrado en O. Es la «O» más regular, aunque la simetría puede recordar una pelota.

- **Splash** · Partir de centros coincidentes en O y separarlos horizontalmente en 400 ms, recalculando las intersecciones con la S fija.
- **Toque** · Reducir el desfase a la mitad y recuperarlo en 160 ms.
- **Progreso** · Usar un período de la S como frontera entre pista reproducida y pendiente, trasladándolo con la posición de reproducción.

### b · Fase diagonal

T = (55, 54), R = 25.5. La mitad inferior se desplaza 2 u a la izquierda. A = (65, 58), B = (79, 44), M = (72, 51), L = 7√2. Radios del corte de 7√2 ± 3.5. El corte derecho sube 3 u y el izquierdo baja 3 u. El hueco contiene un círculo de diámetro 20 centrado en O.

- **Splash** · Desplazar el corte derecho de y = 54 a 51 y el izquierdo de 54 a 57 en 420 ms. Trasladar juntos A y B y recalcular los extremos.
- **Toque** · Llevar ambos cortes 1 u hacia la horizontal central y volver en 180 ms.
- **Progreso** · Repetir la S diagonal a ambos lados del control. Al buscar, trasladar la onda en el sentido del arrastre y recuperar la fase de reposo al soltar.

## Verificación

Revisé las hojas de 512 a 24 px y comprobé los límites radiales rasterizando a 2160 px. Los ocho archivos renderizan con `rsvg-convert -w 48 "$archivo" > /dev/null`. En librsvg 2.63.4 la opción `-o /dev/null` falla porque el destino no es un archivo regular.
