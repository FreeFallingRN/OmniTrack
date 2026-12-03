# OmniTrack Browser Extension

Manifest V3 popup for viewing/searching `media_entries` and adding an entry from
the active tab. Configure a Supabase project URL and public API key in the popup.

## Setup

1. Run `npm install` and `npm run build` from this directory.
2. Load `dist/` as an unpacked extension in Chrome or Chromium.
3. In the popup, enter the Supabase project URL and publishable or anon API key.
   The extension stores configuration in `chrome.storage.local`; never use a
   service-role key.

The popup requests permission for the configured Supabase project when you
save the configuration. An optional Supabase user access token can be supplied
when the deployed project requires authenticated RLS access; this must be the
Supabase JWT from a signed-in Supabase session, not a GitHub token or a Supabase
management API token. The extension does not obtain or refresh this token, so
replace it when it expires. The tracked migrations do not enable RLS on the library
tables used by the extension, so a user session or GitHub OAuth is not required
by the repository's current schema. The extension does not implement OAuth.
Supabase must permit the configured role to read `media_entries`, `series`,
`alternate_titles`, `external_links`, `authors`, `entry_authors`, and `platforms`,
to insert `authors`, `platforms`, and `entry_authors`, to insert and update
`media_entries`, to delete `entry_authors` when retrying an edited draft, and
to insert `external_links` when attaching an additional source;
the extension surfaces access-policy and database errors rather than bypassing
them. Changing or resetting the connection clears cached library entries;
pending drafts remain on the device for retry. The cache and drafts are scoped
to the token's Supabase user when available, otherwise to the project. Status,
media type, and sort preferences remain device-wide in `chrome.storage.local`.
The library can be sorted by last update,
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
