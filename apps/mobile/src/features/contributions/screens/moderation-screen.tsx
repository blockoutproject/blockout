import { hashKey } from "@tanstack/react-query";
import { Link, useNavigation, useRouter } from "expo-router";
import { useState } from "react";
import { AppState, Pressable, StyleSheet, Text, View } from "react-native";
import type { StreamModerationItemResponse } from "../../../../.generated/schemas/index.zod";
import { AccountSessionFeedback } from "@/features/accounts/current-account";
import { isAccessDenied } from "@/shared/api/access-denied";
import { BottomContentSpacer } from "@/shared/components/bottom-content-inset";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { ListContinuation } from "@/shared/components/list-continuation";
import { ListEmptyState } from "@/shared/components/list-empty-state";
import { ListSeparator } from "@/shared/components/list-separator";
import { Page, PageContent, pageContentStyle } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { PageList } from "@/shared/components/page-list";
import { PagedTabs } from "@/shared/components/paged-tabs";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { SearchField } from "@/shared/components/search-field";
import {
  SearchToolbar,
  searchToolbarMinHeight,
} from "@/shared/components/search-toolbar";
import { StatusBadge } from "@/shared/components/status-badge";
import { useSubmittedSearch } from "@/shared/forms/use-submitted-search";
import { uniquePageRows } from "@/shared/query/infinite-pages";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { useModerationQueue, type ModerationFilters } from "../api/moderation";
import { ModerationQueueLoading } from "../components/moderation-loading";
import { ModerationMatchContext } from "../components/moderation-match-context";
import { moderationTab } from "../model/moderation-route-filters";

const queueTabs = [
  { id: "to-review", label: "À traiter", emptyTitle: "Pas de lien à traiter" },
  { id: "active", label: "Actifs", emptyTitle: "Pas de lien actif" },
  { id: "all", label: "Tous", emptyTitle: "Pas de lien vidéo" },
] as const;

/** Committed route criteria persist across detail navigation; RHF owns only the editable search field. */
export interface ModerationScreenProps {
  filters: ModerationFilters;
}

/** Keeps queue navigation and search above independently retained native list scenes. */
export function ModerationScreen({ filters }: Readonly<ModerationScreenProps>) {
  const router = useRouter();

  const selected = moderationTab(filters.state);
  const specificState = filters.state !== selected ? filters.state : undefined;
  const commonFilter = !!filters.seasonId || !!filters.platform;
  // Moderation accepts literal text without the catalogue's 200-character limit.
  const { searchField, clearDraft } = useSubmittedSearch(
    filters.query,
    (query) => router.setParams({ query }),
    "literal",
  );

  function clearCriteria() {
    clearDraft();
    router.setParams({
      query: undefined,
      seasonId: undefined,
      platform: undefined,
      state: selected,
    });
  }

  return (
    <Page fullBleed>
      <PagedTabs
        blurHeader
        selected={selected}
        onSelect={(state) => router.setParams({ state })}
        header={<PageHeader title="Liens vidéo" />}
        tabs={queueTabs.map(({ id, label, emptyTitle }) => {
          const sceneFilters = {
            ...filters,
            state: id === "all" && specificState ? specificState : id,
          };
          const hasCriteria =
            commonFilter ||
            !!filters.query?.trim() ||
            sceneFilters.state !== id;
          return {
            id,
            label,
            preview: (
              <PageContent>
                <ModerationQueueLoading />
              </PageContent>
            ),
            resetKey: hashKey([sceneFilters]),
            content: (
              <QueueScene
                active={selected === id}
                emptyTitle={emptyTitle}
                onClearCriteria={hasCriteria ? clearCriteria : undefined}
                filters={sceneFilters}
              />
            ),
          };
        })}
        tabBarMinHeight={
          tokens.touch.minimum +
          searchToolbarMinHeight +
          tokens.layout.content.start
        }
        renderTabBar={(tabBar) => (
          <>
            {tabBar}
            <SearchToolbar
              style={styles.toolbar}
              filter={{
                active: commonFilter || !!specificState,
                onPress: () => {
                  router.push({
                    pathname: "/administration/stream-links/filters",
                    params: { ...filters },
                  });
                },
              }}
            >
              <SearchField
                {...searchField}
                label="Rechercher un match, un lien"
                placeholder="Rechercher un match, un lien…"
              />
            </SearchToolbar>
          </>
        )}
      />
    </Page>
  );
}

