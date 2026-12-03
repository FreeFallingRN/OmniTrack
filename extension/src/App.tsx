import { useEffect, useMemo, useState } from "react";
import {
  clearAllLibraryCaches, clearStoredSupabaseSessions, clearSupabaseConfig, defaultLibraryPreferences, readLibraryCache,
  readLibraryPreferences, readPendingEntries, readSupabaseConfig, writeLibraryCache, writeLibraryPreferences,
  writePendingEntries, writeSupabaseConfig,
} from "./cache";
import { displayLabel } from "./displayLabels";
import {
  addEntryLink, createEntry, fetchLibrary, getCacheUserId, getSupabaseOrigin, normalizeSupabaseConfig,
  updateEntrySourceUrl, updateEntryTracking,
} from "./supabase";
import type { LibraryEntry, LibraryPreferences, LibrarySort, MediaType, PendingEntry, PublishingStatus, SupabaseConfig, TabMetadata, TabMetadataResponse, UserStatus } from "./types";

const mediaTypes: MediaType[] = ["novel", "comic", "anime", "movie"];
const statuses: UserStatus[] = ["planning", "in_progress", "paused", "completed", "dropped"];
const publishingStatuses: PublishingStatus[] = ["announced", "releasing", "hiatus", "completed", "discontinued"];

function compareDates(a: string | undefined, b: string | undefined): number {
  const first = a ? Date.parse(a) : NaN;
  const second = b ? Date.parse(b) : NaN;
  if (Number.isNaN(first)) return Number.isNaN(second) ? 0 : 1;
  if (Number.isNaN(second)) return -1;
  return second - first;
}

function safeHttpUrl(value: string): string | null {
  try {
    const url = new URL(value);
    return url.protocol === "https:" || url.protocol === "http:" ? url.href : null;
  } catch {
    return null;
  }
}

function normalizedUrl(value: string): string | null {
  const safe = safeHttpUrl(value.trim());
  if (!safe) return null;
  const url = new URL(safe);
  url.hash = "";
  url.pathname = url.pathname.replace(/\/+$/, "") || "/";
  url.searchParams.sort();
  return url.href;
}

function findMatches(entries: LibraryEntry[], title: string, sourceUrl: string): LibraryEntry[] {
  const normalizedTitle = title.trim().toLowerCase();
  const url = normalizedUrl(sourceUrl);
  return entries
    .map((entry) => {
      const urlMatch = url !== null && [entry.source_url, ...(entry.external_urls ?? [])]
        .some((value) => value && normalizedUrl(value) === url);
      const titleMatch = normalizedTitle !== "" &&
        [entry.title, entry.series?.title, ...(entry.alternate_titles ?? [])]
          .some((value) => value?.trim().toLowerCase() === normalizedTitle);
      return { entry, score: urlMatch ? 2 : titleMatch ? 1 : 0 };
    })
    .filter((match) => match.score > 0)
    .sort((a, b) => b.score - a.score)
    .map((match) => match.entry);
}

