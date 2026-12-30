import { useQuery } from "@tanstack/react-query";
import type { ReactNode } from "react";
import { StyleSheet } from "react-native";
import Animated from "react-native-reanimated";
import { useSingleContentReveal } from "@/shared/components/content-reveal";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { PageContent, PageScrollView } from "@/shared/components/page";
import { SportingReadError } from "./sporting-read-error";
import { hasReadError } from "@/shared/components/read-feedback";
import { ReloadButton } from "@/shared/components/reload-button";
import { ScreenState } from "@/shared/components/screen-state";
import { EmptyState } from "@/shared/components/state-card";
import { tokens } from "@/shared/theme/tokens";
import { useConsultationQueries } from "../api/use-consultation-queries";
import { StandingTable } from "./standing-table";
import { StandingsLoading } from "./standings-loading";

/** One exact pool's independently retained table; team emphasis uses identity alone, never rank. */
export interface PoolStandingsProps {
  poolId: string;
  divisionColor?: string;
  /** Only a Team participation highlights its team and offers a reload on empty standings. */
  highlightTeamId?: string;
  /** Retained inactive panels cannot refresh or release an old sporting opening. */
  active?: boolean;
  /** The team participation opens its pool above the list. */
  children?: ReactNode;
}

/** Previews and live rows share the insets around the optional participation link. */
export function StandingsContent({
  participation,
  children,
}: Readonly<{ participation?: ReactNode; children?: ReactNode }>) {
  return (
    <PageContent
      style={participation ? styles.participation : styles.standings}
    >
      {participation}
      {children ?? <StandingsLoading />}
    </PageContent>
  );
}

/** Each pool keeps its own read and recovery inside the retained tab. */
export function PoolStandings({
  poolId,
  divisionColor,
  highlightTeamId,
  active = true,
  children,
}: Readonly<PoolStandingsProps>) {
  const queries = useConsultationQueries();
  const standings = useQuery(queries.standings(poolId));
  const data = standings.data;

  /** Joins or starts this table's safe read; Query owns retries, suspension and its result. */
  async function refresh() {
    if (active) {
      await standings.refetch({ cancelRefetch: false });
    }
  }

  const hasRows = data?.availability === "available" && data.rows.length > 0;
  const failed =
    hasReadError(standings) || data?.availability === "unavailable";
  const { motion: revealStyle } = useSingleContentReveal(
    active && data !== undefined && !failed,
  );

  if (failed) {
    return (
      <SportingReadError query={standings} onRetry={refresh}>
        {children}
      </SportingReadError>
    );
  }
  return (
    <PageScrollView
      refreshControl={
        hasRows ? (
          <DataRefreshControl
            onRefresh={refresh}
            enabled={active}
            fetching={standings.isFetching}
          />
        ) : undefined
      }
    >
      {hasRows || standings.isLoading ? (
        <StandingsContent participation={children}>
          {hasRows ? (
            <StandingTable
              style={revealStyle}
              rows={data.rows}
              columns={data.columns}
              active={active}
              highlightTeamId={highlightTeamId}
              divisionColor={divisionColor}
            />
          ) : null}
        </StandingsContent>
      ) : (
        <>
          {children && (
            <PageContent style={styles.stateControls}>{children}</PageContent>
          )}
          {data && (
            <ScreenState>
              <Animated.View style={[styles.emptyBlock, revealStyle]}>
                <EmptyState
                  title={
                    data.availability === "not-published"
                      ? "Le classement n’est pas encore publié"
                      : "Le classement est vide"
                  }
                >
                  {highlightTeamId && (
                    <ReloadButton
                      fetching={standings.isFetching}
                      onReload={refresh}
                      disabled={!active}
                    />
                  )}
                </EmptyState>
              </Animated.View>
            </ScreenState>
          )}
        </>
      )}
    </PageScrollView>
  );
}

const styles = StyleSheet.create({
  participation: { gap: tokens.layout.content.start },
  standings: { paddingTop: tokens.spacing.lg },
  emptyBlock: { width: "100%" },
  stateControls: { paddingBottom: 0 },
});
