import type { LegendListRef } from "@legendapp/list/react-native";
import { hashKey, useQuery, type UseQueryResult } from "@tanstack/react-query";
import { useRouter } from "expo-router";
import { useRef, useState, type ReactNode } from "react";
import { StyleSheet, Text, View } from "react-native";
import type { ClubDetailResponse } from "../../../../.generated/schemas/index.zod";
import { isAccessDenied } from "@/shared/api/access-denied";
import { BottomContentSpacer } from "@/shared/components/bottom-content-inset";
import { useContentReveal } from "@/shared/components/content-reveal";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import {
  PageContent,
  PageScrollView,
  pageContentStyle,
} from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { PageList } from "@/shared/components/page-list";
import { hasReadError } from "@/shared/components/read-feedback";
import { ReloadButton } from "@/shared/components/reload-button";
import { ScreenState } from "@/shared/components/screen-state";
import { SeasonSelector } from "@/shared/components/season-selector";
import {
  SectionContentReveal,
  useSectionContentReveal,
} from "@/shared/components/section-content-reveal";
import { EmptyState } from "@/shared/components/state-card";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { useConsultationQueries } from "../api/use-consultation-queries";
import { CalendarLoading } from "../components/calendar-loading";
import { ClubInformation } from "../components/club-information";
import {
  clubSeasonTitle,
  noClubSeasonTitle,
  useClubSeasonSelection,
} from "../components/club-season-sheet";
import {
  calendarTabs,
  SportingCalendar,
} from "../components/sporting-calendar";
import { SportingInitialComposition } from "../components/sporting-initial-composition";
import {
  ClubInformationSkeleton,
  SportingClubLoading,
} from "../components/sporting-loading";
import { SportingReadError } from "../components/sporting-read-error";
import { SportingTabs } from "../components/sporting-tabs";
import { useSportingNavigation } from "../navigation";
import {
  SportingRow,
  SportingRowsLoading,
  SportingRowSeparator,
} from "../sporting-row";
import { teamRow } from "../sporting-row-data";

const seasonTabs = [
  { id: "teams", label: "Équipes" },
  ...calendarTabs,
] as const;

/** Exact club identity; the page composes the single native calendar owner. */
export interface ClubScreenProps {
  clubId: string;
}

/** Opens public club information without waiting for an account or entitlement. */
export function ClubScreen(props: Readonly<ClubScreenProps>) {
  const queries = useConsultationQueries();
  return (
    <ClubPage key={hashKey(queries.club(props.clubId).queryKey)} {...props} />
  );
}

function ClubPage({ clubId }: Readonly<ClubScreenProps>) {
  const queries = useConsultationQueries();
  const club = useQuery(queries.club(clubId));
  const [tab, setTab] = useState("info");
  return (
    <SportingInitialComposition
      detail={club}
      initialSceneSelected={tab === "info"}
      header={<PageHeader title="Le club" />}
      loading={<SportingClubLoading />}
    >
      <ClubTabs clubId={clubId} club={club} tab={tab} onSelect={setTab} />
    </SportingInitialComposition>
  );
}

/** Only the teams and calendars belong to the selected season. Info stays mounted. */
function ClubTabs({
  clubId,
  club,
  tab,
  onSelect,
}: Readonly<{
  clubId: string;
  club: UseQueryResult<ClubDetailResponse>;
  tab: string;
  onSelect: (tab: string) => void;
}>) {
  const [selectedSeason, setSelectedSeason] = useState<string>();
  const picker = useClubSeasonSelection();
  const router = useRouter();
  const informationReveal = useSectionContentReveal(tab === "info");
  const data = club.data;
  if (!data) {
    return null;
  }
  const seasons = data.seasons;
  const season =
    seasons.find((item) => item.id === selectedSeason) ?? seasons[0];
  // Reconcile only a successful current representation, so a failed read never discards the choice.
  if (club.isSuccess && selectedSeason !== season?.id) {
    setSelectedSeason(season?.id);
  }

  /** The common Club read owns information and the absence of any available season. */
  async function refresh() {
    await club.refetch({ cancelRefetch: false });
  }

  const seasonControls = season ? (
    <SeasonSelector
      label={season.label}
      accessibilityLabel={clubSeasonTitle}
      onPress={() => {
        if (!picker) {
          return;
        }
        picker.setRequest({
          clubId,
          seasonId: season.id,
          onSelect: setSelectedSeason,
        });
        router.navigate("/club-season");
      }}
    />
  ) : undefined;
  const seasonHeader = <View style={styles.seasonRow}>{seasonControls}</View>;
  const seasonScenes = seasonTabs.map(({ id, label }) => {
    const active = tab === id;
    if (!season) {
      return {
        id,
        label,
        content: (
          <PageScrollView>
            <ScreenState>
              <EmptyState title={noClubSeasonTitle}>
                <ReloadButton
                  onReload={refresh}
                  fetching={club.isFetching}
                  disabled={!active}
                />
              </EmptyState>
            </ScreenState>
          </PageScrollView>
        ),
        preview: (
          <ScreenState>
            <EmptyState title={noClubSeasonTitle} />
          </ScreenState>
        ),
      };
    }

    const teams = id === "teams";
    return {
      id,
      label,
      resetKey: season.id,
      content: teams ? (
        <ClubTeams clubId={clubId} seasonId={season.id} active={active}>
          {seasonControls}
        </ClubTeams>
      ) : (
        <SportingCalendar
          selection={{ clubId, seasonId: season.id, category: id }}
          active={active}
        >
          {seasonHeader}
        </SportingCalendar>
      ),
      preview: (
        <PageContent style={!teams && styles.calendarPreview}>
          {seasonHeader}
          {teams ? <ClubTeamsLoading /> : <CalendarLoading />}
        </PageContent>
      ),
    };
  });

  const { city, postalCode } = data.contacts;
  const information = (
    <PageScrollView
      onLayout={informationReveal.onViewportLayout}
      alwaysBounceVertical
      refreshControl={
        <DataRefreshControl
          onRefresh={refresh}
          enabled={tab === "info"}
          fetching={club.isFetching}
        />
      }
    >
      <SectionContentReveal
        style={styles.information}
        reveal={informationReveal}
      >
        <ClubInformation detail={data} />
      </SectionContentReveal>
    </PageScrollView>
  );

  return (
    <SportingTabs
      selected={tab}
      onSelect={onSelect}
      identity={data.club}
      kind="club"
      subtitle={
        city && postalCode ? city + " (" + postalCode + ")" : city || postalCode
      }
      tabs={[
        {
          id: "info",
          label: "Infos",
          content: information,
          preview: (
            <PageContent style={styles.information}>
              <ClubInformationSkeleton />
            </PageContent>
          ),
        },
        ...seasonScenes,
      ]}
    />
  );
}

