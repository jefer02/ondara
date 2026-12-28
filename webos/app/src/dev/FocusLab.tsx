import { h } from 'preact';
import { Row } from '../ui/Row';
import { Card } from '../ui/Card';
import { TOKENS } from '../theme/tokens';
import { notify } from '../state/app';

/**
 * Banco de pruebas del foco (SOLO en compilaciones de desarrollo, nunca en el .ipk de usuario): filas largas
 * virtualizadas de tarjetas cuadradas y de vídeo para medir foco, memoria y tirones en el simulador.
 */
export function FocusLab() {
  const sq = TOKENS.cards.square;
  const vid = TOKENS.cards.video;
  const dp = TOKENS.dp;
  const viewport = 1920 - TOKENS.spacing.contentStart * dp - TOKENS.spacing.safeH * dp;
  const rows = Array.from({ length: 8 }, (_, r) => ({ id: `lab-${r}`, video: r % 3 === 2, items: Array.from({ length: 200 }, (_, i) => i) }));
  return (
    <div class="page">
      <div class="column" data-scroll="y" data-pivot="0.25" data-margin-start="54" data-margin-end="54">
        <h1 class="page-title">Laboratorio de foco</h1>
        {rows.map((row) => (
          <Row key={row.id} id={row.id} title={`Fila ${row.id} · 200 elementos`} items={row.items}
            itemW={(row.video ? vid.w : sq.w) * dp} itemH={(row.video ? vid.h : sq.h) * dp + 140} gap={TOKENS.spacing.cardGap * dp} viewport={viewport}
            render={(i) => <Card fkey={`${row.id}-${i}`} title={`Elemento ${i + 1}`} subtitle={row.id} size={row.video ? 'video' : 'square'} onSelect={() => notify(`OK en ${row.id} ${i + 1}`)} />} />
        ))}
      </div>
    </div>
  );
}