export default function App() {
  const [config, setConfig] = useState<SupabaseConfig | null>(null);
  const [checking, setChecking] = useState(true);
  const [configurationBusy, setConfigurationBusy] = useState(false);
  const [configurationError, setConfigurationError] = useState("");
  const [editingConfiguration, setEditingConfiguration] = useState(false);
  const [configurationRevision, setConfigurationRevision] = useState(0);

  useEffect(() => {
    let active = true;
    void (async () => {
      try {
        const saved = await readSupabaseConfig();
        if (saved && active) {
          setConfig(normalizeSupabaseConfig(saved));
        }
      } catch (cause) {
        if (active) setConfigurationError(cause instanceof Error ? cause.message : "Could not read Supabase configuration.");
      } finally {
        if (active) setChecking(false);
      }
    })();
    return () => { active = false; };
  }, []);

  async function saveConfiguration(nextConfig: SupabaseConfig) {
    setConfigurationError("");
    setConfigurationBusy(true);
    try {
      const normalized = normalizeSupabaseConfig(nextConfig);
      const granted = await chrome.permissions.request({
        origins: [`${getSupabaseOrigin(normalized.url)}/*`],
      });
      if (!granted) throw new Error("Grant access to your Supabase project to continue.");
      const changed = !config || config.url !== normalized.url || config.apiKey !== normalized.apiKey ||
        config.accessToken !== normalized.accessToken;
      if (changed) {
        await clearAllLibraryCaches();
        await clearStoredSupabaseSessions();
      }
      await writeSupabaseConfig(normalized);
      setConfig(normalized);
      setConfigurationRevision((revision) => revision + 1);
      setEditingConfiguration(false);
    } catch (cause) {
      setConfigurationError(cause instanceof Error ? cause.message : "Could not save Supabase configuration.");
    } finally {
      setConfigurationBusy(false);
    }
  }

  async function resetConfiguration() {
    setConfigurationError("");
    setConfigurationBusy(true);
    try {
      await clearAllLibraryCaches();
      await clearStoredSupabaseSessions();
      await clearSupabaseConfig();
      setConfig(null);
      setEditingConfiguration(false);
      setConfigurationRevision((revision) => revision + 1);
      if (config) {
        await chrome.permissions.remove({ origins: [`${getSupabaseOrigin(config.url)}/*`] });
      }
    } catch (cause) {
      setConfigurationError(cause instanceof Error ? cause.message : "Could not reset the Supabase configuration.");
    } finally {
      setConfigurationBusy(false);
    }
  }

  if (checking) return <main className="app"><p className="muted">Loading configuration...</p></main>;
  if (!config || editingConfiguration) {
    return (
      <ConfigurationForm
        key={configurationRevision}
        initialConfig={config}
        busy={configurationBusy}
        error={configurationError}
        onSave={saveConfiguration}
        onReset={resetConfiguration}
        onCancel={() => { setConfigurationError(""); setEditingConfiguration(false); }}
      />
    );
  }
  return (
    <Library
      key={`${getCacheUserId(config)}:${configurationRevision}`}
      userId={getCacheUserId(config)}
      supabaseOrigin={getSupabaseOrigin(config.url)}
      onConfigure={() => { setConfigurationError(""); setEditingConfiguration(true); }}
      configurationBusy={configurationBusy}
    />
  );
}

function ConfigurationForm({ initialConfig, busy, error, onSave, onReset, onCancel }: {
  initialConfig: SupabaseConfig | null;
  busy: boolean;
  error: string;
  onSave: (config: SupabaseConfig) => Promise<void>;
  onReset: () => Promise<void>;
  onCancel: () => void;
}) {
  const [url, setUrl] = useState(initialConfig?.url ?? "");
  const [apiKey, setApiKey] = useState(initialConfig?.apiKey ?? "");
  const [accessToken, setAccessToken] = useState(initialConfig?.accessToken ?? "");

  return (
    <main className="app">
      <header className="header"><div><p className="eyebrow">OMNITRACK</p><h1>{initialConfig ? "Connection" : "Connect"}</h1></div></header>
      <form className="entry-form" onSubmit={(event) => {
        event.preventDefault();
        void onSave({ url, apiKey, accessToken });
      }}>
        <p className="description">Use your Supabase project URL and publishable or anon API key.</p>
        <label>Project URL<input type="url" autoComplete="url" placeholder="https://project.supabase.co" value={url} onChange={(event) => setUrl(event.target.value)} required /></label>
        <label>API key<input type="password" autoComplete="off" value={apiKey} onChange={(event) => setApiKey(event.target.value)} required /></label>
        <label>Supabase access token (optional)<input type="password" autoComplete="off" value={accessToken} onChange={(event) => setAccessToken(event.target.value)} /></label>
        <p className="description">Use a Supabase user JWT for signed-in RLS access, not a GitHub token. Replace it when it expires; never use a service-role key.</p>
        {error && <p className="message error" role="alert">{error}</p>}
        <div className="form-actions">
          {initialConfig && <button className="secondary-button" type="button" onClick={() => void onReset()} disabled={busy}>Reset</button>}
          {initialConfig && <button className="secondary-button" type="button" onClick={onCancel} disabled={busy}>Cancel</button>}
          <button className="primary-button" type="submit" disabled={busy}>{busy ? "Saving..." : "Save"}</button>
        </div>
      </form>
    </main>
  );
}

