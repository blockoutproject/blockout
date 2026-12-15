import type {
  AnnouncementStageEnum,
  ChangeAnnouncementBody,
  PublishAnnouncementBody,
  SaveAnnouncementDraftBody,
} from "../../../../.generated/schemas/index.zod";
import { isoDate } from "../calendar";
import type { AnnouncementValues } from "../forms/announcement-values";

/** Serialize internationalized authorities with the platform URL implementation only after validation. */
function publicationUrl(url: string) {
  return /^https?:\/\/[^/?#]*[^\p{ASCII}]/iu.test(url)
    ? new URL(url).href
    : url;
}

/** Preserve both wording modes in a draft. Only the previewed wording belongs in a publication. */
function content(values: AnnouncementValues, purpose: "draft" | "publish") {
  const draft = purpose === "draft";
  const { wordingMode, title, text, sponsorName, actionLabel, images } = values;
  const shared = wordingMode === "shared";
  const url = values.url.trim();
  return {
    message: {
      wordingMode,
      sponsorName,
      actionLabel: actionLabel.trim() ? actionLabel : undefined,
      url: draft ? url : publicationUrl(url),
      ...((draft || shared) && { title, text }),
      images: images.map(({ id, file, title, text }) => ({
        retainedImageId: file ? undefined : id,
        ...((draft || !shared) && { title, text }),
      })),
    },
    images: images.flatMap((image) => (image.file ? [image.file] : [])),
  };
}

export function draftBody(
  values: AnnouncementValues,
): SaveAnnouncementDraftBody {
  const { message, images } = content(values, "draft");
  return {
    metadata: {
      message,
      startDate: isoDate(values.startDate) || undefined,
      endDate: isoDate(values.endDate) || undefined,
    },
    images,
  };
}

export function publicationBody(
  values: AnnouncementValues,
): PublishAnnouncementBody {
  const { message, images } = content(values, "publish");
  return {
    metadata: {
      message,
      startDate: isoDate(values.startDate),
      endDate: isoDate(values.endDate),
    },
    images,
  };
}

/** A live change leaves the first instant entirely with the server. */
export function changeBody(
  { metadata, images }: PublishAnnouncementBody,
  expectedStage: AnnouncementStageEnum,
): ChangeAnnouncementBody {
  return {
    metadata: {
      ...metadata,
      expectedStage,
      startDate: expectedStage === "scheduled" ? metadata.startDate : undefined,
    },
    images,
  };
}
