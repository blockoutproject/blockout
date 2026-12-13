import type { UseQueryResult } from "@tanstack/react-query";
import { useRouter } from "expo-router";
import { StyleSheet, Text, View } from "react-native";
import type {
  CollectionProviderEnum,
  ListCollectionSources200,
  SourceBindingResponse,
} from "../../../../.generated/schemas/index.zod";
import {
  AccessFeedback,
  isAccessLoading,
} from "@/features/access/components/access-feedback";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { EntryRow } from "@/shared/components/entry-row";
import { ListEmptyState } from "@/shared/components/list-empty-state";
import { LoadingGroup } from "@/shared/components/loading-group";
import { pageContentStyle } from "@/shared/components/page";
import { PageList } from "@/shared/components/page-list";
import { PageReadState } from "@/shared/components/page-read-state";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { Skeleton } from "@/shared/components/skeleton";
import { Surface } from "@/shared/components/surface";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { searchKey } from "@/shared/forms/search-key";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import type { useCollectionSeason } from "../api/use-collection-season";
import { SourceCatalogBadge } from "../components/source-catalog-badge";
import { collectionSourceHref } from "../model/collection-hrefs";
import { collectionOperatorSources } from "../model/collection-operator-source";
import {
  sourceCatalogLabels,
  sourceCatalogStatus,
  sourceScopes,
  type SourceFilters,
} from "../model/source-catalogue";

type SourceRow = { heading: string } | { source: SourceBindingResponse };

export function ProviderSourcesLoading() {
  return (
    <LoadingGroup label="Chargement des sources">
      <View style={styles.heading}>
        <TextSkeleton role="navigation" width="37%" />
      </View>
      {[0, 1, 2].map((index) => (
        <Surface
          raised
          key={index}
          style={[styles.source, styles.row, styles.loadingRow]}
        >
          <View style={styles.loadingLabel}>
            <TextSkeleton width="65%" />
            <Skeleton width={64} height={tokens.size.icon.md} />
          </View>
          <Skeleton width={tokens.size.icon.sm} height={tokens.size.icon.sm} />
        </Surface>
      ))}
    </LoadingGroup>
  );
}

export function ProviderSourcesScreen({
  seasonId,
  provider,
  reading,
  sources,
  filters,
  search,
  onClearCriteria,
}: Readonly<{
  seasonId: string;
  provider: CollectionProviderEnum;
  reading: ReturnType<typeof useCollectionSeason>;
  sources: UseQueryResult<ListCollectionSources200>;
  filters: SourceFilters;
  search: string;
  onClearCriteria: () => void;
}>) {
  const router = useRouter();
  const { colors } = useTheme();
  const { authority, season } = reading;
  const requiredRead = !season.data || hasReadError(season) ? season : sources;
  const loading = <ProviderSourcesLoading />;

  if (
    !authority.enabled ||
    !season.data ||
    !sources.data ||
    hasReadError(requiredRead)
  ) {
    const pending = authority.enabled
      ? requiredRead.isPending && !hasReadError(requiredRead)
      : isAccessLoading(authority);
    return (
      <PageReadState pending={pending}>
        {authority.enabled ? (
          <ReadFeedback query={requiredRead} loadingContent={loading} />
        ) : (
          <AccessFeedback {...authority} loadingContent={loading} />
        )}
      </PageReadState>
    );
  }

  const needle = searchKey(search);
  const { scope, status: filterStatus } = filters;
  const hasCriteria = Boolean(needle || filterStatus || scope);
  const items = sources.data.items.filter((source) => {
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

  switch (collectionOperatorSources[provider].sourceGrouping) {
    case "championships":
      addSection("Championnats", items);
      break;
    case "scope":
      for (const scope of sourceScopes) {
        addSection(
          scope.label,
          items.filter((source) => source.scope === scope.value),
        );
      }
      addSection(
        "Autres sources",
        items.filter((source) => !source.scope),
      );
      break;
  }

  return (
    <PageList<SourceRow>
      data={rows}
      keyExtractor={(row) => ("heading" in row ? row.heading : row.source.id)}
      contentContainerStyle={rows.length ? pageContentStyle : undefined}
      keyboardShouldPersistTaps="handled"
      keyboardDismissMode="on-drag"
      refreshControl={
        rows.length ? (
          <DataRefreshControl
            fetching={sources.isFetching}
            onRefresh={() => sources.refetch({ cancelRefetch: false })}
          />
        ) : undefined
      }
      renderItem={({ item, index }) => {
        if ("heading" in item) {
          return (
            <Text
              accessibilityRole="header"
              style={[
                styles.heading,
                index > 0 && styles.sectionHeading,
                { color: colors.text },
              ]}
            >
              {item.heading}
            </Text>
          );
        }
        const { source } = item;
        const status = sourceCatalogStatus(source.catalog);
        return (
          <Surface raised style={styles.source}>
            <EntryRow
              accessibilityRole="link"
              label={source.label}
              accessibilityValue={{ text: sourceCatalogLabels[status] }}
              labelAccessory={<SourceCatalogBadge status={status} />}
              disclosure
              style={styles.row}
              onPress={() =>
                router.push(collectionSourceHref(seasonId, source))
              }
            />
          </Surface>
        );
      }}
      ListEmptyComponent={
        <ScreenState>
          <ListEmptyState
            title={
              hasCriteria
                ? "Aucune source pour ces critères"
                : "Pas encore de source découverte"
            }
            query={sources}
            onClearCriteria={hasCriteria ? onClearCriteria : undefined}
          />
        </ScreenState>
      }
    />
  );
}

const styles = StyleSheet.create({
  heading: {
    ...tokens.typography.navigation,
    marginBottom: tokens.spacing.sm,
  },
  sectionHeading: { marginTop: tokens.spacing.sm },
  source: { padding: 0, marginBottom: tokens.spacing.sm },
  row: {
    paddingHorizontal: tokens.layout.surface.inset,
    paddingVertical: tokens.spacing.sm,
  },
  loadingRow: {
    flexDirection: "row",
    alignItems: "center",
    minHeight: tokens.size.control.default,
    gap: tokens.spacing.md,
  },
  loadingLabel: {
    flex: 1,
    flexDirection: "row",
    flexWrap: "wrap",
    alignItems: "center",
    gap: tokens.spacing.sm,
  },
});
