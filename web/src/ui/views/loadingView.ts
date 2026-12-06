// SPDX-License-Identifier: GPL-3.0-or-later

import { el, type ViewHandle } from '../dom';

/** Builds the Loading Video spinner card shown while metadata and audio tracks are probed. */
export function createLoadingView(): ViewHandle {
  const card = el('section', 'card loading-card');
  card.role = 'status';
  card.setAttribute('aria-live', 'polite');
  const spinner = el('div', 'spinner');
  spinner.setAttribute('aria-hidden', 'true');
  card.append(spinner, el('p', 'loading-title', 'Inspecting video…'));
  return {
    element: card,
    update: () => undefined,
  };
}
