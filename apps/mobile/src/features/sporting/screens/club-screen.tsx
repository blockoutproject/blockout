import { teamRow } from "../sporting-row-data";
import {
  SportingRow,
  SportingRowsLoading,
  SportingRowSeparator,
} from "../sporting-row";
import { useSportingNavigation } from "../navigation";
import {
  ClubInformationSkeleton,
  SportingClubLoading,
} from "../components/sporting-loading";
import { CalendarLoading } from "../components/calendar-loading";
import { ClubInformation } from "../components/club-information";
import { PageList } from "@/shared/components/page-list";
import { SportingInitialComposition } from "../components/sporting-initial-composition";
import { SportingCalendar } from "../components/sporting-calendar";
import { SportingTabs } from "../components/sporting-tabs";
import { useContentReveal } from "@/shared/components/content-reveal";
import {
  SectionContentReveal,
  useSectionContentReveal,
} from "@/shared/components/section-content-reveal";
import { BottomContentSpacer } from "@/shared/components/bottom-content-inset";
import { SportingReadError } from "../components/sporting-read-error";
import { hasReadError } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { PageHeader } from "@/shared/components/page-header";
import {
  PageContent,
  PageScrollView,
  pageContentStyle,
} from "@/shared/components/page";
import { isAccessDenied } from "@/shared/api/access-denied";
import { EmptyState } from "@/shared/components/state-card";
import { hashKey, useQuery, type UseQueryResult } from "@tanstack/react-query";
import { useRef, useState, type ReactNode } from "react";
import type { LegendListRef } from "@legendapp/list/react-native";
import { StyleSheet, Text, View } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { ReloadButton } from "@/shared/components/reload-button";
import { SeasonSelector } from "@/shared/components/season-selector";
import { useRouter } from "expo-router";
import {
  clubSeasonTitle,
  noClubSeasonTitle,
  useClubSeasonSelection,
} from "../components/club-season-sheet";
import { useConsultationQueries } from "../api/use-consultation-queries";
import type { ClubDetailResponse } from "../../../../.generated/schemas/index.zod";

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

  const tabs = [
    { id: "info", label: "Infos" },
    { id: "teams", label: "Équipes" },
    { id: "upcoming", label: "À venir" },
    { id: "completed", label: "Terminés" },
  ] as const;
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
      tabs={tabs.map(({ id: value, label }) => {
        /** Chooses the retained Info, season-owned Teams or calendar scene without joining their read lifetimes. */
        function renderTabContent() {
          if (value !== "info" && !season) {
            return (
              <PageScrollView>
                <ScreenState>
                  <EmptyState title={noClubSeasonTitle}>
                    <ReloadButton
                      onReload={refresh}
                      fetching={club.isFetching}
                      disabled={tab !== value}
                    />
                  </EmptyState>
                </ScreenState>
              </PageScrollView>
            );
          }
          if ((value === "upcoming" || value === "completed") && season) {
            return (
              <SportingCalendar
                selection={{ clubId, seasonId: season.id, category: value }}
                active={tab === value}
              >
                <View style={styles.seasonRow}>{seasonControls}</View>
              </SportingCalendar>
            );
          }
          if (value === "teams" && season) {
            return (
              <ClubTeams
                clubId={clubId}
                seasonId={season.id}
                active={tab === value}
              >
                {seasonControls}
              </ClubTeams>
            );
          }
          return information;
        }

        return {
          id: value,
          resetKey: value === "info" ? undefined : season?.id,
          label,
          content: renderTabContent(),
          preview:
            value === "info" ? (
              <PageContent style={styles.information}>
                <ClubInformationSkeleton />
              </PageContent>
            ) : season ? (
              <PageContent style={value !== "teams" && styles.calendarPreview}>
                <View style={styles.seasonRow}>{seasonControls}</View>
                {value === "teams" ? <ClubTeamsLoading /> : <CalendarLoading />}
              </PageContent>
            ) : (
              <ScreenState>
                <EmptyState title={noClubSeasonTitle} />
              </ScreenState>
            ),
        };
      })}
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
