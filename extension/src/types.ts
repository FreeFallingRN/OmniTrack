export type MediaType = "novel" | "comic" | "anime" | "movie";
export type UserStatus = "planning" | "in_progress" | "paused" | "completed" | "dropped";
export type PublishingStatus = "announced" | "releasing" | "hiatus" | "completed" | "discontinued";

export type LibrarySort = "last_updated" | "alphabetical" | "read_chapters" | "date_added";

export interface LibraryPreferences {
  status: string;
  type: MediaType | "all";
  sort: LibrarySort;
}

export interface SupabaseConfig {
  url: string;
  apiKey: string;
  accessToken?: string;
}

export interface LibraryEntry {
  id: string;
  series_id: string | null;
  title: string;
  type: MediaType;
  sequence_number: number | null;
  user_status: string;
  publishing_status: PublishingStatus;
  current_unit: number;
  created_at?: string;
  updated_at?: string;
  unit_name: string;
  source_url: string | null;
  cover_url: string | null;
  series: { title: string } | null;
  alternate_titles?: string[];
  external_urls?: string[];
}

export interface TabMetadata {
  url: string;
  title: string;
  description: string | null;
  imageUrl: string | null;
  creator: string | null;
  platform: string | null;
  publishingStatus: PublishingStatus | null;
  progress: number | null;
}

export interface PendingEntry {
  id: string;
  metadata: TabMetadata;
  title: string;
  type: MediaType;
  sourceUrl: string;
  creator: string;
  platform: string;
  publishingStatus: PublishingStatus;
  userStatus: UserStatus;
  progress: number;
  targetEntryId?: string;
  replaceSource?: boolean;
  forceCreate?: boolean;
}

export type TabMetadataResponse =
  | { ok: true; metadata: TabMetadata }
  | { ok: false; error: string };
