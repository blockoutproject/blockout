import { File } from "expo-file-system";
import type { ImagePickerAsset } from "expo-image-picker";
import {
  ImageManipulator,
  SaveFormat,
  type ImageRef,
} from "expo-image-manipulator";
import { deleteOwnedImage } from "./delete-owned-image";

/**
 * Prepares one native PNG/JPEG, with bounded aspect-preserving decoding and no cropping or retry loop.
 * Native decoding applies orientation. PNG retains screenshot detail; other sources use high-quality JPEG.
 * Actual prepared bytes, never picker metadata, decide admission. The caller owns the returned cache file.
 */
export async function prepareImage(asset: ImagePickerAsset) {
  const context = ImageManipulator.manipulate(asset.uri, {
    maxWidth: 2560,
    maxHeight: 2560,
  });
  let rendered: ImageRef | undefined;
  let file: File | undefined;
  try {
    rendered = await context.renderAsync();
    const output = await rendered.saveAsync({
      format: asset.mimeType === "image/png" ? SaveFormat.PNG : SaveFormat.JPEG,
      compress: 0.9,
    });
    file = new File(output.uri);
    if (file.size < 1 || file.size > 5 * 1024 * 1024) {
      throw new Error("Invalid prepared image size");
    }
    return { file, width: output.width, height: output.height };
  } catch (error) {
    deleteOwnedImage(file);
    throw error;
  } finally {
    rendered?.release();
    context.release();
  }
}
