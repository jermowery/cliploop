// SPDX-License-Identifier: GPL-3.0-or-later

import { GlobalRegistrator } from '@happy-dom/global-registrator';
import * as matchers from '@testing-library/jest-dom/matchers';
import { expect } from 'bun:test';

declare module 'bun:test' {
  interface Matchers<T = unknown> extends matchers.TestingLibraryMatchers<unknown, T> {}
}

GlobalRegistrator.register();
expect.extend(matchers);
