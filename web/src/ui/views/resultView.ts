// SPDX-License-Identifier: GPL-3.0-or-later

import { FORMAT_META, type AppState } from '../../types';
import type { AppController } from '../appController';
import { el, makeButton, type ViewHandle } from '../dom';
import { formatBytes, formatDuration, formatFrameCount } from '../formatters';

/** Builds the Result stage showing media preview, output stats, and export/navigation actions. */
export function createResultView(initialState: AppState, controller: AppController): ViewHandle {
  const result = initialState.result;
  if (!result) {
    return { element: el('div'), update: () => undefined };
  }

  const formatName = FORMAT_META[result.format].displayName;
  const card = el('section', 'card result-card');

  const title = el('h2', 'section-heading-lg', `${formatName} Ready`);
  title.setAttribute('aria-live', 'polite');
  card.append(title);

  const previewWrap = el('div', 'preview-wrap');
  if (initialState.resultObjectUrl) {
    if (result.format === 'WEBM') {
      const video = el('video', 'result-preview-media');
      video.src = initialState.resultObjectUrl;
      video.controls = true;
      video.loop = true;
      video.autoplay = true;
      video.muted = true;
      video.playsInline = true;
      video.dataset.testid = 'result_video_preview';
      video.setAttribute('aria-label', `Preview of converted ${formatName}`);
      previewWrap.append(video);
    } else {
      const img = el('img', 'result-preview-media');
      img.src = initialState.resultObjectUrl;
      img.alt = `Preview of converted ${formatName}`;
      img.dataset.testid = 'result_image_preview';
      previewWrap.append(img);
    }
  }
  card.append(previewWrap);

  const statsText = `${result.width}×${result.height} · ${formatFrameCount(result.frameCount)} · ${formatDuration(result.durationMs)} · ${formatBytes(result.fileSizeBytes)}`;
  const statsEl = el('p', 'result-stats', statsText);
  statsEl.dataset.testid = 'result_stats';
  card.append(statsEl);

  if (result.audioOmittedNotice) {
    const noticeEl = el('p', 'audio-notice', result.audioOmittedNotice);
    noticeEl.dataset.testid = 'audio_omitted_notice';
    card.append(noticeEl);
  }

  const saveBtn = makeButton(
    initialState.isSaved ? 'Saved' : 'Save',
    'primary-button',
    () => controller.saveResult(),
    { testId: 'save_button' },
  );

  const primaryRow = el('div', 'action-grid');
  primaryRow.append(
    saveBtn,
    makeButton('Share', 'primary-button', () => void controller.shareResult(), {
      testId: 'share_button',
    }),
  );

  const secondaryRow = el('div', 'action-grid');
  secondaryRow.append(
    makeButton('Edit Settings', 'outlined-button', () => controller.editSettings(), {
      testId: 'edit_settings_button',
    }),
    makeButton('New Video', 'outlined-button', () => controller.newVideo(), {
      testId: 'new_video_button',
    }),
  );

  card.append(primaryRow, secondaryRow);

  return {
    element: card,
    update: (state: AppState) => {
      saveBtn.textContent = state.isSaved ? 'Saved' : 'Save';
    },
  };
}
