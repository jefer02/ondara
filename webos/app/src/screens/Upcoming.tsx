import { h } from 'preact';
import { Message } from '../ui/Message';
import { navigate } from './nav';
import type { IconName } from '../theme/icons';

/** Destino de una fase posterior: se dice con claridad qué llegará, con una acción real (ir a Ajustes). */
export function Upcoming({ title, body, icon }: { title: string; body: string; icon: IconName }) {
  return (
    <div class="page center">
      <Message icon={icon} title={`${title} llega en la próxima versión`} body={body}
        actions={[{ key: 'goto-settings', label: 'Ir a Ajustes', onSelect: () => navigate('settings') }]} />
    </div>
  );
}
