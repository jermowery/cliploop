// SPDX-License-Identifier: GPL-3.0-or-later

import { resolve } from 'node:path';
import { defineConfig } from 'vite';
import { VitePWA } from 'vite-plugin-pwa';

const sharedWasmDir = resolve(__dirname, '../shared/build/dist/wasmJs/productionLibrary');

export default defineConfig({
  base: './',
  resolve: {
    alias: {
      '@cliploop/shared': resolve(sharedWasmDir, 'cliploop-shared.mjs'),
    },
  },
  worker: {
    format: 'es',
  },
  build: {
    target: 'es2022',
    sourcemap: false,
  },
  plugins: [
    VitePWA({
      registerType: 'autoUpdate',
      includeAssets: ['icons/icon-192.png', 'icons/icon-512.png', 'licenses/*.txt'],
      workbox: {
        globPatterns: ['**/*.{html,js,css,wasm,png,svg,webmanifest,txt}'],
        maximumFileSizeToCacheInBytes: 10 * 1024 * 1024,
      },
      manifest: {
        name: 'ClipLoop',
        short_name: 'ClipLoop',
        description:
          'Convert any video clip into an Animated GIF, Animated WebP, or WebM right on your device — 100% offline, zero ads, zero telemetry.',
        start_url: './',
        scope: './',
        display: 'standalone',
        orientation: 'portrait-primary',
        background_color: '#f7f9fd',
        theme_color: '#00506e',
        prefer_related_applications: true,
        related_applications: [
          {
            platform: 'play',
            url: 'https://play.google.com/store/apps/details?id=dev.mowery.cliploop',
            id: 'dev.mowery.cliploop',
          },
        ],
        icons: [
          {
            src: 'icons/icon-192.png',
            sizes: '192x192',
            type: 'image/png',
            purpose: 'any',
          },
          {
            src: 'icons/icon-512.png',
            sizes: '512x512',
            type: 'image/png',
            purpose: 'any maskable',
          },
        ],
        share_target: {
          action: './',
          method: 'POST',
          enctype: 'multipart/form-data',
          params: {
            files: [
              {
                name: 'video',
                accept: ['video/*', '.mp4', '.webm', '.mov', '.mkv', '.m4v'],
              },
            ],
          },
        },
      },
    }),
  ],
});
