// SPDX-License-Identifier: GPL-3.0-or-later

/// <reference types="vite-plugin-pwa/client" />

import './styles.css';
import { registerSW } from 'virtual:pwa-register';
import { detectBrowserCapabilities } from './media/capabilities';
import { convertVideoInBrowser, inspectVideoFile } from './media/videoExtractor';
import type { ConversionResult } from './types';
import { AppController } from './ui/appController';
import { mountClipLoopApp } from './ui/renderApp';
import { loadWasmCore } from './wasm/wasmBridge';
import { EncoderWorkerClient } from './worker/encoderClient';

function downloadConversionResult(result: ConversionResult): void {
  const bytesCopy = new Uint8Array(result.bytes);
  const blob = new Blob([bytesCopy], { type: result.mimeType });
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = result.fileName;
  anchor.style.display = 'none';
  document.body.append(anchor);
  anchor.click();
  anchor.remove();
  window.setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

async function shareConversionResult(result: ConversionResult): Promise<boolean> {
  if (typeof navigator.share !== 'function' || typeof navigator.canShare !== 'function') {
    return false;
  }
  const bytesCopy = new Uint8Array(result.bytes);
  const file = new File([bytesCopy], result.fileName, { type: result.mimeType });
  if (!navigator.canShare({ files: [file] })) {
    return false;
  }
  await navigator.share({
    title: result.fileName,
    files: [file],
  });
  return true;
}

async function bootstrap(): Promise<void> {
  const root = document.getElementById('app');
  if (!root) {
    throw new Error('Missing #app root element.');
  }

  registerSW({ immediate: true });

  const [core, capabilities] = await Promise.all([loadWasmCore(), detectBrowserCapabilities()]);
  const workerClient = new EncoderWorkerClient();

  const controller = new AppController({
    core,
    capabilities,
    inspectVideo: inspectVideoFile,
    convertVideo: (params) =>
      convertVideoInBrowser({
        ...params,
        capabilities,
        core,
        workerClient,
      }),
    fetchText: async (url) => {
      const response = await fetch(url);
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      return response.text();
    },
    downloadResult: downloadConversionResult,
    shareResult: shareConversionResult,
    createObjectUrl: (blob) => URL.createObjectURL(blob),
    revokeObjectUrl: (url) => URL.revokeObjectURL(url),
    initialOffline: !navigator.onLine,
  });

  window.addEventListener('online', () => controller.setOfflineStatus(false));
  window.addEventListener('offline', () => controller.setOfflineStatus(true));

  mountClipLoopApp(root, controller);
}

void bootstrap().catch((error: unknown) => {
  const root = document.getElementById('app');
  if (root) {
    const message = error instanceof Error ? error.message : String(error);
    root.textContent = `ClipLoop failed to initialize: ${message}`;
  }
});
