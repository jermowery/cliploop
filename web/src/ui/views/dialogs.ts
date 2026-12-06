// SPDX-License-Identifier: GPL-3.0-or-later

import { APP_TITLE_VERSION, type AppState, type DiscardConfirmation } from '../../types';
import type { AppController } from '../appController';
import {
  buildExternalLinks,
  closeNativeDialog,
  el,
  getDiscardCopy,
  makeButton,
  openNativeDialog,
} from '../dom';

/** Controller managing persistent native About and Discard Confirmation dialogs. */
export interface DialogsController {
  readonly aboutDialog: HTMLDialogElement;
  readonly discardDialog: HTMLDialogElement;
  update(state: AppState): void;
}

/** Creates the persistent `<dialog>` nodes and wires modal focus/dismissal behavior. */
export function createDialogsController(controller: AppController): DialogsController {
  let prevAboutOpen = false;
  let prevConfirmation: DiscardConfirmation | null = null;
  let lastFocusedBeforeDialog: HTMLElement | null = null;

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
    { testId: 'dismiss_discard_button' },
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

  function restoreFocusIfConnected(): void {
    if (lastFocusedBeforeDialog?.isConnected) {
      lastFocusedBeforeDialog.focus();
    }
    lastFocusedBeforeDialog = null;
  }

  function update(state: AppState): void {
    if (state.showAboutModal !== prevAboutOpen) {
      prevAboutOpen = state.showAboutModal;
      if (state.showAboutModal) {
        lastFocusedBeforeDialog =
          document.activeElement instanceof HTMLElement ? document.activeElement : null;
        openNativeDialog(aboutDialog);
      } else {
        closeNativeDialog(aboutDialog);
        restoreFocusIfConnected();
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
        restoreFocusIfConnected();
      }
    }
  }

  return { aboutDialog, discardDialog, update };
}
