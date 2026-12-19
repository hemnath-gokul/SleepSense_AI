import type { AppPreferences, ThemeMode, UserProfile } from "../types";

const USER_STORAGE_KEY = "user";
const TOKEN_STORAGE_KEY = "sleepsense_token";
const THEME_STORAGE_KEY = "sleepsense_theme";
const PREFS_STORAGE_KEY = "sleepsense_prefs";

const publicProfile = ({ _id, name, email, files }: UserProfile): UserProfile => ({
  _id,
  name,
  email,
  files,
});

export const getStoredUser = (): UserProfile | null => {
  try {
    const raw = localStorage.getItem(USER_STORAGE_KEY);
    if (!raw) return null;
    const stored = JSON.parse(raw) as UserProfile;
    // Older builds saved the whole login response, password included.
    if (stored && "password" in stored) setStoredUser(stored);
    return stored ? publicProfile(stored) : null;
  } catch {
    return null;
  }
};

export const setStoredUser = (user: UserProfile): void => {
  try {
    localStorage.setItem(USER_STORAGE_KEY, JSON.stringify(publicProfile(user)));
  } catch {
    // Storage can be unavailable (private mode, sandboxed preview). The
    // in-memory app still works for the current session.
  }
};

/** Signs out: the profile and its bearer token always go together. */
export const clearStoredUser = (): void => {
  clearStoredToken();
  try {
    localStorage.removeItem(USER_STORAGE_KEY);
  } catch {
    // Ignore unavailable storage.
  }
};

/**
 * The bearer token is kept in sessionStorage so it disappears when the tab
 * closes and is never shared between tabs. It is only usable on the ML service
 * and the protected v1 API; legacy routes continue to work with the stored user.
 */
export const getStoredToken = (): string | null => {
  try {
    return sessionStorage.getItem(TOKEN_STORAGE_KEY);
  } catch {
    return null;
  }
};

export const setStoredToken = (token: string): void => {
  try {
    sessionStorage.setItem(TOKEN_STORAGE_KEY, token);
  } catch {
    // Ignore unavailable storage.
  }
};

export const clearStoredToken = (): void => {
  try {
    sessionStorage.removeItem(TOKEN_STORAGE_KEY);
  } catch {
    // Ignore unavailable storage.
  }
};

export const getStoredTheme = (): ThemeMode => {
  try {
    const raw = localStorage.getItem(THEME_STORAGE_KEY);
    return raw === "light" ? "light" : "dark";
  } catch {
    return "dark";
  }
};

export const setStoredTheme = (theme: ThemeMode): void => {
  try {
    localStorage.setItem(THEME_STORAGE_KEY, theme);
  } catch {
    // Ignore unavailable storage.
  }
};

const DEFAULT_PREFS: AppPreferences = {
  autoPlayWaveform: true,
  epochsPerWindow: 20,
  compactTables: false,
};

export const getStoredPreferences = (): AppPreferences => {
  try {
    const raw = localStorage.getItem(PREFS_STORAGE_KEY);
    if (!raw) return DEFAULT_PREFS;
    return { ...DEFAULT_PREFS, ...(JSON.parse(raw) as Partial<AppPreferences>) };
  } catch {
    return DEFAULT_PREFS;
  }
};

export const setStoredPreferences = (prefs: AppPreferences): void => {
  try {
    localStorage.setItem(PREFS_STORAGE_KEY, JSON.stringify(prefs));
  } catch {
    // Ignore unavailable storage.
  }
};
