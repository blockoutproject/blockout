import { useQuery } from "@tanstack/react-query";
import { useRouter } from "expo-router";
import { useState } from "react";
import type { CollectionProviderEnum } from "../../../../.generated/schemas/index.zod";
import { isResourceReadRefused } from "@/shared/api/access-denied";
import { Page, PageContent } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { PagedTabs } from "@/shared/components/paged-tabs";
import { hasReadError } from "@/shared/components/read-feedback";
import { SearchField } from "@/shared/components/search-field";
import {
  SearchToolbar,
  searchToolbarMinHeight,
} from "@/shared/components/search-toolbar";
import { tokens } from "@/shared/theme/tokens";
import { createCollectionQueries } from "../api/collection-queries";
import { useCollectionSeason } from "../api/use-collection-season";
import { CollectionProviderRead } from "../components/collection-control-read";
import {
  collectionBilanHref,
  sourceFilterParams,
} from "../model/collection-hrefs";
import { collectionProviderSubtitle } from "../model/collection-operator-source";
import type { SourceFilters } from "../model/source-catalogue";
import {
  CollectionFollowUp,
  CollectionFollowUpLoading,
} from "./collection-follow-up-screen";
import {
  ProviderSourcesLoading,
  ProviderSourcesScreen,
} from "./provider-sources-screen";

export function CollectionProviderScreen({
  provider,
  seasonId,
  tab,
  filters,
}: Readonly<{
  provider: CollectionProviderEnum;
  seasonId: string;
  tab: "suivi" | "sources";
  filters: SourceFilters;
}>) {
  const router = useRouter();
  const reading = useCollectionSeason(seasonId);
  const { authority, season } = reading;
  const [search, setSearch] = useState("");
  // Share the catalogue between the rail and its scene without starting it before the first Sources visit.
  const [sourcesVisited, setSourcesVisited] = useState(tab === "sources");
  if (tab === "sources" && !sourcesVisited) {
    setSourcesVisited(true);
  }
  const seasonReady =
    authority.enabled && !!season.data && !hasReadError(season);
  const sources = useQuery({
    ...createCollectionQueries(authority).sources(seasonId),
    enabled: sourcesVisited && seasonReady,
  });
  const showSourceToolbar =
    tab === "sources" && seasonReady && !isResourceReadRefused(sources.error);
  const followUpLoading = <CollectionFollowUpLoading />;
  return (
    <Page fullBleed>
      <PagedTabs
        selected={tab}
        onSelect={(tab) => router.setParams({ tab })}
        header={
          <PageHeader
            title="Collecte"
            subtitle={collectionProviderSubtitle(provider, season.data?.label)}
          />
        }
        tabBarMinHeight={
          showSourceToolbar
            ? tokens.touch.minimum + searchToolbarMinHeight
            : undefined
        }
        renderTabBar={(tabBar) => (
          <>
            {tabBar}
            {showSourceToolbar && (
              <SearchToolbar
                filter={{
                  active: Boolean(filters.status || filters.scope),
                  onPress: () =>
                    router.push({
                      pathname:
                        "/collection/[seasonId]/controls/[provider]/sources-filters",
                      params: { seasonId, provider, ...filters },
                    }),
                }}
              >
                <SearchField
                  label="Rechercher une source"
                  placeholder="Nom ou référence…"
                  value={search}
                  onChangeText={setSearch}
                  onClear={() => setSearch("")}
                  autoCorrect={false}
                  returnKeyType="search"
                />
              </SearchToolbar>
            )}
          </>
        )}
        tabs={[
          {
            id: "suivi",
            label: "Suivi",
            preview: <PageContent>{followUpLoading}</PageContent>,
            content: (
              <CollectionProviderRead
                provider={provider}
                reading={reading}
                view="suivi"
                loadingContent={followUpLoading}
              >
                {(control, currentSeason, controls) => (
                  <CollectionFollowUp
                    key={`${controls.authority.session.accountId}:${control.id}`}
                    active={tab === "suivi"}
                    control={control}
                    controls={controls}
                    season={currentSeason}
                    seasonQuery={season}
                    onOpenBilan={() =>
                      router.push(collectionBilanHref(seasonId, provider))
                    }
                  />
                )}
              </CollectionProviderRead>
            ),
          },
          {
            id: "sources",
            label: "Sources",
            preview: (
              <PageContent>
                <ProviderSourcesLoading />
              </PageContent>
            ),
            content: (
              <ProviderSourcesScreen
                provider={provider}
                seasonId={seasonId}
                reading={reading}
                sources={sources}
                filters={filters}
                search={search}
                onClearCriteria={() => {
                  setSearch("");
                  router.setParams(sourceFilterParams({}));
                }}
              />
            ),
          },
        ]}
      />
    </Page>
  );
}
