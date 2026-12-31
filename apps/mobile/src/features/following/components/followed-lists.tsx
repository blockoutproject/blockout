import { useInfiniteQuery } from "@tanstack/react-query";
import { useState } from "react";
import { StyleSheet } from "react-native";
import type {
  PoolSummaryResponse,
  TeamSummaryResponse,
} from "../../../../.generated/schemas/index.zod";
import { useSportingNavigation } from "@/features/sporting/navigation";
import {
  SportingRow,
  SportingRowSeparator,
  SportingRowsLoading,
} from "@/features/sporting/sporting-row";
import {
  poolRow,
  sportingRowKey,
  teamRow,
} from "@/features/sporting/sporting-row-data";
import type { ApiFetchOptions } from "@/shared/api/api-fetch";
import { BottomContentSpacer } from "@/shared/components/bottom-content-inset";
import { useContentReveal } from "@/shared/components/content-reveal";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { ListContinuation } from "@/shared/components/list-continuation";
import { PageScrollView, pageContentStyle } from "@/shared/components/page";
import { PageList } from "@/shared/components/page-list";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import {
  fetchNextPageIfReady,
  uniquePageRows,
} from "@/shared/query/infinite-pages";
import { tokens } from "@/shared/theme/tokens";
import type { FollowingOwner, FollowingTarget } from "../api/following-keys";
import { createFollowListOptions } from "../api/personal-queries";
import { NoAvailableFollows } from "./no-available-follows";

interface FollowedListProps {
  owner: FollowingOwner;
  request: (signal?: AbortSignal) => Promise<ApiFetchOptions>;
  type: FollowingTarget["type"];
  seasonId?: string;
  active: boolean;
  bypass: boolean;
}

/** Each settled tab owns its native list and retained traversal for the current season. */
export function FollowedList({
  owner,
  request,
  type,
  seasonId,
  active,
  bypass,
}: Readonly<FollowedListProps>) {
  const { navigate } = useSportingNavigation(active);
  const [refreshing, setRefreshing] = useState(false);
  const query = useInfiniteQuery({
    ...createFollowListOptions(owner, request, type, seasonId, bypass),
    enabled: (query) => active && query.state.status !== "error",
  });
  const rows = uniquePageRows(
    (query.data?.pages ?? []).flatMap((page) =>
      page.items.map((item) => {
        const season = seasonId ? undefined : item.season.label;
        return isTeam(item, type)
          ? teamRow(item, season)
          : poolRow(item, season);
      }),
    ),
    sportingRowKey,
  );
  const presentation = useContentReveal(active && rows.length > 0);

  // A pull can retain the previous continuation error until the new first page settles.
  async function refresh() {
    if (!active || query.isFetching) {
      return;
    }
    setRefreshing(true);
    try {
      await query.refetch({ cancelRefetch: false });
    } finally {
      setRefreshing(false);
    }
  }

  const failed =
    hasReadError(query) &&
    (!query.data || (!query.isFetchNextPageError && !refreshing));
  if (failed || (query.data && !rows.length && !query.hasNextPage)) {
    return (
      <PageScrollView>
        <ScreenState>
          {failed ? (
            <ReadFeedback
              query={query}
              loadingContent={null}
              onRetry={() => query.refetch({ cancelRefetch: false })}
            />
          ) : (
            <NoAvailableFollows />
          )}
        </ScreenState>
      </PageScrollView>
    );
  }
  return (
    <PageList
      accessibilityRole={rows.length ? "list" : undefined}
      accessibilityLabel={
        type === "team" ? "Équipes suivies" : "Poules suivies"
      }
      data={rows}
      reveal={{ presentation }}
      keyExtractor={sportingRowKey}
      maintainVisibleContentPosition={{ size: false, data: true }}
      recycleItems
      alwaysBounceVertical
      refreshControl={
        rows.length ? (
          <DataRefreshControl
            enabled={active}
            onRefresh={refresh}
            fetching={query.isFetching}
          />
        ) : undefined
      }
      contentContainerStyle={styles.content}
      loadingFeedback={{
        active: active && query.isPending && query.isFetching,
        content: <SportingRowsLoading label="Chargement des suivis" />,
      }}
      onEndReachedThreshold={0.5}
      onEndReached={() => fetchNextPageIfReady(query, active && !query.isError)}
      ItemSeparatorComponent={SportingRowSeparator}
      renderItem={({ item }) => <SportingRow {...item} onOpen={navigate} />}
      ListFooterComponent={
        <>
          <ListContinuation
            loading={query.isFetchingNextPage}
            failed={
              !refreshing && query.hasNextPage && query.isFetchNextPageError
            }
            disabled={!active || query.isFetching}
            onRetry={() => fetchNextPageIfReady(query, active)}
          />
          <BottomContentSpacer />
        </>
      }
    />
  );
}

function isTeam(
  item: TeamSummaryResponse | PoolSummaryResponse,
  type: FollowingTarget["type"],
): item is TeamSummaryResponse {
  return type === "team" && "team" in item;
}

const styles = StyleSheet.create({
  content: { ...pageContentStyle, paddingTop: tokens.spacing.tight },
});
