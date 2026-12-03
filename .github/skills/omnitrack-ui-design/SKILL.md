---
name: omnitrack-ui-design
description: Apply OmniTrack's Android-derived visual language when designing or styling extension or Android UI.
---

# OmniTrack UI design

Use the existing Compose UI as the source of truth. Adapt its compact, content-first dark theme to the target platform; check the relevant components before changing them. Do not change behavior or add visual elements just to decorate a screen.

## Color

The app explicitly defines only a dark scheme; there is no app-defined light palette. These are the exact opaque colors in `android/app/src/main/java/com/omnitrack/app/ui/theme/Color.kt` and their mappings in `Theme.kt`:

| Android token | Color | Role |
| --- | --- | --- |
| `DarkBackground` | `#08090C` | Screen background |
| `DarkSurface` | `#13161C` | Surface; home bottom bar |
| `DarkSurfaceVariant` | `#1C202B` | Container/cover placeholder; also used with opacity for search and management cards |
| `TealAccent` | `#00C4B4` | `primary`, active accents and media-type tab indicator |
| `TealAccentContainer` | `#003834` | `primaryContainer`, selected status/navigation fill and unread badge |
| `OnTealContainer` | `#80ECE1` | `onPrimaryContainer`, selected status and unread badge text |
| `TextPrimary` | `#FFFFFF` | `onBackground` and `onSurface`, main text |
| `TextSecondary` | `#8E95A5` | `onSurfaceVariant`, metadata and inactive controls |

`secondary`, `secondaryContainer`, `onSecondaryContainer`, `tertiary`, `error`, `errorContainer`, `outlineVariant`, and `surfaceContainer*` are inherited Material 3 dark-scheme roles, not custom hex tokens in the app. Preserve those semantic roles on Android; if translating them to the web, verify the resolved Material version rather than inventing Android-specific hex values. Do not present a light scheme as an existing Android palette.

- Search uses `surfaceVariant` at 30% opacity over its backdrop, a transparent unfocused border, and `primary` at 50% opacity for the focused border. Placeholder text uses `onSurfaceVariant` at 50%.
- Management cards use `surfaceVariant` at 35% opacity when unselected; selection for deletion uses `errorContainer`. Dialog surfaces in `SearchablePicker` and `SortFilterDialog` are black with a 1 dp `outlineVariant` border at 50% opacity; their divider also uses that outline tone.
- Unread counts use `primaryContainer`/`onPrimaryContainer`; detail status pills use `secondaryContainer`/`onSecondaryContainer`. Errors use the `error` role. In the library breakdown only, status colors map planning to `outlineVariant`, in progress to `primary`, paused to `secondary`, completed to `tertiary`, and dropped to `error`; do not assume these are universal badge colors.
- Convey selection, error, and status with labels or icons as well as color, and keep text and focus indicators legible.
- For the extension popup, use `color-scheme: dark` and a slim 4–6 px scrollbar with a transparent track, low-contrast surface or border thumb, and subtle hover highlight.

## Typography and density

`OmniTrackTheme` does not supply custom typography or shapes: it uses Material 3 defaults, with local component overrides. There is no `Type.kt` defining an app-specific font or type scale. Use the platform's default sans-serif and the following hierarchy rather than inventing a branded font:

- Screen headings: `headlineSmall`; dialog and detail titles: `titleLarge`; section/card headings: `titleMedium`.
- Tracked row title: bold `bodyLarge`, maximum two lines with ellipsis; series metadata: `bodySmall`; progress: `bodyMedium`, both in secondary text.
- `NovelListItem` specifies a semibold 15 sp title with 20 sp line height, max two lines; its unread badge uses bold `labelSmall`. Filters and status pills use `labelMedium`.
- Favor a compact 4/8/12/16 dp spacing rhythm, with 10 dp also used for some gaps and badge padding. Home has 16 dp horizontal padding; tracked rows have 8 dp vertical and 4 dp horizontal padding, 12 dp internal gap, and 4 dp between rows.
- Lead library rows with a 55 x 75 dp cover, 8 dp corners and a `surfaceVariant` fallback, followed by title and muted metadata; no extra card wrapper is required. `NovelListItem` uses a 52 x 78 dp cover, 16 dp cover-to-text gap, and 16 dp horizontal / 8 dp vertical row padding. Management cards use 12 dp padding and gap with a 40 dp image.

## Components and shape

- Search: a single-line field with search icon and conditional clear action, 14 dp corners, and a compact adjacent filter icon. Active filter uses the teal container pair; inactive filter uses the muted translucent surface.
- Media-type tabs are transparent with a teal underline and bold teal selected text; inactive text is secondary. Status/navigation selections use a compact rounded teal-container indicator, not a prominent CTA. Status filters use 16 dp horizontal / 12 dp vertical padding.
- Use 8 dp corners for covers, 12 dp for tracked-row clipping and editor sections, 14 dp for library search, and 24 dp for the custom search/sort dialogs. These are component examples, not a universal shape scale. Small status pills are intentionally fully rounded, with roughly 10 dp horizontal and 5–6 dp vertical padding.
- Separate content primarily with spacing and restrained surface changes, not heavy shadows. Where a border is needed, follow the subtle 1 dp outline-variant treatment; do not assume a custom elevation scale. The progress control specifically uses a 1 dp primary border.
- Prefer straightforward Material buttons and icon actions sized for their context. The app does have circular/extended floating actions and small pills; do not extrapolate them into oversized pill-shaped primary CTAs.

## Avoid

- Generic AI purple/indigo gradients or a `#5B5BD6` primary CTA in place of OmniTrack's teal.
- Harsh dark-slate backgrounds replacing the near-black app background.
- Oversized rounded pill CTAs, decorative neon arrows, gratuitous shadows, or unrequested visual chrome.
- Treating isolated chart colors or inherited Material defaults as custom brand tokens.

Reference: `ui/theme/Color.kt`, `ui/theme/Theme.kt`, `ui/library/HomeLibraryContent.kt`, `ui/library/NovelListItem.kt`, `ui/components/TrackedMediaRow.kt`, `ui/library/LibraryManagementScreen.kt`, `ui/library/detail/EntityDetailSheet.kt`, and `ui/components/SortFilterDialog.kt` under `android/app/src/main/java/com/omnitrack/app/`.
