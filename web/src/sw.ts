// SPDX-License-Identifier: GPL-3.0-or-later

/// <reference lib="webworker" />

import {
  cleanupOutdatedCaches,
  createHandlerBoundToURL,
  precacheAndRoute,
} from 'workbox-precaching';
import { NavigationRoute, registerRoute } from 'workbox-routing';

declare const self: ServiceWorkerGlobalScope & {
  __WB_MANIFEST: Array<string | { url: string; revision: string | null }>;
};

export const SHARE_CACHE_NAME = 'cliploop-share-target-v1';
export const SHARE_CACHE_KEY = './__shared-video__';

precacheAndRoute(self.__WB_MANIFEST);
cleanupOutdatedCaches();

const shareTargetUrl = new URL('./share-target', self.registration.scope);
const sharedCacheUrl = new URL(SHARE_CACHE_KEY, self.registration.scope);

registerRoute(
  ({ url, request }) => request.method === 'POST' && url.pathname === shareTargetUrl.pathname,
  async ({ request }) => {
    try {
      const formData = await request.formData();
      const sharedFile = formData.get('video');

      if (sharedFile instanceof Blob && sharedFile.size > 0) {
        const fileName = sharedFile instanceof File ? sharedFile.name : 'shared-video.mp4';
        const cache = await caches.open(SHARE_CACHE_NAME);
        const headers = new Headers({
          'Content-Type': sharedFile.type || 'video/mp4',
          'X-Share-Filename': encodeURIComponent(fileName),
        });
        await cache.put(sharedCacheUrl.href, new Response(sharedFile, { headers }));
        return Response.redirect(new URL('./?shared=1', self.registration.scope).href, 303);
      }
    } catch {
      // Malformed or aborted share POST falls back cleanly to app root.
    }

    return Response.redirect(new URL('./', self.registration.scope).href, 303);
  },
  'POST',
);

registerRoute(
  new NavigationRoute(createHandlerBoundToURL('index.html'), {
    denylist: [/\/licenses\/.*\.txt$/, /\/manifest\.webmanifest$/],
  }),
);

function isSkipWaitingMessage(value: unknown): boolean {
  return (
    typeof value === 'object' &&
    value !== null &&
    'type' in value &&
    (value as { type?: unknown }).type === 'SKIP_WAITING'
  );
}

self.addEventListener('message', (event) => {
  if (isSkipWaitingMessage(event.data)) {
    void self.skipWaiting();
  }
});
