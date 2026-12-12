import type { File } from "expo-file-system";
import type { ImagePickerAsset } from "expo-image-picker";
import { useEffect, useRef, type RefObject } from "react";
import type { UseFormReturn } from "react-hook-form";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { ImageValidationError } from "@/shared/images/image-validation-error";
import { useImageSelection } from "@/shared/images/use-image-selection";
import {
  MAX_ATTACHMENT_IMAGE_BYTES,
  prepareAttachmentImage,
} from "@/shared/images/prepare-attachment-image";
import { deleteOwnedImage } from "@/shared/images/delete-owned-image";
import {
  MAX_ANNOUNCEMENT_PAGES,
  newAnnouncementPage,
  type AnnouncementDraftPage,
  type AnnouncementValues,
} from "./announcement-values";

/** Retains prepared files only for this draft visit or its in-flight publication. */
export function useAnnouncementImages(
  form: UseFormReturn<AnnouncementValues>,
  count: number,
  canSelect: () => boolean,
  upload: RefObject<Promise<unknown> | undefined>,
) {
  const mounted = useRef(false);
  const files = useRef(new Set<File>());
  const feedback = useActionFeedback();

  useEffect(() => {
    mounted.current = true;
    const owned = files.current;
    return () => {
      mounted.current = false;
      releaseAfterUpload(owned, upload);
    };
  }, [upload]);

  function release(file: File) {
    files.current.delete(file);
    deleteOwnedImage(file);
  }

  function write(pages: AnnouncementDraftPage[]) {
    form.clearErrors("card.pages");
    form.setValue("card.pages", pages, { shouldDirty: true });
  }

  async function accept(assets: ImagePickerAsset[], replaceId?: string) {
    const prepared: AnnouncementDraftPage[] = [];
    try {
      const current = form.getValues("card.pages");
      const replacement = current.find((page) => page.file.uri === replaceId);
      const limit = replacement ? 1 : MAX_ANNOUNCEMENT_PAGES - current.length;
      if (assets.length === 0) {
        return;
      }
      if (assets.length > limit || (replaceId !== undefined && !replacement)) {
        form.setError("card.pages", {
          message: "La carte accepte de 1 à 7 visuels.",
        });
        return;
      }
      for (const asset of assets) {
        prepared.push(newAnnouncementPage(await prepareAttachmentImage(asset)));
        if (!mounted.current || !canSelect()) {
          return;
        }
      }

      const next = replacement
        ? current.map((page) =>
            page === replacement ? { ...prepared[0], copy: page.copy } : page,
          )
        : [...current, ...prepared];
      if (
        next.reduce((size, page) => size + page.file.size, 0) >
        5 * MAX_ATTACHMENT_IMAGE_BYTES
      ) {
        form.setError("card.pages", {
          message: "Limite totale de 25 Mio pour les visuels.",
        });
        return;
      }

      prepared.forEach((page) => files.current.add(page.file));
      write(next);
      if (replacement) {
        release(replacement.file);
      }
    } catch (error) {
      if (!mounted.current) {
        return;
      }
      if (error instanceof ImageValidationError) {
        form.setError("card.pages", {
          message:
            error.reason === "too-large"
              ? "Un visuel doit peser au plus 5 Mio."
              : "Choisissez un visuel lisible au format PNG ou JPEG.",
        });
      } else {
        feedback.error();
      }
    } finally {
      prepared.forEach((page) => {
        if (!files.current.has(page.file)) {
          deleteOwnedImage(page.file);
        }
      });
    }
  }

  const selection = useImageSelection({
    mode: "multiple",
    canSelect,
    selectionLimit: Math.max(1, MAX_ANNOUNCEMENT_PAGES - count),
    onSelect: accept,
  });

  function remove(uri: string) {
    if (!canSelect() || selection.isPending()) {
      return;
    }
    const current = form.getValues("card.pages");
    const page = current.find((candidate) => candidate.file.uri === uri);
    if (!page) {
      return;
    }
    write(current.filter((candidate) => candidate !== page));
    release(page.file);
  }

  function move(index: number, direction: -1 | 1) {
    if (!canSelect() || selection.isPending()) {
      return;
    }
    const pages = [...form.getValues("card.pages")];
    const target = index + direction;
    if (target < 0 || target >= pages.length) {
      return;
    }
    [pages[index], pages[target]] = [pages[target], pages[index]];
    write(pages);
  }

  return { selection, move, remove };
}

function releaseAfterUpload(
  files: Set<File>,
  upload: RefObject<Promise<unknown> | undefined>,
) {
  function release() {
    files.forEach(deleteOwnedImage);
    files.clear();
  }

  const pending = upload.current;
  if (pending) {
    void pending.then(release, release);
  } else {
    release();
  }
}
