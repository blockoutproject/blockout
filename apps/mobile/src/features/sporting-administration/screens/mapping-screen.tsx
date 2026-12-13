import { hashKey, useInfiniteQuery } from "@tanstack/react-query";
import { useRouter } from "expo-router";
import { Keyboard } from "react-native";
import type { MappingPackResponse } from "../../../../.generated/schemas/index.zod";
import {
  AccessFeedback,
  isAccessLoading,
} from "@/features/access/components/access-feedback";
import { isResourceReadRefused } from "@/shared/api/access-denied";
import { Page } from "@/shared/components/page";
import { PageReadState } from "@/shared/components/page-read-state";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { SearchField } from "@/shared/components/search-field";
import {
  SearchToolbar,
  searchToolbarMinHeight,
} from "@/shared/components/search-toolbar";
import { useSubmittedSearch } from "@/shared/forms/use-submitted-search";
import { tokens } from "@/shared/theme/tokens";
import { useSportingAuthority } from "../api/classification";
import { createMappingQueries } from "../api/mapping-queries";
import { MappingHeader } from "../components/mapping-header";
import { MappingList, MappingLoading } from "../components/mapping-list";
import { MappingRow } from "../components/mapping-row";
import {
  selectedMappingSeason,
  useMappingRouteParams,
} from "../model/mapping-route-params";

const loading = <MappingLoading label="Chargement des packs" />;

export function MappingScreen() {
  const router = useRouter();
  const { filters, search } = useMappingRouteParams();
  const authority = useSportingAuthority("classification");
  const queries = createMappingQueries(authority);
  const seasons = useInfiniteQuery(
    queries.filters("season", !filters.seasonId),
  );
  const season = selectedMappingSeason(
    filters,
    seasons.data?.pages[0]?.items[0],
  );
  const criteria = {
    status: filters.status,
    sourceId: filters.sourceId,
    seasonId: season?.id === "all" ? undefined : season?.id,
    search: search || undefined,
  };
  const options = queries.packs(criteria, !!filters.seasonId || !!seasons.data);
  const packs = useInfiniteQuery(options);
  const seasonFailed = hasReadError(seasons) && !seasons.isFetchNextPageError;
  const { searchField, clearDraft } = useSubmittedSearch(search, (text) =>
    router.setParams({ search: text }),
  );
  const filtered = !!(filters.status || filters.sourceId || filters.seasonId);
  const hasCriteria = filtered || !!search?.trim();
  const showCriteria = !isResourceReadRefused(packs.error);

  function clearCriteria() {
    clearDraft();
    // An absent season selects the latest catalogue entry, unlike "all".
    router.setParams({
      search: undefined,
      status: undefined,
      sourceId: undefined,
      sourceLabel: undefined,
      seasonId: undefined,
      seasonLabel: undefined,
    });
  }

  if (
    !authority.enabled ||
    (!filters.seasonId && (!seasons.data || seasonFailed))
  ) {
    const failed = authority.enabled
      ? seasonFailed
      : !isAccessLoading(authority);
    return (
      <Page header={<MappingHeader />}>
        <PageReadState pending={!failed}>
          {authority.enabled ? (
            <ReadFeedback query={seasons} loadingContent={loading} />
          ) : (
            <AccessFeedback {...authority} loadingContent={loading} />
          )}
        </PageReadState>
      </Page>
    );
  }

  return (
    <Page
      header={
        <>
          <MappingHeader subtitle={season?.label} />
          {showCriteria && (
            <SearchToolbar
              filter={{
                active: filtered,
                onPress: () =>
                  router.push({
                    pathname: "/administration/mapping/filters",
                    params: { ...filters, search },
                  }),
              }}
            >
              <SearchField
                {...searchField}
                label="Rechercher un pack, une poule ou une source"
                placeholder="Pack, poule, source…"
              />
            </SearchToolbar>
          )}
        </>
      }
      headerMinHeight={
        showCriteria ? tokens.layout.header + searchToolbarMinHeight : undefined
      }
    >
      <MappingList<MappingPackResponse>
        key={hashKey(options.queryKey)}
        query={packs}
        loading={loading}
        emptyLabel={
          hasCriteria
            ? "Aucun pack pour ces critères"
            : "Pas de pack à afficher"
        }
        onClearCriteria={hasCriteria ? clearCriteria : undefined}
        renderItem={({ item: pack }) => {
          const { poolCount, classifiedPoolCount, defaultClassification } =
            pack;
          const singular = poolCount === 1;
          return (
            <MappingRow
              label={pack.label}
              detail={`${pack.sourceLabel} - ${poolCount} ${singular ? "poule" : "poules"}`}
              badges={[
                defaultClassification
                  ? { label: "Défaut défini", tone: "info" }
                  : { label: "Sans défaut", tone: "neutral" },
                poolCount === 0
                  ? { label: "Aucune poule", tone: "neutral" }
                  : {
                      label: `${classifiedPoolCount}/${poolCount} ${singular ? "classée" : "classées"}`,
                      tone:
                        classifiedPoolCount === poolCount
                          ? "success"
                          : "strong-warning",
                    },
              ]}
              badgePlacement="below"
              onPress={() => {
                Keyboard.dismiss();
                router.push({
                  pathname: "/administration/mapping/[packId]",
                  params: { packId: pack.id },
                });
              }}
            />
          );
        }}
      />
    </Page>
  );
}
