import { APIRequestContext, PlaywrightWorkerArgs, expect } from '@playwright/test';

import { API_URL } from '../../env';

export const AUTH_COOKIE = 'access_token';

interface CsrfResponse {
  headerName: string;
  token: string;
}

export async function createApiContext(
  playwright: PlaywrightWorkerArgs['playwright'],
  stateFile: string,
): Promise<APIRequestContext> {
  const probe = await playwright.request.newContext({ baseURL: API_URL, storageState: stateFile });
  try {
    const response = await probe.get('/api/auth/csrf');
    expect(response.ok(), 'GET /api/auth/csrf').toBeTruthy();
    const csrf = (await response.json()) as CsrfResponse;

    const state = await probe.storageState();
    if (!state.cookies.some((cookie) => cookie.name === AUTH_COOKIE)) {
      throw new Error(`No ${AUTH_COOKIE} cookie in ${stateFile}. Run the setup project first.`);
    }

    return await playwright.request.newContext({
      baseURL: API_URL,
      storageState: state,
      extraHTTPHeaders: { [csrf.headerName]: csrf.token },
    });
  } finally {
    await probe.dispose();
  }
}