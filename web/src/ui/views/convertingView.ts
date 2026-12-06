// SPDX-License-Identifier: GPL-3.0-or-later

import type { AppState } from '../../types';
import { FORMAT_META } from '../../types';
import type { AppController } from '../appController';
import { el, makeButton, type ViewHandle } from '../dom';
import { formatRemainingTime } from '../formatters';

/** Builds the Converting stage with progress bar, status readout, ETA text, and cancel CTA. */
export function createConvertingView(
  initialState: AppState,
  controller: AppController,
): ViewHandle {
  const formatName = FORMAT_META[initialState.settings?.format ?? 'GIF'].displayName;
  const card = el('section', 'card converting-card');
  card.append(el('h2', 'section-heading-lg', `Converting to ${formatName}`));

  const progressEl = el('progress', 'progress-bar');
  progressEl.max = 100;
  progressEl.value = 0;
  progressEl.dataset.testid = 'conversion_progress_bar';
  progressEl.setAttribute('aria-label', 'Conversion progress');

  const statusEl = el('p', 'converting-status');
  statusEl.dataset.testid = 'conversion_status_text';
  statusEl.setAttribute('aria-live', 'polite');

  const etaEl = el('p', 'converting-eta');
  etaEl.dataset.testid = 'conversion_eta_text';
  etaEl.setAttribute('aria-live', 'polite');

  const cancelBtn = makeButton(
    'Cancel',
    'outlined-button',
    () => controller.requestCancelConversion(),
    { testId: 'cancel_button' },
  );

  card.append(progressEl, statusEl, etaEl, cancelBtn);

  function update(state: AppState): void {
    const progress = state.progress;
    const pct = Math.round((progress?.fraction ?? 0) * 100);
    progressEl.value = pct;
    progressEl.setAttribute('aria-valuetext', `${pct}%`);

    const text = progress?.statusText || 'Preparing frames…';
    statusEl.textContent = `${pct}% · ${text}`;

    if (progress?.estimatedRemainingMs != null) {
      etaEl.textContent = formatRemainingTime(progress.estimatedRemainingMs);
    } else if (
      progress &&
      progress.totalFrames > 0 &&
      progress.currentFrame >= progress.totalFrames
    ) {
      etaEl.textContent = 'Finishing up…';
    } else {
      etaEl.textContent = 'Estimating time remaining…';
    }
  }

  update(initialState);
  return { element: card, update };
}
