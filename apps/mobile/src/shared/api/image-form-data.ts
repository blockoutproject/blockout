/** Start both multipart writes with the JSON part and leave the boundary to native Fetch. */
export function metadataFormData(metadata: object): FormData {
  const form = new FormData();
  form.append(
    "metadata",
    new Blob([JSON.stringify(metadata)], { type: "application/json" }),
  );
  return form;
}

/** Orval hook for a single optional image. */
export function imageFormData(body: {
  metadata: object;
  image?: Blob;
}): FormData {
  const form = metadataFormData(body.metadata);
  if (body.image !== undefined) {
    form.append("image", body.image);
  }
  return form;
}
