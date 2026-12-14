import { useIsFocused, useNavigation } from "expo-router";
import { StyleSheet, Text, useWindowDimensions, View } from "react-native";
import type { EndedAnnouncementResponse } from "../../../../.generated/schemas/index.zod";
import { BottomContentSpacer } from "@/shared/components/bottom-content-inset";
import { useContentReveal } from "@/shared/components/content-reveal";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { EntryGroup } from "@/shared/components/entry-group";
import { ListContinuation } from "@/shared/components/list-continuation";
import { ListEmptyState } from "@/shared/components/list-empty-state";
import { ListLoading } from "@/shared/components/list-loading";
import { ListSeparator } from "@/shared/components/list-separator";
import { Page, pageContentStyle } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { PageList } from "@/shared/components/page-list";
import { PageReadState } from "@/shared/components/page-read-state";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import {
  fetchNextPageIfReady,
  uniquePageRows,
} from "@/shared/query/infinite-pages";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { useAnnouncementHistory } from "../api/administration";
import { actualPeriod } from "../calendar";
import { AnnouncementMedia } from "../components/announcement-card";
import { AnnouncementResults } from "../components/announcement-results";

function HistoryEntry({ item }: Readonly<{ item: EndedAnnouncementResponse }>) {
  const { colors } = useTheme();
  const { fontScale } = useWindowDimensions();
  const { cover } = item;
  return (
    <EntryGroup>
      <View style={[styles.summary, fontScale > 1 && styles.stacked]}>
        {cover && (
          <AnnouncementMedia
            image={cover}
            style={
              cover.width < cover.height ? styles.portrait : styles.landscape
            }
          />
        )}
        <View style={styles.copy}>
          <Text
            accessibilityRole="header"
            accessibilityLabel={item.label}
            numberOfLines={2}
            style={[tokens.typography.headingSm, { color: colors.text }]}
          >
            {item.label}
          </Text>
          <Text
            style={[tokens.typography.label, { color: colors.secondaryText }]}
          >
            {actualPeriod(item)}
          </Text>
        </View>
      </View>
      <AnnouncementResults totals={item.totals} />
    </EntryGroup>
  );
}

export function AnnouncementHistoryScreen() {
  const { colors } = useTheme();
  const navigation = useNavigation();
  const presentation = useContentReveal(useIsFocused());
  const query = useAnnouncementHistory();
  const failedNext = !!query.data && query.isFetchNextPageError;
  const rows = uniquePageRows(
    query.data?.pages.flatMap((page) => page.items) ?? [],
    (item) => item.id,
  );
  const empty = !!query.data && !rows.length && !query.hasNextPage;

  function loadMore() {
    fetchNextPageIfReady(query, navigation.isFocused());
  }

  return (
    <Page header={<PageHeader title="Historique" />}>
      {hasReadError(query) && !failedNext ? (
        <PageReadState>
          <ReadFeedback
            query={query}
            loadingContent={null}
            onRetry={query.refetch}
          />
        </PageReadState>
      ) : (
        <PageList
          testID="announcement-history"
          data={rows}
          keyExtractor={(item) => item.id}
          reveal={{ presentation }}
          contentContainerStyle={empty ? undefined : pageContentStyle}
          alwaysBounceVertical={rows.length > 0}
          refreshControl={
            <DataRefreshControl
              enabled={
                rows.length > 0 && !failedNext && !query.isFetchingNextPage
              }
              fetching={query.isFetching}
              onRefresh={() => query.refetch({ cancelRefetch: false })}
            />
          }
          ListHeaderComponent={
            rows.length ? (
              <Text
                style={[
                  tokens.typography.label,
                  styles.zone,
                  { color: colors.secondaryText },
                ]}
              >
                Heure de Paris
              </Text>
            ) : undefined
          }
          ItemSeparatorComponent={ListSeparator}
          renderItem={({ item }) => <HistoryEntry item={item} />}
          onEndReached={() => {
            if (!query.isError) {
              loadMore();
            }
          }}
          onEndReachedThreshold={0.5}
          loadingFeedback={{
            active: query.isPending && query.isFetching,
            content: <ListLoading label="Chargement de l’historique" />,
          }}
          ListEmptyComponent={
            empty ? (
              <ScreenState>
                <ListEmptyState title="Aucune annonce terminée" query={query} />
              </ScreenState>
            ) : undefined
          }
          ListFooterComponent={
            <>
              <ListContinuation
                loading={query.isFetchingNextPage}
                failed={failedNext}
                disabled={query.isFetching}
                onRetry={loadMore}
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
  zone: { marginBottom: tokens.layout.list.gap },
  summary: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.md,
    paddingVertical: tokens.spacing.md,
  },
  stacked: { flexDirection: "column", alignItems: "flex-start" },
  copy: { flexShrink: 1, gap: tokens.spacing.xs },
  portrait: { width: 56, height: 70, borderRadius: tokens.media.radius.list },
  landscape: { width: 76, height: 54, borderRadius: tokens.media.radius.list },
});
