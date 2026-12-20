import axios, { type InternalAxiosRequestConfig } from 'axios';
import { adoptPersistedAuth, readPersistedAuth, useAuthStore } from '@/lib/auth';

export const api = axios.create({
  // Every call site (Login.tsx, Register.tsx, etc.) already includes the
  // "/api" prefix in its own path — baseURL is meant to be just the origin
  // (or empty, for a same-origin reverse-proxy deployment). `??` (not `||`)
  // matters here: an intentional empty string ("" — same-origin, nginx
  // proxies /api/* to the backend) must NOT fall through to the localhost
  // dev default, which `||` would do since "" is falsy.
  baseURL: import.meta.env.VITE_API_BASE_URL ?? 'http://localhost:8080',
  // Without a timeout, a hung backend (dead connection, crash-loop) leaves requests
  // pending indefinitely with no signal to the user. 60s covers Render's own documented
  // free-tier cold-start worst case ("50 seconds or more") — an earlier, tighter 20s
  // value here caused real, successful-but-slow cold-start requests to be killed and
  // misreported as "can't reach the server" even though the backend was fine.
  timeout: 60_000,
});

/** Auth endpoints manage their own credentials; never attach a bearer to them or refresh on their 401. */
const isAuthUrl = (url?: string) => !!url && /\/api\/auth\//.test(url);

api.interceptors.request.use((config) => {
  const token = useAuthStore.getState().token;
  if (token && !isAuthUrl(config.url)) config.headers.Authorization = `Bearer ${token}`;
  return config;
});

let refreshInFlight: Promise<string> | null = null;

type Persisted = NonNullable<ReturnType<typeof readPersistedAuth>>;

/**
 * Compares the refresh token this tab used with what is persisted (shared localStorage).
 * Returns the newer persisted pair if another tab rotated it, 'LOGGED_OUT' if another tab ended the
 * session, or null when nothing changed / nothing readable (proceed with a normal refresh).
 */
function otherTabRotated(usedRefreshToken: string): Persisted | 'LOGGED_OUT' | null {
  const p = readPersistedAuth();
  if (!p) return null;
  if (!p.token || !p.refreshToken) return 'LOGGED_OUT';
  return p.refreshToken !== usedRefreshToken ? p : null;
}

/**
 * Single-flight token refresh: every concurrent caller awaits the same promise, so N parallel 401s
 * cause exactly ONE /api/auth/refresh call (the server rotates the token on each use, so a second
 * parallel call would present an already-rotated token and trip reuse detection).
 *
 * Resolves with the new access token. Rejects (error carries `.response` when the server answered).
 * Clears the session ONLY when the server definitively refused (400/401/403) — a network blip or 5xx
 * leaves the session intact so the user is not logged out by a flaky connection.
 */
export function refreshAccessToken(): Promise<string> {
  if (refreshInFlight) return refreshInFlight;
  const rt = useAuthStore.getState().refreshToken;
  if (!rt) return Promise.reject(new Error('no refresh token'));
  // Multi-tab: another tab may already have rotated the token (our in-memory copy is stale). Sending
  // the stale one would trip server-side reuse detection and revoke the whole session family.
  const other = otherTabRotated(rt);
  if (other === 'LOGGED_OUT') {
    adoptPersistedAuth(null);
    return Promise.reject(new Error('session ended in another tab'));
  }
  if (other) {
    adoptPersistedAuth(other);
    return Promise.resolve(other.token as string);
  }
  refreshInFlight = api
    .post('/api/auth/refresh', { refreshToken: rt })
    .then((res) => {
      const { accessToken, refreshToken } = res.data as { accessToken: string; refreshToken?: string };
      useAuthStore.getState().setTokens(accessToken, refreshToken ?? null);
      return accessToken;
    })
    .catch((err) => {
      const status = err?.response?.status;
      if (status === 400 || status === 401 || status === 403) {
        // The refusal may be because another tab rotated this token a moment ago (inside the server's
        // grace window): if a newer pair is persisted, adopt it instead of wiping every tab's session.
        const other = otherTabRotated(rt);
        if (other && other !== 'LOGGED_OUT') {
          adoptPersistedAuth(other);
          return other.token as string;
        }
        useAuthStore.getState().expireSession();
      }
      throw err;
    })
    .finally(() => {
      refreshInFlight = null;
    });
  return refreshInFlight;
}

type RetriableConfig = InternalAxiosRequestConfig & { _retry?: boolean };

api.interceptors.response.use(
  (r) => r,
  async (err) => {
    const cfg = err?.config as RetriableConfig | undefined;
    if (err?.response?.status !== 401 || !cfg || isAuthUrl(cfg.url)) return Promise.reject(err);

    const state = useAuthStore.getState();
    // No active session: a failed login/anonymous call — leave it alone.
    if (!state.token) return Promise.reject(err);

    // Legacy session (no refresh token) or this request was already retried once: log out as before.
    if (!state.refreshToken || cfg._retry) {
      state.expireSession();
      return Promise.reject(err);
    }
    cfg._retry = true; // one retry per request, ever — no loops

    try {
      // If a concurrent refresh already replaced the token this request was sent with, just retry
      // with the current one instead of burning another rotation.
      const sentWith = String(cfg.headers?.Authorization ?? '');
      const current = useAuthStore.getState().token;
      const fresh = current && sentWith !== `Bearer ${current}` ? current : await refreshAccessToken();
      cfg.headers.Authorization = `Bearer ${fresh}`;
      return await api(cfg);
    } catch (e) {
      // Refresh failed (session already cleared if the server refused) or the retried call failed.
      return Promise.reject(e === undefined ? err : e);
    }
  },
);

/**
 * Sign out: clear local state first (UI reacts immediately, works offline), then best-effort revoke
 * the server-side session family. Failure to reach the server is ignored — the refresh token will
 * simply expire; an access token already issued stays valid until its (short) TTL.
 */
export function signOut(): void {
  const rt = useAuthStore.getState().refreshToken;
  useAuthStore.getState().logout();
  if (rt) {
    api.post('/api/auth/logout', { refreshToken: rt }).catch(() => undefined);
  }
}
