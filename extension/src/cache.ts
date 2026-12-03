import type { LibraryEntry, LibraryPreferences, PendingEntry } from "./types";

const LIBRARY_CACHE_KEY = "omnitrack-library";
const PENDING_ENTRIES_KEY = "omnitrack-pending-entries";
const LIBRARY_PREFERENCES_KEY = "omnitrack-library-preferences";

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

export async function readLibraryCache(): Promise<LibraryEntry[]> {
  const cached = await chrome.storage.local.get(LIBRARY_CACHE_KEY);
  const entries = cached[LIBRARY_CACHE_KEY];
  return Array.isArray(entries) ? (entries as LibraryEntry[]) : [];
}

export async function writeLibraryCache(entries: LibraryEntry[]): Promise<void> {
  await chrome.storage.local.set({ [LIBRARY_CACHE_KEY]: entries });
}

export async function readPendingEntries(): Promise<PendingEntry[]> {
  const cached = await chrome.storage.local.get(PENDING_ENTRIES_KEY);
  const entries = cached[PENDING_ENTRIES_KEY];
  return Array.isArray(entries) ? (entries as PendingEntry[]) : [];
}

export async function writePendingEntries(entries: PendingEntry[]): Promise<void> {
  await chrome.storage.local.set({ [PENDING_ENTRIES_KEY]: entries });
}
