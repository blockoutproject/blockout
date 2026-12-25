import {
  CollectionSourceScopeEnum,
  type CollectionProviderEnum,
  type SourceBindingResponse,
  type SourceCatalogReadResponse,
  type SourceCatalogStatusEnum,
} from "../../../../.generated/schemas/index.zod";
import { searchKey } from "@/shared/forms/search-key";
import { collectionOperatorSources } from "./collection-operator-source";

export const sourceCatalogLabels = {
  "not-read": "Non lu",
  complete: "Complet",
  partial: "Partiel",
  unavailable: "Indisponible",
} satisfies Record<SourceCatalogStatusEnum, string>;

export const sourceScopeLabels: Record<CollectionSourceScopeEnum, string> = {
  national: "National",
  regional: "Ligues régionales",
  departmental: "Comités départementaux",
};

export const sourceScopes = CollectionSourceScopeEnum.options.map((value) => ({
  value,
  label: sourceScopeLabels[value],
}));

export type SourceFilters = {
  status?: SourceCatalogStatusEnum;
  scope?: CollectionSourceScopeEnum;
};

/** Older source bindings have no catalogue read until evidence is available. */
export function sourceCatalogStatus(catalog?: SourceCatalogReadResponse) {
  return catalog?.status ?? "not-read";
}

export type SourceRow = { heading: string } | { source: SourceBindingResponse };

/** Keep sources with an unknown scope visible after the known groups. */
export function providerSourceRows(
  provider: CollectionProviderEnum,
  sources: readonly SourceBindingResponse[],
  filters: SourceFilters,
  search: string,
) {
  const { groupByScope, defaultHeading } = collectionOperatorSources[provider];
  const needle = searchKey(search);
  const { scope, status: filterStatus } = filters;
  const hasCriteria = Boolean(needle || filterStatus || scope);
  const items = sources.filter((source) => {
    const status = sourceCatalogStatus(source.catalog);
    return (
      source.provider === provider &&
      !!(source.acceptedUrl || status !== "not-read") &&
      (!filterStatus || filterStatus === status) &&
      (!scope || source.scope === scope) &&
      searchKey(`${source.label} ${source.organizerReference}`).includes(needle)
    );
  });
  const rows: SourceRow[] = [];

  function addSection(heading: string, entries: SourceBindingResponse[]) {
    if (entries.length) {
      rows.push({ heading });
      for (const source of entries) {
        rows.push({ source });
      }
    }
  }

  if (groupByScope) {
    for (const scope of sourceScopes) {
      addSection(
        scope.label,
        items.filter((source) => source.scope === scope.value),
      );
    }
  }
  addSection(
    defaultHeading,
    groupByScope ? items.filter((source) => !source.scope) : items,
  );
  return { rows, hasCriteria };
}
