import type { LegendListRef } from "@legendapp/list/react-native";
import {
  hashKey,
  useQueryClient,
  type InfiniteData,
  type QueryKey,
  type UseInfiniteQueryResult,
} from "@tanstack/react-query";
import { useNavigation } from "expo-router";
import { RefreshCw } from "lucide-react-native";
import { useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { AppState, StyleSheet, Text, View } from "react-native";
import type { MatchCalendarResponse } from "../../../../.generated/schemas/index.zod";
import { BottomContentSpacer } from "@/shared/components/bottom-content-inset";
import { Button } from "@/shared/components/button";
import {
  ContentRevealBlock,
  useContentReveal,
  type ContentReveal,
} from "@/shared/components/content-reveal";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { ListContinuation } from "@/shared/components/list-continuation";
import { PageContent, pageContentStyle } from "@/shared/components/page";
import { PageList } from "@/shared/components/page-list";
import { hasReadError } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { EmptyState } from "@/shared/components/state-card";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { calendarDays, type CalendarSelection } from "../api/sporting-calendar";
import { useSportingCalendar } from "../api/use-sporting-calendar";
import { calendarRows, type CalendarRow } from "../model/calendar-rows";
import { currentSportingTimeZone } from "../model/sporting-time";
import { CalendarLoading } from "./calendar-loading";
import { CalendarPoolGroup } from "./calendar-pool-group";
import { calendarStyles } from "./calendar-styles";
import { SportingReadError } from "./sporting-read-error";

export const calendarTabs = [
  { id: "upcoming", label: "À venir" },
  { id: "completed", label: "Terminés" },
] as const;

/** Team and Pool calendars share a fixed target. Club and Home also own a season selection. */
export function calendarScenes(
  target: { teamId: string } | { poolId: string },
  selected: string,
) {
  return calendarTabs.map(({ id, label }) => ({
    id,
    label,
    content: (
      <SportingCalendar
        selection={{ ...target, category: id }}
        active={selected === id}
      />
    ),
    preview: (
      <PageContent>
        <CalendarLoading />
      </PageContent>
    ),
  }));
}

/** One native tab owns its exact calendar traversal; inactive panels keep data without issuing reads. */
export interface SportingCalendarProps {
  selection: Omit<CalendarSelection, "timeZone">;
  active?: boolean;
  /** Scene-local controls scroll in the calendar's actual list header; the sporting page owns its shared identity. */
  children?: ReactNode;
}

/** Keep the accepted day groups while foreground changes only affect displayed times. */
export function SportingCalendar({
  selection,
  active = true,
  children,
}: Readonly<SportingCalendarProps>) {
  const { calendar, timeZone, setTimeZone, queryKey } = useSportingCalendar(
    selection,
    active,
  );
  return (
    <SportingCalendarView
      queryKey={queryKey}
      calendar={calendar}
      currentPoolId={selection.poolId}
      active={active}
      timeZone={timeZone}
      onTimeZoneChange={setTimeZone}
    >
      {children}
    </SportingCalendarView>
  );
}

/** Native calendar read state; validated DTOs and their query lifecycle remain with the caller. */
export interface SportingCalendarViewProps {
  queryKey: QueryKey;
  calendar: Pick<
    UseInfiniteQueryResult<InfiniteData<MatchCalendarResponse>, Error>,
    | "data"
    | "isPending"
    | "isError"
    | "errorUpdatedAt"
    | "refetch"
    | "isFetching"
    | "isFetchNextPageError"
    | "isFetchingNextPage"
    | "hasNextPage"
    | "fetchNextPage"
  > & {
    /** Native Query eligibility; an explicit scoped Retry can reread a failed disabled observer. */
    isEnabled?: boolean;
  };
  /** The open Pool's own calendar already represents this destination. */
  currentPoolId?: string;
  active: boolean;
  timeZone: string;
  onTimeZoneChange: (timeZone: string) => void;
  emptyState?: ReactNode;
  /** Optional scene identity remains in the same native scroller as the calendar. */
  children?: ReactNode;
}

/** Keeps the native calendar mounted during continuation; other read failures retain their scoped card. */
export function SportingCalendarView(
  props: Readonly<SportingCalendarViewProps>,
) {
  const reveal = useContentReveal(props.active);
  return (
    <CalendarViewport
      key={hashKey(props.queryKey)}
      {...props}
      reveal={reveal}
    />
  );
}

type CalendarItem =
  | CalendarRow
  | {
      kind: "continuation";
      key: "continuation";
      groupKey?: undefined;
      loading: boolean;
    };

function CalendarViewport({
  queryKey,
  calendar,
  currentPoolId,
  active,
  timeZone,
  onTimeZoneChange,
  emptyState,
  children,
  reveal,
}: Readonly<
  SportingCalendarViewProps & {
    reveal: ContentReveal;
  }
>) {
  const navigation = useNavigation();
  const queryClient = useQueryClient();
  const [displayZone, setDisplayZone] = useState(currentSportingTimeZone);
  const [refreshing, setRefreshing] = useState(false);
  // Only a full read error replaces this traversal's native list.
  const list = useRef<LegendListRef>(null);
  const offset = useRef(0);
  const rows = useMemo(
    () => calendarRows(calendarDays(calendar.data)),
    [calendar.data],
  );
  // Replace the retry row and append the new page together. Removing a separate
  // footer first would clamp Android's scroll position at the previous list end.
  const loadingMore = calendar.isFetchingNextPage;
  const failedMore =
    !refreshing && calendar.hasNextPage && calendar.isFetchNextPageError;
  const items = useMemo<CalendarItem[]>(
    () =>
      loadingMore || failedMore
        ? [
            ...rows,
            { kind: "continuation", key: "continuation", loading: loadingMore },
          ]
        : rows,
    [rows, loadingMore, failedMore],
  );
  const cellContext = useMemo(
    () => ({ active, displayZone }),
    [active, displayZone],
  );
  const stickyHeaderIndices = useMemo(
    () => rows.flatMap((row, index) => (row.kind === "date" ? [index] : [])),
    [rows],
  );
  useEffect(() => {
    const subscription = AppState.addEventListener("change", (state) => {
      if (state === "active") {
        setDisplayZone(currentSportingTimeZone());
      }
    });
    return () => subscription.remove();
  }, []);

  async function refresh() {
    if (refreshing || !active || !navigation.isFocused()) {
      return;
    }
    const nextZone = currentSportingTimeZone();
    if (nextZone !== timeZone) {
      onTimeZoneChange(nextZone);
      return;
    }

    setRefreshing(true);
    try {
      // Refetch rereads the retained traversal and supersedes a continuation in flight.
      await calendar.refetch();
    } finally {
      setRefreshing(false);
    }
  }

  /** A card rereads the same traversal without changing its loading zone. */
  async function retry() {
    if (!active || !navigation.isFocused()) {
      return;
    }
    await calendar.refetch({ cancelRefetch: false });
  }

  async function loadMore() {
    if (
      !active ||
      !navigation.isFocused() ||
      refreshing ||
      calendar.isFetching ||
      !calendar.hasNextPage
    ) {
      return;
    }
    await calendar.fetchNextPage({ cancelRefetch: false });
  }

  // A full pull retains the continuation's previous Query error until its new read settles.
  if (
    hasReadError(calendar) &&
    (!calendar.data || (!calendar.isFetchNextPageError && !refreshing))
  ) {
    return (
      <SportingReadError query={calendar} onRetry={retry}>
        {children}
      </SportingReadError>
    );
  }

  const showRows = rows.length > 0 || calendar.hasNextPage;
  const loading =
    !showRows &&
    calendar.isPending &&
    calendar.isFetching &&
    calendar.isEnabled !== false;
  const emptyContent =
    !showRows && !calendar.isPending ? (
      <ScreenState style={styles.listState}>
        {emptyState ?? (
          <EmptyState title="Pas de match pour cette sélection">
            <Button
              label="Actualiser"
              leadingIcon={RefreshCw}
              fullWidth
              onPress={() => void refresh()}
              loading={refreshing && calendar.isFetching}
              disabled={!active}
            />
          </EmptyState>
        )}
      </ScreenState>
    ) : null;
  return (
    <PageList<CalendarItem>
      ref={list}
      alwaysBounceVertical={showRows}
      bounces={rows.length > 0}
      contentContainerStyle={pageContentStyle}
      data={items}
      maintainVisibleContentPosition
      onScroll={({ nativeEvent }) => {
        if (showRows) {
          offset.current = nativeEvent.contentOffset.y;
        }
      }}
      onLoad={() => {
        if (offset.current > 0) {
          void list.current?.scrollToOffset({
            offset: offset.current,
            animated: false,
          });
        }
      }}
      reveal={{ blockKey: (row) => row.groupKey, presentation: reveal }}
      // Re-evaluate retained links after travel or a change of active tab.
      extraData={cellContext}
      recycleItems
      getItemType={(item) =>
        item.kind === "match" && item.first ? "matchWithPool" : item.kind
      }
      keyExtractor={(item) => item.key}
      stickyHeaderIndices={stickyHeaderIndices}
      ListHeaderComponent={
        children ? (
          <View style={styles.sceneHeader}>{children}</View>
        ) : undefined
      }
      ListEmptyComponent={emptyContent}
      loadingFeedback={{ active: loading, content: <CalendarLoading /> }}
      refreshControl={
        <DataRefreshControl
          onRefresh={refresh}
          enabled={active && rows.length > 0}
          fetching={() =>
            queryClient.getQueryState(queryKey)?.fetchStatus === "fetching"
          }
        />
      }
      renderItem={({ item }) => {
        if (item.kind === "continuation") {
          return (
            <ListContinuation
              loading={item.loading}
              failed={!item.loading}
              disabled={!active || refreshing || calendar.isFetching}
              onRetry={() => void loadMore()}
            />
          );
        }
        return item.kind === "date" ? (
          <CalendarDate row={item} reveal={reveal} />
        ) : (
          <CalendarPoolGroup
            match={item.match}
            first={item.first}
            last={item.last}
            currentPoolId={currentPoolId}
            active={active}
            displayTimeZone={displayZone}
          />
        );
      }}
      onEndReached={() => {
        if (!calendar.isError) {
          void loadMore();
        }
      }}
      ListFooterComponent={BottomContentSpacer}
    />
  );
}

const dateFormat = new Intl.DateTimeFormat("fr-FR", {
  timeZone: "UTC",
  weekday: "long",
  day: "numeric",
  month: "long",
  year: "numeric",
});

/** Only the text enters with the first pool. The sticky surface stays in place. */
function CalendarDate({
  row: { date, groupKey },
  reveal,
}: Readonly<{
  row: Extract<CalendarRow, { kind: "date" }>;
  reveal: ContentReveal;
}>) {
  const { colors } = useTheme();
  const parts = dateFormat.formatToParts(new Date(`${date}T00:00:00Z`));
  const value = (type: Intl.DateTimeFormatPartTypes) =>
    parts.find((part) => part.type === type)?.value ?? "";
  const weekday = value("weekday");
  const title = weekday.charAt(0).toUpperCase() + weekday.slice(1);
  const day = value("day");
  const month = value("month");
  const ink = { color: colors.text };
  return (
    <View
      accessible
      accessibilityRole="header"
      accessibilityLabel={`${title} ${day} ${month} ${value("year")}`}
      style={[calendarStyles.date, colors.card.date]}
    >
      <ContentRevealBlock
        reveal={reveal}
        blockKey={groupKey}
        style={styles.dateLabel}
      >
        <Text style={[tokens.typography.strong, ink]}>{title}</Text>
        <Text numberOfLines={1} style={[styles.dayNumber, ink]}>
          {day}
        </Text>
        <Text style={[tokens.typography.strong, ink]}>{month}</Text>
      </ContentRevealBlock>
    </View>
  );
}

const styles = StyleSheet.create({
  listState: { padding: 0, paddingTop: tokens.spacing.sm },
  sceneHeader: { marginBottom: tokens.layout.content.start },
  dateLabel: {
    flexDirection: "row",
    flexWrap: "wrap",
    alignItems: "center",
    justifyContent: "center",
    gap: tokens.spacing.xs,
  },
  dayNumber: {
    ...tokens.typography.calendarDay,
    transform: tokens.slant,
  },
});
