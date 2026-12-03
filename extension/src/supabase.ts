import { readSupabaseConfig } from "./cache";
import type { LibraryEntry, PendingEntry, SupabaseConfig } from "./types";

const PAGE_SIZE = 1000;

export function getSupabaseOrigin(value: string): string {
  let url: URL;
  try {
    url = new URL(value.trim().replace(/\/+$/, ""));
  } catch {
    throw new Error("Enter a valid HTTPS Supabase project URL.");
  }
  if (url.protocol !== "https:" || !url.hostname.endsWith(".supabase.co")) {
    throw new Error("The project URL must use an https://<project>.supabase.co URL.");
  }
  if (url.pathname !== "/" || url.search || url.hash) {
    throw new Error("Enter the project URL without a path or query.");
  }
  return url.origin;
}

export function normalizeSupabaseConfig(config: SupabaseConfig): SupabaseConfig {
  const url = getSupabaseOrigin(config.url);
  const apiKey = config.apiKey.trim();
  if (!apiKey) throw new Error("Enter your Supabase publishable or anon API key.");
  const accessToken = config.accessToken?.trim();
  if (apiKey.startsWith("sb_secret_") || decodeJwtClaims(apiKey)?.role === "service_role" ||
    (accessToken && (accessToken.startsWith("sb_secret_") || decodeJwtClaims(accessToken)?.role === "service_role"))) {
    throw new Error("Service-role keys cannot be used in the extension.");
  }
  return { url, apiKey, ...(accessToken ? { accessToken } : {}) };
}

function decodeJwtClaims(token: string): Record<string, unknown> | null {
  const payload = token.split(".")[1];
  if (!payload) return null;
  try {
    const base64 = payload.replace(/-/g, "+").replace(/_/g, "/");
    const claims: unknown = JSON.parse(atob(base64.padEnd(Math.ceil(base64.length / 4) * 4, "=")));
    return typeof claims === "object" && claims !== null ? claims as Record<string, unknown> : null;
  } catch {
    return null;
  }
}

export function getCacheUserId(config: SupabaseConfig): string {
  const project = new URL(config.url).hostname;
  const subject = config.accessToken ? decodeJwtClaims(config.accessToken)?.sub : undefined;
  return typeof subject === "string" && subject.trim() ? subject : `${project}:anonymous`;
}

async function request(path: string, init: RequestInit = {}): Promise<Response> {
  const storedConfig = await readSupabaseConfig();
  if (!storedConfig) throw new Error("Configure your Supabase project to access your library.");
  const config = normalizeSupabaseConfig(storedConfig);
  const origin = getSupabaseOrigin(config.url);
  const headers = new Headers(init.headers);
  headers.set("apikey", config.apiKey);
  headers.set("Authorization", `Bearer ${config.accessToken || config.apiKey}`);
  headers.set("Accept", "application/json");
  const response = await fetch(`${origin}/rest/v1/${path}`, { ...init, headers });
  if (!response.ok) {
    const detail = await response.text();
    throw new Error(`Supabase request failed (${response.status}): ${detail || response.statusText}`);
  }
  return response;
}

export async function fetchLibrary(): Promise<LibraryEntry[]> {
  const select = "id,series_id,title,type,sequence_number,publishing_status,user_status,current_unit,unit_name,source_url,cover_url,created_at,updated_at,series:series(title)";
  const [entries, titles, links] = await Promise.all([
    fetchPages<LibraryEntry>("media_entries", select, "updated_at.desc,id.asc"),
    fetchPages<{ series_id: string | null; entry_id: string | null; title: string }>(
      "alternate_titles", "series_id,entry_id,title", "id.asc",
    ),
    fetchPages<{ series_id: string; entry_id: string | null; url: string }>(
      "external_links", "series_id,entry_id,url", "id.asc",
    ),
  ]);
  const titlesByEntry = new Map<string, string[]>();
  const titlesBySeries = new Map<string, string[]>();
  const urlsByEntry = new Map<string, string[]>();
  const urlsBySeries = new Map<string, string[]>();
  for (const row of titles) {
    const key = row.entry_id ?? row.series_id;
    if (key) addToIndex(row.entry_id ? titlesByEntry : titlesBySeries, key, row.title);
  }
  for (const row of links) {
    addToIndex(row.entry_id ? urlsByEntry : urlsBySeries, row.entry_id ?? row.series_id, row.url);
  }
  return entries.map((entry) => ({
    ...entry,
    alternate_titles: [...(titlesByEntry.get(entry.id) ?? []), ...(entry.series_id ? titlesBySeries.get(entry.series_id) ?? [] : [])],
    external_urls: [...(urlsByEntry.get(entry.id) ?? []), ...(entry.series_id ? urlsBySeries.get(entry.series_id) ?? [] : [])],
  }));
}

function addToIndex(index: Map<string, string[]>, key: string, value: string) {
  const values = index.get(key);
  if (values) values.push(value);
  else index.set(key, [value]);
}

async function fetchPages<T>(table: string, select: string, order: string): Promise<T[]> {
  const rows: T[] = [];
  for (let offset = 0; ; offset += PAGE_SIZE) {
    const query = new URLSearchParams({ select, order, limit: String(PAGE_SIZE), offset: String(offset) });
    const results = (await (await request(`${table}?${query}`)).json()) as T[];
    rows.push(...results);
    if (results.length < PAGE_SIZE) return rows;
  }
}

