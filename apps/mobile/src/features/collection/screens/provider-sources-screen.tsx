import type { UseQueryResult } from "@tanstack/react-query";
import { useRouter } from "expo-router";
import { ChevronRight } from "lucide-react-native";
import { Pressable, StyleSheet, Text, View } from "react-native";
import type {
  CollectionProviderEnum,
  ListCollectionSources200,
  SourceBindingResponse,
} from "../../../../.generated/schemas/index.zod";
import {
  AccessFeedback,
  isAccessLoading,
} from "@/features/access/components/access-feedback";
import { controlOpacity } from "@/shared/components/control-styles";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { LoadingGroup } from "@/shared/components/loading-group";
import { Skeleton } from "@/shared/components/skeleton";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { pageContentStyle } from "@/shared/components/page";
import { PageList } from "@/shared/components/page-list";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { EmptyState } from "@/shared/components/state-card";
import { Surface } from "@/shared/components/surface";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import type { useCollectionSeason } from "../api/use-collection-season";
import { ReloadButton } from "@/shared/components/reload-button";
import { PageReadState } from "@/shared/components/page-read-state";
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
        <Surface raised key={index} style={styles.source}>
          <View style={styles.labelSlot}>
            <TextSkeleton width="79%" />
          </View>
          <Skeleton width={64} height={tokens.size.icon.md} />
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
}: Readonly<{
  seasonId: string;
  provider: CollectionProviderEnum;
  reading: ReturnType<typeof useCollectionSeason>;
  sources: UseQueryResult<ListCollectionSources200>;
  filters: SourceFilters;
  search: string;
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

  const needle = searchKey(search.trim());
  const { scope, status: filterStatus } = filters;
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
          <Pressable
            accessibilityRole="link"
            accessibilityLabel={source.label}
            accessibilityValue={{
              text: sourceCatalogLabels[status],
            }}
            onPress={() => router.push(collectionSourceHref(seasonId, source))}
            style={({ pressed }) => ({
              opacity: controlOpacity(false, pressed),
            })}
          >
            <Surface raised style={styles.source}>
              <Text
                style={[
                  tokens.typography.strong,
                  styles.labelSlot,
                  { color: colors.text },
                ]}
              >
                {source.label}
              </Text>
              <SourceCatalogBadge status={status} />
              <ChevronRight
                accessible={false}
                color={colors.icon}
                size={tokens.size.icon.sm}
              />
            </Surface>
          </Pressable>
        );
      }}
      ListEmptyComponent={
        <ScreenState>
          {needle || filterStatus || scope ? (
            <EmptyState title="Pas de source pour ces critères" />
          ) : (
            <EmptyState title="Pas encore de source découverte">
              <ReloadButton query={sources} />
            </EmptyState>
          )}
        </ScreenState>
      }
    />
  );
}

function searchKey(value: string) {
  return value.normalize("NFD").replace(/\p{M}/gu, "").toLocaleLowerCase("fr");
}

const styles = StyleSheet.create({
  heading: {
    ...tokens.typography.navigation,
    marginBottom: tokens.spacing.sm,
  },
  sectionHeading: { marginTop: tokens.spacing.sm },
  source: {
    flexDirection: "row",
    alignItems: "center",
    minHeight: tokens.size.control.default,
    paddingVertical: tokens.spacing.sm,
    marginBottom: tokens.spacing.sm,
    gap: tokens.spacing.sm,
  },
  labelSlot: { flex: 1, minWidth: 0 },
});
