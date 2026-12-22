import { useRef, useState } from "react";
import { useWatch, type UseFormReturn } from "react-hook-form";
import type { File } from "expo-file-system";
import { randomUUID } from "expo-crypto";
import type { ImagePickerAsset } from "expo-image-picker";
import { prepareImage } from "@/shared/images/prepare-image";
import { useImageSelection } from "@/shared/images/use-image-selection";
import { useDraftImages } from "@/shared/images/use-draft-images";
import type { SupportValues } from "../schemas/support-schema";

/** A selected item stays in RHF until explicitly corrected/removed, including failed preparation. */
export interface SupportImage {
  id: string;
  label: string;
  uri: string;
  file?: File;
  status: "preparing" | "ready" | "error";
}

/** Owns only native loans/cache files; RHF remains the selected-image and editable-draft owner. */
export function useSupportImages(
  form: UseFormReturn<SupportValues>,
  canSelect: () => boolean,
) {
  const images = useWatch({ control: form.control, name: "images" });
  const files = useDraftImages();
  const nextLabel = useRef(1);
  const [limitError, setLimitError] = useState<string>();
  const { getValues, setValue } = form;

  const selection = useImageSelection({
    mode: "multiple",
    selectionLimit: Math.max(1, 5 - images.length),
    canSelect,
    onSelect: async (assets, replaceId) => {
      const current = getValues("images");
      if (
        assets.length + (replaceId ? current.length - 1 : current.length) >
        5
      ) {
        setLimitError("Vous pouvez joindre cinq images maximum.");
        return;
      }
      setLimitError(undefined);
      for (const asset of assets) {
        if (!files.isActive()) {
          break;
        }
        const previous = replaceId
          ? getValues("images").find((image) => image.id === replaceId)
          : undefined;
        const image: SupportImage = {
          id: previous?.id ?? randomUUID(),
          label: previous?.label ?? `Image ${nextLabel.current++}`,
          uri: "",
          status: "preparing",
        };
        if (previous?.file) {
          files.release(previous.file);
        }
        update(image, replaceId);
        if (!(await prepareSelectedImage(asset, image))) {
          break;
        }
      }
    },
  });

  /** Completes one preparation for the current editor; unmounted editors release the new file immediately. */
  async function prepareSelectedImage(
    asset: ImagePickerAsset,
    image: SupportImage,
  ): Promise<boolean> {
    try {
      const { file } = await prepareImage(asset);
      if (!files.add(file)) {
        return false;
      }
      update({ ...image, status: "ready", uri: file.uri, file }, image.id);
    } catch {
      if (files.isActive()) {
        update({ ...image, status: "error" }, image.id);
      }
    }
    return true;
  }

  /** Replaces exactly one selected item without discarding other files or text. */
  function update(image: SupportImage, replaceId?: string) {
    const current = getValues("images");
    setValue(
      "images",
      replaceId
        ? current.map((item) => (item.id === replaceId ? image : item))
        : [...current, image],
      { shouldDirty: true },
    );
  }

  /** Removal is explicit, including an error item; borrowed library originals are never deleted. */
  function remove(id: string) {
    if (!canSelect() || selection.isPending()) {
      return;
    }
    const current = getValues("images");
    const file = current.find((image) => image.id === id)?.file;
    if (file) {
      files.release(file);
    }
    setValue(
      "images",
      current.filter((image) => image.id !== id),
      { shouldDirty: true },
    );
    setLimitError(undefined);
  }

  return {
    images,
    selection: {
      ...selection,
      /** Refuses additions at the five-image limit while allowing replacement of an existing image. */
      select(replaceId?: string) {
        if (!replaceId && getValues("images").length >= 5) {
          setLimitError("Vous pouvez joindre cinq images maximum.");
          return;
        }
        selection.select(replaceId);
      },
    },
    remove,
    error: images.some((image) => image.status === "error")
      ? `${images
          .filter((image) => image.status === "error")
          .map((image) => image.label)
          .join(
            ", ",
          )} : remplacez ou supprimez chaque image refusée (PNG/JPEG, 5 Mio maximum).`
      : limitError,
    retainUntil: files.retainUntil,
  };
}
