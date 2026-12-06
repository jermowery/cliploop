// SPDX-License-Identifier: GPL-3.0-or-later

import type { AppState, OutputFormat } from '../types';
import type { AppController } from './appController';
import { el, makeButton, type ViewHandle } from './dom';
import { formatBytes, formatFrameCount } from './formatters';
import { createConvertingView } from './views/convertingView';
import { createDialogsController } from './views/dialogs';
import { createEditorView, type EditorViewHandle } from './views/editorView';
import { createHomeView } from './views/homeView';
import { createLicensesView } from './views/licensesView';
import { createLoadingView } from './views/loadingView';
import { createResultView } from './views/resultView';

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

/** Mounts the persistent ClipLoop application shell and subscribes to controller state updates. */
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

  const dialogs = createDialogsController(controller);
  shell.append(
    header,
    fileInput,
    main,
    bottomBar,
    snackbar,
    dialogs.aboutDialog,
    dialogs.discardDialog,
  );
  root.append(shell);

  let currentRenderKey = '';
  let activeView: ViewHandle | null = null;
  let editorView: EditorViewHandle | null = null;
  let prevBackLabel = '';
  let prevTitle = 'ClipLoop';
  let prevOffline: boolean | null = null;
  let prevErrorMessage: string | null = null;
  let prevSnackbarMessage: string | null = null;
  let pendingFormatFocus: OutputFormat | null = null;

  const openFilePicker = (): void => {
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

  function buildActiveView(state: AppState): ViewHandle {
    editorView = null;
    if (state.showLicensesView) {
      return createLicensesView(state);
    }
    switch (state.stage) {
      case 'HOME':
        return createHomeView(openFilePicker, () => controller.openLicensesView());
      case 'LOADING_VIDEO':
        return createLoadingView();
      case 'EDITOR': {
        const view = createEditorView(state, controller, openFilePicker, (fmt) => {
          pendingFormatFocus = fmt;
        });
        editorView = view;
        return view;
      }
      case 'CONVERTING':
        return createConvertingView(state, controller);
      case 'RESULT':
        return createResultView(state, controller);
      default: {
        const exhaustive: never = state.stage;
        return exhaustive;
      }
    }
  }

  function render(state: AppState): void {
    updateHeader(state);

    const nextKey = getRenderKey(state);
    const stageChanged = nextKey !== currentRenderKey;
    if (stageChanged) {
      currentRenderKey = nextKey;
      activeView = buildActiveView(state);
      stageContainer.replaceChildren(activeView.element);
      if (
        pendingFormatFocus &&
        !state.showLicensesView &&
        state.settings?.format === pendingFormatFocus
      ) {
        const targetFormat = pendingFormatFocus;
        pendingFormatFocus = null;
        editorView?.focusFormat(targetFormat);
      }
    } else {
      activeView?.update(state);
    }

    updateBannersAndBars(state);
    dialogs.update(state);
    if (stageChanged && state.showLicensesView) {
      backBtn.focus();
    }
  }

  render(controller.getState());
  return controller.subscribe(render);
}
