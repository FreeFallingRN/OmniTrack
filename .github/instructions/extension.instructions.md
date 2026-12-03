---
applyTo: "extension/**"
---

# OmniTrack extension instructions

- Build for Chrome/Chromium Manifest V3 using React, TypeScript, and Vite. React is the chosen UI framework; do not add dependencies unless requested.
- Keep React presentation separate from extension APIs and Supabase data access. Use a service worker for background work, content scripts only when needed for page data, and explicit messages between contexts.
- Bundle all executable code with the extension. Do not load remote scripts, execute remotely supplied code, or weaken the extension content security policy.
- Service workers can be suspended: do not rely on global variables for durable state. Persist state that must survive restarts in `chrome.storage`; request the `storage` permission when needed.
- Request only necessary permissions. Use `activeTab` and `scripting` for user-initiated access to the active page; avoid broad host permissions and persistent page access. Add only the specific Supabase host permission needed for requested functionality.
- Treat page data and URLs as untrusted. Handle restricted pages, unavailable tabs, denied permissions, network errors, and Supabase errors explicitly.
- Follow the actual Supabase schema and migrations in `database/src/schema/` and `database/migrations/`, and check existing Android DTOs and repository behavior before using fields or implementing writes. Use the existing table names, snake_case database columns, enum values, nullability, defaults, and relationships; do not invent schema or assume the schema documentation is current.
- V1 has no authentication implementation. Do not add login, sessions, auth flows, service-role credentials, or bypass row-level security. Use only a configuration and access policy that the existing Supabase deployment permits; surface access failures.
- Preserve the root project invariants, including user-supplied nullable sequence numbers, English metadata, and retaining local mutations for retry when remote writes fail.
- Stay within the requested task. The initial intended scope is viewing the library and adding an entry from the active tab or URL, not implementing unrelated features. Do not change Android or database code unless explicitly requested.
