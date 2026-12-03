import type { LibraryEntry, LibraryPreferences, PendingEntry, SupabaseConfig } from "./types";

const LIBRARY_CACHE_KEY = "omnitrack-library";
const PENDING_ENTRIES_KEY = "omnitrack-pending-entries";
const LEGACY_PENDING_OWNER_KEY = "omnitrack-legacy-pending-owner";
const LIBRARY_PREFERENCES_KEY = "omnitrack-library-preferences";
const SUPABASE_CONFIG_KEY = "omnitrack-supabase-config";

export const defaultLibraryPreferences: LibraryPreferences = {
  status: "all",
  type: "all",
  sort: "last_updated",
};

export async function readLibraryPreferences(): Promise<LibraryPreferences> {
  const stored = await chrome.storage.local.get(LIBRARY_PREFERENCES_KEY);
  const preferences: unknown = stored[LIBRARY_PREFERENCES_KEY];
  if (preferences === undefined) return defaultLibraryPreferences;
  if (typeof preferences !== "object" || preferences === null) {
    throw new Error("Saved library preferences are invalid.");
  }
  const values = preferences as Record<string, unknown>;
  if (typeof values.status !== "string" || !values.status ||
    (values.type !== "all" && values.type !== "novel" && values.type !== "comic" &&
      values.type !== "anime" && values.type !== "movie") ||
    (values.sort !== "last_updated" && values.sort !== "alphabetical" &&
      values.sort !== "read_chapters" && values.sort !== "date_added")) {
    throw new Error("Saved library preferences are invalid.");
  }
  return { status: values.status, type: values.type, sort: values.sort };
}

export async function writeLibraryPreferences(preferences: LibraryPreferences): Promise<void> {
  await chrome.storage.local.set({ [LIBRARY_PREFERENCES_KEY]: preferences });
}

export async function readLibraryCache(userId: string): Promise<LibraryEntry[]> {
  const key = `${LIBRARY_CACHE_KEY}:${userId}`;
  const cached = await chrome.storage.local.get(key);
  const entries = cached[key];
  return Array.isArray(entries) ? (entries as LibraryEntry[]) : [];
}

export async function writeLibraryCache(userId: string, entries: LibraryEntry[]): Promise<void> {
  await chrome.storage.local.set({ [`${LIBRARY_CACHE_KEY}:${userId}`]: entries });
}

export async function clearAllLibraryCaches(): Promise<void> {
  const stored = await chrome.storage.local.get(null);
  const keys = Object.keys(stored).filter((key) =>
    key === LIBRARY_CACHE_KEY || key.startsWith(`${LIBRARY_CACHE_KEY}:`),
  );
  if (keys.length > 0) await chrome.storage.local.remove(keys);
}

export async function clearStoredSupabaseSessions(): Promise<void> {
  const stored = await chrome.storage.local.get(null);
  const keys = Object.keys(stored).filter((key) => key.startsWith("sb-") && key.endsWith("-auth-token"));
  if (keys.length > 0) await chrome.storage.local.remove(keys);
}

export async function readSupabaseConfig(): Promise<SupabaseConfig | null> {
  const stored = await chrome.storage.local.get(SUPABASE_CONFIG_KEY);
  const config: unknown = stored[SUPABASE_CONFIG_KEY];
  if (config === undefined) return null;
  if (typeof config !== "object" || config === null) {
    throw new Error("Saved Supabase configuration is invalid.");
  }
  const values = config as Record<string, unknown>;
  const accessToken = values.accessToken;
  if (typeof values.url !== "string" || typeof values.apiKey !== "string" ||
    (accessToken !== undefined && typeof accessToken !== "string")) {
    throw new Error("Saved Supabase configuration is invalid.");
  }
  return {
    url: values.url,
    apiKey: values.apiKey,
    ...(typeof accessToken === "string" ? { accessToken } : {}),
  };
}

export async function writeSupabaseConfig(config: SupabaseConfig): Promise<void> {
  await chrome.storage.local.set({ [SUPABASE_CONFIG_KEY]: config });
}

export async function clearSupabaseConfig(): Promise<void> {
  await chrome.storage.local.remove(SUPABASE_CONFIG_KEY);
}

export async function readPendingEntries(userId: string): Promise<PendingEntry[]> {
  const key = `${PENDING_ENTRIES_KEY}:${userId}`;
  const cached = await chrome.storage.local.get([key, PENDING_ENTRIES_KEY, LEGACY_PENDING_OWNER_KEY]);
  const legacy = cached[PENDING_ENTRIES_KEY];
  if (Array.isArray(legacy) && !cached[LEGACY_PENDING_OWNER_KEY]) {
    const entries = [...(Array.isArray(cached[key]) ? cached[key] : []), ...legacy] as PendingEntry[];
    await chrome.storage.local.set({ [key]: entries, [LEGACY_PENDING_OWNER_KEY]: userId });
    await chrome.storage.local.remove(PENDING_ENTRIES_KEY);
    return entries;
  }
  const entries = cached[key];
  return Array.isArray(entries) ? (entries as PendingEntry[]) : [];
}

export async function writePendingEntries(userId: string, entries: PendingEntry[]): Promise<void> {
  await chrome.storage.local.set({ [`${PENDING_ENTRIES_KEY}:${userId}`]: entries });
}
