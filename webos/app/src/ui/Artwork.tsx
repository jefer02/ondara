import { h } from 'preact';
import { useState } from 'preact/hooks';
import { TOKENS } from '../theme/tokens';

const HOSTS = /^https:\/\/([a-z0-9-]+\.)*(ytimg\.com|googleusercontent\.com|ggpht\.com|scdn\.co)\//;

/**
 * Pide la portada al tamaño en que se dibuja (googleusercontent admite =wN-hN; ytimg tiene tamaños fijos). Así el
 * televisor no decodifica imágenes de 1200 px para una tarjeta de 320. Solo hosts permitidos (como PROTOCOLO.md).
 */
export function sizedArtwork(url: string | undefined, px: number): string | undefined {
  if (!url || !HOSTS.test(url)) return undefined;
  if (/googleusercontent\.com|ggpht\.com/.test(url)) return url.replace(/=w\d+-h\d+[^&/]*$|=s\d+[^&/]*$/, '') + `=w${px}-h${px}-l90-rj`;
  return url;
}

export function Artwork({ src, size }: { src?: string; size: 'square' | 'wide' | 'video' }) {
  const [failed, setFailed] = useState(false);
  const px = Math.round(TOKENS.cards[size].w * TOKENS.dp);
  const url = failed ? undefined : sizedArtwork(src, px);
  return url
    ? <img class="art" src={url} alt="" decoding="async" loading="lazy" draggable={false} onError={() => setFailed(true)} />
    : <div class="art art-empty" aria-hidden="true" />;
}
