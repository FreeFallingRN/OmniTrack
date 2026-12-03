const displayLabels = new Map<string, string>([
  ["novel", "Novel"],
  ["comic", "Comic"],
  ["anime", "Anime"],
  ["movie", "Movie"],
  ["planning", "Planning"],
  ["in_progress", "In Progress"],
  ["paused", "Paused"],
  ["completed", "Completed"],
  ["dropped", "Dropped"],
  ["announced", "Announced"],
  ["releasing", "Releasing"],
  ["hiatus", "Hiatus"],
  ["discontinued", "Discontinued"],
]);

export function displayLabel(value: string): string {
  return displayLabels.get(value) ?? value
    .replace(/_/g, " ")
    .trim()
    .replace(/\s+/g, " ")
    .toLowerCase()
    .replace(/\b\w/g, (letter) => letter.toUpperCase());
}
