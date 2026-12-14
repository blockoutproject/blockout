import type { AnnouncementMessageResponse } from "../../../.generated/schemas/index.zod";

const paris = new Intl.DateTimeFormat("en", {
  calendar: "gregory",
  numberingSystem: "latn",
  timeZone: "Europe/Paris",
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
});

/** Calendar comparisons need an ISO day, independent of the platform's localized separators and order. */
function parisDay(instant: number) {
  const parts = paris.formatToParts(instant);
  const value = (type: Intl.DateTimeFormatPartTypes) =>
    parts.find((part) => part.type === type)?.value;
  return `${value("year")}-${value("month")}-${value("day")}`;
}

/** Server instants have an exclusive end. The operator sees the last covered Paris day. */
export function publicationDays({
  startsAt,
  endsAt,
}: {
  startsAt: string;
  endsAt: string;
}) {
  return {
    startDate: parisDay(Date.parse(startsAt)),
    endDate: parisDay(Date.parse(endsAt) - 1),
  };
}

export function displayDate(day = "") {
  return day.split("-").reverse().join("/");
}

export function formatInputDate(value: string) {
  return value
    .replace(/\D/g, "")
    .slice(0, 8)
    .replace(/^(\d{2})(\d)/, "$1/$2")
    .replace(/^(\d{2}\/\d{2})(\d)/, "$1/$2");
}

export function isoDate(value: string) {
  return value.split("/").reverse().join("-");
}

export function period(start: string, end: string) {
  if (start && start === end) {
    return `Le ${start} (heure de Paris)`;
  }
  return `Du ${start || "…"} au ${end || "…"} inclus (heure de Paris)`;
}

export function announcementLabel(message: AnnouncementMessageResponse) {
  const copy = message.wordingMode === "shared" ? message : message.images[0];
  return (
    copy?.title?.trim() ||
    copy?.text?.trim().split(/\s+/).slice(0, 8).join(" ") ||
    "Sans titre"
  );
}

export function publicationPeriod(item: { startsAt: string; endsAt: string }) {
  const dates = publicationDays(item);
  return period(displayDate(dates.startDate), displayDate(dates.endDate));
}

const historyDate = new Intl.DateTimeFormat("fr-FR", {
  timeZone: "Europe/Paris",
  day: "numeric",
  month: "short",
  year: "numeric",
});
const historyTime = new Intl.DateTimeFormat("fr-FR", {
  timeZone: "Europe/Paris",
  hour: "2-digit",
  minute: "2-digit",
});

/** History shows the actual end instant, including a midnight expiry or early withdrawal. */
export function actualPeriod({
  startsAt,
  endsAt,
}: {
  startsAt: string;
  endsAt: string;
}) {
  const start = Date.parse(startsAt);
  const end = Date.parse(endsAt);
  const first = historyDate.format(start);
  const last = historyDate.format(end);
  return first === last
    ? `Le ${first}\nde ${historyTime.format(start)} à ${historyTime.format(end)}`
    : `Du ${first} à ${historyTime.format(start)}\nau ${last} à ${historyTime.format(end)}`;
}
