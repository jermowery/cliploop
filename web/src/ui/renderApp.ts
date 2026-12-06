// SPDX-License-Identifier: GPL-3.0-or-later

import {
  getFormatCapabilityNote,
  isFormatSupported,
  isWebmCodecSupported,
} from '../media/capabilities';
import {
  APP_TITLE_VERSION,
  FORMAT_META,
  RESOLUTION_PRESETS,
  type AppState,
  type DiscardConfirmation,
  type OutputFormat,
  type WebmCodec,
} from '../types';
import type { AppController } from './appController';
import { TRIM_STEP_MS } from './appController';
import { formatBytes, formatDuration, formatFrameCount, formatRemainingTime } from './formatters';

function el<K extends keyof HTMLElementTagNameMap>(
  tag: K,
  className?: string,
  textContent?: string,
): HTMLElementTagNameMap[K] {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (textContent !== undefined) node.textContent = textContent;
  return node;
}

function makeButton(
  label: string,
  className: string,
  onClick: () => void,
  options?: {
    testId?: string;
    ariaLabel?: string;
    disabled?: boolean;
    pressed?: boolean;
  },
): HTMLButtonElement {
  const button = el('button', className, label);
  button.type = 'button';
  if (options?.testId) button.dataset.testid = options.testId;
  if (options?.ariaLabel) button.setAttribute('aria-label', options.ariaLabel);
  if (options?.disabled) button.disabled = true;
  if (options?.pressed !== undefined) button.setAttribute('aria-pressed', String(options.pressed));
  button.addEventListener('click', onClick);
  return button;
}

function makeSwitchRow(params: {
  id: string;
  title: string;
  subtitle: string;
  checked: boolean;
  disabled?: boolean;
  testId: string;
  onChange: (checked: boolean) => void;
}): HTMLLabelElement {
  const row = el('label', 'switch-row');
  row.htmlFor = params.id;
  if (params.disabled) row.classList.add('is-disabled');

  const textCol = el('div', 'switch-copy');
  textCol.append(el('span', 'switch-title', params.title));
  textCol.append(el('span', 'switch-subtitle', params.subtitle));

  const input = el('input', 'switch-input');
  input.type = 'checkbox';
  input.role = 'switch';
  input.id = params.id;
  input.checked = params.checked;
  input.disabled = Boolean(params.disabled);
  input.dataset.testid = params.testId;
  input.addEventListener('change', () => params.onChange(input.checked));

  const track = el('span', 'switch-track');
  track.setAttribute('aria-hidden', 'true');

  row.append(textCol, input, track);
  return row;
}

function openNativeDialog(dialog: HTMLDialogElement): void {
  if (dialog.open) return;
  if (typeof dialog.showModal === 'function') {
    dialog.showModal();
  } else {
    dialog.setAttribute('open', '');
  }
}

function closeNativeDialog(dialog: HTMLDialogElement): void {
  if (!dialog.open && !dialog.hasAttribute('open')) return;
  if (typeof dialog.close === 'function') {
    dialog.close();
  } else {
    dialog.removeAttribute('open');
  }
}

function getDiscardCopy(
  confirmation: DiscardConfirmation,
  format: OutputFormat,
): { title: string; body: string; confirmLabel: string; dismissLabel: string } {
  const formatName = FORMAT_META[format].displayName;
  switch (confirmation) {
    case 'CANCEL_CONVERSION':
      return {
        title: 'Cancel conversion?',
        body: `Your ${formatName} conversion is still in progress. Stopping now will discard the unfinished output.`,
        confirmLabel: 'Stop Conversion',
        dismissLabel: 'Keep Converting',
      };
    case 'DISCARD_UNSAVED_RESULT_TO_EDITOR':
      return {
        title: `Discard unsaved ${formatName}?`,
        body: `You haven't downloaded this ${formatName} yet. Going back to edit settings will discard it.`,
        confirmLabel: 'Discard',
        dismissLabel: 'Stay',
      };
    case 'DISCARD_UNSAVED_RESULT_TO_HOME':
      return {
        title: `Discard unsaved ${formatName}?`,
        body: `You haven't downloaded this ${formatName} yet. Choosing a new video will discard it.`,
        confirmLabel: 'Discard',
        dismissLabel: 'Stay',
      };
    case 'LEAVE_EDITOR':
      return {
        title: 'Leave editor?',
        body: 'Your selected video and trim or encoding changes will be lost if you go back.',
        confirmLabel: 'Leave',
        dismissLabel: 'Keep Editing',
      };
    default: {
      const exhaustive: never = confirmation;
      return exhaustive;
    }
  }
}

function getRenderKey(state: AppState): string {
  if (state.showLicensesView) return 'LICENSES';
  if (state.stage === 'EDITOR' && state.settings && state.videoInfo) {
    return [
      'EDITOR',
      state.videoInfo.displayName,
      state.videoInfo.durationMs,
      state.settings.format,
      state.capabilities.webpEncodeSupported,
      state.capabilities.webmSupported,
      state.capabilities.webmVp8Supported,
      state.capabilities.webmVp9Supported,
    ].join('|');
  }
  return state.stage;
}

