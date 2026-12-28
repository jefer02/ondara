import { h, type ComponentChildren, type JSX } from 'preact';

export interface FocusableProps {
  fkey: string;
  onSelect?: () => void;
  class?: string;
  children?: ComponentChildren;
  /** Elemento por defecto al entrar en la pantalla si no hay foco recordado. */
  default?: boolean;
  disabled?: boolean;
  role?: string;
  label?: string;
  selected?: boolean;
  navLeft?: 'sidebar' | 'none';
  navRight?: 'screen' | 'none';
  navUp?: 'none';
  navDown?: 'none';
  style?: JSX.CSSProperties;
  as?: 'div' | 'button';
}

/**
 * Elemento que el mando y el Magic Remote pueden seleccionar. OK y el clic del puntero llaman a `onSelect`
 * (el gestor de foco hace `click()` al pulsar OK). No guarda estado: el foco es una clase en el DOM.
 */
export function Focusable(p: FocusableProps) {
  const Tag = p.as || 'div';
  return h(Tag as any, {
    class: `focusable ${p.class || ''}`,
    tabIndex: -1,
    'data-fkey': p.fkey,
    'data-fdefault': p.default ? '' : undefined,
    'data-fdisabled': p.disabled ? '' : undefined,
    'data-nav-left': p.navLeft,
    'data-nav-right': p.navRight,
    'data-nav-up': p.navUp,
    'data-nav-down': p.navDown,
    role: p.role || 'button',
    'aria-label': p.label,
    'aria-selected': p.selected === undefined ? undefined : String(p.selected),
    'aria-disabled': p.disabled ? 'true' : undefined,
    style: p.style,
    onClick: (e: Event) => { e.preventDefault(); if (!p.disabled && p.onSelect) p.onSelect(); },
  }, p.children);
}
