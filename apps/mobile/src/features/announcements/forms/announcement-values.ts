import type { File } from "expo-file-system";
import type {
  AnnouncementDraftResponse,
  AnnouncementImageResponse,
  AnnouncementWordingModeEnum,
} from "../../../../.generated/schemas/index.zod";
import { displayDate } from "../calendar";

export type AnnouncementImage = AnnouncementImageResponse & { file?: File };

export interface AnnouncementValues {
  title: string;
  text: string;
  images: AnnouncementImage[];
  wordingMode: AnnouncementWordingModeEnum;
  sponsorName: string;
  url: string;
  actionLabel: string;
  startDate: string;
  endDate: string;
}

/** Start a new draft today, but preserve even missing dates in a resumed draft. */
export function announcementValues(
  draft: AnnouncementDraftResponse | undefined,
  today: string,
): AnnouncementValues {
  const message = draft?.message;
  const images =
    message?.images.map(({ id, url, width, height, title, text }) => ({
      id,
      url,
      width,
      height,
      title,
      text,
    })) ?? [];
  const individual = message?.wordingMode === "per-image";
  const copy = individual && images.length === 1 ? images[0] : message;
  return {
    title: copy?.title ?? "",
    text: copy?.text ?? "",
    images,
    wordingMode: individual && images.length > 1 ? "per-image" : "shared",
    sponsorName: message?.sponsorName ?? "",
    url: message?.url ?? "",
    actionLabel: message?.actionLabel ?? "",
    startDate: displayDate(draft ? draft.startDate : today),
    endDate: displayDate(draft?.endDate),
  };
}
