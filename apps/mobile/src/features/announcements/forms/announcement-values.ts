import type { FieldPath } from "react-hook-form";
import {
  PublishAnnouncementRequest,
  announcementBannerContentTextMax,
  announcementCardDraftPagesMax,
  announcementCardDraftPaletteFooterColorRegExp,
  type AnnouncementBannerContent,
  type AnnouncementCardDraft,
} from "../../../../.generated/schemas/index.zod";
import type { PreparedAttachmentImage } from "@/shared/images/prepare-attachment-image";

export type AnnouncementFormat = "card" | "banner";

export type AnnouncementTone = AnnouncementBannerContent["tone"];

export type AnnouncementTextMode = AnnouncementCardDraft["textMode"];

export type AnnouncementActionKind =
  "none" | NonNullable<AnnouncementCardDraft["action"]>["kind"];

type DraftCopy = { title: string; secondaryText: string };
type DraftEnd = { date: string; time: string };

export type AnnouncementDraftPage = PreparedAttachmentImage & {
  altText: string;
  copy: DraftCopy;
};

export interface AnnouncementValues {
  card: {
    end: DraftEnd;
    pages: AnnouncementDraftPage[];
    textMode: AnnouncementTextMode;
    sharedCopy: DraftCopy;
    action: {
      kind: AnnouncementActionKind;
      label: string;
      destination: string;
    };
    palette: { footerColor: string; actionColor: string };
  };
  banner: { end: DraftEnd; text: string; tone: AnnouncementTone };
}

export const MAX_ANNOUNCEMENT_PAGES = announcementCardDraftPagesMax;

export const MAX_BANNER_TEXT = announcementBannerContentTextMax;

export const initialAnnouncementValues: AnnouncementValues = {
  card: {
    end: { date: "", time: "" },
    pages: [],
    textMode: "shared",
    sharedCopy: { title: "", secondaryText: "" },
    action: { kind: "none", label: "", destination: "" },
    palette: { footerColor: "", actionColor: "" },
  },
  banner: {
    end: { date: "", time: "" },
    text: "",
    tone: "informational",
  },
};

export function newAnnouncementPage(
  image: PreparedAttachmentImage,
): AnnouncementDraftPage {
  return { ...image, altText: "", copy: { title: "", secondaryText: "" } };
}

function optionalText(value: string) {
  return value.trim() || undefined;
}

function copyValues(copy: DraftCopy) {
  const title = optionalText(copy.title);
  const secondaryText = optionalText(copy.secondaryText);
  return title || secondaryText ? { title, secondaryText } : undefined;
}

function paletteValues(card: AnnouncementValues["card"], preview = false) {
  function color(value: string) {
    const hex = optionalText(value);
    return preview &&
      hex &&
      !announcementCardDraftPaletteFooterColorRegExp.test(hex)
      ? undefined
      : hex;
  }

  const footerColor = color(card.palette.footerColor);
  const actionColor =
    card.action.kind === "none" ? undefined : color(card.palette.actionColor);
  return footerColor || actionColor ? { footerColor, actionColor } : undefined;
}

/** Maps local files and the effective footer to the same view that ordinary delivery will render. */
export function cardPreview(card: AnnouncementValues["card"]) {
  const shared = card.textMode === "shared";
  return {
    textMode: card.textMode,
    pages: card.pages.map((page, index) => ({
      uri: page.file.uri,
      width: page.width,
      height: page.height,
      altText: optionalText(page.altText) ?? `Visuel ${index + 1}`,
      copy: shared ? undefined : copyValues(page.copy),
    })),
    sharedCopy: shared ? copyValues(card.sharedCopy) : undefined,
    palette: paletteValues(card, true),
    actionLabel:
      card.action.kind === "none" ? undefined : optionalText(card.action.label),
    actionExternal: card.action.kind === "https",
  };
}

type DraftError = { issue: FieldPath<AnnouncementValues>; message: string };
type DraftRequest = { metadata: PublishAnnouncementRequest };

