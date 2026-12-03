# OmniTrack Browser Extension

Manifest V3 popup for viewing/searching `media_entries` and adding an entry from
the active tab. It does not implement authentication.

## Setup

1. Copy `.env.example` to `.env.local`.
2. Set `VITE_SUPABASE_URL` and `VITE_SUPABASE_ANON_KEY` to the project's Supabase
   URL and public anon key. Never use a service-role key.
3. Run `npm install` and `npm run build` from this directory.
4. Load `dist/` as an unpacked extension in Chrome or Chromium.

The popup requests permission for the configured Supabase project when you
connect. Supabase must permit the anon role to read `media_entries`, `series`,
`alternate_titles`, `external_links`, `authors`, `entry_authors`, and `platforms`,
to insert `authors`, `platforms`, and `entry_authors`, to insert and update
`media_entries`, to delete `entry_authors` when retrying an edited draft, and
to insert `external_links` when attaching an additional source;
the extension surfaces access-policy and database errors rather than bypassing
them. The library cache and the popup's status, media type, and sort preferences
are stored in `chrome.storage.local`. The library can be sorted by last update,
title, progress, or date added; older cached entries without timestamps sort
after timestamped entries until the library is refreshed.

Adding from a tab checks existing entry and series titles, alternate titles, and
source and external URLs. Select an existing match to update or view it, or
explicitly create a separate entry. A new source is attached as an additional
link when the entry belongs to a series; otherwise an existing source URL is
only replaced when selected in the form. Checks are repeated on submission, but concurrent
inserts cannot be prevented without a database uniqueness constraint.
Creator and platform are prefilled when available and can be edited before
creating an entry. Publishing status and chapter or episode progress are
prefilled when detected; user status defaults to In Progress for detected
progress above zero and Planning otherwise. These tracking fields can be edited
for new or matched entries. Failed saves remain available as local drafts for retry.