function Library({ userId, supabaseOrigin, onConfigure, configurationBusy }: {
  userId: string;
  supabaseOrigin: string;
  onConfigure: () => void;
  configurationBusy: boolean;
}) {
  const [entries, setEntries] = useState<LibraryEntry[]>([]);
  const [pendingEntries, setPendingEntries] = useState<PendingEntry[]>([]);
  const [query, setQuery] = useState("");
  const [preferences, setPreferences] = useState<LibraryPreferences>(defaultLibraryPreferences);
  const [preferencesBusy, setPreferencesBusy] = useState(true);
  const [preferencesError, setPreferencesError] = useState("");
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [busy, setBusy] = useState(false);
  const [hasSupabasePermission, setHasSupabasePermission] = useState(false);
  const [metadata, setMetadata] = useState<TabMetadata | null>(null);
  const [activeTabMetadata, setActiveTabMetadata] = useState<TabMetadata | null>(null);
  const [activeTabError, setActiveTabError] = useState("");
  const [editingPendingId, setEditingPendingId] = useState<string | null>(null);
  const [title, setTitle] = useState("");
  const [sourceUrl, setSourceUrl] = useState("");
  const [type, setType] = useState<MediaType>("novel");
  const [creator, setCreator] = useState("");
  const [platform, setPlatform] = useState("");
  const [publishingStatus, setPublishingStatus] = useState<PublishingStatus>("releasing");
  const [userStatus, setUserStatus] = useState<UserStatus>("planning");
  const [progress, setProgress] = useState("0");
  const [selectedMatchId, setSelectedMatchId] = useState<string | null>(null);
  const [replaceSource, setReplaceSource] = useState(false);

  async function ensureSupabasePermission(requestPermission: boolean): Promise<boolean> {
    const permission = { origins: [`${supabaseOrigin}/*`] };
    if (requestPermission) {
      const granted = await chrome.permissions.request(permission);
      setHasSupabasePermission(granted);
      if (!granted) setNotice("Grant Supabase access to load and add library entries.");
      return granted;
    }

    const granted = await chrome.permissions.contains(permission);
    setHasSupabasePermission(granted);
    return granted;
  }

  async function refreshLibrary(requestPermission: boolean) {
    setError("");
    setNotice("");
    setBusy(true);
    try {
      if (!(await ensureSupabasePermission(requestPermission))) {
        setNotice("Connect to Supabase to load your library.");
        return;
      }
      const latest = await fetchLibrary();
      await writeLibraryCache(userId, latest);
      setEntries(latest);
      setNotice("");
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "Could not load your library.");
    } finally {
      setBusy(false);
    }
  }

  useEffect(() => {
    let active = true;
    void readLibraryPreferences()
      .then((saved) => {
        if (active) setPreferences(saved);
      })
      .catch((cause: unknown) => {
        if (active) setPreferencesError(cause instanceof Error ? cause.message : "Could not read library preferences.");
      })
      .finally(() => {
        if (active) setPreferencesBusy(false);
      });
    void Promise.all([readLibraryCache(userId), readPendingEntries(userId)])
      .then(([cached, pending]) => {
        if (!active) return;
        setEntries(cached);
        setPendingEntries(pending);
        if (pending.length > 0) {
          setMetadata(pending[0].metadata);
          setTitle(pending[0].title);
          setSourceUrl(pending[0].sourceUrl);
          setType(pending[0].type);
          setCreator(pending[0].creator ?? pending[0].metadata.creator ?? "");
          setPlatform(pending[0].platform ?? pending[0].metadata.platform ?? "");
          setPublishingStatus(pending[0].publishingStatus ?? pending[0].metadata.publishingStatus ?? "releasing");
          setUserStatus(pending[0].userStatus ?? ((pending[0].metadata.progress ?? 0) > 0 ? "in_progress" : "planning"));
          setProgress(String(pending[0].progress ?? pending[0].metadata.progress ?? 0));
          setSelectedMatchId(pending[0].targetEntryId ?? null);
          setReplaceSource(pending[0].replaceSource ?? false);
          setEditingPendingId(pending[0].id);
          setNotice("A previous entry is waiting to upload.");
        }
      })
      .catch((cause: unknown) => {
        if (active) setError(cause instanceof Error ? cause.message : "Could not read the library cache.");
      });
    void (async () => {
      try {
        if (await ensureSupabasePermission(false)) {
          if (active) await refreshLibrary(false);
        } else {
          if (active) setNotice("Connect to Supabase to load your library.");
        }
      } catch (cause) {
        if (active) setError(cause instanceof Error ? cause.message : "Could not connect to Supabase.");
      }
    })();
    void (async () => {
      try {
        const response = (await chrome.runtime.sendMessage({
          type: "GET_ACTIVE_TAB_METADATA",
        })) as TabMetadataResponse;
        if (!response?.ok) throw new Error(response?.error ?? "Could not read the active tab.");
        if (active) {
          setActiveTabMetadata(response.metadata);
          setActiveTabError("");
        }
      } catch (cause) {
        if (active) {
          setActiveTabMetadata(null);
          setActiveTabError(cause instanceof Error ? cause.message : "Could not read the active tab.");
        }
      }
    })();
    return () => {
      active = false;
    };
  }, []);

  const filteredEntries = useMemo(() => {
    const normalized = query.trim().toLocaleLowerCase();
    return entries.filter((entry) =>
      (preferences.status === "all" || entry.user_status === preferences.status) &&
      (preferences.type === "all" || entry.type === preferences.type) &&
      (!normalized || [entry.title, entry.series?.title, entry.type, entry.user_status]
        .some((value) => value?.toLocaleLowerCase().includes(normalized))),
    ).sort((a, b) => {
      switch (preferences.sort) {
        case "alphabetical": return a.title.localeCompare(b.title, undefined, { sensitivity: "base" });
        case "read_chapters": return Number(b.current_unit) - Number(a.current_unit);
        case "date_added": return compareDates(a.created_at, b.created_at);
        case "last_updated": return compareDates(a.updated_at, b.updated_at);
      }
    });
  }, [entries, query, preferences]);

  const availableStatuses = useMemo(
    () => [...new Set([...statuses, ...entries.map((entry) => entry.user_status), preferences.status])]
      .filter((status) => status !== "all"),
    [entries, preferences.status],
  );
  const filtersActive = preferences.status !== "all" || preferences.type !== "all" ||
    preferences.sort !== "last_updated";

  async function updatePreferences(next: LibraryPreferences) {
    setPreferencesBusy(true);
    try {
      await writeLibraryPreferences(next);
      setPreferences(next);
      setPreferencesError("");
    } catch (cause) {
      setPreferencesError(cause instanceof Error ? cause.message : "Could not save library preferences.");
    } finally {
      setPreferencesBusy(false);
    }
  }

  const matches = useMemo(
    () => metadata ? findMatches(entries, title, sourceUrl).filter((entry) => entry.id !== editingPendingId) : [],
    [entries, metadata, title, sourceUrl, editingPendingId],
  );
  const pinnedEntry = useMemo(() => {
    if (!activeTabMetadata || query.trim()) return null;
    const match = findMatches(entries, activeTabMetadata.title, activeTabMetadata.url)[0];
    return match && filteredEntries.some((entry) => entry.id === match.id) ? match : null;
  }, [activeTabMetadata, entries, filteredEntries, query]);
  const matchedEntry = matches.find((entry) => entry.id === selectedMatchId) ??
    (matches.length === 1 ? matches[0] : null);
  const pendingSeparate = pendingEntries.find((entry) => entry.id === editingPendingId)?.forceCreate === true;
  const pinnedCoverUrl = pinnedEntry ? safeHttpUrl(pinnedEntry.cover_url ?? "") : null;

  async function beginAddFromTab() {
    if (configurationBusy) return;
    setError("");
    setNotice("");
    setBusy(true);
    try {
      if (!(await ensureSupabasePermission(true))) return;
      const response = (await chrome.runtime.sendMessage({
        type: "GET_ACTIVE_TAB_METADATA",
      })) as TabMetadataResponse;
      if (!response?.ok) throw new Error(response?.error ?? "Could not read the active tab.");
      const latest = await fetchLibrary();
      await writeLibraryCache(userId, latest);
      setEntries(latest);
      setMetadata(response.metadata);
      setActiveTabMetadata(response.metadata);
      setActiveTabError("");
      setTitle(response.metadata.title);
      setSourceUrl(response.metadata.url);
      setType("novel");
      setCreator(response.metadata.creator ?? "");
      setPlatform(response.metadata.platform ?? "");
      setPublishingStatus(response.metadata.publishingStatus ?? "releasing");
      setUserStatus((response.metadata.progress ?? 0) > 0 ? "in_progress" : "planning");
      setProgress(String(response.metadata.progress ?? 0));
      setEditingPendingId(null);
      setSelectedMatchId(null);
      setReplaceSource(false);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "Could not read the active tab.");
    } finally {
      setBusy(false);
    }
  }

  async function submitEntry(forceCreate = false) {
    if (!metadata || configurationBusy) return;
    const url = safeHttpUrl(sourceUrl.trim());
    if (!title.trim()) {
      setError("Enter a title for this entry.");
      return;
    }
    if (!url) {
      setError("Enter a valid http or https source URL.");
      return;
    }
    const progressValue = Number(progress);
    if (!progress.trim() || !Number.isFinite(progressValue) || progressValue < 0 ||
      progressValue > 99999.99 || !/^\d+(?:\.\d{1,2})?$/.test(progress)) {
      setError("Enter progress between 0 and 99999.99, with at most two decimal places.");
      return;
    }

    const pending = editingPendingId ? pendingEntries.find((entry) => entry.id === editingPendingId) : undefined;
    const creatingSeparate = forceCreate || pending?.forceCreate === true;
    let draft: PendingEntry = {
      id: editingPendingId ?? crypto.randomUUID(),
      metadata,
      title: title.trim(),
      type,
      sourceUrl: url,
      creator: creator.trim(),
      platform: platform.trim(),
      publishingStatus,
      userStatus,
      progress: progressValue,
      targetEntryId: pending?.targetEntryId ? selectedMatchId ?? pending.targetEntryId : undefined,
      replaceSource,
      forceCreate: creatingSeparate,
    };
    setError("");
    setBusy(true);
    let entry: LibraryEntry;
    let updatedExisting = false;
    let latest: LibraryEntry[];
    try {
      latest = await fetchLibrary();
      setEntries(latest);
      const latestMatches = findMatches(latest, draft.title, draft.sourceUrl)
        .filter((candidate) => candidate.id !== editingPendingId);
      const latestMatch = latestMatches.find((candidate) => candidate.id === selectedMatchId) ??
        (latestMatches.length === 1 ? latestMatches[0] : null);
      if (!creatingSeparate && draft.targetEntryId && latestMatch?.id !== draft.targetEntryId) {
        setNotice("The entry selected for this pending update is no longer a match. Review it before continuing.");
        setBusy(false);
        return;
      }
      if (!creatingSeparate && (latestMatches.length > 0 || matchedEntry)) {
        if (!latestMatch || latestMatch.id !== matchedEntry?.id ||
          (replaceSource && latestMatch.source_url !== matchedEntry?.source_url)) {
          setSelectedMatchId(null);
          setReplaceSource(false);
          setNotice("Library matches changed. Review the existing entries before continuing.");
          setBusy(false);
          return;
        }
        updatedExisting = true;
        draft = { ...draft, targetEntryId: latestMatch.id };
        const drafts = [...pendingEntries.filter((pending) => pending.id !== draft.id), draft];
        await writePendingEntries(userId, drafts);
        setPendingEntries(drafts);
        setEditingPendingId(draft.id);
        const alreadyLinked = [latestMatch.source_url, ...(latestMatch.external_urls ?? [])]
          .some((value) => value && normalizedUrl(value) === normalizedUrl(draft.sourceUrl));
        if (!alreadyLinked && (!latestMatch.source_url || replaceSource)) {
          entry = await updateEntrySourceUrl(latestMatch, draft.sourceUrl);
        } else if (!alreadyLinked && latestMatch.series_id) {
          entry = await addEntryLink(latestMatch, draft.sourceUrl);
        } else {
          entry = latestMatch;
        }
        entry = await updateEntryTracking(entry, draft);
      } else {
        draft = { ...draft, targetEntryId: undefined, forceCreate: true };
        const drafts = [...pendingEntries.filter((pending) => pending.id !== draft.id), draft];
        await writePendingEntries(userId, drafts);
        setPendingEntries(drafts);
        setEditingPendingId(draft.id);
        entry = await createEntry(draft);
      }
    } catch (cause) {
      const message = cause instanceof Error ? cause.message : "Could not save this entry.";
      const failedDrafts = [
        ...pendingEntries.filter((pending) => pending.id !== draft.id),
        draft,
      ];
      try {
        await writePendingEntries(userId, failedDrafts);
        setPendingEntries(failedDrafts);
        setEditingPendingId(draft.id);
        setError(`${message} This entry was saved locally for retry.`);
      } catch (storageError) {
        const storageMessage = storageError instanceof Error ? storageError.message : "Local storage failed.";
        setError(`${message} The draft could not be saved locally: ${storageMessage}`);
      }
      setBusy(false);
      return;
    }

    const remainingPending = pendingEntries.filter((pending) => pending.id !== draft.id);
    const updated = [entry, ...latest.filter((existing) => existing.id !== entry.id)];
    setPendingEntries(remainingPending);
    setEntries(updated);
    setMetadata(null);
    setEditingPendingId(null);
    setNotice(updatedExisting ? "Existing entry updated." : "Entry added to your library.");
    if (updatedExisting) setQuery(entry.title);
    try {
      await writePendingEntries(userId, remainingPending);
      await writeLibraryCache(userId, updated);
    } catch (cause) {
      const message = cause instanceof Error ? cause.message : "Local storage failed.";
      setError(`Entry was saved, but the local cache could not be updated: ${message}`);
    } finally {
      setBusy(false);
    }
  }

  function editPendingEntry(entry: PendingEntry) {
    setMetadata(entry.metadata);
    setTitle(entry.title);
    setSourceUrl(entry.sourceUrl);
    setType(entry.type);
    setCreator(entry.creator ?? entry.metadata.creator ?? "");
    setPlatform(entry.platform ?? entry.metadata.platform ?? "");
    setPublishingStatus(entry.publishingStatus ?? entry.metadata.publishingStatus ?? "releasing");
    setUserStatus(entry.userStatus ?? ((entry.metadata.progress ?? 0) > 0 ? "in_progress" : "planning"));
    setProgress(String(entry.progress ?? entry.metadata.progress ?? 0));
    setEditingPendingId(entry.id);
    setSelectedMatchId(entry.targetEntryId ?? null);
    setReplaceSource(entry.replaceSource ?? false);
    setError("");
    setNotice("");
  }

  return (
    <main className="app">
      <header className="header">
        <div>
          <p className="eyebrow">OMNITRACK</p>
          <h1>My library</h1>
        </div>
        <div className="header-actions">
          <button className="icon-button" onClick={() => void refreshLibrary(true)} disabled={busy || configurationBusy} aria-label={hasSupabasePermission ? "Refresh library" : "Connect to Supabase"} title={hasSupabasePermission ? "Refresh library" : "Connect to Supabase"}>
            {hasSupabasePermission ? "↻" : "Connect"}
          </button>
          <button className="icon-button" onClick={onConfigure} disabled={busy || configurationBusy}>Settings</button>
        </div>
      </header>

      {pinnedEntry && (
        <section className="library-match" aria-label="Current tab match in your library">
          <div className="library-match-heading">
            <span className="library-match-label">In your library</span>
            <span className="library-match-status">{displayLabel(pinnedEntry.user_status)}</span>
          </div>
          <div className="library-match-content">
            <div className="entry-cover" aria-hidden="true">
              {pinnedCoverUrl && (
                <img
                  src={pinnedCoverUrl}
                  alt=""
                  onError={(event) => {
                    event.currentTarget.hidden = true;
                  }}
                />
              )}
            </div>
            <div className="entry-copy">
              <strong>{pinnedEntry.title}</strong>
              {pinnedEntry.series?.title && <span>{pinnedEntry.series.title}</span>}
              <small>{displayLabel(pinnedEntry.type)} · {pinnedEntry.unit_name} {pinnedEntry.current_unit}</small>
            </div>
          </div>
        </section>
      )}

      <button className="add-button" onClick={() => void beginAddFromTab()} disabled={busy || configurationBusy}>
        + Add from current tab
      </button>

      {metadata && (
        <form className="entry-form" onSubmit={(event) => { event.preventDefault(); void submitEntry(); }}>
          <h2>{editingPendingId ? "Retry pending entry" : "Add from current tab"}</h2>
          {matches.length > 0 && (
            <section className="duplicate-notice" aria-label="Existing library entries">
              <strong>Already in your library</strong>
              <span>Updating will save the publishing status, user status, and progress shown below.</span>
              {matches.length > 1 && <span>Choose an entry to update or view:</span>}
              {matches.map((entry) => (
                <label key={entry.id} className="duplicate-entry">
                  {matches.length > 1 && (
                    <input type="radio" name="matched-entry" checked={matchedEntry?.id === entry.id}
                      onChange={() => { setSelectedMatchId(entry.id); setReplaceSource(false); }} />
                  )}
                  <span><strong>{entry.title}</strong><small>{entry.series?.title && `${entry.series.title} · `}
                    {displayLabel(entry.type)} · {displayLabel(entry.user_status)} · {entry.unit_name} {entry.current_unit}</small></span>
                </label>
              ))}
            </section>
          )}
          <label>
            Title
            <input value={title} onChange={(event) => { setTitle(event.target.value); setSelectedMatchId(null); setReplaceSource(false); }} required maxLength={300} />
          </label>
          <label>
            Source URL
            <input type="url" value={sourceUrl} onChange={(event) => { setSourceUrl(event.target.value); setSelectedMatchId(null); setReplaceSource(false); }} required />
          </label>
          <label>
            Creator
            <input value={creator} onChange={(event) => setCreator(event.target.value)} />
          </label>
          <label>
            Platform
            <input value={platform} onChange={(event) => setPlatform(event.target.value)} />
          </label>
          <label>
            Type
            <select value={type} onChange={(event) => setType(event.target.value as MediaType)}>
              {mediaTypes.map((mediaType) => (
                <option key={mediaType} value={mediaType}>{displayLabel(mediaType)}</option>
              ))}
            </select>
          </label>
          <div className="tracking-fields">
            <label>
              Publishing status
              <select value={publishingStatus} onChange={(event) => setPublishingStatus(event.target.value as PublishingStatus)}>
                {publishingStatuses.map((status) => (
                  <option key={status} value={status}>{displayLabel(status)}</option>
                ))}
              </select>
            </label>
            <label>
              User status
              <select value={userStatus} onChange={(event) => setUserStatus(event.target.value as UserStatus)}>
                {statuses.map((status) => (
                  <option key={status} value={status}>{displayLabel(status)}</option>
                ))}
              </select>
            </label>
            <label className="progress-field">
              Progress
              <input type="number" min="0" max="99999.99" step="0.01" value={progress}
                onChange={(event) => setProgress(event.target.value)} required />
            </label>
          </div>
          {matchedEntry?.source_url && !matchedEntry.series_id &&
            normalizedUrl(matchedEntry.source_url) !== normalizedUrl(sourceUrl) &&
            !(matchedEntry.external_urls ?? []).some((url) => normalizedUrl(url) === normalizedUrl(sourceUrl)) && (
              <label className="replace-source">
                <input type="checkbox" checked={replaceSource} onChange={(event) => setReplaceSource(event.target.checked)} />
                Replace existing source URL ({matchedEntry.source_url})
              </label>
            )}
          {matchedEntry?.source_url && matchedEntry.series_id &&
            normalizedUrl(matchedEntry.source_url) !== normalizedUrl(sourceUrl) &&
            !(matchedEntry.external_urls ?? []).some((url) => normalizedUrl(url) === normalizedUrl(sourceUrl)) && (
              <p className="description">The source URL will be added as an additional link.</p>
            )}
          {metadata.description && <p className="description">{metadata.description}</p>}
          <div className="form-actions">
            <button
              type="button"
              className="secondary-button"
              onClick={() => {
                setMetadata(null);
                setEditingPendingId(null);
              }}
            >
              Cancel
            </button>
            {matches.length > 0 && (
              <button type="button" className="secondary-button" disabled={busy || configurationBusy}
                onClick={(event) => { if (event.currentTarget.form?.reportValidity()) void submitEntry(true); }}>
                Create separate entry
              </button>
            )}
            <button type="submit" className="primary-button" disabled={busy || configurationBusy || (!pendingSeparate && matches.length > 1 && !matchedEntry)}>
              {pendingSeparate ? "Retry entry" : matches.length ? "Update entry" : "Add entry"}
            </button>
          </div>
        </form>
      )}

      {pendingEntries.length > 0 && !editingPendingId && (
        <section className="pending">
          <strong>Pending uploads</strong>
          {pendingEntries.map((pending) => (
            <button key={pending.id} onClick={() => editPendingEntry(pending)}>
              Retry: {pending.title}
            </button>
          ))}
        </section>
      )}

      <label className="search">
        <span className="visually-hidden">Search your library</span>
        <span className="search-icon" aria-hidden="true">⌕</span>
        <input
          type="search"
          placeholder="Search title, series, type..."
          value={query}
          onChange={(event) => setQuery(event.target.value)}
        />
      </label>

      <div className="library-controls" aria-label="Library filters and sort">
        <select
          aria-label="Filter by status"
          className={preferences.status !== "all" ? "active" : ""}
          value={preferences.status}
          disabled={preferencesBusy}
          onChange={(event) => void updatePreferences({ ...preferences, status: event.target.value })}
        >
          <option value="all">Status: All</option>
          {availableStatuses.map((status) => (
            <option key={status} value={status}>{displayLabel(status)}</option>
          ))}
        </select>
        <select
          aria-label="Filter by media type"
          className={preferences.type !== "all" ? "active" : ""}
          value={preferences.type}
          disabled={preferencesBusy}
          onChange={(event) => void updatePreferences({ ...preferences, type: event.target.value as MediaType | "all" })}
        >
          <option value="all">Type: All</option>
          {mediaTypes.map((mediaType) => (
            <option key={mediaType} value={mediaType}>{displayLabel(mediaType)}</option>
          ))}
        </select>
        <select
          aria-label="Sort library"
          className={preferences.sort !== "last_updated" ? "active" : ""}
          value={preferences.sort}
          disabled={preferencesBusy}
          onChange={(event) => void updatePreferences({ ...preferences, sort: event.target.value as LibrarySort })}
        >
          <option value="last_updated">Last Updated</option>
          <option value="alphabetical">Title (A–Z)</option>
          <option value="read_chapters">Progress</option>
          <option value="date_added">Recently Added</option>
        </select>
        {filtersActive && (
          <button type="button" disabled={preferencesBusy} onClick={() => void updatePreferences(defaultLibraryPreferences)}>
            Reset
          </button>
        )}
      </div>

      {preferencesError && <p className="message error" role="alert">{preferencesError}</p>}
      {error && <p className="message error" role="alert">{error}</p>}
      {activeTabError && <p className="message error" role="alert">{activeTabError}</p>}
      {notice && <p className="message" role="status">{notice}</p>}
      {busy && <p className="muted">Loading...</p>}
      {!busy && filteredEntries.length === 0 && (
        <p className="empty">{entries.length ? "No entries match your search or filters." : "Your library will appear here."}</p>
      )}
      <ul className="entry-list">
        {filteredEntries.map((entry) => {
          const entryUrl = safeHttpUrl(entry.source_url ?? "");
          const coverUrl = safeHttpUrl(entry.cover_url ?? "");
          return (
            <li className="entry" key={entry.id}>
              <div className="entry-cover" aria-hidden="true">
                {coverUrl && (
                  <img
                    src={coverUrl}
                    alt=""
                    loading="lazy"
                    onError={(event) => {
                      event.currentTarget.hidden = true;
                    }}
                  />
                )}
              </div>
              <div className="entry-copy">
                <strong>{entry.title}</strong>
                {entry.series?.title && <span>{entry.series.title}</span>}
                <small>
                  {displayLabel(entry.type)} · {displayLabel(entry.user_status)}
                  {entry.current_unit > 0 && ` · ${entry.unit_name} ${entry.current_unit}`}
                </small>
              </div>
              {entryUrl && (
                <a className="open-link" href={entryUrl} target="_blank" rel="noreferrer" aria-label={`Open ${entry.title}`}>
                  ↗
                </a>
              )}
            </li>
          );
        })}
      </ul>
    </main>
  );
}