function ClubTeamsLoading() {
  return <SportingRowsLoading label="Chargement des équipes du club" />;
}

/** One exact Club season owns its teams read, scoped feedback and native list position; the parent supplies season controls. */
function ClubTeams({
  clubId,
  seasonId,
  active,
  children,
}: Readonly<{
  clubId: string;
  seasonId: string;
  active: boolean;
  children?: ReactNode;
}>) {
  const queries = useConsultationQueries();
  const sporting = useSportingNavigation(active);
  const { colors } = useTheme();
  const teams = useQuery({
    ...queries.clubTeams(clubId, seasonId),
    enabled: (query) => active && query.state.status !== "error",
    staleTime: Infinity,
  });
  const data =
    !isAccessDenied(teams.error) && teams.data?.seasonId === seasonId
      ? teams.data
      : undefined;
  const items = data?.items ?? [];
  const hasItems = items.length > 0;
  const list = useRef<LegendListRef>(null);
  const offset = useRef(0);
  const presentation = useContentReveal(active);

  /** Explicitly rereads only this season, including a failed observer awaiting its card action. */
  async function refresh() {
    if (active) {
      await teams.refetch({ cancelRefetch: false });
    }
  }

  const failed = hasReadError(teams);
  const heading = (
    <View style={styles.seasonRow}>
      {data && !failed && (
        <Text
          accessibilityRole="header"
          style={[
            tokens.typography.headingSm,
            styles.count,
            { color: colors.text },
          ]}
        >
          Équipes ({items.length})
        </Text>
      )}
      {children}
    </View>
  );
  if (failed) {
    return (
      <SportingReadError query={teams} onRetry={refresh}>
        {heading}
      </SportingReadError>
    );
  }
  const emptyContent = data && (
    <ScreenState style={styles.listState}>
      <EmptyState title="Pas d’équipe à afficher cette saison">
        <ReloadButton
          onReload={refresh}
          fetching={teams.isFetching}
          disabled={!active}
        />
      </EmptyState>
    </ScreenState>
  );
  return (
    <PageList
      ref={list}
      alwaysBounceVertical={hasItems}
      bounces={hasItems}
      recycleItems
      onScroll={({ nativeEvent }) => {
        if (hasItems) {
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
      reveal={{ presentation }}
      refreshControl={
        <DataRefreshControl
          onRefresh={refresh}
          enabled={active && hasItems}
          fetching={teams.isFetching}
        />
      }
      contentContainerStyle={pageContentStyle}
      ItemSeparatorComponent={SportingRowSeparator}
      ListFooterComponent={BottomContentSpacer}
      ListEmptyComponent={emptyContent}
      loadingFeedback={{
        active: teams.isLoading,
        content: <ClubTeamsLoading />,
      }}
      data={items}
      keyExtractor={(item) => item.team.id}
      renderItem={({ item }) => (
        <SportingRow {...teamRow(item)} onOpen={sporting.navigate} />
      )}
      ListHeaderComponent={heading}
    />
  );
}

const styles = StyleSheet.create({
  information: {
    paddingTop: tokens.layout.content.start + tokens.spacing.md,
    gap: tokens.layout.section.gap,
  },
  listState: { padding: 0 },
  calendarPreview: { gap: tokens.layout.content.start },
  count: { flex: 1 },
  seasonRow: {
    paddingTop: tokens.spacing.sm,
    minHeight: tokens.touch.minimum,
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "flex-end",
    gap: tokens.spacing.sm,
  },
});
