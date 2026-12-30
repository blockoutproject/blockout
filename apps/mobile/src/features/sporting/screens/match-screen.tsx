import { useContributionEntry } from "@/features/contributions/entry";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { PageHeader } from "@/shared/components/page-header";
import { NavigationAccent } from "@/shared/components/navigation-accent";
import { Page, PageScrollView, PageContent } from "@/shared/components/page";
import {
  RevealSection,
  SectionContentReveal,
  useSectionContentReveal,
} from "@/shared/components/section-content-reveal";
import { useQuery } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { sportingReadMessage } from "../components/sporting-read-error";
import { useSharedValue } from "react-native-reanimated";
import { useTheme } from "@/shared/theme/theme-provider";
import { AppState, StyleSheet, View } from "react-native";
import { useConsultationQueries } from "../api/use-consultation-queries";
import { MatchSummary, MatchSummaryLoading } from "../components/match-summary";
import { MatchPageHeader } from "../components/match-page-header";
import { MatchSetScores } from "../components/match-set-scores";
import { MatchInformation } from "../components/match-information";
import { MatchLinkActions, MatchStreamAction } from "../components/match-links";
import { currentSportingTimeZone } from "../model/sporting-time";

/** Exact dated public match identity; contextual actions remain with their feature owners. */
export interface MatchScreenProps {
  matchId: string;
  /** The route supplies native focus; standalone compositions are focused by default. */
  focused?: boolean;
}

/** Presents accepted facts and rereads only this match on route focus and foreground return. */
export function MatchScreen({
  matchId,
  focused = true,
}: Readonly<MatchScreenProps>) {
  const { colors } = useTheme();
  const summaryHeight = useSharedValue(0);
  const [displayTimeZone, setDisplayTimeZone] = useState(
    currentSportingTimeZone,
  );
  const queries = useConsultationQueries();
  const match = useQuery(queries.match(matchId));
  const { refetch } = match;
  // Focus/foreground rereads retain Query state without publishing action feedback.
  useEffect(() => {
    if (focused) {
      void refetch({ cancelRefetch: false });
    }
  }, [focused, matchId, refetch]);
  useEffect(() => {
    const subscription = AppState.addEventListener("change", (state) => {
      if (state === "active") {
        setDisplayTimeZone(currentSportingTimeZone());
        if (focused) {
          void refetch({ cancelRefetch: false });
        }
      }
    });
    return () => subscription.remove();
  }, [focused, matchId, refetch]);
  const data = match.data;
  const division = data?.match.pool.classification.division;
  const contribution = useContributionEntry(
    matchId,
    !!data && !hasReadError(match),
    data?.streamUrl ? data.streamContributionId : undefined,
    data?.streamUrl,
  );
  const { personalRead } = contribution;

  /** Refreshes ordinary Match and contribution-owner reads without attributing read failures to an action toast. */
  async function refresh() {
    await Promise.all([
      match.refetch({ cancelRefetch: false }),
      personalRead?.refetch({ cancelRefetch: false }),
    ]);
  }

  const matchFailed = hasReadError(match);
  const ownershipFailed =
    contribution.publicOwnershipUnknown &&
    !!personalRead &&
    hasReadError(personalRead);
  const failed = matchFailed || ownershipFailed;
  const blockingState =
    matchFailed || !data ? (
      <ReadFeedback
        key={matchId}
        query={match}
        errorMessage={sportingReadMessage(match.error)}
        loadingContent={<MatchSummaryLoading />}
      />
    ) : ownershipFailed ? (
      <ReadFeedback
        key={`${matchId}:ownership`}
        query={personalRead}
        onRetry={() => personalRead.refetch({ cancelRefetch: false })}
        loadingContent={null}
      />
    ) : undefined;
  const reveal = useSectionContentReveal(focused && !!data && !blockingState);

  /** A required Match or public-link ownership failure replaces its dependent summary and actions. */
  function renderMatchContent() {
    if (blockingState) {
      if (!failed && match.isPending) {
        return <PageContent style={styles.body}>{blockingState}</PageContent>;
      }
      return <ScreenState>{blockingState}</ScreenState>;
    }
    return (
      <SectionContentReveal
        reveal={reveal}
        style={[styles.body, { backgroundColor: colors.page }]}
      >
        {data && (
          <>
            <RevealSection sectionKey="summary">
              <View
                style={
                  division && {
                    backgroundColor: division.color,
                    backgroundImage: colors.sporting.division,
                  }
                }
              >
                <MatchSummary
                  match={data.match}
                  displayTimeZone={displayTimeZone}
                  onLayout={({ nativeEvent }) =>
                    summaryHeight.set(nativeEvent.layout.height)
                  }
                />
                <MatchStreamAction detail={data} contribution={contribution} />
              </View>
              <MatchLinkActions
                manage={contribution.manage}
                report={contribution.report}
              />
            </RevealSection>
            {data.sets?.items.length ? (
              <MatchSetScores sets={data.sets.items} />
            ) : null}
            <MatchInformation detail={data} displayTimeZone={displayTimeZone} />
          </>
        )}
      </SectionContentReveal>
    );
  }

  return (
    <Page
      header={
        data && !failed ? (
          <MatchPageHeader match={data.match} summaryHeight={summaryHeight} />
        ) : (
          <PageHeader title="Le match" titleAlignment="center" />
        )
      }
    >
      <NavigationAccent color={failed ? undefined : division?.color} />
      <PageScrollView
        onLayout={reveal.onViewportLayout}
        refreshControl={
          data && !failed ? (
            <DataRefreshControl
              onRefresh={refresh}
              fetching={match.isFetching || !!personalRead?.isFetching}
            />
          ) : undefined
        }
      >
        {renderMatchContent()}
      </PageScrollView>
    </Page>
  );
}

const styles = StyleSheet.create({
  body: { paddingHorizontal: 0, paddingTop: 0, gap: 0 },
});
