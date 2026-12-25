import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { AxiosAdapter, InternalAxiosRequestConfig } from 'axios';
import { api, refreshAccessToken, signOut } from './api';
import { useAuthStore } from './auth';

const user = { userId: 'u', orgId: 'o', email: 'a@b.com', role: 'USER', fullName: 'A' };

type Handler = (cfg: InternalAxiosRequestConfig) => { status: number; data?: unknown } | Promise<{ status: number; data?: unknown }>;

/** Installs a fake adapter; returns the recorded requests. Non-2xx rejects like real axios. */
function mockServer(handler: Handler) {
  const calls: { url: string; auth?: string; body?: unknown }[] = [];
  const adapter: AxiosAdapter = async (cfg) => {
    calls.push({ url: cfg.url!, auth: cfg.headers?.Authorization as string | undefined, body: cfg.data ? JSON.parse(cfg.data) : undefined });
    const r = await handler(cfg);
    const response = { data: r.data ?? {}, status: r.status, statusText: '', headers: {}, config: cfg };
    if (r.status >= 200 && r.status < 300) return response;
    const err: any = new Error(`HTTP ${r.status}`);
    err.config = cfg;
    err.response = response;
    err.isAxiosError = true;
    throw err;
  };
  api.defaults.adapter = adapter;
  return calls;
}

beforeEach(() => {
  localStorage.removeItem('careerpilot-auth');
  useAuthStore.setState({ token: 'old-access', refreshToken: 'old-refresh', user, sessionExpired: false });
});

describe('api 401 → refresh → retry', () => {
  it('refreshes once and retries the original request with the new token', async () => {
    const calls = mockServer((cfg) => {
      if (cfg.url === '/api/auth/refresh') return { status: 200, data: { accessToken: 'new-access', refreshToken: 'new-refresh' } };
      return cfg.headers.Authorization === 'Bearer new-access' ? { status: 200, data: { ok: true } } : { status: 401 };
    });
    const res = await api.get('/api/jobs');
    expect(res.data).toEqual({ ok: true });
    expect(calls.map((c) => c.url)).toEqual(['/api/jobs', '/api/auth/refresh', '/api/jobs']);
    expect(calls[1].body).toEqual({ refreshToken: 'old-refresh' });
    expect(calls[1].auth).toBeUndefined();                       // no bearer on the auth endpoint
    expect(useAuthStore.getState().token).toBe('new-access');
    expect(useAuthStore.getState().refreshToken).toBe('new-refresh');   // rotated token persisted
    expect(useAuthStore.getState().user).toEqual(user);
  });

  it('concurrent 401s trigger exactly one refresh', async () => {
    let release!: () => void;
    const gate = new Promise<void>((r) => (release = r));
    const calls = mockServer(async (cfg) => {
      if (cfg.url === '/api/auth/refresh') {
        await gate;
        return { status: 200, data: { accessToken: 'new-access', refreshToken: 'new-refresh' } };
      }
      return cfg.headers.Authorization === 'Bearer new-access' ? { status: 200, data: cfg.url } : { status: 401 };
    });
    const ps = [api.get('/a'), api.get('/b'), api.get('/c'), api.get('/d')];
    await vi.waitFor(() => expect(calls.filter((c) => c.url !== '/api/auth/refresh').length).toBe(4));
    release();
    const results = await Promise.all(ps);
    expect(results.map((r) => r.data)).toEqual(['/a', '/b', '/c', '/d']);
    expect(calls.filter((c) => c.url === '/api/auth/refresh')).toHaveLength(1);
  });

  it('a request that 401s after another refresh already finished retries without refreshing again', async () => {
    const calls = mockServer((cfg) => {
      if (cfg.url === '/api/auth/refresh') return { status: 500 };
      if (cfg.headers.Authorization === 'Bearer newer-access') return { status: 200 };
      // Concurrent refresh completes while this (old-token) request is in flight.
      useAuthStore.setState({ token: 'newer-access', refreshToken: 'newer-refresh' });
      return { status: 401 };
    });
    const res = await api.get('/x');
    expect(res.status).toBe(200);
    expect(calls.map((c) => c.url)).toEqual(['/x', '/x']);   // no refresh call
  });

  it('refresh failure (401) clears the session and rejects', async () => {
    const calls = mockServer((cfg) => (cfg.url === '/api/auth/refresh' ? { status: 401 } : { status: 401 }));
    await expect(api.get('/api/jobs')).rejects.toBeTruthy();
    expect(calls.filter((c) => c.url === '/api/auth/refresh')).toHaveLength(1);
    const s = useAuthStore.getState();
    expect(s.token).toBeNull();
    expect(s.refreshToken).toBeNull();
    expect(s.sessionExpired).toBe(true);
  });

  it('a transient refresh failure (5xx) does not log the user out', async () => {
    mockServer((cfg) => (cfg.url === '/api/auth/refresh' ? { status: 503 } : { status: 401 }));
    await expect(api.get('/api/jobs')).rejects.toBeTruthy();
    expect(useAuthStore.getState().token).toBe('old-access');
    expect(useAuthStore.getState().sessionExpired).toBe(false);
  });

  it('does not loop: a retried request that 401s again logs out after exactly one refresh', async () => {
    const calls = mockServer((cfg) =>
      cfg.url === '/api/auth/refresh'
        ? { status: 200, data: { accessToken: 'new-access', refreshToken: 'new-refresh' } }
        : { status: 401 },
    );
    await expect(api.get('/api/jobs')).rejects.toBeTruthy();
    expect(calls.map((c) => c.url)).toEqual(['/api/jobs', '/api/auth/refresh', '/api/jobs']);
    expect(useAuthStore.getState().token).toBeNull();
  });

  it('legacy session with no refresh token logs out on 401 exactly as before', async () => {
    useAuthStore.setState({ refreshToken: null });
    const calls = mockServer(() => ({ status: 401 }));
    await expect(api.get('/api/jobs')).rejects.toBeTruthy();
    expect(calls).toHaveLength(1);
    expect(useAuthStore.getState().token).toBeNull();
    expect(useAuthStore.getState().sessionExpired).toBe(true);
  });

  it('a 401 from /api/auth/login (no session) is left alone and never triggers refresh', async () => {
    useAuthStore.setState({ token: null, refreshToken: null, user: null });
    const calls = mockServer(() => ({ status: 401 }));
    await expect(api.post('/api/auth/login', { email: 'x', password: 'y' })).rejects.toBeTruthy();
    expect(calls).toHaveLength(1);
    expect(useAuthStore.getState().sessionExpired).toBe(false);
  });

  it('a 401 on an /api/auth/ call with a live session does not recurse into refresh', async () => {
    const calls = mockServer(() => ({ status: 401 }));
    await expect(api.post('/api/auth/logout-all')).rejects.toBeTruthy();
    expect(calls).toHaveLength(1);
  });
});

