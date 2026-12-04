import type { DivisionSearchValues } from "../schemas/division-search-schema";

/** Starts or clears the local filter without changing the selected activity status. */
export function divisionSearchValues(): DivisionSearchValues {
  return { search: "" };
}
