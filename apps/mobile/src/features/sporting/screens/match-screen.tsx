import { useContributionEntry } from "@/features/contributions/entry";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { PageHeader } from "@/shared/components/page-header";
import { NavigationAccent } from "@/shared/components/navigation-accent";
import { Page, PageScrollView, PageContent } from "@/shared/components/page";
import {
  SectionContentReveal,
  useSectionContentReveal,
} from "@/shared/components/section-content-reveal";
import { useQuery } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { AppState } from "react-native";
import { useConsultationQueries } from "../api/use-consultation-queries";

import { MatchSummary, MatchSummaryLoading } from "../components/match-summary";
import { MatchPageHeader } from "../components/match-page-header";
import { MatchSetScores } from "../components/match-set-scores";
import { MatchInformation } from "../components/match-information";
import { useOpenMatchDocument } from "../components/match-document-provider";
import { MatchLinkContext } from "../hooks/use-sporting-link";
import { MatchLinks } from "../components/match-links";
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
  /** A required Match or public-link ownership failure replaces its dependent summary and actions. */
  function renderMatchContent() {
    if (blockingState) {
      if (!failed && match.isPending) {
        return <PageContent>{blockingState}</PageContent>;
      }
      return <ScreenState>{blockingState}</ScreenState>;
    }
    return (
      <SectionContentReveal reveal={reveal}>
        {data && (
          <>
            <MatchSummary
              match={data.match}
              displayTimeZone={displayTimeZone}
            />
            <MatchSetScores match={data.match} sets={data.sets} />
            <MatchLinkContext
              value={{
                matchId: focused ? matchId : undefined,
                owner: linkOwner,
                select: setLinkOwner,
              }}
            >
              <MatchLinks detail={data} contribution={contribution} />
              <MatchInformation
                onDocumentOpen={(kind) => {
                  setLinkOwner(undefined);
                  openDocument(kind);
                }}
                detail={data}
                displayTimeZone={displayTimeZone}
              />
            </MatchLinkContext>
          </>
        )}
      </SectionContentReveal>
    );
  }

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
  const [linkOwner, setLinkOwner] = useState<string>();
  const openDocument = useOpenMatchDocument(matchId, data?.documents);
  const contribution = useContributionEntry(
    matchId,
    !!data,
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
  return (
    <Page
      canvasTint={failed ? undefined : division?.color}
      header={
        data && !failed ? (
          <MatchPageHeader match={data.match} />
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
