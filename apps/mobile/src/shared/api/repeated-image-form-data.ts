import { metadataFormData } from "./image-form-data";

/** Orval hook for zero or more images in request order. */
export function repeatedImageFormData(body: {
  metadata: object;
  images?: Blob[];
}): FormData {
  const form = metadataFormData(body.metadata);
  for (const image of body.images ?? []) {
    form.append("images", image);
  }
  return form;
}
