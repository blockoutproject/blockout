import { useEffect, useRef } from "react";
import { useRouter } from "expo-router";
import { useWatch } from "react-hook-form";
import {
  CalendarDays,
  Trophy,
  UsersRound,
  Volleyball,
} from "lucide-react-native";
import { View } from "react-native";
import { SearchFilterIcon } from "./search-filter-icon";
import { Sheet, SheetContent } from "@/shared/components/sheet";
import { EntryRow } from "@/shared/components/entry-row";
import { ButtonPairSkeleton } from "@/shared/components/button-skeleton";
import { ActionGroup } from "@/shared/components/action-group";
import { Button } from "@/shared/components/button";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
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
  const { query, apply, filters } = visit[visit.editing];
  const { reset, getValues } = visit.draft;
  const initialized = useRef(false);
  const values = useWatch({ control: visit.draft.control });
  const options = query.data;
  const loadingContent = <SearchFiltersLoading />;
  // Initialize once, then reconcile only disappeared choices; every other editable value survives rereads.
  useEffect(() => {
    if (!query.isSuccess || !options || !filters) {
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
  }, [query.isSuccess, options, filters, getValues, reset]);
  return (
    <Sheet
      search="filters"
      title={`Filtrer les ${visit.editing === "team" ? "équipes" : "poules"}`}
      onClose={() => router.back()}
    >
      {hasReadError(query) || !options || !filters ? (
        <SheetContent>
          {!filters && !hasReadError(query) && query.isFetching ? (
            loadingContent
          ) : (
            <ReadFeedback query={query} loadingContent={loadingContent} />
          )}
        </SheetContent>
      ) : (
        <SheetContent>
          <View>
            <EntryRow
              disclosure
              label="Saison"
              icon={<SearchFilterIcon icon={CalendarDays} />}
              value={
                options.seasons.find((season) => season.id === values.seasonId)
                  ?.label ?? "Toutes les saisons"
              }
              onPress={() => router.push("/search/choice?field=seasonId")}
            />
            <EntryRow
              disclosure
              label="Division"
              icon={<SearchFilterIcon icon={Trophy} />}
              value={
                options.divisions.find(
                  (division) => division.id === values.divisionId,
                )?.name ?? "Tout afficher"
              }
              onPress={() => router.push("/search/choice?field=divisionId")}
            />
            <EntryRow
              disclosure
              label="Format"
              icon={<SearchFilterIcon icon={Volleyball} />}
              value={formatLabel(values.format) ?? "Tout afficher"}
              onPress={() => router.push("/search/choice?field=format")}
            />
            <EntryRow
              disclosure
              label="Genre"
              icon={<SearchFilterIcon icon={UsersRound} />}
              value={genderLabel(values.gender) ?? "Tout afficher"}
              onPress={() => router.push("/search/choice?field=gender")}
            />
          </View>
          <ActionGroup adaptive="spaced">
            <Button
              surface="search"
              variant="secondary"
              fullWidth
              label="Réinitialiser"
              accessibilityLabel="Réinitialiser les filtres"
              onPress={() => reset(reconcileSearchFilters(undefined, options))}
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
        </SheetContent>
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
        <EntryRowSkeleton value />
        <EntryRowSkeleton value />
        <EntryRowSkeleton value />
        <EntryRowSkeleton value />
      </View>
      <ButtonPairSkeleton adaptive="spaced" />
    </LoadingGroup>
  );
}
