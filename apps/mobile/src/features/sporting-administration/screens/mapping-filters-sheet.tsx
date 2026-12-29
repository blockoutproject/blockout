import { useInfiniteQuery } from "@tanstack/react-query";
import { useNavigation, usePreventRemove, useRouter } from "expo-router";
import { CalendarDays, Database, ListChecks } from "lucide-react-native";
import { useState } from "react";
import { MappingStatusEnum } from "../../../../.generated/schemas/index.zod";
import { AccessFeedback } from "@/features/access/admission";
import {
  FilterChoicesLoading,
  FilterField,
  FilterSheetForm,
  FilterSheetLoading,
} from "@/shared/components/filter-sheet-form";
import { ListContinuation } from "@/shared/components/list-continuation";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { SelectionList } from "@/shared/components/selection-list";
import { Sheet, SheetContent } from "@/shared/components/sheet";
import { useSportingAuthority } from "../api/classification";
import {
  fetchNextPageIfReady,
  uniquePageRows,
} from "@/shared/query/infinite-pages";
import { createMappingQueries } from "../api/mapping-queries";
import {
  allMappingSeasons,
  selectedMappingSeason,
  type MappingFilters,
  useMappingRouteParams,
} from "../model/mapping-route-params";

const allStatuses = "Tous les statuts";
const mappingStatusLabels = {
  all: "Classé",
  some: "Partiel",
  none: "À classer",
} satisfies Record<MappingStatusEnum, string>;
const allSources = "Toutes les sources";

const fields = {
  status: { label: "Statut", icon: ListChecks },
  source: { label: "Source", icon: Database },
  season: { label: "Saison", icon: CalendarDays },
};

export function MappingFiltersSheet() {
  const router = useRouter();
  const navigation = useNavigation();
  const { filters, search } = useMappingRouteParams();
  const [draft, setDraft] = useState<MappingFilters>(filters);
  const [choice, setChoice] = useState<keyof typeof fields>();
  const loading = choice ? (
    <FilterChoicesLoading />
  ) : (
    <FilterSheetLoading count={3} />
  );
  const authority = useSportingAuthority("classification");
  usePreventRemove(authority.enabled && !!choice, () => setChoice(undefined));
  const queries = createMappingQueries(authority);
  const needsSeasons = choice === "season" || (!choice && !draft.seasonId);
  const seasons = useInfiniteQuery(queries.filters("season", needsSeasons));
  const sources = useInfiniteQuery(
    queries.filters("source", choice === "source"),
  );
  const season = selectedMappingSeason(draft, seasons.data?.pages[0]?.items[0]);

  function apply() {
    router.dismissTo({
      pathname: "/administration/mapping",
      params: { ...draft, search },
    });
  }

  const remoteChoice =
    choice === "source" || choice === "season" ? choice : undefined;
  const required =
    choice === "source" ? sources : needsSeasons ? seasons : undefined;
  const continuationFailed = !!required?.data && required.isFetchNextPageError;
  const choices = remoteChoice
    ? uniquePageRows(
        required?.data?.pages.flatMap(({ items }) => items) ?? [],
        ({ id }) => id,
      )
    : [];

  function loadMore() {
    if (required) {
      fetchNextPageIfReady(required, navigation.isFocused());
    }
  }

  return (
    <Sheet
      back={!!choice}
      title={choice ? fields[choice].label : "Filtres"}
      onClose={choice ? () => setChoice(undefined) : () => router.back()}
      onScroll={
        authority.enabled &&
        remoteChoice &&
        required?.data &&
        !hasReadError(required)
          ? ({
              nativeEvent: { contentOffset, contentSize, layoutMeasurement },
            }) => {
              if (
                contentSize.height - contentOffset.y <
                layoutMeasurement.height * 1.5
              ) {
                loadMore();
              }
            }
          : undefined
      }
    >
      <SheetContent compact>
        {!authority.enabled ? (
          <AccessFeedback {...authority} loadingContent={loading} />
        ) : required &&
          (!required.data ||
            (hasReadError(required) && !continuationFailed)) ? (
          <ReadFeedback
            key={choice ?? "filters"}
            query={required}
            loadingContent={loading}
          />
        ) : choice === "status" ? (
          <SelectionList
            variant="open"
            icon={fields.status.icon}
            options={[
              { value: undefined, label: allStatuses },
              ...MappingStatusEnum.options.map((value) => ({
                value,
                label: mappingStatusLabels[value],
              })),
            ]}
            selected={draft.status}
            onSelect={(status) => {
              setDraft({ ...draft, status });
              setChoice(undefined);
            }}
          />
        ) : remoteChoice && required ? (
          <>
            <SelectionList
              variant="open"
              icon={fields[remoteChoice].icon}
              options={[
                choice === "source"
                  ? { value: undefined, label: allSources }
                  : { value: "all", label: allMappingSeasons },
                ...choices.map(({ id, label }) => ({ value: id, label })),
              ]}
              selected={choice === "source" ? draft.sourceId : season?.id}
              onSelect={(value) => {
                const option = choices.find(({ id }) => id === value);
                setDraft(
                  choice === "source"
                    ? {
                        ...draft,
                        sourceId: option?.id,
                        sourceLabel: option?.label,
                      }
                    : {
                        ...draft,
                        seasonId: value === "all" ? "all" : option?.id,
                        seasonLabel: option?.label,
                      },
                );
                setChoice(undefined);
              }}
            />
            <ListContinuation
              loading={required.isFetchingNextPage}
              failed={continuationFailed}
              onRetry={loadMore}
            />
          </>
        ) : (
          <FilterSheetForm onApply={apply} onReset={() => setDraft({})}>
            <FilterField
              {...fields.status}
              value={
                draft.status ? mappingStatusLabels[draft.status] : allStatuses
              }
              onPress={() => setChoice("status")}
            />
            <FilterField
              {...fields.source}
              value={
                draft.sourceId
                  ? (draft.sourceLabel ?? "Source sélectionnée")
                  : allSources
              }
              onPress={() => setChoice("source")}
            />
            <FilterField
              {...fields.season}
              value={season?.label ?? allMappingSeasons}
              onPress={() => setChoice("season")}
            />
          </FilterSheetForm>
        )}
      </SheetContent>
    </Sheet>
  );
}
