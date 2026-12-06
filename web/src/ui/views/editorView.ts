// SPDX-License-Identifier: GPL-3.0-or-later

import {
  getFormatCapabilityNote,
  isFormatSupported,
  isWebmCodecSupported,
} from '../../media/capabilities';
import {
  FORMAT_META,
  RESOLUTION_PRESETS,
  type AppState,
  type OutputFormat,
  type WebmCodec,
} from '../../types';
import { MIN_CLIP_MS, TRIM_STEP_MS, type AppController } from '../appController';
import { el, makeButton, makeSwitchRow, type ViewHandle } from '../dom';
import { formatBytes, formatDuration } from '../formatters';

/** Handle returned by {@link createEditorView} adding programmatic format button focus. */
export interface EditorViewHandle extends ViewHandle {
  focusFormat(format: OutputFormat): void;
}

/** Builds the Editor stage using direct typed element references for live control updates. */
export function createEditorView(
  initialState: AppState,
  controller: AppController,
  openFilePicker: () => void,
  onFormatSelectRequested: (format: OutputFormat) => void,
): EditorViewHandle {
  const info = initialState.videoInfo;
  const settings = initialState.settings;
  const estimate = initialState.estimate;
  if (!info || !settings || !estimate) {
    return {
      element: el('div'),
      update: () => undefined,
      focusFormat: () => undefined,
    };
  }

  const wrapper = el('section', 'stack editor-stack');

  // Source Video Card
  const sourceCard = el('div', 'card source-card');
  const thumbBox = el('div', 'thumb-box');
  if (initialState.previewThumbnailUrl) {
    const img = el('img', 'thumb-img');
    img.src = initialState.previewThumbnailUrl;
    img.alt = `Preview thumbnail of ${info.displayName}`;
    thumbBox.append(img);
  } else {
    thumbBox.textContent = 'VIDEO';
  }

  const metaCol = el('div', 'source-meta');
  metaCol.append(el('div', 'source-name', info.displayName));
  const sizePart = info.fileSizeBytes ? ` · ${formatBytes(info.fileSizeBytes)}` : '';
  metaCol.append(
    el(
      'p',
      'source-submeta',
      `${info.width}×${info.height} · ${formatDuration(info.durationMs)}${sizePart}`,
    ),
  );
  const changeRow = el('div', 'inline-actions');
  changeRow.append(
    makeButton('Change Video', 'text-button compact', openFilePicker, {
      testId: 'change_video_button',
    }),
  );
  metaCol.append(changeRow);
  sourceCard.append(thumbBox, metaCol);

  // Format Selector
  const formatSection = el('div', 'section-block');
  formatSection.append(el('h2', 'section-heading', 'Output Format'));
  const segGroup = el('div', 'segmented-group');
  segGroup.role = 'group';
  segGroup.setAttribute('aria-label', 'Output Format');

  const formatButtons = new Map<OutputFormat, HTMLButtonElement>();
  const capabilityNotes: string[] = [];
  (['GIF', 'WEBP', 'WEBM'] as const).forEach((fmt) => {
    const supported = isFormatSupported(fmt, initialState.capabilities);
    const note = getFormatCapabilityNote(fmt, initialState.capabilities);
    if (note) capabilityNotes.push(note);
    const btn = makeButton(
      FORMAT_META[fmt].displayName,
      `segmented-button${settings.format === fmt ? ' is-selected' : ''}`,
      () => {
        onFormatSelectRequested(fmt);
        controller.selectFormat(fmt);
      },
      {
        testId: `format_${fmt}`,
        ariaLabel: `Output format ${FORMAT_META[fmt].displayName}`,
        disabled: !supported,
        pressed: settings.format === fmt,
      },
    );
    formatButtons.set(fmt, btn);
    segGroup.append(btn);
  });
  formatSection.append(segGroup);
  if (capabilityNotes.length > 0) {
    const noteEl = el('p', 'capability-note', capabilityNotes.join(' '));
    noteEl.dataset.testid = 'capability_note';
    formatSection.append(noteEl);
  }

  // Trim Card
  const trimCard = el('div', 'card section-card');
  const trimHeader = el('div', 'card-header-row');
  trimHeader.append(el('h2', 'section-heading', 'Trim Clip'));
  const trimReadout = el('span', 'value-pill');
  trimReadout.dataset.testid = 'trim_range_readout';
  trimHeader.append(trimReadout);

  const trimSliders = el('div', 'trim-sliders');
  const startLabel = el('label', 'range-field');
  startLabel.append(el('span', 'range-caption', 'Start'));
  const startRange = el('input', 'range-input');
  startRange.type = 'range';
  startRange.min = '0';
  startRange.max = String(info.durationMs);
  startRange.step = '1';
  startRange.value = String(settings.startMs);
  startRange.dataset.testid = 'trim_start_slider';
  startRange.setAttribute('aria-label', 'Trim start time');
  startRange.addEventListener('input', () => {
    const val = Number(startRange.value);
    const currentEnd = controller.getState().settings?.endMs ?? info.durationMs;
    const minGap = info.durationMs > MIN_CLIP_MS ? MIN_CLIP_MS : 0;
    const clampedStart = Math.min(val, Math.max(0, currentEnd - minGap));
    controller.updateSettings({ startMs: clampedStart });
  });
  startLabel.append(startRange);

  const endLabel = el('label', 'range-field');
  endLabel.append(el('span', 'range-caption', 'End'));
  const endRange = el('input', 'range-input');
  endRange.type = 'range';
  endRange.min = '0';
  endRange.max = String(info.durationMs);
  endRange.step = '1';
  endRange.value = String(settings.endMs);
  endRange.dataset.testid = 'trim_end_slider';
  endRange.setAttribute('aria-label', 'Trim end time');
  endRange.addEventListener('input', () => {
    const val = Number(endRange.value);
    const currentStart = controller.getState().settings?.startMs ?? 0;
    const minGap = info.durationMs > MIN_CLIP_MS ? MIN_CLIP_MS : 0;
    const clampedEnd = Math.max(val, Math.min(info.durationMs, currentStart + minGap));
    controller.updateSettings({ endMs: clampedEnd });
  });
  endLabel.append(endRange);
  trimSliders.append(startLabel, endLabel);

  const trimStartDecBtn = makeButton(
    'Start -0.5s',
    'outlined-button compact',
    () => controller.stepTrim('start', -TRIM_STEP_MS),
    { testId: 'trim_start_dec', ariaLabel: 'Decrease start time by 0.5 seconds' },
  );
  const trimStartIncBtn = makeButton(
    'Start +0.5s',
    'outlined-button compact',
    () => controller.stepTrim('start', TRIM_STEP_MS),
    { testId: 'trim_start_inc', ariaLabel: 'Increase start time by 0.5 seconds' },
  );
  const trimEndDecBtn = makeButton(
    'End -0.5s',
    'outlined-button compact',
    () => controller.stepTrim('end', -TRIM_STEP_MS),
    { testId: 'trim_end_dec', ariaLabel: 'Decrease end time by 0.5 seconds' },
  );
  const trimEndIncBtn = makeButton(
    'End +0.5s',
    'outlined-button compact',
    () => controller.stepTrim('end', TRIM_STEP_MS),
    { testId: 'trim_end_inc', ariaLabel: 'Increase end time by 0.5 seconds' },
  );
  const trimButtons = el('div', 'chip-row');
  trimButtons.append(trimStartDecBtn, trimStartIncBtn, trimEndDecBtn, trimEndIncBtn);
  trimCard.append(trimHeader, trimSliders, trimButtons);

  // Resolution, FPS & Quality Card
  const qualityCard = el('div', 'card section-card');
  const resHeader = el('div', 'card-header-row');
  resHeader.append(el('h2', 'section-heading', 'Resolution'));
  const resReadout = el('span', 'value-pill');
  resReadout.dataset.testid = 'resolution_readout';
  resHeader.append(resReadout);

  const presetRow = el('div', 'chip-row');
  presetRow.dataset.testid = 'resolution_presets';
  const presetChips: Array<{ dimKey: string; button: HTMLButtonElement }> = [];
  RESOLUTION_PRESETS.forEach((preset) => {
    const dimKey = String(preset.maxDimensionPx ?? 'original');
    const chip = makeButton(
      preset.label,
      'filter-chip',
      () => controller.updateSettings({ maxDimensionPx: preset.maxDimensionPx }),
      {
        testId: `preset_${dimKey}`,
        ariaLabel: `Resolution preset ${preset.label}`,
        pressed: settings.maxDimensionPx === preset.maxDimensionPx,
      },
    );
    chip.dataset.dim = dimKey;
    presetChips.push({ dimKey, button: chip });
    presetRow.append(chip);
  });

  const fpsHeader = el('div', 'card-header-row');
  fpsHeader.append(el('h2', 'section-heading', 'Frame Rate'));
  const fpsReadout = el('span', 'value-pill');
  fpsReadout.dataset.testid = 'fps_readout';
  fpsHeader.append(fpsReadout);

  const fpsSlider = el('input', 'range-input');
  fpsSlider.type = 'range';
  fpsSlider.min = '1';
  fpsSlider.max = settings.format === 'WEBM' ? '60' : '30';
  fpsSlider.step = '1';
  fpsSlider.value = String(settings.fps);
  fpsSlider.dataset.testid = 'fps_slider';
  fpsSlider.setAttribute('aria-label', 'Frame rate');
  fpsSlider.addEventListener('input', () => {
    controller.updateSettings({ fps: Number(fpsSlider.value) });
  });

  qualityCard.append(resHeader, presetRow, fpsHeader, fpsSlider);

  let qReadout: HTMLElement | null = null;
  let qSlider: HTMLInputElement | null = null;
  if (settings.format !== 'GIF') {
    const qHeader = el('div', 'card-header-row');
    qHeader.append(el('h2', 'section-heading', 'Quality'));
    qReadout = el('span', 'value-pill');
    qReadout.dataset.testid = 'quality_readout';
    qHeader.append(qReadout);

    qSlider = el('input', 'range-input');
    qSlider.type = 'range';
    qSlider.min = '20';
    qSlider.max = '100';
    qSlider.step = '5';
    qSlider.value = String(settings.quality);
    qSlider.dataset.testid = 'quality_slider';
    qSlider.setAttribute('aria-label', 'Quality');
    qSlider.addEventListener('input', () => {
      if (qSlider) {
        controller.updateSettings({ quality: Number(qSlider.value) });
      }
    });

    qualityCard.append(qHeader, qSlider);
  }

  // Format Options Card
  const optionsCard = el('div', 'card section-card');
  optionsCard.append(
    el('h2', 'section-heading', `${FORMAT_META[settings.format].displayName} Options`),
  );

  let loopSwitch: HTMLInputElement | null = null;
  if (settings.format === 'GIF' || settings.format === 'WEBP') {
    const loopControl = makeSwitchRow({
      id: 'opt-loop-infinitely',
      title: 'Loop infinitely',
      subtitle: 'Play continuously instead of stopping after 1 loop',
      checked: settings.loopCount === 0,
      testId: 'loop_switch',
      onChange: (checked) => controller.updateSettings({ loopCount: checked ? 0 : 1 }),
    });
    loopSwitch = loopControl.input;
    optionsCard.append(loopControl.row);
  }

  let ditherSwitch: HTMLInputElement | null = null;
  let audioSwitch: HTMLInputElement | null = null;
  const codecChips: Array<{ codec: WebmCodec; button: HTMLButtonElement }> = [];

  if (settings.format === 'GIF') {
    const ditherControl = makeSwitchRow({
      id: 'opt-dithering',
      title: 'Floyd-Steinberg dithering',
      subtitle: 'Reduces color banding on smooth gradients',
      checked: settings.dither,
      testId: 'dither_switch',
      onChange: (checked) => controller.updateSettings({ dither: checked }),
    });
    ditherSwitch = ditherControl.input;
    optionsCard.append(ditherControl.row);
  } else if (settings.format === 'WEBM') {
    optionsCard.append(el('span', 'field-label', 'Video Codec'));
    const codecRow = el('div', 'chip-row');
    (['VP8', 'VP9'] as const).forEach((codec: WebmCodec) => {
      const supported = isWebmCodecSupported(codec, initialState.capabilities);
      const desc = codec === 'VP8' ? 'VP8 (Broad compatibility)' : 'VP9 (Smaller files)';
      const chip = makeButton(
        codec,
        'filter-chip',
        () => controller.updateSettings({ webmCodec: codec }),
        {
          testId: `codec_${codec}`,
          ariaLabel: `WebM codec ${desc}`,
          disabled: !supported,
          pressed: settings.webmCodec === codec,
        },
      );
      chip.dataset.codec = codec;
      codecChips.push({ codec, button: chip });
      codecRow.append(chip);
    });
    const audioControl = makeSwitchRow({
      id: 'opt-include-audio',
      title: 'Include audio',
      subtitle: info.hasAudio
        ? 'Keep audio track in WebM when supported'
        : 'Source video has no audio track',
      checked: settings.includeAudio && info.hasAudio,
      disabled: !info.hasAudio,
      testId: 'include_audio_switch',
      onChange: (checked) => controller.updateSettings({ includeAudio: checked }),
    });
    audioSwitch = audioControl.input;
    optionsCard.append(codecRow, audioControl.row);
  }

  const warningCard = el('div', 'warning-card');
  warningCard.dataset.testid = 'playback_performance_warning';
  warningCard.setAttribute('aria-live', 'polite');
  warningCard.innerHTML =
    '<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><path fill="currentColor" d="M1 21h22L12 2zm12-3h-2v-2h2zm0-4h-2v-4h2z"/></svg>';
  warningCard.append(
    el(
      'span',
      'warning-text',
      'High resolution, frame rate, or quality settings create larger files that may stutter or play back slowly in some apps.',
    ),
  );

  const convertBtn = makeButton(
    `Convert to ${FORMAT_META[settings.format].displayName}`,
    'primary-button full-width convert-cta',
    () => void controller.startConversion(),
    { testId: 'convert_button' },
  );

  wrapper.append(
    sourceCard,
    formatSection,
    trimCard,
    qualityCard,
    optionsCard,
    warningCard,
    convertBtn,
  );

  function update(state: AppState): void {
    const nextInfo = state.videoInfo;
    const nextSettings = state.settings;
    const nextEstimate = state.estimate;
    if (!nextInfo || !nextSettings || !nextEstimate) return;

    const clipMs = Math.max(0, nextSettings.endMs - nextSettings.startMs);
    trimReadout.textContent = `${formatDuration(nextSettings.startMs)} – ${formatDuration(nextSettings.endMs)} (${formatDuration(clipMs)})`;
    startRange.value = String(nextSettings.startMs);
    endRange.value = String(nextSettings.endMs);

    trimStartDecBtn.disabled = nextSettings.startMs <= 0;
    trimStartIncBtn.disabled = nextSettings.startMs + MIN_CLIP_MS >= nextSettings.endMs;
    trimEndDecBtn.disabled = nextSettings.endMs - MIN_CLIP_MS <= nextSettings.startMs;
    trimEndIncBtn.disabled = nextSettings.endMs >= nextInfo.durationMs;

    resReadout.textContent = `${nextEstimate.width}×${nextEstimate.height}`;
    const expectedDim =
      nextSettings.maxDimensionPx === null ? 'original' : String(nextSettings.maxDimensionPx);
    for (const { dimKey, button } of presetChips) {
      const active = dimKey === expectedDim;
      button.classList.toggle('is-selected', active);
      button.setAttribute('aria-pressed', String(active));
    }

    fpsReadout.textContent = `${nextSettings.fps} fps`;
    fpsSlider.value = String(nextSettings.fps);

    if (qReadout && qSlider) {
      qReadout.textContent = `${nextSettings.quality}%`;
      qSlider.value = String(nextSettings.quality);
    }

    for (const { codec, button } of codecChips) {
      const active = codec === nextSettings.webmCodec;
      button.classList.toggle('is-selected', active);
      button.setAttribute('aria-pressed', String(active));
    }

    warningCard.hidden = !nextEstimate.hasPlaybackPerformanceWarning;

    if (loopSwitch) loopSwitch.checked = nextSettings.loopCount === 0;
    if (ditherSwitch) ditherSwitch.checked = nextSettings.dither;
    if (audioSwitch) audioSwitch.checked = nextSettings.includeAudio && nextInfo.hasAudio;
  }

  update(initialState);

  return {
    element: wrapper,
    update,
    focusFormat: (format: OutputFormat) => {
      formatButtons.get(format)?.focus();
    },
  };
}
