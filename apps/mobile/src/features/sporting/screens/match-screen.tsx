import { useQuery } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { AppState, StyleSheet, View } from "react-native";
import { useSharedValue } from "react-native-reanimated";
import { useContributionEntry } from "@/features/contributions/entry";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { Page, PageContent, PageScrollView } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import {
  RevealSection,
  SectionContentReveal,
  useSectionContentReveal,
} from "@/shared/components/section-content-reveal";
import { useTheme } from "@/shared/theme/theme-provider";
import { useConsultationQueries } from "../api/use-consultation-queries";
import { MatchInformation } from "../components/match-information";
import { MatchLinkActions, MatchStreamAction } from "../components/match-links";
import {
  MatchPageHeader,
  MatchRefreshBackground,
} from "../components/match-page-header";
import { MatchSetScores } from "../components/match-set-scores";
import { MatchSummary, MatchSummaryLoading } from "../components/match-summary";
import { sportingReadMessage } from "../components/sporting-read-error";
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
  const badgeLayout = { rowTop: useSharedValue(0), bottom: useSharedValue(0) };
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
  const matchFailed = hasReadError(match);
  const contribution = useContributionEntry(
    matchId,
    !!match.data && !matchFailed,
    match.data?.streamUrl ? match.data.streamContributionId : undefined,
    match.data?.streamUrl,
  );
  const { personalRead } = contribution;

  /** Refreshes ordinary Match and contribution-owner reads without attributing read failures to an action toast. */
  async function refresh() {
    await Promise.all([
      refetch({ cancelRefetch: false }),
      personalRead?.refetch({ cancelRefetch: false }),
    ]);
  }

  const ownershipFailed =
    contribution.publicOwnershipUnknown &&
    !!personalRead &&
    hasReadError(personalRead);
  const failed = matchFailed || ownershipFailed;
  // The header, pull-to-refresh and body must agree on which result can still be shown.
  const detail = failed ? undefined : match.data;
  const division = detail?.match.pool.classification.division;
  const reveal = useSectionContentReveal(focused && !!detail);

  function renderMatchContent() {
    if (!detail) {
      const feedback = ownershipFailed ? (
        <ReadFeedback
          key={`${matchId}:ownership`}
          query={personalRead}
          onRetry={() => personalRead.refetch({ cancelRefetch: false })}
          loadingContent={null}
        />
      ) : (
        <ReadFeedback
          key={matchId}
          query={match}
          errorMessage={sportingReadMessage(match.error)}
          loadingContent={<MatchSummaryLoading />}
        />
      );
      return !failed && match.isPending ? (
        <PageContent style={styles.body}>{feedback}</PageContent>
      ) : (
        <ScreenState>{feedback}</ScreenState>
      );
    }
    return (
      <SectionContentReveal
        reveal={reveal}
        style={[styles.body, { backgroundColor: colors.page }]}
      >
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
              match={detail.match}
              displayTimeZone={displayTimeZone}
              badgeLayout={badgeLayout}
            />
            <MatchStreamAction detail={detail} contribution={contribution} />
          </View>
          <MatchLinkActions
            manage={contribution.manage}
            report={contribution.report}
          />
        </RevealSection>
        {detail.sets?.items.length ? (
          <MatchSetScores sets={detail.sets.items} />
        ) : null}
        <MatchInformation detail={detail} displayTimeZone={displayTimeZone} />
      </SectionContentReveal>
    );
  }

  return (
    <Page
      header={
        detail ? (
          <MatchPageHeader match={detail.match} badgeLayout={badgeLayout} />
        ) : (
          <PageHeader title="Le match" titleAlignment="center" />
        )
      }
    >
      {division && <MatchRefreshBackground color={division.color} />}
      <PageScrollView
        onLayout={reveal.onViewportLayout}
        refreshControl={
          detail ? (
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
