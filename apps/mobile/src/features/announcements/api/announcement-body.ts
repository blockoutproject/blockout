import type { SaveAnnouncementDraftBody } from "../../../../.generated/schemas/index.zod";
import { isoDate } from "../calendar";
import type { AnnouncementValues } from "../forms/announcement-values";

/** A new entry consumes the next file in order. Never submit local paths or server image URLs. */
export function announcementBody({
  startDate,
  endDate,
  images,
  ...message
}: AnnouncementValues): SaveAnnouncementDraftBody {
  return {
    metadata: {
      startDate: isoDate(startDate) || undefined,
      endDate: isoDate(endDate) || undefined,
      message: {
        ...message,
        url: message.url.trim(),
        images: images.map(({ id, file, title, text }) => ({
          retainedImageId: file ? undefined : id,
          title,
          text,
        })),
      },
    },
    images: images.flatMap((image) => (image.file ? [image.file] : [])),
  };
}
