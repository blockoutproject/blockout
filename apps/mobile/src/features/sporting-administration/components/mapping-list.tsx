import type {
  InfiniteData,
  UseInfiniteQueryResult,
} from "@tanstack/react-query";
import { useNavigation } from "expo-router";
import type { ReactElement } from "react";
import { StyleSheet, View, type ListRenderItem } from "react-native";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { ListContinuation } from "@/shared/components/list-continuation";
import { ListEmptyState } from "@/shared/components/list-empty-state";
import { ListSeparator } from "@/shared/components/list-separator";
import { LoadingGroup } from "@/shared/components/loading-group";
import { pageContentStyle } from "@/shared/components/page";
import { PageFlatList } from "@/shared/components/page-list";
import { PageReadState } from "@/shared/components/page-read-state";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { EmptyState } from "@/shared/components/state-card";
import {
  fetchNextPageIfReady,
  uniquePageRows,
} from "@/shared/query/infinite-pages";
import { tokens } from "@/shared/theme/tokens";
import { MappingRowSkeleton } from "./mapping-row";

/** A failed continuation belongs below the accepted rows. A failed full read replaces them. */
export function MappingList<Row extends { id: string }>({
  query,
  loading,
  emptyLabel,
  onClearCriteria,
  header,
  renderItem,
}: Readonly<{
  query: UseInfiniteQueryResult<InfiniteData<{ items: Row[] }>>;
  loading: ReactElement;
  emptyLabel: string;
  onClearCriteria?: () => void;
  header?: ReactElement;
  renderItem: ListRenderItem<Row>;
}>) {
  const navigation = useNavigation();
  const continuationFailed = !!query.data && query.isFetchNextPageError;
  const failed = hasReadError(query) && !continuationFailed;
  if (!query.data || failed) {
    return (
      <PageReadState pending={!failed}>
        <ReadFeedback query={query} loadingContent={loading} />
      </PageReadState>
    );
  }

  function loadMore() {
    fetchNextPageIfReady(query, navigation.isFocused());
  }

  const rows = uniquePageRows(
    query.data.pages.flatMap(({ items }) => items),
    ({ id }) => id,
  );
  const indexEmpty = rows.length === 0 && !header;
  return (
    <PageFlatList
      data={rows}
      keyExtractor={({ id }) => id}
      contentContainerStyle={indexEmpty ? undefined : pageContentStyle}
      keyboardShouldPersistTaps="handled"
      keyboardDismissMode="on-drag"
      refreshControl={
        !indexEmpty ? (
          <DataRefreshControl
            enabled={!query.isFetchingNextPage && !continuationFailed}
            fetching={query.isFetching}
            onRefresh={() => query.refetch({ cancelRefetch: false })}
          />
        ) : undefined
      }
      ItemSeparatorComponent={<ListSeparator gap={tokens.spacing.sm} />}
      ListHeaderComponent={header}
      ListEmptyComponent={
        indexEmpty ? (
          <ScreenState>
            <ListEmptyState
              title={emptyLabel}
              query={query}
              onClearCriteria={onClearCriteria}
            />
          </ScreenState>
        ) : (
          <EmptyState title={emptyLabel} />
        )
      }
      renderItem={renderItem}
      onEndReached={continuationFailed ? undefined : loadMore}
      onEndReachedThreshold={0.5}
      ListFooterComponent={
        <ListContinuation
          loading={query.isFetchingNextPage}
          failed={continuationFailed}
          onRetry={loadMore}
        />
      }
    />
  );
}

/** Uses the ready list's card separation and the matching pack or pool row composition. */
export function MappingLoading({
  label,
  header,
}: Readonly<{ label: string; header?: ReactElement }>) {
  return (
    <LoadingGroup label={label}>
      {header}
      <View style={styles.rows}>
        {[0, 1, 2].map((index) => (
          <MappingRowSkeleton
            key={index}
            badgePlacement={header ? "trailing" : "below"}
          />
        ))}
      </View>
    </LoadingGroup>
  );
}

const styles = StyleSheet.create({ rows: { gap: tokens.spacing.sm } });