function buildExternalLinks(container: HTMLElement): void {
  const srcLink = el('a', 'text-button', 'Source Code');
  srcLink.href = 'https://github.com/jermowery/cliploop';
  srcLink.target = '_blank';
  srcLink.rel = 'noopener noreferrer';
  const privLink = el('a', 'text-button', 'Privacy Policy');
  privLink.href = 'https://mowery.dev/cliploop/privacy-policy.html';
  privLink.target = '_blank';
  privLink.rel = 'noopener noreferrer';
  container.append(srcLink, privLink);
}

export function mountClipLoopApp(root: HTMLElement, controller: AppController): () => void {
  root.replaceChildren();

  const shell = el('div', 'app-shell');

  // Whole-app drag and drop with depth counter to avoid child-element flicker.
  let dragDepth = 0;
  shell.addEventListener('dragenter', (event) => {
    if (!event.dataTransfer?.types.includes('Files')) return;
    event.preventDefault();
    if (controller.getState().stage === 'CONVERTING') return;
    dragDepth++;
    shell.classList.add('is-drag-over');
  });
  shell.addEventListener('dragover', (event) => {
    if (!event.dataTransfer?.types.includes('Files')) return;
    event.preventDefault();
  });
  shell.addEventListener('dragleave', () => {
    dragDepth = Math.max(0, dragDepth - 1);
    if (dragDepth === 0) {
      shell.classList.remove('is-drag-over');
    }
  });
  shell.addEventListener('drop', (event) => {
    event.preventDefault();
    dragDepth = 0;
    shell.classList.remove('is-drag-over');
    if (controller.getState().stage === 'CONVERTING') return;
    const dropped = event.dataTransfer?.files?.[0];
    if (dropped) {
      void controller.selectVideoFile(dropped);
    }
  });

  // Persistent header nodes (never replaced on progress/slider updates).
  const header = el('header', 'app-bar');
  const headerInner = el('div', 'app-bar-inner');
  const navSlot = el('div', 'app-bar-slot');
  const backBtn = makeButton('', 'icon-button', () => controller.navigateBack(), {
    testId: 'top_bar_back_button',
    ariaLabel: 'Back',
  });
  backBtn.innerHTML =
    '<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><path fill="currentColor" d="M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20z"/></svg>';
  backBtn.hidden = true;
  navSlot.append(backBtn);

  const titleEl = el('h1', 'app-bar-title', 'ClipLoop');
  const actionSlot = el('div', 'app-bar-actions');
  const offlineBadge = el('span', 'offline-badge', '100% Offline');
  offlineBadge.dataset.testid = 'offline_badge';
  const aboutBtn = makeButton('', 'icon-button', () => controller.openAboutModal(), {
    testId: 'about_button',
    ariaLabel: 'About and License',
  });
  aboutBtn.innerHTML =
    '<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true"><path fill="currentColor" d="M11 7h2v2h-2zm0 4h2v6h-2zm1-9C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2m0 18c-4.41 0-8-3.59-8-8s3.59-8 8-8 8 3.59 8 8-3.59 8-8 8"/></svg>';

  actionSlot.append(offlineBadge, aboutBtn);
  headerInner.append(navSlot, titleEl, actionSlot);
  header.append(headerInner);

  const fileInput = el('input', 'sr-only');
  fileInput.type = 'file';
  fileInput.accept = 'video/*';
  fileInput.tabIndex = -1;
  fileInput.setAttribute('aria-hidden', 'true');
  fileInput.dataset.testid = 'video_file_input';
  fileInput.addEventListener('change', () => {
    const file = fileInput.files?.[0];
    fileInput.value = '';
    if (file) {
      void controller.selectVideoFile(file);
    }
  });

  const main = el('main', 'app-main');

  // Persistent error banner.
  const errorBanner = el('div', 'error-banner');
  errorBanner.role = 'alert';
  errorBanner.dataset.testid = 'error_banner';
  errorBanner.hidden = true;
  const errorBannerText = el('span', 'error-banner-text');
  const dismissErrorBtn = makeButton('Dismiss', 'text-button', () => controller.dismissError(), {
    ariaLabel: 'Dismiss error',
    testId: 'dismiss_error_button',
  });
  errorBanner.append(errorBannerText, dismissErrorBtn);

  // Persistent SW update banner (only visible when update waiting & not converting).
  const updateBanner = el('div', 'update-banner');
  updateBanner.role = 'status';
  updateBanner.dataset.testid = 'sw_update_banner';
  updateBanner.hidden = true;
  updateBanner.append(el('span', 'update-banner-text', 'A new version of ClipLoop is ready.'));
  updateBanner.append(
    makeButton('Reload', 'text-button', () => controller.applySwUpdate(), {
      testId: 'sw_reload_button',
    }),
  );

  const stageContainer = el('div', 'stage-container');
  main.append(updateBanner, errorBanner, stageContainer);

  // Persistent bottom Estimated Output Bar.
  const bottomBar = el('div', 'estimated-bar');
  bottomBar.dataset.testid = 'estimated_size_bar';
  bottomBar.hidden = true;
  const bottomInner = el('div', 'estimated-bar-inner');
  const bottomLeft = el('div', 'estimated-bar-copy');
  bottomLeft.append(el('span', 'estimated-label', 'Estimated output'));
  const bottomDetails = el('span', 'estimated-details');
  bottomLeft.append(bottomDetails);
  const bottomSize = el('span', 'estimated-size');
  bottomSize.dataset.testid = 'estimated_size_value';
  bottomInner.append(bottomLeft, bottomSize);
  bottomBar.append(bottomInner);

  // Persistent snackbar.
  const snackbar = el('div', 'snackbar');
  snackbar.role = 'status';
  snackbar.setAttribute('aria-live', 'polite');
  snackbar.dataset.testid = 'snackbar';
  snackbar.hidden = true;
  const snackbarText = el('span');
  const snackbarDismiss = makeButton('OK', 'snackbar-dismiss', () => controller.dismissSnackbar(), {
    ariaLabel: 'Dismiss notification',
  });
  snackbar.append(snackbarText, snackbarDismiss);

  // Persistent native <dialog> for About.
  const aboutDialog = el('dialog', 'modal-dialog');
  aboutDialog.dataset.testid = 'about_dialog';
  aboutDialog.setAttribute('aria-labelledby', 'about-dialog-title');
  aboutDialog.setAttribute('aria-describedby', 'about-dialog-desc');
  const aboutTitle = el('h2', 'modal-title', APP_TITLE_VERSION);
  aboutTitle.id = 'about-dialog-title';
  const aboutDesc = el(
    'p',
    'body-text',
    '100% offline video converter for Animated GIF, Animated WebP, and WebM. Zero ads, zero analytics, zero telemetry, and zero uploads.',
  );
  aboutDesc.id = 'about-dialog-desc';
  const aboutLinks = el('div', 'chip-row');
  buildExternalLinks(aboutLinks);
  const aboutActions = el('div', 'modal-actions');
  aboutActions.append(
    makeButton(
      'Open Source Licenses',
      'outlined-button',
      () => {
        lastFocusedBeforeDialog = null;
        controller.openLicensesView();
      },
      { testId: 'open_licenses_button' },
    ),
    makeButton('Close', 'text-button', () => controller.closeAboutModal(), {
      testId: 'close_about_button',
    }),
  );
  aboutDialog.append(
    aboutTitle,
    aboutDesc,
    el('p', 'section-heading', 'License: GNU GPL v3.0 or later (GPL-3.0-or-later)'),
    el(
      'p',
      'muted-text',
      'Includes Kotlin/Wasm standard library (Apache License 2.0) and Workbox offline service worker runtime (MIT License).',
    ),
    aboutLinks,
    aboutActions,
  );
  aboutDialog.addEventListener('cancel', (event) => {
    event.preventDefault();
    controller.closeAboutModal();
  });
  aboutDialog.addEventListener('close', () => {
    if (prevAboutOpen) {
      prevAboutOpen = false;
      controller.closeAboutModal();
    }
  });

  // Persistent native <dialog> for Discard Confirmation (never torn down during progress ticks).
  const discardDialog = el('dialog', 'modal-dialog');
  discardDialog.setAttribute('role', 'alertdialog');
  discardDialog.dataset.testid = 'discard_confirmation_dialog';
  discardDialog.setAttribute('aria-labelledby', 'discard-dialog-title');
  discardDialog.setAttribute('aria-describedby', 'discard-dialog-body');
  const discardTitle = el('h2', 'modal-title');
  discardTitle.id = 'discard-dialog-title';
  const discardBody = el('p', 'body-text');
  discardBody.id = 'discard-dialog-body';
  const discardDismissBtn = makeButton(
    'Cancel',
    'text-button',
    () => controller.dismissConfirmation(),
    {
      testId: 'dismiss_discard_button',
    },
  );
  const discardConfirmBtn = makeButton(
    'Confirm',
    'text-button danger-text',
    () => controller.confirmDiscard(),
    { testId: 'confirm_discard_button' },
  );
  const discardActions = el('div', 'modal-actions');
  discardActions.append(discardDismissBtn, discardConfirmBtn);
  discardDialog.append(discardTitle, discardBody, discardActions);
  discardDialog.addEventListener('cancel', (event) => {
    event.preventDefault();
    controller.dismissConfirmation();
  });
  discardDialog.addEventListener('close', () => {
    if (prevConfirmation !== null) {
      prevConfirmation = null;
      controller.dismissConfirmation();
    }
  });

  shell.append(header, fileInput, main, bottomBar, snackbar, aboutDialog, discardDialog);
  root.append(shell);

  let currentRenderKey = '';
  let showFullGpl = false;
  let showFullApache = false;
  let showFullWorkbox = false;

  let prevBackLabel = '';
  let prevTitle = 'ClipLoop';
  let prevOffline: boolean | null = null;
  let prevErrorMessage: string | null = null;
  let prevSnackbarMessage: string | null = null;
  let prevAboutOpen = false;
  let prevConfirmation: DiscardConfirmation | null = null;
  let lastFocusedBeforeDialog: HTMLElement | null = null;
  let pendingFormatFocus: OutputFormat | null = null;

  const openFilePicker = () => {
    fileInput.click();
  };

  function updateHeader(state: AppState): void {
    const showBack = state.showLicensesView || state.stage !== 'HOME';
    backBtn.hidden = !showBack;
    if (showBack) {
      const backLabel = state.showLicensesView
        ? 'Back'
        : state.stage === 'RESULT'
          ? 'Back to edit settings'
          : state.stage === 'CONVERTING'
            ? 'Cancel conversion and go back'
            : state.stage === 'LOADING_VIDEO'
              ? 'Cancel loading and go back'
              : 'Back to home';
      if (backLabel !== prevBackLabel) {
        prevBackLabel = backLabel;
        backBtn.setAttribute('aria-label', backLabel);
      }
    }

    const nextTitle = state.showLicensesView ? 'Open Source Licenses' : 'ClipLoop';
    if (nextTitle !== prevTitle) {
      prevTitle = nextTitle;
      titleEl.textContent = nextTitle;
    }

    if (state.isOffline !== prevOffline) {
      prevOffline = state.isOffline;
      offlineBadge.textContent = state.isOffline ? 'Offline Mode' : '100% Offline';
      offlineBadge.classList.toggle('is-offline', state.isOffline);
    }
  }

  function updateBannersAndBars(state: AppState): void {
    updateBanner.hidden = !(state.swUpdateAvailable && state.stage !== 'CONVERTING');

    if (state.errorMessage !== prevErrorMessage) {
      prevErrorMessage = state.errorMessage;
      if (state.errorMessage) {
        errorBannerText.textContent = state.errorMessage;
        errorBanner.hidden = false;
      } else {
        errorBanner.hidden = true;
      }
    }

    if (state.snackbarMessage !== prevSnackbarMessage) {
      prevSnackbarMessage = state.snackbarMessage;
      if (state.snackbarMessage) {
        snackbarText.textContent = state.snackbarMessage;
        snackbar.hidden = false;
      } else {
        snackbar.hidden = true;
      }
    }

    if (!state.showLicensesView && state.stage === 'EDITOR' && state.estimate) {
      bottomDetails.textContent = `${state.estimate.width}×${state.estimate.height} · ${formatFrameCount(state.estimate.frameCount)} · Approx.`;
      bottomSize.textContent = `~${formatBytes(state.estimate.estimatedBytes)}`;
      bottomBar.hidden = false;
    } else {
      bottomBar.hidden = true;
    }
  }

  function updateDialogs(state: AppState): void {
    if (state.showAboutModal !== prevAboutOpen) {
      prevAboutOpen = state.showAboutModal;
      if (state.showAboutModal) {
        lastFocusedBeforeDialog =
          document.activeElement instanceof HTMLElement ? document.activeElement : null;
        openNativeDialog(aboutDialog);
      } else {
        closeNativeDialog(aboutDialog);
        if (lastFocusedBeforeDialog?.isConnected) {
          lastFocusedBeforeDialog.focus();
        }
        lastFocusedBeforeDialog = null;
      }
    }

    if (state.pendingConfirmation !== prevConfirmation) {
      prevConfirmation = state.pendingConfirmation;
      if (state.pendingConfirmation) {
        lastFocusedBeforeDialog =
          document.activeElement instanceof HTMLElement ? document.activeElement : null;
        const format = state.result?.format ?? state.settings?.format ?? 'GIF';
        const copy = getDiscardCopy(state.pendingConfirmation, format);
        discardTitle.textContent = copy.title;
        discardBody.textContent = copy.body;
        discardDismissBtn.textContent = copy.dismissLabel;
        discardConfirmBtn.textContent = copy.confirmLabel;
        openNativeDialog(discardDialog);
      } else {
        closeNativeDialog(discardDialog);
        if (lastFocusedBeforeDialog?.isConnected) {
          lastFocusedBeforeDialog.focus();
        }
        lastFocusedBeforeDialog = null;
      }
    }
  }

  function buildHomeSection(): HTMLElement {
    const wrapper = el('section', 'stack');

    const heroCard = el('div', 'card hero-card');
    const iconBadge = el('div', 'hero-icon');
    iconBadge.setAttribute('aria-hidden', 'true');
    iconBadge.innerHTML =
      '<svg viewBox="0 0 24 24" width="32" height="32"><path fill="currentColor" d="M18.6 6.62c-1.44 0-2.8.56-3.77 1.53L12 10.66 10.48 12l.01.01-1.99 1.77c-.6.6-1.41.94-2.27.94-1.79 0-3.23-1.44-3.23-3.23s1.44-3.23 3.23-3.23c.86 0 1.67.34 2.27.94l.99.88 1.5-1.33-1.08-.96C9.1 7.18 7.75 6.62 6.23 6.62 3.34 6.62 1 8.96 1 11.85s2.34 5.23 5.23 5.23c1.52 0 2.88-.56 3.85-1.53L12 13.84l1.99 1.77c.97.97 2.33 1.53 3.85 1.53 2.89 0 5.23-2.34 5.23-5.23s-2.34-5.29-4.47-5.29m0 8.46c-.86 0-1.67-.34-2.27-.94l-1.99-1.77 1.99-1.77c.6-.6 1.41-.94 2.27-.94 1.79 0 3.23 1.44 3.23 3.23s-1.44 3.19-3.23 3.19"/></svg>';

    const headline = el('h2', 'hero-title', 'Convert Videos Offline');
    const description = el(
      'p',
      'hero-description',
      'Turn any video clip into an Animated GIF, Animated WebP, or WebM right on your device — no ads, no tracking, and zero internet access.',
    );
    const dropHint = el(
      'p',
      'drop-hint',
      'Drag & drop a video file anywhere here, or pick one from your device.',
    );

    const pickButton = makeButton(
      'Pick Video or Drop Here',
      'primary-button full-width',
      openFilePicker,
      {
        testId: 'pick_video_button',
      },
    );

    heroCard.append(iconBadge, headline, description, dropHint, pickButton);

    const tipCard = el('div', 'info-card');
    tipCard.append(
      el(
        'p',
        'info-card-text',
        '100% client-side encoding: ClipLoop processes frames inside your browser with Kotlin/Wasm and WebCodecs — your video never leaves your device.',
      ),
    );

    const licenseBtnRow = el('div', 'center-row');
    licenseBtnRow.append(
      makeButton(
        'Open Source Licenses (GPLv3)',
        'text-button',
        () => controller.openLicensesView(),
        { testId: 'home_licenses_button' },
      ),
    );

    wrapper.append(heroCard, tipCard, licenseBtnRow);
    return wrapper;
  }

  function buildLoadingSection(): HTMLElement {
    const card = el('section', 'card loading-card');
    card.role = 'status';
    card.setAttribute('aria-live', 'polite');
    const spinner = el('div', 'spinner');
    spinner.setAttribute('aria-hidden', 'true');
    card.append(spinner, el('p', 'loading-title', 'Inspecting video…'));
    return card;
  }

  function buildEditorSection(state: AppState): HTMLElement {
    const info = state.videoInfo;
    const settings = state.settings;
    const estimate = state.estimate;
    if (!info || !settings || !estimate) return el('div');

    const wrapper = el('section', 'stack editor-stack');

    // Source Video Card
    const sourceCard = el('div', 'card source-card');
    const thumbBox = el('div', 'thumb-box');
    if (state.previewThumbnailUrl) {
      const img = el('img', 'thumb-img');
      img.src = state.previewThumbnailUrl;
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

    const capabilityNotes: string[] = [];
    (['GIF', 'WEBP', 'WEBM'] as const).forEach((fmt) => {
      const supported = isFormatSupported(fmt, state.capabilities);
      const note = getFormatCapabilityNote(fmt, state.capabilities);
      if (note) capabilityNotes.push(note);
      segGroup.append(
        makeButton(
          FORMAT_META[fmt].displayName,
          `segmented-button${settings.format === fmt ? ' is-selected' : ''}`,
          () => {
            pendingFormatFocus = fmt;
            controller.selectFormat(fmt);
          },
          {
            testId: `format_${fmt}`,
            ariaLabel: `Output format ${FORMAT_META[fmt].displayName}`,
            disabled: !supported,
            pressed: settings.format === fmt,
          },
        ),
      );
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
      const minGap = info.durationMs > 100 ? 100 : 0;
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
      const minGap = info.durationMs > 100 ? 100 : 0;
      const clampedEnd = Math.max(val, Math.min(info.durationMs, currentStart + minGap));
      controller.updateSettings({ endMs: clampedEnd });
    });
    endLabel.append(endRange);
    trimSliders.append(startLabel, endLabel);

    const trimButtons = el('div', 'chip-row');
    trimButtons.append(
      makeButton(
        'Start -0.5s',
        'outlined-button compact',
        () => controller.stepTrim('start', -TRIM_STEP_MS),
        { testId: 'trim_start_dec', ariaLabel: 'Decrease start time by 0.5 seconds' },
      ),
      makeButton(
        'Start +0.5s',
        'outlined-button compact',
        () => controller.stepTrim('start', TRIM_STEP_MS),
        { testId: 'trim_start_inc', ariaLabel: 'Increase start time by 0.5 seconds' },
      ),
      makeButton(
        'End -0.5s',
        'outlined-button compact',
        () => controller.stepTrim('end', -TRIM_STEP_MS),
        { testId: 'trim_end_dec', ariaLabel: 'Decrease end time by 0.5 seconds' },
      ),
      makeButton(
        'End +0.5s',
        'outlined-button compact',
        () => controller.stepTrim('end', TRIM_STEP_MS),
        { testId: 'trim_end_inc', ariaLabel: 'Increase end time by 0.5 seconds' },
      ),
    );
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
    RESOLUTION_PRESETS.forEach((preset) => {
      const chip = makeButton(
        preset.label,
        'filter-chip',
        () => controller.updateSettings({ maxDimensionPx: preset.maxDimensionPx }),
        {
          testId: `preset_${preset.maxDimensionPx ?? 'original'}`,
          ariaLabel: `Resolution preset ${preset.label}`,
          pressed: settings.maxDimensionPx === preset.maxDimensionPx,
        },
      );
      chip.dataset.dim = String(preset.maxDimensionPx ?? 'original');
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

    if (settings.format !== 'GIF') {
      const qHeader = el('div', 'card-header-row');
      qHeader.append(el('h2', 'section-heading', 'Quality'));
      const qReadout = el('span', 'value-pill');
      qReadout.dataset.testid = 'quality_readout';
      qHeader.append(qReadout);

      const qSlider = el('input', 'range-input');
      qSlider.type = 'range';
      qSlider.min = '20';
      qSlider.max = '100';
      qSlider.step = '5';
      qSlider.value = String(settings.quality);
      qSlider.dataset.testid = 'quality_slider';
      qSlider.setAttribute('aria-label', 'Quality');
      qSlider.addEventListener('input', () => {
        controller.updateSettings({ quality: Number(qSlider.value) });
      });

      qualityCard.append(qHeader, qSlider);
    }

    // Format Options Card
    const optionsCard = el('div', 'card section-card');
    optionsCard.append(
      el('h2', 'section-heading', `${FORMAT_META[settings.format].displayName} Options`),
    );

    if (settings.format === 'GIF' || settings.format === 'WEBP') {
      optionsCard.append(
        makeSwitchRow({
          id: 'opt-loop-infinitely',
          title: 'Loop infinitely',
          subtitle: 'Play continuously instead of stopping after 1 loop',
          checked: settings.loopCount === 0,
          testId: 'loop_switch',
          onChange: (checked) => controller.updateSettings({ loopCount: checked ? 0 : 1 }),
        }),
      );
    }

    if (settings.format === 'GIF') {
      optionsCard.append(
        makeSwitchRow({
          id: 'opt-dithering',
          title: 'Floyd-Steinberg dithering',
          subtitle: 'Reduces color banding on smooth gradients',
          checked: settings.dither,
          testId: 'dither_switch',
          onChange: (checked) => controller.updateSettings({ dither: checked }),
        }),
      );
    } else if (settings.format === 'WEBM') {
      optionsCard.append(el('span', 'field-label', 'Video Codec'));
      const codecRow = el('div', 'chip-row');
      (['VP8', 'VP9'] as const).forEach((codec: WebmCodec) => {
        const supported = isWebmCodecSupported(codec, state.capabilities);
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
        codecRow.append(chip);
      });
      optionsCard.append(codecRow);
      optionsCard.append(
        makeSwitchRow({
          id: 'opt-include-audio',
          title: 'Include audio',
          subtitle: info.hasAudio
            ? 'Keep audio track in WebM when supported'
            : 'Source video has no audio track',
          checked: settings.includeAudio && info.hasAudio,
          disabled: !info.hasAudio,
          testId: 'include_audio_switch',
          onChange: (checked) => controller.updateSettings({ includeAudio: checked }),
        }),
      );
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
    return wrapper;
  }

  function patchEditorValues(state: AppState): void {
    const info = state.videoInfo;
    const settings = state.settings;
    const estimate = state.estimate;
    if (!info || !settings || !estimate) return;

    const trimReadout = stageContainer.querySelector<HTMLElement>(
      '[data-testid="trim_range_readout"]',
    );
    if (trimReadout) {
      const clipMs = Math.max(0, settings.endMs - settings.startMs);
      trimReadout.textContent = `${formatDuration(settings.startMs)} – ${formatDuration(settings.endMs)} (${formatDuration(clipMs)})`;
    }

    const startSlider = stageContainer.querySelector<HTMLInputElement>(
      '[data-testid="trim_start_slider"]',
    );
    if (startSlider) startSlider.value = String(settings.startMs);
    const endSlider = stageContainer.querySelector<HTMLInputElement>(
      '[data-testid="trim_end_slider"]',
    );
    if (endSlider) endSlider.value = String(settings.endMs);

    const setDisabled = (testId: string, disabled: boolean) => {
      const btn = stageContainer.querySelector<HTMLButtonElement>(`[data-testid="${testId}"]`);
      if (btn) btn.disabled = disabled;
    };
    setDisabled('trim_start_dec', settings.startMs <= 0);
    setDisabled('trim_start_inc', settings.startMs + 100 >= settings.endMs);
    setDisabled('trim_end_dec', settings.endMs - 100 <= settings.startMs);
    setDisabled('trim_end_inc', settings.endMs >= info.durationMs);

    const resReadout = stageContainer.querySelector<HTMLElement>(
      '[data-testid="resolution_readout"]',
    );
    if (resReadout) {
      resReadout.textContent = `${estimate.width}×${estimate.height}`;
    }

    stageContainer
      .querySelectorAll<HTMLButtonElement>('[data-testid^="preset_"]')
      .forEach((chip) => {
        const expected =
          settings.maxDimensionPx === null ? 'original' : String(settings.maxDimensionPx);
        const active = chip.dataset.dim === expected;
        chip.classList.toggle('is-selected', active);
        chip.setAttribute('aria-pressed', String(active));
      });

    const fpsReadout = stageContainer.querySelector<HTMLElement>('[data-testid="fps_readout"]');
    if (fpsReadout) {
      fpsReadout.textContent = `${settings.fps} fps`;
    }
    const fpsSlider = stageContainer.querySelector<HTMLInputElement>('[data-testid="fps_slider"]');
    if (fpsSlider) fpsSlider.value = String(settings.fps);

    const qReadout = stageContainer.querySelector<HTMLElement>('[data-testid="quality_readout"]');
    if (qReadout) {
      qReadout.textContent = `${settings.quality}%`;
    }
    const qSlider = stageContainer.querySelector<HTMLInputElement>(
      '[data-testid="quality_slider"]',
    );
    if (qSlider) qSlider.value = String(settings.quality);

    stageContainer
      .querySelectorAll<HTMLButtonElement>('[data-testid^="codec_"]')
      .forEach((chip) => {
        const active = chip.dataset.codec === settings.webmCodec;
        chip.classList.toggle('is-selected', active);
        chip.setAttribute('aria-pressed', String(active));
      });

    const warningCard = stageContainer.querySelector<HTMLElement>(
      '[data-testid="playback_performance_warning"]',
    );
    if (warningCard) {
      warningCard.hidden = !estimate.hasPlaybackPerformanceWarning;
    }

    const loopSwitch = stageContainer.querySelector<HTMLInputElement>(
      '[data-testid="loop_switch"]',
    );
    if (loopSwitch) loopSwitch.checked = settings.loopCount === 0;
    const ditherSwitch = stageContainer.querySelector<HTMLInputElement>(
      '[data-testid="dither_switch"]',
    );
    if (ditherSwitch) ditherSwitch.checked = settings.dither;
    const audioSwitch = stageContainer.querySelector<HTMLInputElement>(
      '[data-testid="include_audio_switch"]',
    );
    if (audioSwitch) audioSwitch.checked = settings.includeAudio && info.hasAudio;
  }

  function buildConvertingSection(state: AppState): HTMLElement {
    const formatName = FORMAT_META[state.settings?.format ?? 'GIF'].displayName;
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
    return card;
  }

  function patchConvertingValues(state: AppState): void {
    const progress = state.progress;
    const pct = Math.round((progress?.fraction ?? 0) * 100);
    const bar = stageContainer.querySelector<HTMLProgressElement>(
      '[data-testid="conversion_progress_bar"]',
    );
    if (bar) {
      bar.value = pct;
      bar.setAttribute('aria-valuetext', `${pct}%`);
    }

    const statusEl = stageContainer.querySelector<HTMLElement>(
      '[data-testid="conversion_status_text"]',
    );
    if (statusEl) {
      const text = progress?.statusText || 'Preparing frames…';
      statusEl.textContent = `${pct}% · ${text}`;
    }

    const etaEl = stageContainer.querySelector<HTMLElement>('[data-testid="conversion_eta_text"]');
    if (etaEl) {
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
  }

  function buildResultSection(state: AppState): HTMLElement {
    const result = state.result;
    if (!result) return el('div');

    const formatName = FORMAT_META[result.format].displayName;
    const card = el('section', 'card result-card');

    const title = el('h2', 'section-heading-lg', `${formatName} Ready`);
    title.setAttribute('aria-live', 'polite');
    card.append(title);

    const previewWrap = el('div', 'preview-wrap');
    if (state.resultObjectUrl) {
      if (result.format === 'WEBM') {
        const video = el('video', 'result-preview-media');
        video.src = state.resultObjectUrl;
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
        img.src = state.resultObjectUrl;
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

    const primaryRow = el('div', 'action-grid');
    primaryRow.append(
      makeButton(
        state.isSaved ? 'Saved' : 'Save',
        'primary-button',
        () => controller.saveResult(),
        {
          testId: 'save_button',
        },
      ),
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
    return card;
  }

  function patchResultValues(state: AppState): void {
    const saveBtn = stageContainer.querySelector<HTMLButtonElement>('[data-testid="save_button"]');
    if (saveBtn) {
      saveBtn.textContent = state.isSaved ? 'Saved' : 'Save';
    }
  }

  function buildLicensesSection(): HTMLElement {
    const stack = el('section', 'stack');
    stack.dataset.testid = 'licenses_view';

    const appCard = el('div', 'card section-card');
    appCard.append(el('h2', 'section-heading-lg', APP_TITLE_VERSION));
    appCard.append(el('p', 'muted-text', 'Copyright © ClipLoop Contributors · GPL-3.0-or-later'));
    appCard.append(
      el(
        'p',
        'body-text',
        'ClipLoop is free software licensed under the GNU General Public License v3.0 or later. All video encoding and muxing run 100% offline in your browser.',
      ),
    );

    const appLinks = el('div', 'chip-row');
    buildExternalLinks(appLinks);

    const gplPre = el('pre', 'license-pre');
    gplPre.dataset.testid = 'gpl_license_full_text';
    gplPre.hidden = !showFullGpl;

    const toggleGpl = makeButton(
      showFullGpl ? 'Hide GPLv3' : 'View GPLv3',
      'text-button',
      () => {
        showFullGpl = !showFullGpl;
        toggleGpl.textContent = showFullGpl ? 'Hide GPLv3' : 'View GPLv3';
        toggleGpl.setAttribute('aria-expanded', String(showFullGpl));
        gplPre.hidden = !showFullGpl;
        patchLicensesValues(controller.getState());
      },
      { testId: 'toggle_gpl_text' },
    );
    toggleGpl.setAttribute('aria-expanded', String(showFullGpl));
    appLinks.append(toggleGpl);
    appCard.append(appLinks, gplPre);

    const thirdPartyHeading = el('h2', 'section-heading', 'Third-Party Open Source Libraries');

    const kotlinCard = el('div', 'card section-card');
    const kotlinHeader = el('div', 'card-header-row');
    kotlinHeader.append(el('h3', 'section-heading', 'Kotlin Standard Library & Kotlin/Wasm'));
    const apachePre = el('pre', 'license-pre');
    apachePre.dataset.testid = 'apache_license_full_text';
    apachePre.hidden = !showFullApache;
    const toggleApache = makeButton(
      showFullApache ? 'Hide Apache-2.0' : 'View Apache-2.0',
      'text-button',
      () => {
        showFullApache = !showFullApache;
        toggleApache.textContent = showFullApache ? 'Hide Apache-2.0' : 'View Apache-2.0';
        toggleApache.setAttribute('aria-expanded', String(showFullApache));
        apachePre.hidden = !showFullApache;
        patchLicensesValues(controller.getState());
      },
      { testId: 'toggle_apache_text' },
    );
    toggleApache.setAttribute('aria-expanded', String(showFullApache));
    kotlinHeader.append(toggleApache);
    kotlinCard.append(
      kotlinHeader,
      el('p', 'muted-text', 'JetBrains s.r.o. · Apache License, Version 2.0'),
      apachePre,
    );

    const workboxCard = el('div', 'card section-card');
    const workboxHeader = el('div', 'card-header-row');
    workboxHeader.append(el('h3', 'section-heading', 'Workbox Service Worker Runtime'));
    const workboxPre = el('pre', 'license-pre');
    workboxPre.dataset.testid = 'workbox_license_full_text';
    workboxPre.hidden = !showFullWorkbox;
    const toggleWorkbox = makeButton(
      showFullWorkbox ? 'Hide MIT' : 'View MIT',
      'text-button',
      () => {
        showFullWorkbox = !showFullWorkbox;
        toggleWorkbox.textContent = showFullWorkbox ? 'Hide MIT' : 'View MIT';
        toggleWorkbox.setAttribute('aria-expanded', String(showFullWorkbox));
        workboxPre.hidden = !showFullWorkbox;
        patchLicensesValues(controller.getState());
      },
      { testId: 'toggle_workbox_text' },
    );
    toggleWorkbox.setAttribute('aria-expanded', String(showFullWorkbox));
    workboxHeader.append(toggleWorkbox);
    workboxCard.append(
      workboxHeader,
      el('p', 'muted-text', 'Google LLC · MIT License'),
      workboxPre,
    );

    stack.append(appCard, thirdPartyHeading, kotlinCard, workboxCard);
    return stack;
  }

  function patchLicensesValues(state: AppState): void {
    const gplPre = stageContainer.querySelector<HTMLElement>(
      '[data-testid="gpl_license_full_text"]',
    );
    if (gplPre && showFullGpl) {
      gplPre.textContent =
        state.gplLicenseText === null
          ? 'Loading GNU General Public License v3.0…'
          : state.gplLicenseText ||
            'GNU General Public License v3.0 (see LICENSE in source repository).';
    }

    const apachePre = stageContainer.querySelector<HTMLElement>(
      '[data-testid="apache_license_full_text"]',
    );
    if (apachePre && showFullApache) {
      apachePre.textContent =
        state.apacheLicenseText === null
          ? 'Loading Apache License 2.0…'
          : state.apacheLicenseText ||
            'Apache License, Version 2.0 (see https://www.apache.org/licenses/LICENSE-2.0.txt).';
    }

    const workboxPre = stageContainer.querySelector<HTMLElement>(
      '[data-testid="workbox_license_full_text"]',
    );
    if (workboxPre && showFullWorkbox) {
      workboxPre.textContent =
        state.workboxLicenseText === null
          ? 'Loading Workbox MIT License…'
          : state.workboxLicenseText || 'Workbox MIT License (Copyright Google LLC).';
    }
  }

  function render(state: AppState): void {
    updateHeader(state);

    const nextKey = getRenderKey(state);
    const stageChanged = nextKey !== currentRenderKey;
    if (stageChanged) {
      currentRenderKey = nextKey;
      stageContainer.replaceChildren();
      if (state.showLicensesView) {
        stageContainer.append(buildLicensesSection());
      } else {
        switch (state.stage) {
          case 'HOME':
            stageContainer.append(buildHomeSection());
            break;
          case 'LOADING_VIDEO':
            stageContainer.append(buildLoadingSection());
            break;
          case 'EDITOR':
            stageContainer.append(buildEditorSection(state));
            if (pendingFormatFocus && state.settings?.format === pendingFormatFocus) {
              const targetFormat = pendingFormatFocus;
              pendingFormatFocus = null;
              stageContainer
                .querySelector<HTMLButtonElement>(`[data-testid="format_${targetFormat}"]`)
                ?.focus();
            }
            break;
          case 'CONVERTING':
            stageContainer.append(buildConvertingSection(state));
            break;
          case 'RESULT':
            stageContainer.append(buildResultSection(state));
            break;
        }
      }
    }

    if (state.showLicensesView) {
      patchLicensesValues(state);
    } else if (state.stage === 'EDITOR') {
      patchEditorValues(state);
    } else if (state.stage === 'CONVERTING') {
      patchConvertingValues(state);
    } else if (state.stage === 'RESULT') {
      patchResultValues(state);
    }

    updateBannersAndBars(state);
    updateDialogs(state);
    if (stageChanged && state.showLicensesView) {
      backBtn.focus();
    }
  }

  render(controller.getState());
  return controller.subscribe(render);
}
