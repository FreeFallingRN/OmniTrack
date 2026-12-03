---
name: omnitrack-extension
description: Guidance for developing the OmniTrack Chrome/Chromium Manifest V3 extension with React, TypeScript, Vite, and the existing Supabase schema.
---

# OmniTrack extension development

Use this skill when working on `extension/`. Follow the repository instructions and `.github/instructions/extension.instructions.md`.

1. Inspect the requested feature's existing code, `extension/package.json`, and relevant declarations and call sites before making changes. Use React for UI, TypeScript, and Vite; do not introduce dependencies unless the user requests them.
2. Keep popup UI, background service-worker operations, page scripts, and Supabase access separate. Communicate across extension contexts through explicit messages. Store state that must survive service-worker suspension in `chrome.storage`, not worker globals.
3. Keep all executable code local and bundled for Manifest V3. For user-initiated active-page access, use the minimum necessary `activeTab` and `scripting` permissions; request `storage` and a narrowly scoped Supabase host permission only when needed. Do not use blanket host access or remote executable code.
4. Before reading or writing Supabase, verify the current tables, columns, enums, relationships, defaults, and migrations in `database/src/schema/` and `database/migrations/`; consult Android's data DTOs and repository implementations for existing behavior. For example, `series` and `media_entries` are separate tables, and entry URLs use the existing `source_url` column. Never invent fields or assume documentation is authoritative over schema and migrations.
5. Do not implement authentication in v1, embed service-role credentials, change RLS, or work around denied access. Clearly report permission, restricted-tab, network, and database failures. Preserve pending local changes if remote writes fail.
6. Implement only what the user requests. The intended initial use cases are library viewing and adding an entry from the active tab or URL; do not infer permission to implement other planned features or modify Android or database code.