describe('refreshAccessToken / signOut', () => {
  it('rejects without calling the server when there is no refresh token', async () => {
    useAuthStore.setState({ refreshToken: null });
    const calls = mockServer(() => ({ status: 200 }));
    await expect(refreshAccessToken()).rejects.toThrow();
    expect(calls).toHaveLength(0);
  });

  it('signOut clears local state immediately and best-effort revokes server-side', async () => {
    const calls = mockServer(() => ({ status: 204 }));
    signOut();
    expect(useAuthStore.getState().token).toBeNull();
    expect(useAuthStore.getState().refreshToken).toBeNull();
    await vi.waitFor(() => expect(calls).toHaveLength(1));
    expect(calls[0].url).toBe('/api/auth/logout');
    expect(calls[0].body).toEqual({ refreshToken: 'old-refresh' });
  });

  it('signOut still clears local state when the server call fails', async () => {
    mockServer(() => ({ status: 500 }));
    signOut();
    expect(useAuthStore.getState().token).toBeNull();
    await new Promise((r) => setTimeout(r, 10));   // no unhandled rejection
  });
});

describe('multi-tab refresh safety', () => {
  const persist = (state: object | null) => {
    if (state === null) localStorage.removeItem('careerpilot-auth');
    else localStorage.setItem('careerpilot-auth', JSON.stringify({ state }));
  };

  it('adopts tokens rotated by another tab instead of sending the stale refresh token', async () => {
    persist({ token: 'tabA-access', refreshToken: 'tabA-refresh', user });
    const calls = mockServer(() => ({ status: 200 }));
    const t = await refreshAccessToken();
    expect(t).toBe('tabA-access');
    expect(calls).toHaveLength(0);
    expect(useAuthStore.getState().refreshToken).toBe('tabA-refresh');
  });

  it('mirrors a logout from another tab without calling the server', async () => {
    persist({ token: null, refreshToken: null, user: null });
    const calls = mockServer(() => ({ status: 200 }));
    await expect(refreshAccessToken()).rejects.toThrow();
    expect(calls).toHaveLength(0);
    expect(useAuthStore.getState().token).toBeNull();
  });

  it('a refusal caused by another tab rotating first adopts the newer pair instead of expiring everyone', async () => {
    persist({ token: 'old-access', refreshToken: 'old-refresh', user });
    mockServer(() => {
      persist({ token: 'tabA-access', refreshToken: 'tabA-refresh', user }); // other tab wins the race
      return { status: 401 };
    });
    await expect(refreshAccessToken()).resolves.toBe('tabA-access');
    expect(useAuthStore.getState().sessionExpired).toBe(false);
    expect(useAuthStore.getState().token).toBe('tabA-access');
  });

  it('storage events sync the store across tabs', () => {
    persist({ token: 'x-access', refreshToken: 'x-refresh', user });
    window.dispatchEvent(new StorageEvent('storage', { key: 'careerpilot-auth', newValue: '{}' }));
    expect(useAuthStore.getState().token).toBe('x-access');
    window.dispatchEvent(new StorageEvent('storage', { key: 'careerpilot-auth', newValue: null }));
    expect(useAuthStore.getState().token).toBeNull();
  });
});
