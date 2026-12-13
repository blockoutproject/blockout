import { useNavigation } from "expo-router";
import { StyleSheet, Text, View } from "react-native";
import { AccountSessionFeedback } from "@/features/accounts/current-account";
import { isAccessDenied } from "@/shared/api/access-denied";
import { BottomContentSpacer } from "@/shared/components/bottom-content-inset";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { EntryGroupSeparator } from "@/shared/components/entry-group";
import { ListContinuation } from "@/shared/components/list-continuation";
import { ListEmptyState } from "@/shared/components/list-empty-state";
import { Page, pageContentStyle } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { PageList } from "@/shared/components/page-list";
import { PageReadState } from "@/shared/components/page-read-state";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ErrorState } from "@/shared/components/state-card";
import { uniquePageRows } from "@/shared/query/infinite-pages";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { useModerationReports } from "../api/moderation";
import { ModerationReportsLoading } from "../components/moderation-loading";
import { moderationTime } from "../model/moderation-presentation";

/** The active editor or a proposed/historical version supplies its exact match and version. */
export interface ModerationReportsScreenProps {
  matchId: string;
  versionId: string;
}

/** Reads private reports above the mounted caller; Query owns traversal, cancellation and retained authorized pages. */
export function ModerationReportsScreen({
  matchId,
  versionId,
}: Readonly<ModerationReportsScreenProps>) {
  const reading = useModerationReports(matchId, versionId, true);
  const { query } = reading;
  const navigation = useNavigation();
  const { colors } = useTheme();
  const denied = isAccessDenied(query.error);
  const pages = reading.canRetain && !denied ? query.data?.pages : undefined;
  const reports = uniquePageRows(
    pages?.flatMap((page) => page.items) ?? [],
    (report) => report.id,
  );
  const requiredRead =
    hasReadError(reading.account) || reading.account.isPending
      ? reading.account
      : query;
  const pending =
    reading.session.status === "restoring" ||
    (!hasReadError(requiredRead) && requiredRead.isLoading);

  /** A native pull rereads this traversal; Query retains rows behind required-read feedback on failure. */
  async function refresh() {
    if (!reading.canRetain || query.isFetching) {
      return;
    }
    await query.refetch({ cancelRefetch: false });
  }

  /** Automatic edges and explicit append Retry share Query's current next page; failed edges never retry themselves. */
  async function loadMore() {
    if (
      !reading.canRetain ||
      !navigation.isFocused() ||
      denied ||
      !query.hasNextPage ||
      query.isFetching ||
      (query.isError && !query.isFetchNextPageError)
    ) {
      return;
    }
    await query.fetchNextPage({ cancelRefetch: false });
  }

  /** Recovers exact-version report admission before interpreting empty results. */
  function renderEmptyState() {
    if (reading.session.status !== "authenticated") {
      return (
        <AccountSessionFeedback loadingContent={<ModerationReportsLoading />} />
      );
    }
    if (!reading.canRetain && reading.account.isSuccess) {
      return <ErrorState />;
    }
    if (
      !pages ||
      hasReadError(query) ||
      hasReadError(reading.account) ||
      reading.account.isPending
    ) {
      return (
        <ReadFeedback
          query={requiredRead}
          loadingContent={<ModerationReportsLoading />}
        />
      );
    }
    return (
      <ListEmptyState
        title="Pas de signalement à afficher"
        query={query}
        disabled={!reading.canRetain}
      />
    );
  }

  return (
    <Page header={<PageHeader title="Signalements" />}>
      {reports.length === 0 ||
      hasReadError(reading.account) ||
      (hasReadError(query) && !query.isFetchNextPageError) ? (
        <PageReadState pending={pending}>{renderEmptyState()}</PageReadState>
      ) : (
        <PageList
          testID="moderation-reports-list"
          data={reports}
          extraData={colors}
          keyExtractor={(report) => report.id}
          contentContainerStyle={pageContentStyle}
          alwaysBounceVertical
          refreshControl={
            <DataRefreshControl
              enabled={!query.isFetchingNextPage}
              onRefresh={refresh}
              fetching={query.isFetching}
            />
          }
          onEndReached={() => {
            if (!query.isError) {
              void loadMore();
            }
          }}
          onEndReachedThreshold={0.5}
          ListHeaderComponent={
            <View style={styles.header}>
              <Text
                accessibilityRole="header"
                style={[tokens.typography.navigation, { color: colors.text }]}
              >
                Signalements ({pages?.at(-1)?.count})
              </Text>
            </View>
          }
          ItemSeparatorComponent={EntryGroupSeparator}
          renderItem={({ item }) => (
            <View style={styles.report}>
              <Text
                style={[
                  tokens.typography.metadata,
                  { color: colors.secondaryText },
                ]}
              >
                {moderationTime(item.reportedAt)}
              </Text>
              <Text style={[styles.reason, { color: colors.text }]}>
                {item.reason ?? "Motif indisponible"}
              </Text>
            </View>
          )}
          ListFooterComponent={
            <>
              <ListContinuation
                loading={query.isFetchingNextPage}
                failed={query.isFetchNextPageError}
                disabled={!reading.canRetain || query.isFetching}
                onRetry={() => void loadMore()}
              />
              <BottomContentSpacer />
            </>
          }
        />
      )}
    </Page>
  );
}

const styles = StyleSheet.create({
  header: { gap: tokens.spacing.lg, paddingBottom: tokens.spacing.lg },
  report: { paddingVertical: tokens.spacing.md, gap: tokens.spacing.xs },
  reason: {
    ...tokens.typography.body,
    lineHeight: tokens.typography.body.fontSize * 1.55,
  },
});
