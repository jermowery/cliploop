// SPDX-License-Identifier: GPL-3.0-or-later

import { APP_TITLE_VERSION, type AppState } from '../../types';
import { buildExternalLinks, el, makeButton, type ViewHandle } from '../dom';

interface LicenseCardBinding {
  sync(state: AppState): void;
}

function createLicenseCard(options: {
  title: string;
  subtitle: string;
  bodyText?: string;
  withExternalLinks?: boolean;
  showLabel: string;
  hideLabel: string;
  toggleTestId: string;
  preTestId: string;
  loadingText: string;
  fallbackText: string;
  getText: (state: AppState) => string | null;
  getLatestState: () => AppState;
}): { card: HTMLElement; binding: LicenseCardBinding } {
  const card = el('div', 'card section-card');
  const pre = el('pre', 'license-pre');
  pre.dataset.testid = options.preTestId;
  pre.hidden = true;

  let expanded = false;
  const toggleBtn = makeButton(
    options.showLabel,
    'text-button',
    () => {
      expanded = !expanded;
      toggleBtn.textContent = expanded ? options.hideLabel : options.showLabel;
      toggleBtn.setAttribute('aria-expanded', String(expanded));
      pre.hidden = !expanded;
      sync(options.getLatestState());
    },
    { testId: options.toggleTestId },
  );
  toggleBtn.setAttribute('aria-expanded', 'false');

  if (options.withExternalLinks) {
    card.append(el('h2', 'section-heading-lg', options.title));
    card.append(el('p', 'muted-text', options.subtitle));
    if (options.bodyText) {
      card.append(el('p', 'body-text', options.bodyText));
    }
    const linksRow = el('div', 'chip-row');
    buildExternalLinks(linksRow);
    linksRow.append(toggleBtn);
    card.append(linksRow, pre);
  } else {
    const headerRow = el('div', 'card-header-row');
    headerRow.append(el('h3', 'section-heading', options.title), toggleBtn);
    card.append(headerRow, el('p', 'muted-text', options.subtitle), pre);
  }

  function sync(state: AppState): void {
    if (!expanded) return;
    const loaded = options.getText(state);
    pre.textContent = loaded === null ? options.loadingText : loaded || options.fallbackText;
  }

  return { card, binding: { sync } };
}

/** Builds the Open Source Licenses view with collapsible full license texts. */
export function createLicensesView(initialState: AppState): ViewHandle {
  let latestState = initialState;
  const stack = el('section', 'stack');
  stack.dataset.testid = 'licenses_view';

  const gpl = createLicenseCard({
    title: APP_TITLE_VERSION,
    subtitle: 'Copyright © ClipLoop Contributors · GPL-3.0-or-later',
    bodyText:
      'ClipLoop is free software licensed under the GNU General Public License v3.0 or later. All video encoding and muxing run 100% offline in your browser.',
    withExternalLinks: true,
    showLabel: 'View GPLv3',
    hideLabel: 'Hide GPLv3',
    toggleTestId: 'toggle_gpl_text',
    preTestId: 'gpl_license_full_text',
    loadingText: 'Loading GNU General Public License v3.0…',
    fallbackText: 'GNU General Public License v3.0 (see LICENSE in source repository).',
    getText: (state) => state.gplLicenseText,
    getLatestState: () => latestState,
  });

  const thirdPartyHeading = el('h2', 'section-heading', 'Third-Party Open Source Libraries');

  const apache = createLicenseCard({
    title: 'Kotlin Standard Library & Kotlin/Wasm',
    subtitle: 'JetBrains s.r.o. · Apache License, Version 2.0',
    showLabel: 'View Apache-2.0',
    hideLabel: 'Hide Apache-2.0',
    toggleTestId: 'toggle_apache_text',
    preTestId: 'apache_license_full_text',
    loadingText: 'Loading Apache License 2.0…',
    fallbackText:
      'Apache License, Version 2.0 (see https://www.apache.org/licenses/LICENSE-2.0.txt).',
    getText: (state) => state.apacheLicenseText,
    getLatestState: () => latestState,
  });

  const workbox = createLicenseCard({
    title: 'Workbox Service Worker Runtime',
    subtitle: 'Google LLC · MIT License',
    showLabel: 'View MIT',
    hideLabel: 'Hide MIT',
    toggleTestId: 'toggle_workbox_text',
    preTestId: 'workbox_license_full_text',
    loadingText: 'Loading Workbox MIT License…',
    fallbackText: 'Workbox MIT License (Copyright Google LLC).',
    getText: (state) => state.workboxLicenseText,
    getLatestState: () => latestState,
  });

  stack.append(gpl.card, thirdPartyHeading, apache.card, workbox.card);

  function update(state: AppState): void {
    latestState = state;
    gpl.binding.sync(state);
    apache.binding.sync(state);
    workbox.binding.sync(state);
  }

  update(initialState);
  return { element: stack, update };
}
