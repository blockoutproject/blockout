import { z } from "zod";
import type {
  AnnouncementOverviewResponse,
  EditableAnnouncementResponse,
} from "../../../../.generated/schemas/index.zod";
import type { AnnouncementValues } from "../forms/announcement-values";
import {
  announcementLabel,
  publicationPeriod,
  isoDate,
  publicationDays,
} from "../calendar";

const link = z.url({ protocol: /^https?$/ });

export const announcementDay = z.iso.date();

/** Only a publication requires complete wording, a valid destination and a free period. */
export function announcementSchema(
  overview: AnnouncementOverviewResponse,
  publish: boolean,
  target?: EditableAnnouncementResponse,
) {
  return z.custom<AnnouncementValues>().superRefine((values, ctx) => {
    function error(name: keyof AnnouncementValues, message: string) {
      ctx.addIssue({ code: "custom", path: [name], message });
    }

    if (publish) {
      if (values.wordingMode === "per-image") {
        values.images.forEach((image, index) => {
          if (!image.text?.trim()) {
            ctx.addIssue({
              code: "custom",
              path: ["images", index, "text"],
              message: "Ajoutez le texte de cette image.",
            });
          }
        });
      } else if (!values.text.trim()) {
        error("text", "Ajoutez le texte de l’annonce.");
      }
      const url = values.url.trim();
      if (
        url &&
        (!/^https?:\/\/[^/\s]/i.test(url) ||
          /\s/.test(url) ||
          !link.safeParse(url).success)
      ) {
        error(
          "url",
          "Indiquez une adresse complète commençant par https:// ou http://.",
        );
      }
    }

    const start = isoDate(values.startDate);
    const end = isoDate(values.endDate);
    if ((publish || start) && !announcementDay.safeParse(start).success) {
      error("startDate", "Indiquez une date de début valide.");
    }
    if ((publish || end) && !announcementDay.safeParse(end).success) {
      error("endDate", "Indiquez une date de fin valide.");
    }
    if (!publish || ctx.issues.length) {
      return;
    }
    const live = target?.stage === "active";
    if (live && end < overview.today) {
      error("endDate", "La fin doit être aujourd’hui ou plus tard.");
    } else if (!live && start < overview.today) {
      error("startDate", "Le début doit être aujourd’hui ou plus tard.");
    } else if (end < start) {
      error("endDate", "La fin ne peut pas précéder le début.");
    } else {
      const future = overview.scheduled.find((item) => {
        const dates = publicationDays(item);
        return (
          item.id !== target?.id &&
          start <= dates.endDate &&
          end >= dates.startDate
        );
      });
      const { active } = overview;
      const conflict =
        future ??
        (active &&
        active.id !== target?.id &&
        start !== overview.today &&
        start <= publicationDays(active).endDate
          ? { ...active, label: announcementLabel(active.message) }
          : undefined);
      if (conflict) {
        ctx.addIssue({
          code: "custom",
          path: ["root", "schedule"],
          message: `Ces dates chevauchent « ${conflict.label} ». ${publicationPeriod(conflict)}`,
        });
      }
    }
  });
}
