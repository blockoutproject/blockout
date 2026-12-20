import { useIsFocused, useNavigation } from "expo-router";
import { StyleSheet, Text } from "react-native";
import { BottomContentSpacer } from "@/shared/components/bottom-content-inset";
import { useContentReveal } from "@/shared/components/content-reveal";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { EntryGroup } from "@/shared/components/entry-group";
import { ListContinuation } from "@/shared/components/list-continuation";
import { ListEmptyState } from "@/shared/components/list-empty-state";
import { ListLoading } from "@/shared/components/list-loading";
import { ListSeparator } from "@/shared/components/list-separator";
import { pageContentStyle } from "@/shared/components/page";
import { NativeStackPage } from "@/shared/components/native-stack-page";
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
import { AnnouncementResults } from "../components/announcement-results";
import { AnnouncementSummary } from "../components/announcement-summary";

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
    <NativeStackPage title="Historique" indexBackTitle="Annonces">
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
          renderItem={({ item }) => (
            <EntryGroup raised>
              <AnnouncementSummary
                label={item.label}
                details={[actualPeriod(item)]}
                cover={item.cover}
              />
              <AnnouncementResults totals={item.totals} />
            </EntryGroup>
          )}
          onEndReached={failedNext ? undefined : loadMore}
          onEndReachedThreshold={0.5}
          loadingFeedback={{
            active: query.isPending && query.isFetching,
            content: (
              <EntryGroup raised>
                <ListLoading label="Chargement de l’historique" />
              </EntryGroup>
            ),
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
    </NativeStackPage>
  );
}

const styles = StyleSheet.create({
  zone: { marginBottom: tokens.layout.list.gap },
});
