// SPDX-License-Identifier: GPL-3.0-or-later

import { defineConfig, devices } from '@playwright/test';

export default defineConfig({
  testDir: './e2e',
  fullyParallel: false,
  forbidOnly: Boolean(process.env.CI),
  retries: process.env.CI ? 1 : 0,
  workers: 1,
  reporter: process.env.CI ? [['list'], ['html', { open: 'never' }]] : [['list']],
  use: {
    baseURL: 'http://127.0.0.1:4173/cliploop/app/',
    trace: 'on-first-retry',
    acceptDownloads: true,
    launchOptions: process.env.CI ? { args: ['--no-sandbox'] } : {},
  },
  projects: [
    {
      name: 'chromium',
      use: { ...devices['Desktop Chrome'] },
    },
  ],
  webServer: {
    command: 'bunx vite preview --base /cliploop/app/ --host 127.0.0.1 --port 4173 --strictPort',
    url: 'http://127.0.0.1:4173/cliploop/app/',
    reuseExistingServer: !process.env.CI,
    timeout: 60_000,
  },
});
