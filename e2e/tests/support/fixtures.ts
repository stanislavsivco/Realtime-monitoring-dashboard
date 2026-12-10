import { test as base, expect } from '@playwright/test';

import { ADMIN_STATE } from '../../env';
import { createApiContext } from './api-session';
import { DeviceApi } from './device-api';

interface TestFixtures {
  devices: DeviceApi;
}

export const test = base.extend<TestFixtures>({
  devices: async ({ playwright }, use) => {
    const api = await createApiContext(playwright, ADMIN_STATE);
    const devices = new DeviceApi(api);
    try {
      await use(devices);
    } finally {
      try {
        await devices.cleanup();
      } finally {
        await api.dispose();
      }
    }
  },
});

export { expect };