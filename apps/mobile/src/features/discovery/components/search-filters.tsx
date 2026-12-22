import { useEffect, useRef } from "react";
import { useRouter } from "expo-router";
import { useWatch } from "react-hook-form";
import { View } from "react-native";
import { filterCriteria, SearchFilterIcon } from "./search-filter-icon";
import { Sheet } from "@/shared/components/sheet";
import { EntryRow } from "@/shared/components/entry-row";
import { ButtonPairSkeleton } from "@/shared/components/button-skeleton";
import { ActionGroup } from "@/shared/components/action-group";
import { Button } from "@/shared/components/button";
import { ReadFeedback } from "@/shared/components/read-feedback";
import { LoadingGroup } from "@/shared/components/loading-group";
import { EntryRowSkeleton } from "@/shared/components/list-loading";
import { tokens } from "@/shared/theme/tokens";
import {
  formatLabel,
  genderLabel,
} from "@/features/sporting/classification-presentation";
import { useSearchVisit } from "../forms/search-visit";
import { reconcileSearchFilters } from "../model/search-filters";

/** Approved draft sheet: close discards changes, reset edits the draft, apply commits this tab only. */
export function SearchFilters() {
  const router = useRouter();
  const visit = useSearchVisit();
  const { query, apply, filters, defaults, options, initializing } =
    visit[visit.editing];
  const { reset, getValues } = visit.draft;
  const initialized = useRef(false);
  const values = useWatch({ control: visit.draft.control });
  const loadingContent = <SearchFiltersLoading />;
  // Initialize once, then reconcile only disappeared choices; every other editable value survives rereads.
  useEffect(() => {
    if (!options || !filters) {
      return;
    }
    if (!initialized.current) {
      initialized.current = true;
      reset(filters);
      return;
    }
    const current = getValues();
    const next = reconcileSearchFilters(current, options);
    if (next !== current) {
      reset(next);
    }
  }, [options, filters, getValues, reset]);

  function criterion(field: keyof typeof filterCriteria, value?: string) {
    const { title, icon, unrestricted } = filterCriteria[field];
    return (
      <EntryRow
        variant="filter"
        disclosure
        label={title}
        value={value ?? unrestricted}
        icon={<SearchFilterIcon icon={icon} />}
        onPress={() =>
          router.push({ pathname: "/search/choice", params: { field } })
        }
      />
    );
  }

  return (
    <Sheet
      search="filters"
      title={`Filtrer les ${visit.editing === "team" ? "équipes" : "poules"}`}
      onClose={() => router.back()}
    >
      {!options ? (
        initializing ? (
          loadingContent
        ) : (
          <ReadFeedback query={query} loadingContent={loadingContent} />
        )
      ) : (
        <>
          <View>
            {criterion(
              "seasonId",
              options.seasons.find((season) => season.id === values.seasonId)
                ?.label,
            )}
            {criterion(
              "divisionId",
              options.divisions.find(
                (division) => division.id === values.divisionId,
              )?.name,
            )}
            {criterion("format", formatLabel(values.format))}
            {criterion("gender", genderLabel(values.gender))}
          </View>
          <ActionGroup adaptive="spaced">
            <Button
              surface="search"
              variant="secondary"
              fullWidth
              label="Réinitialiser"
              accessibilityLabel="Réinitialiser les filtres"
              onPress={() => reset(defaults)}
            />
            <Button
              surface="search"
              fullWidth
              label="Appliquer"
              accessibilityLabel="Appliquer les filtres"
              onPress={() =>
                void visit.draft.handleSubmit((draft) => {
                  apply(reconcileSearchFilters(draft, options));
                  router.back();
                })()
              }
            />
          </ActionGroup>
        </>
      )}
    </Sheet>
  );
}

/** The waiting sheet reserves its four selectors and two actions without exposing draft controls early. */
function SearchFiltersLoading() {
  return (
    <LoadingGroup
      label="Chargement des filtres"
      style={{ gap: tokens.layout.section.gap }}
    >
      <View>
        {Object.keys(filterCriteria).map((field) => (
          <EntryRowSkeleton key={field} variant="filter" />
        ))}
      </View>
      <ButtonPairSkeleton adaptive="spaced" />
    </LoadingGroup>
  );
}
