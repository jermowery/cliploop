// SPDX-License-Identifier: GPL-3.0-or-later

import { FORMAT_META, type AppState, type DiscardConfirmation, type OutputFormat } from '../types';

/** Mounted stage view exposing its root element and an incremental state updater. */
export interface ViewHandle {
  readonly element: HTMLElement;
  update(state: AppState): void;
}

/** Creates a typed HTML element with optional class name and text content. */
export function el<K extends keyof HTMLElementTagNameMap>(
  tag: K,
  className?: string,
  textContent?: string,
): HTMLElementTagNameMap[K] {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (textContent !== undefined) node.textContent = textContent;
  return node;
}

/** Creates a `<button type="button">` with optional test ID, ARIA attributes, and click listener. */
export function makeButton(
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

/** Creates an accessible switch row wrapping a checkbox `<input role="switch">`. */
export function makeSwitchRow(params: {
  id: string;
  title: string;
  subtitle: string;
  checked: boolean;
  disabled?: boolean;
  testId: string;
  onChange: (checked: boolean) => void;
}): { row: HTMLLabelElement; input: HTMLInputElement } {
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
  return { row, input };
}

/** Appends external Source Code and Privacy Policy links to the given container. */
export function buildExternalLinks(container: HTMLElement): void {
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

/** Opens a native `<dialog>` modally, falling back to the `open` attribute under jsdom/Happy DOM. */
export function openNativeDialog(dialog: HTMLDialogElement): void {
  if (dialog.open) return;
  if (typeof dialog.showModal === 'function') {
    dialog.showModal();
  } else {
    dialog.setAttribute('open', '');
  }
}

/** Closes a native `<dialog>` safely across browsers and DOM test environments. */
export function closeNativeDialog(dialog: HTMLDialogElement): void {
  if (!dialog.open && !dialog.hasAttribute('open')) return;
  if (typeof dialog.close === 'function') {
    dialog.close();
  } else {
    dialog.removeAttribute('open');
  }
}

/** Returns title, body, and button copy for a discard-confirmation prompt. */
export function getDiscardCopy(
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
