// SPDX-License-Identifier: GPL-3.0-or-later

/// <reference types="vite-plugin-pwa/client" />

import './styles.css';
import { registerSW } from 'virtual:pwa-register';
import { detectBrowserCapabilities } from './media/capabilities';
import { consumePendingSharedVideo } from './media/shareTarget';
import { convertVideoInBrowser, inspectVideoFile } from './media/videoExtractor';
import type { ConversionResult } from './types';
import { AppController } from './ui/appController';
import { mountClipLoopApp } from './ui/renderApp';
import { loadWasmCore } from './wasm/wasmBridge';
import { EncoderWorkerClient } from './worker/encoderClient';

interface LaunchFileHandle {
  getFile(): Promise<File>;
}

interface LaunchParams {
  files: ReadonlyArray<LaunchFileHandle>;
}

interface LaunchQueue {
  setConsumer(consumer: (launchParams: LaunchParams) => void): void;
}

function registerFileLaunchHandler(controller: AppController): void {
  const win = window as Window & { launchQueue?: LaunchQueue };
  if (!win.launchQueue) return;

  win.launchQueue.setConsumer((launchParams) => {
    const firstHandle = launchParams.files[0];
    if (!firstHandle) return;
    void (async () => {
      try {
        const file = await firstHandle.getFile();
        await controller.selectVideoFile(file);
      } catch {
        // Ignore launch file read errors if handle permission was revoked.
      }
    })();
  });
}

function downloadConversionResult(result: ConversionResult): void {
  const url = URL.createObjectURL(result.blob);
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
  const file = new File([result.blob], result.fileName, { type: result.mimeType });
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

  let controllerRef: AppController | null = null;
  let swUpdatePending = false;
  const updateSW = registerSW({
    immediate: true,
    onNeedRefresh() {
      if (controllerRef) {
        controllerRef.setSwUpdateAvailable(true);
      } else {
        swUpdatePending = true;
      }
    },
  });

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
    applySwUpdate: () => {
      void updateSW(true);
    },
    initialOffline: !navigator.onLine,
  });
  controllerRef = controller;
  if (swUpdatePending) {
    controller.setSwUpdateAvailable(true);
  }

  window.addEventListener('online', () => controller.setOfflineStatus(false));
  window.addEventListener('offline', () => controller.setOfflineStatus(true));
  window.addEventListener('pagehide', () => workerClient.dispose());

  mountClipLoopApp(root, controller);
  registerFileLaunchHandler(controller);

  const sharedFile = await consumePendingSharedVideo();
  if (sharedFile) {
    await controller.selectVideoFile(sharedFile);
  }
}

void bootstrap().catch((error: unknown) => {
  const root = document.getElementById('app');
  if (root) {
    const message = error instanceof Error ? error.message : String(error);
    root.textContent = `ClipLoop failed to initialize: ${message}`;
  }
});
