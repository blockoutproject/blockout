/** Local catalogue matching folds case and accents without rewriting the field's draft. */
export function searchKey(value: string) {
  return value
    .trim()
    .normalize("NFD")
    .replace(/\p{M}/gu, "")
    .toLocaleLowerCase("fr");
}