function localEnd({ date, time }: DraftEnd): string | undefined | null {
  if (!date.trim() && !time.trim()) {
    return undefined;
  }
  const dayParts = /^(\d{2})\/(\d{2})\/(\d{4})$/.exec(date.trim());
  const timeParts = /^(\d{2}):(\d{2})$/.exec(time.trim());
  if (!dayParts || !timeParts) {
    return null;
  }
  const [, day, month, year] = dayParts.map(Number);
  const [, hours, minutes] = timeParts.map(Number);
  const instant = new Date(year, month - 1, day, hours, minutes);

  // The round trip refuses rollovers such as 31 February or a skipped local hour.
  return instant.getFullYear() === year &&
    instant.getMonth() === month - 1 &&
    instant.getDate() === day &&
    instant.getHours() === hours &&
    instant.getMinutes() === minutes
    ? instant.toISOString()
    : null;
}

function externalDestination(value: string) {
  if (!/^https:\/\/[^/]/i.test(value)) {
    return;
  }
  try {
    const url = new URL(value);
    if (!url.username && !url.password) {
      return url.href;
    }
  } catch {
    return;
  }
}

function cardContent(
  card: AnnouncementValues["card"],
): AnnouncementCardDraft | DraftError {
  if (card.pages.length === 0 || card.pages.length > MAX_ANNOUNCEMENT_PAGES) {
    return { issue: "card.pages", message: "Ajoutez de 1 à 7 visuels." };
  }
  const action = card.action;
  if (action.kind !== "none" && !action.label.trim()) {
    return {
      issue: "card.action.label",
      message: "Saisissez le libellé de l’action.",
    };
  }
  const input = action.destination.trim();
  const destination =
    action.kind === "https" ? externalDestination(input) : input;
  if (action.kind !== "none" && action.kind !== "pro" && !destination) {
    return {
      issue: "card.action.destination",
      message:
        action.kind === "https"
          ? "Saisissez une adresse HTTPS valide."
          : "Saisissez l’identifiant du contenu.",
    };
  }
  const shared = card.textMode === "shared";
  return {
    textMode: card.textMode,
    sharedCopy: shared ? copyValues(card.sharedCopy) : undefined,
    palette: paletteValues(card),
    action:
      action.kind === "none"
        ? undefined
        : {
            kind: action.kind,
            label: action.label.trim(),
            url: action.kind === "https" ? destination : undefined,
            resourceId:
              action.kind === "pro" || action.kind === "https"
                ? undefined
                : destination,
          },
    pages: card.pages.map((page) => ({
      altText: page.altText.trim(),
      copy: shared ? undefined : copyValues(page.copy),
    })),
  };
}

/** Validates only the chosen format and always captures the explicitly confirmed target. */
export function publicationDraft(
  values: AnnouncementValues,
  format: AnnouncementFormat,
  expectedPublicationId: string | null,
): DraftRequest | DraftError {
  const endsAt = localEnd(values[format].end);
  if (endsAt === null) {
    return {
      issue: `${format}.end.date`,
      message: "Saisissez une date et une heure valides.",
    };
  }

  let request: PublishAnnouncementRequest;
  if (format === "card") {
    const card = cardContent(values.card);
    if ("issue" in card) {
      return card;
    }
    request = { expectedPublicationId, endsAt, card };
  } else {
    const text = values.banner.text.trim();
    if (!text || text.length > MAX_BANNER_TEXT) {
      return {
        issue: "banner.text",
        message: `Saisissez un texte de 1 à ${MAX_BANNER_TEXT} caractères.`,
      };
    }
    request = {
      expectedPublicationId,
      endsAt,
      banner: { text, tone: values.banner.tone },
    };
  }

  const parsed = PublishAnnouncementRequest.safeParse(request);
  if (parsed.success) {
    return { metadata: parsed.data };
  }
  const path = parsed.error.issues[0]?.path.join(".");
  if (path === "card.action.resourceId") {
    return {
      issue: "card.action.destination",
      message: "Saisissez un identifiant valide.",
    };
  }
  if (
    path === "card.palette.footerColor" ||
    path === "card.palette.actionColor"
  ) {
    return { issue: path, message: "Saisissez une couleur au format #RRGGBB." };
  }
  const alternative = /^card\.pages\.(\d+)\.altText$/.exec(path ?? "");
  if (alternative) {
    return {
      issue: `card.pages.${Number(alternative[1])}.altText`,
      message: "Décrivez le contenu du visuel.",
    };
  }
  return format === "card"
    ? { issue: "card.pages", message: "Vérifiez les visuels de la carte." }
    : { issue: "banner.text", message: "Vérifiez le texte du bandeau." };
}
