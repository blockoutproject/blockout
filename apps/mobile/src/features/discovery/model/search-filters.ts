import {
  ListTeamsParams,
  type SportingSearchOptionsResponse,
} from "../../../../.generated/schemas/index.zod";
import type { z } from "zod";

/** Editable optional sporting criteria; generated enum/UUID rules retain the wire vocabulary. */
export const searchFiltersSchema = ListTeamsParams.pick({
  seasonId: true,
  divisionId: true,
  format: true,
  gender: true,
});

/** Applied criteria and the independent RHF draft share the same single-valued meaning. */
export type SearchFilters = z.infer<typeof searchFiltersSchema>;

/** Keep valid choices by reference. An initialized selection without a season means All. */
export function reconcileSearchFilters(
  selection: SearchFilters | undefined,
  options: SportingSearchOptionsResponse,
): SearchFilters {
  const newest = options.seasons[0]?.id;
  if (selection === undefined) {
    return { seasonId: newest };
  }
  const { seasonId, divisionId, format, gender } = selection;
  let filters = selection;
  if (seasonId && !options.seasons.some((season) => season.id === seasonId)) {
    filters = { ...filters, seasonId: newest };
  }
  if (
    divisionId &&
    !options.divisions.some((division) => division.id === divisionId)
  ) {
    filters = { ...filters, divisionId: undefined };
  }
  if (format && !options.formats.includes(format)) {
    filters = { ...filters, format: undefined };
  }
  if (gender && !options.genders.includes(gender)) {
    filters = { ...filters, gender: undefined };
  }
  return filters;
}
