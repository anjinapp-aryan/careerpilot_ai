import { create } from 'zustand';
import { persist } from 'zustand/middleware';

export interface AuthUser {
  userId: string;
  orgId: string;
  email: string;
  role: string;
  fullName: string;
}

interface AuthState {
  token: string | null;
  /** Opaque rotating refresh token (absent for sessions created before refresh existed —
   *  those simply log out on 401 as before). */
  refreshToken: string | null;
  user: AuthUser | null;
  /** True when the session was terminated by the server (expired/invalid token),
   *  not by an explicit user logout. Drives the "session expired" toast. */
  sessionExpired: boolean;
  login: (token: string, user: AuthUser, refreshToken?: string | null) => void;
  /** Replace the token pair after a successful refresh (user/session flags untouched). */
  setTokens: (token: string, refreshToken: string | null) => void;
  /** Explicit user-initiated sign-out. */
  logout: () => void;
  /** Server-initiated termination (401): clear session and flag it for recovery UX. */
  expireSession: () => void;
  /** Acknowledge the expiry flag once the toast has been shown. */
  clearSessionExpired: () => void;
}

export const useAuthStore = create<AuthState>()(
  persist(
    (set) => ({
      token: null,
      refreshToken: null,
      user: null,
      sessionExpired: false,
      login: (token, user, refreshToken = null) =>
        set({ token, refreshToken, user, sessionExpired: false }),
      setTokens: (token, refreshToken) => set({ token, refreshToken }),
      logout: () => set({ token: null, refreshToken: null, user: null, sessionExpired: false }),
      expireSession: () => set({ token: null, refreshToken: null, user: null, sessionExpired: true }),
      clearSessionExpired: () => set({ sessionExpired: false }),
    }),
    {
      name: 'careerpilot-auth',
      // Persist only credentials — the expiry flag is transient UI state.
      partialize: (s) => ({ token: s.token, refreshToken: s.refreshToken, user: s.user }),
    },
  ),
);

export const AUTH_STORAGE_KEY = 'careerpilot-auth';

interface PersistedAuth {
  token: string | null;
  refreshToken: string | null;
  user: AuthUser | null;
}

/** Reads the credentials another tab last persisted (null when absent/corrupt). */
export function readPersistedAuth(): PersistedAuth | null {
  try {
    const raw = typeof localStorage === 'undefined' ? null : localStorage.getItem(AUTH_STORAGE_KEY);
    if (!raw) return null;
    const st = (JSON.parse(raw) as { state?: Partial<PersistedAuth> }).state;
    if (!st) return null;
    return { token: st.token ?? null, refreshToken: st.refreshToken ?? null, user: st.user ?? null };
  } catch {
    return null;
  }
}

/** Copies another tab's persisted credentials into this tab's in-memory store. */
export function adoptPersistedAuth(p: PersistedAuth | null): void {
  if (!p || !p.token) {
    // Another tab signed out / expired the session: mirror it (no server call, no expiry toast).
    useAuthStore.setState({ token: null, refreshToken: null, user: null });
    return;
  }
  useAuthStore.setState({ token: p.token, refreshToken: p.refreshToken, user: p.user });
}

// Cross-tab sync: refresh tokens rotate on every use, so a tab holding a stale copy would present an
// already-rotated token and trip server-side reuse detection (family revoked, everyone logged out).
if (typeof window !== 'undefined' && typeof window.addEventListener === 'function') {
  window.addEventListener('storage', (e: StorageEvent) => {
    if (e.key !== null && e.key !== AUTH_STORAGE_KEY) return;
    if (e.key === null || e.newValue === null) return adoptPersistedAuth(null); // key removed / storage cleared
    adoptPersistedAuth(readPersistedAuth());
  });
}
