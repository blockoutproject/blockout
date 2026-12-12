import { File } from "expo-file-system";
import {
  ImageManipulator,
  SaveFormat,
  type ImageRef,
} from "expo-image-manipulator";
import type { ImagePickerAsset } from "expo-image-picker";
import { deleteOwnedImage } from "./delete-owned-image";
import { ImageValidationError } from "./image-validation-error";

export const MAX_ATTACHMENT_IMAGE_BYTES = 5 * 1024 * 1024;

export interface PreparedAttachmentImage {
  file: File;
  width: number;
  height: number;
}

/** Prepares the complete artwork at a bounded size. The caller owns the prepared cache file. */
export async function prepareAttachmentImage(
  asset: ImagePickerAsset,
): Promise<PreparedAttachmentImage> {
  const context = ImageManipulator.manipulate(asset.uri, {
    maxWidth: 2560,
    maxHeight: 2560,
  });
  let rendered: ImageRef | undefined;
  let file: File | undefined;
  try {
    rendered = await context.renderAsync();
    const { uri, width, height } = await rendered.saveAsync({
      format: asset.mimeType === "image/png" ? SaveFormat.PNG : SaveFormat.JPEG,
      compress: 0.9,
    });
    file = new File(uri);
    if (file.size < 1) {
      throw new ImageValidationError("invalid");
    }
    if (file.size > MAX_ATTACHMENT_IMAGE_BYTES) {
      throw new ImageValidationError("too-large");
    }
    return { file, width, height };
  } catch (error) {
    deleteOwnedImage(file);
    throw error;
  } finally {
    rendered?.release();
    context.release();
  }
}
