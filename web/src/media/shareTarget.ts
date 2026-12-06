// SPDX-License-Identifier: GPL-3.0-or-later

const SHARE_CACHE_NAME = 'cliploop-share-target-v1';
const SHARE_CACHE_KEY = './__shared-video__';

export interface ShareCacheBucket {
  match(request: string): Promise<Response | undefined>;
  delete(request: string): Promise<boolean>;
}

export interface ShareCacheStorage {
  open(cacheName: string): Promise<ShareCacheBucket>;
}

export async function consumePendingSharedVideo(
  cacheStorage: ShareCacheStorage | undefined = typeof caches !== 'undefined' ? caches : undefined,
  baseUrl: string = window.location.href,
): Promise<File | null> {
  const currentUrl = new URL(baseUrl);
  if (currentUrl.searchParams.get('shared') !== '1') {
    return null;
  }

  currentUrl.searchParams.delete('shared');
  const cleanedPath = `${currentUrl.pathname}${currentUrl.search}${currentUrl.hash}`;
  if (typeof window !== 'undefined' && window.history?.replaceState) {
    window.history.replaceState(null, '', cleanedPath);
  }

  if (!cacheStorage) {
    return null;
  }

  try {
    const cache = await cacheStorage.open(SHARE_CACHE_NAME);
    const cacheKey = new URL(SHARE_CACHE_KEY, currentUrl).href;
    const response = await cache.match(cacheKey);
    if (!response) {
      return null;
    }
    const blob = await response.blob();
    await cache.delete(cacheKey);
    const rawName = response.headers.get('X-Share-Filename');
    const fileName = rawName ? decodeURIComponent(rawName) : 'shared-video.mp4';
    const mimeType = response.headers.get('Content-Type') || blob.type || 'video/mp4';
    return new File([blob], fileName, { type: mimeType });
  } catch {
    return null;
  }
}