/** One retained page owns its traversal; F05 recovery precedes disabled private reads and inactive pages never continue. */
function QueueScene({
  active,
  filters,
  emptyTitle,
  onClearCriteria,
}: Readonly<{
  active: boolean;
  filters: ModerationFilters;
  emptyTitle: string;
  onClearCriteria?: () => void;
}>) {
  const [refreshing, setRefreshing] = useState(false);
  const queue = useModerationQueue(filters, active);
  const { query } = queue;
  const { colors } = useTheme();
  const navigation = useNavigation();
  const pages =
    queue.canRetain && !isAccessDenied(query.error)
      ? query.data?.pages
      : undefined;
  const current = pages?.[0];
  const rows = uniquePageRows(
    pages?.flatMap((page) => page.items) ?? [],
    (item) => item.match.id,
  );

  /** Refreshes this selected traversal from page zero; Query retains rows behind required-read feedback on failure. */
  async function refresh() {
    if (refreshing || !active) {
      return;
    }
    setRefreshing(true);
    try {
      await queue.refresh();
    } catch {
      // The exhausted required read owns its shared Error/Retry presentation.
    } finally {
      setRefreshing(false);
    }
  }

  /** The same native end event and retry footer used by search own bounded continuation. */
  async function more() {
    if (
      !active ||
      refreshing ||
      !navigation.isFocused() ||
      AppState.currentState !== "active" ||
      !queue.canRetain ||
      !query.hasNextPage ||
      query.isFetching ||
      (query.isError && !query.isFetchNextPageError)
    ) {
      return;
    }
    await query.fetchNextPage({ cancelRefetch: false });
  }

  const failed =
    hasReadError(queue.account) ||
    (hasReadError(query) && !query.isFetchNextPageError);
  const hasRows = rows.length > 0 && !failed;
  const authenticated = queue.session.status === "authenticated";
  const denied = authenticated && !queue.canRetain && queue.account.isSuccess;
  const loading =
    !current &&
    !failed &&
    (queue.session.status === "restoring" ||
      !!queue.session.operation ||
      (authenticated &&
        (queue.account.isLoading || (queue.canRetain && query.isLoading))));

  function renderFeedback() {
    if (!authenticated) {
      return (
        <AccountSessionFeedback loadingContent={<ModerationQueueLoading />} />
      );
    }
    if (denied) {
      return (
        <Text style={[tokens.typography.body, { color: colors.text }]}>
          La modération des liens vidéo n’est pas autorisée.
        </Text>
      );
    }
    if (!current || failed) {
      const read =
        queue.account.isError || queue.account.isPending
          ? queue.account
          : query;
      return (
        <ReadFeedback
          loadingContent={<ModerationQueueLoading />}
          query={read}
          onRetry={
            active ? () => read.refetch({ cancelRefetch: false }) : undefined
          }
        />
      );
    }
    return (
      <ListEmptyState
        title={onClearCriteria ? "Aucun lien pour ces critères" : emptyTitle}
        onClearCriteria={onClearCriteria}
        fetching={query.isFetching}
        onReload={refresh}
        disabled={!active}
      />
    );
  }

  return (
    <PageList
      recycleItems
      alwaysBounceVertical={hasRows}
      bounces={hasRows}
      accessibilityLabel="File de modération des liens"
      data={hasRows ? rows : []}
      keyExtractor={(item) => item.match.id}
      contentContainerStyle={pageContentStyle}
      loadingFeedback={{ active: loading, content: <ModerationQueueLoading /> }}
      ListEmptyComponent={
        hasRows || loading ? undefined : (
          <ScreenState style={[styles.feedback, denied && styles.centered]}>
            {renderFeedback()}
          </ScreenState>
        )
      }
      ItemSeparatorComponent={ListSeparator}
      keyboardShouldPersistTaps="handled"
      keyboardDismissMode="on-drag"
      refreshControl={
        <DataRefreshControl
          enabled={active && hasRows}
          onRefresh={refresh}
          fetching={query.isFetching}
        />
      }
      onEndReached={() => {
        if (hasRows && !query.isError) {
          void more();
        }
      }}
      renderItem={({ item }) => <ModerationQueueRow item={item} />}
      ListFooterComponent={
        <>
          {hasRows && (
            <ListContinuation
              loading={query.isFetchingNextPage}
              failed={query.isFetchNextPageError}
              disabled={!active || query.isFetching}
              onRetry={() => void more()}
            />
          )}
          <BottomContentSpacer />
        </>
      }
    />
  );
}

/** Private match cards reuse sporting identities, shared surfaces and the existing list geometry. */
function ModerationQueueRow({
  item,
}: Readonly<{ item: StreamModerationItemResponse }>) {
  const { colors } = useTheme();
  const match = item.match;
  return (
    <Link
      href={{
        pathname: "/administration/stream-links/[matchId]",
        params: { matchId: match.id },
      }}
      asChild
    >
      <Pressable
        accessibilityRole="link"
        accessibilityLabel={`${match.home.name} - ${match.away.name}`}
      >
        <ModerationMatchContext match={match} showMatchLink={false}>
          <View style={[styles.badges, { borderColor: colors.border }]}>
            {[
              [item.counts.active, "actif"],
              [item.counts.pending, "en attente"],
              [item.counts.reports, "signalements"],
              [item.counts.hidden, "masqué"],
              [item.counts.rejected, "refusés (historique)"],
            ]
              .filter(([count]) => count !== 0)
              .map(([count, label]) => (
                <StatusBadge
                  key={label}
                  label={`${count} ${label}`}
                  tone="neutral"
                  style={styles.countBadge}
                />
              ))}
          </View>
        </ModerationMatchContext>
      </Pressable>
    </Link>
  );
}

const styles = StyleSheet.create({
  centered: { justifyContent: "center" },
  feedback: { paddingHorizontal: 0, paddingTop: tokens.spacing.sm },
  toolbar: {
    paddingBottom: tokens.layout.content.start,
  },
  badges: {
    borderTopWidth: tokens.border.thin,
    paddingTop: tokens.spacing.sm,
    flexDirection: "row",
    flexWrap: "wrap",
    gap: tokens.spacing.sm,
  },
  countBadge: { paddingVertical: tokens.spacing.xs },
});
