import { fetchNextPageIfReady } from "@/shared/query/infinite-pages";
import type { ReactElement, ReactNode } from "react";
import { Keyboard, StyleSheet } from "react-native";
import { useNavigation } from "expo-router";
import { useSportingNavigation } from "@/features/sporting/navigation";
import { useSearchVisit } from "../forms/search-visit";
import type { DiscoveryResource } from "../api/discovery-context";
import {
  useDiscoveryQuery,
  useSearchExamplesQuery,
} from "../api/use-discovery-query";
import { uniqueSearchResults } from "../model/search-result";
import { SearchHeading, SearchResults } from "./search-results";
import { ScreenState } from "@/shared/components/screen-state";
import { ListContinuation } from "@/shared/components/list-continuation";
import { EmptyState } from "@/shared/components/state-card";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { useContentReveal } from "@/shared/components/content-reveal";

/** The fixed controls and the list must follow the same required read, including during Retry. */
export function useSearchTab(
  resource: DiscoveryResource,
  {
    selected,
    focused,
    examples,
    queryText,
  }: {
    selected: DiscoveryResource;
    focused: boolean;
    examples: boolean;
    queryText: string;
  },
) {
  const visit = useSearchVisit();
  const active = selected === resource;
  const reveal = useContentReveal(focused && active);
  const sporting = resource === "club" ? undefined : visit[resource];
  const filters = sporting?.filters;
  // Until initialization, the disabled queries can still carry cached All-seasons results.
  const filtersMissing = !!sporting && !filters;
  const enabled = active && !filtersMissing;
  const searchable = !!queryText;
  const textQuery = useDiscoveryQuery(
    resource,
    { q: queryText, ...filters },
    enabled && searchable,
  );
  const exampleQuery = useSearchExamplesQuery(
    resource,
    filters ?? {},
    enabled && examples,
  );
  const read = filtersMissing
    ? sporting.query
    : examples
      ? exampleQuery
      : textQuery;
  const results = !filtersMissing && searchable ? textQuery : undefined;
  const failed = hasReadError(read) && !results?.isFetchNextPageError;
  const pages =
    examples && exampleQuery.data ? [exampleQuery.data] : results?.data?.pages;
  return {
    resource,
    active,
    reveal,
    examples,
    valid: examples || searchable,
    read,
    filtersMissing,
    failed,
    pages: filtersMissing || failed ? undefined : pages,
    continuation: failed ? undefined : results,
  };
}

export interface SearchSceneProps {
  tab: ReturnType<typeof useSearchTab>;
  emptyDescription: string;
  emptyAction: ReactNode;
}

/** Keeps accepted pages visible when only their continuation fails. */
export function SearchScene({
  tab,
  emptyDescription,
  emptyAction,
}: Readonly<SearchSceneProps>) {
  const { active, examples, read, filtersMissing, failed, continuation } = tab;
  const navigation = useNavigation();
  const sportingNavigation = useSportingNavigation(active);
  const items = uniqueSearchResults(tab.pages);
  const loading =
    tab.valid &&
    !failed &&
    (filtersMissing || read.isPending) &&
    read.isFetching;

  function loadMore() {
    if (continuation) {
      fetchNextPageIfReady(continuation, active && navigation.isFocused());
    }
  }

  let emptyContent: ReactElement | null = null;
  if (tab.valid) {
    if (failed) {
      emptyContent = (
        <ScreenState style={styles.listState}>
          <ReadFeedback
            key={filtersMissing ? "options" : "results"}
            query={read}
            loadingContent={null}
            onRetry={
              active ? () => read.refetch({ cancelRefetch: false }) : undefined
            }
          />
        </ScreenState>
      );
    } else if (
      !filtersMissing &&
      !read.isPending &&
      !continuation?.isFetchNextPageError &&
      !continuation?.isFetchingNextPage
    ) {
      emptyContent = (
        <ScreenState style={styles.listState}>
          <EmptyState
            title={
              examples
                ? "Pas d’exemple pour l’instant"
                : "Aucun résultat pour ces critères"
            }
            description={emptyDescription}
          >
            {emptyAction}
          </EmptyState>
        </ScreenState>
      );
    }
  }

  return (
    <SearchResults
      resource={tab.resource}
      reveal={tab.reveal}
      onOpen={(kind, id) => {
        Keyboard.dismiss();
        sportingNavigation.navigate(kind, id);
      }}
      examples={examples}
      items={items}
      loading={loading}
      heading={
        failed ? undefined : (
          <SearchHeading
            examples={examples}
            count={continuation?.data ? items.length : undefined}
          />
        )
      }
      onEndReached={continuation?.isFetchNextPageError ? undefined : loadMore}
      emptyComponent={emptyContent}
      continuation={
        continuation ? (
          <ListContinuation
            loading={continuation.isFetchingNextPage}
            failed={continuation.isFetchNextPageError}
            disabled={continuation.isFetching}
            onRetry={loadMore}
          />
        ) : undefined
      }
    />
  );
}

const styles = StyleSheet.create({
  listState: { paddingHorizontal: 0, paddingBottom: 0 },
});