export async function updateEntrySourceUrl(entry: LibraryEntry, sourceUrl: string): Promise<LibraryEntry> {
  const query = new URLSearchParams({
    id: `eq.${entry.id}`,
    source_url: entry.source_url === null ? "is.null" : `eq.${entry.source_url}`,
  });
  const response = await request(`media_entries?${query}`, {
    method: "PATCH",
    headers: { "Content-Type": "application/json", Prefer: "return=representation" },
    body: JSON.stringify({ source_url: sourceUrl }),
  });
  const updated = (await response.json()) as LibraryEntry[];
  if (updated.length !== 1) {
    throw new Error("The entry changed or could not be updated. Refresh and try again.");
  }
  return { ...entry, ...updated[0], series: entry.series };
}

export async function updateEntryTracking(entry: LibraryEntry, draft: PendingEntry): Promise<LibraryEntry> {
  const query = new URLSearchParams({ id: `eq.${entry.id}` });
  const response = await request(`media_entries?${query}`, {
    method: "PATCH",
    headers: { "Content-Type": "application/json", Prefer: "return=representation" },
    body: JSON.stringify({
      publishing_status: draft.publishingStatus,
      user_status: draft.userStatus,
      current_unit: draft.progress,
    }),
  });
  const updated = (await response.json()) as LibraryEntry[];
  if (updated.length !== 1) throw new Error("The entry could not be updated. Refresh and try again.");
  return { ...entry, ...updated[0], series: entry.series };
}

export async function addEntryLink(entry: LibraryEntry, sourceUrl: string): Promise<LibraryEntry> {
  if (!entry.series_id) throw new Error("Cannot attach an additional link without a series.");
  const response = await request("external_links", {
    method: "POST",
    headers: { "Content-Type": "application/json", Prefer: "return=representation" },
    body: JSON.stringify({
      series_id: entry.series_id,
      entry_id: entry.id,
      platform: "other",
      display_name: new URL(sourceUrl).hostname,
      url: sourceUrl,
    }),
  });
  const links = (await response.json()) as { url: string }[];
  if (links.length !== 1) throw new Error("Supabase did not return the added source link.");
  return { ...entry, external_urls: [...(entry.external_urls ?? []), links[0].url] };
}

async function findOrCreateNamedRow(table: "authors" | "platforms", name: string): Promise<string> {
  const rows = await fetchPages<{ id: string; name: string }>(table, "id,name", "name.asc,id.asc");
  const existing = rows.find((row) => row.name.trim().toLowerCase() === name.toLowerCase());
  if (existing) return existing.id;
  const response = await request(table, {
    method: "POST",
    headers: { "Content-Type": "application/json", Prefer: "return=representation" },
    body: JSON.stringify({ name }),
  });
  const created = (await response.json()) as { id: string }[];
  if (created.length !== 1) throw new Error(`Supabase did not return the created ${table === "authors" ? "creator" : "platform"}.`);
  return created[0].id;
}

export async function createEntry(draft: PendingEntry): Promise<LibraryEntry> {
  const platformId = draft.platform.trim() ? await findOrCreateNamedRow("platforms", draft.platform.trim()) : null;
  const authorId = draft.creator.trim() ? await findOrCreateNamedRow("authors", draft.creator.trim()) : null;
  const payload = {
    title: draft.title.trim(),
    type: draft.type,
    source_url: draft.sourceUrl,
    cover_url: draft.metadata.imageUrl,
    platform_id: platformId,
    publishing_status: draft.publishingStatus,
    user_status: draft.userStatus,
    current_unit: draft.progress,
  };
  const entryQuery = new URLSearchParams({ id: `eq.${draft.id}` });
  const existing = (await (await request(`media_entries?${entryQuery}`)).json()) as LibraryEntry[];
  const response = await request(existing.length ? `media_entries?${entryQuery}` : "media_entries", {
    method: existing.length ? "PATCH" : "POST",
    headers: {
      "Content-Type": "application/json",
      Prefer: "return=representation",
    },
    body: JSON.stringify(existing.length ? payload : { id: draft.id, ...payload }),
  });
  const entries = (await response.json()) as LibraryEntry[];
  if (entries.length !== 1) {
    throw new Error("Supabase did not return the created entry.");
  }
  const authorQuery = new URLSearchParams({ entry_id: `eq.${draft.id}`, role: "eq.author" });
  const links = (await (await request(`entry_authors?${authorQuery}`)).json()) as { author_id: string }[];
  for (const link of links) {
    if (link.author_id !== authorId) {
      const query = new URLSearchParams({ entry_id: `eq.${draft.id}`, role: "eq.author", author_id: `eq.${link.author_id}` });
      const deleted = await request(`entry_authors?${query}`, {
        method: "DELETE",
        headers: { Prefer: "return=representation" },
      });
      const rows = (await deleted.json()) as { author_id: string }[];
      if (rows.length !== 1) throw new Error("The previous creator could not be removed from the entry.");
    }
  }
  if (authorId && !links.some((link) => link.author_id === authorId)) {
    const response = await request("entry_authors", {
      method: "POST",
      headers: { "Content-Type": "application/json", Prefer: "return=representation" },
      body: JSON.stringify({ entry_id: draft.id, author_id: authorId, role: "author" }),
    });
    const created = (await response.json()) as { author_id: string }[];
    if (created.length !== 1) throw new Error("Supabase did not return the entry creator.");
  }
  return entries[0];
}
