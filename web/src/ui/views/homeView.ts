// SPDX-License-Identifier: GPL-3.0-or-later

import { el, makeButton, type ViewHandle } from '../dom';

/** Builds the Home stage with hero CTA, privacy notice, and license shortcut. */
export function createHomeView(openFilePicker: () => void, onOpenLicenses: () => void): ViewHandle {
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
    makeButton('Open Source Licenses (GPLv3)', 'text-button', onOpenLicenses, {
      testId: 'home_licenses_button',
    }),
  );

  wrapper.append(heroCard, tipCard, licenseBtnRow);
  return {
    element: wrapper,
    update: () => undefined,
  };
}
