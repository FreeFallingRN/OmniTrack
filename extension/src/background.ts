import type { PublishingStatus, TabMetadata, TabMetadataResponse } from "./types";

function extractTabMetadata(): TabMetadata {
  const meta = (selector: string) =>
    document.querySelector<HTMLMetaElement>(selector)?.content?.trim() || null;
  const clean = (value: string | null | undefined) =>
    value?.replace(/\s+/g, " ").trim().replace(/^by\s+/i, "").trim() || null;
  const host = location.hostname.toLowerCase();
  const domains: [string, string][] = [
    ["royalroad.com", "Royal Road"],
    ["webnovel.com", "Webnovel"],
    ["wattpad.com", "Wattpad"],
    ["mangadex.org", "MangaDex"],
    ["myanimelist.net", "MyAnimeList"],
    ["anilist.co", "AniList"],
    ["novelpia.com", "Novelpia"],
    ["amazon.com", "Amazon"],
  ];
  const platform = domains.find(([domain]) => host === domain || host.endsWith(`.${domain}`))?.[1]
    ?? host.replace(/^www\./, "");
  const isRoyalRoad = host === "royalroad.com" || host.endsWith(".royalroad.com");
  let creator: string | null = null;
  if (isRoyalRoad) {
    const header = document.querySelector(".fic-header h4");
    const byline = [...document.querySelectorAll("h2, h3, h4, h5, h6")]
      .find((heading) => /^\s*by\s+/i.test(heading.textContent ?? ""));
    const authorLink = (element: Element | null | undefined) =>
      element?.querySelector('a[href*="/profile/"], a[href*="/user/"]');
    creator = clean(authorLink(header)?.textContent)
      || clean(authorLink(byline)?.textContent)
      || (/^\s*by\s+/i.test(header?.textContent ?? "") ? clean(header?.textContent) : null)
      || clean(byline?.textContent)
      || clean(document.querySelector('a[href*="/profile/"] h4, a[href*="/user/"] h4')?.textContent);
    if (!creator) {
      const card = [...document.querySelectorAll("div")]
        .find((element) => /^Author card for\s+/i.test(element.textContent?.trim() ?? "") && element.children.length === 0);
      creator = clean(card?.textContent?.replace(/^Author card for\s+/i, ""));
    }
  }
  const jsonLdName = (value: unknown): string | null => {
    if (typeof value === "string") return clean(value);
    if (Array.isArray(value)) return value.map(jsonLdName).find(Boolean) ?? null;
    if (value && typeof value === "object" && "name" in value) return jsonLdName(value.name);
    return null;
  };
  const jsonLdCreator = (value: unknown): string | null => {
    if (Array.isArray(value)) return value.map(jsonLdCreator).find(Boolean) ?? null;
    if (!value || typeof value !== "object") return null;
    const object = value as Record<string, unknown>;
    const nested = jsonLdCreator(object["@graph"]) || jsonLdCreator(object.mainEntity);
    if (nested) return nested;
    const types = Array.isArray(object["@type"]) ? object["@type"] : [object["@type"]];
    if (!types.some((type) => typeof type === "string" &&
      /(?:^|\/)(book|bookseries|novel|creativework|series|webpage|article)$/i.test(type))) return null;
    return jsonLdName(object.author) || jsonLdName(object.creator);
  };
  if (!creator) {
    creator = clean(meta('meta[name="author"]')) || clean(meta('meta[property="og:author"]'));
  }
  if (!creator) {
    for (const script of document.querySelectorAll('script[type="application/ld+json"]')) {
      try {
        creator = jsonLdCreator(JSON.parse(script.textContent ?? ""));
      } catch {
        continue;
      }
      if (creator) break;
    }
  }
  const image = meta('meta[property="og:image"]') || meta('meta[name="twitter:image"]');
  let imageUrl: string | null = null;
  if (image) {
    try {
      const resolved = new URL(image, location.href);
      if (resolved.protocol === "https:" || resolved.protocol === "http:") imageUrl = resolved.href;
    } catch {
      imageUrl = null;
    }
  }

  const statusValue = (value: string | null | undefined): PublishingStatus | null => {
    switch (value?.replace(/\s+/g, " ").trim().toLowerCase().replace(/^status\s*:\s*/, "")) {
      case "ongoing": case "releasing": case "ongoing translation": case "in progress": return "releasing";
      case "completed": case "complete": case "completely translated": case "fully translated": return "completed";
      case "hiatus": case "on hiatus": case "inactive": return "hiatus";
      case "dropped": case "cancelled": case "canceled": case "discontinued": return "discontinued";
      case "upcoming": case "announced": return "announced";
      default: return null;
    }
  };
  const labeledStatus = (): PublishingStatus | null => {
    const statusLabelSelector = isRoyalRoad
      ? "td, th, dt, dd, span, div, p, strong, b"
      : "td, th, dt, span, div, p";
    for (const element of document.querySelectorAll(statusLabelSelector)) {
      const text = element.textContent?.trim() ?? "";
      if (element.children.length > 0 && !isRoyalRoad) continue;
      if (/^status\s*:/i.test(text)) {
        const status = statusValue(text);
        if (status) return status;
      }
      if (element.children.length === 0 && /^status\s*:?\s*$/i.test(text)) {
        const status = statusValue(element.nextElementSibling?.textContent)
          || statusValue(element.parentElement?.nextElementSibling?.textContent)
          || (isRoyalRoad ? statusValue(element.parentElement?.textContent) : null);
        if (status) return status;
      }
    }
    return null;
  };
  const royalRoadStatus = (): PublishingStatus | null => {
    const labeled = labeledStatus();
    if (labeled) return labeled;
    const walker = document.createTreeWalker(document.body || document.documentElement, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      const node = walker.currentNode;
      if (node.parentElement?.closest("script, style, noscript, template")) continue;
      const text = node.textContent?.trim() ?? "";
      if (/^(ongoing|completed|hiatus|inactive|dropped)$/i.test(text)) {
        return statusValue(text);
      }
    }
    return null;
  };
  let publishingStatus = (isRoyalRoad ? royalRoadStatus() : null)
    || statusValue(meta('meta[name="status"]'))
    || statusValue(meta('meta[property="book:status"]'))
    || (isRoyalRoad ? statusValue(meta('meta[itemprop="status"]')) : null);
  if (!publishingStatus && !isRoyalRoad) publishingStatus = labeledStatus();
  if (!publishingStatus) {
    const badgeSelector = isRoyalRoad
      ? ".label, .badge, .status, .status-badge, [itemprop='status'], .fiction-tag, .tags a, .fic-header span"
      : ".status, .status-badge, [itemprop='status']";
    for (const badge of document.querySelectorAll(badgeSelector)) {
      publishingStatus = statusValue(badge.textContent);
      if (!publishingStatus && isRoyalRoad) {
        publishingStatus = [...badge.querySelectorAll("*")]
          .filter((child) => child.children.length === 0)
          .map((child) => statusValue(child.textContent))
          .find((status) => status !== null) ?? null;
      }
      if (publishingStatus) break;
    }
  }

  const title = meta('meta[property="og:title"]') || document.title.trim();
  const path = location.pathname.replace(/\/+$/, "");
  const lastSegment = path.split("/").pop()?.replace(/%20|[-_]/gi, " ") ?? "";
  const progressPattern = /\b(?:chapter|chap|ch|episode|ep)\s*[-_.:#]?\s*(\d+(?:\.\d{1,2})?)(?!\d|\.\d)/i;
  const params = new URLSearchParams(location.search);
  const queryProgress = ["chapter", "chap", "episode", "ep"]
    .map((key) => params.get(key))
    .find((value) => value !== null && /^\d+(?:\.\d{1,2})?$/.test(value));
  const matchedProgress = [title, document.title, lastSegment].map((value) => value.match(progressPattern)?.[1])
    .find((value) => value !== undefined)
    ?? path.match(/\/(?:chapter|chap|episode|ep)\/(\d+(?:\.\d{1,2})?)$/i)?.[1]
    ?? queryProgress
    ?? undefined;
  const progress = matchedProgress === undefined ? null : Number(matchedProgress);

  return {
    url: location.href,
    title,
    description: meta('meta[name="description"]') || meta('meta[property="og:description"]'),
    imageUrl,
    creator,
    platform: platform || null,
    publishingStatus,
    progress: progress !== null && progress <= 99999.99 ? progress : null,
  };
}

chrome.runtime.onMessage.addListener((message: unknown, _sender, sendResponse) => {
  if (!message || typeof message !== "object" || !("type" in message) || message.type !== "GET_ACTIVE_TAB_METADATA") {
    return;
  }

  void (async () => {
    try {
      const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
      if (tab?.id === undefined || !tab.url) {
        throw new Error("No active tab is available.");
      }
      if (!/^https?:\/\//i.test(tab.url)) {
        throw new Error("This page does not allow metadata access. Open a regular website and try again.");
      }
      const [result] = await chrome.scripting.executeScript({
        target: { tabId: tab.id },
        func: extractTabMetadata,
      });
      if (!result?.result) throw new Error("The page did not return metadata.");
      sendResponse({ ok: true, metadata: result.result } satisfies TabMetadataResponse);
    } catch (error) {
      sendResponse({
        ok: false,
        error: error instanceof Error ? error.message : "Could not read the active tab.",
      } satisfies TabMetadataResponse);
    }
  })();
  return true;
});
