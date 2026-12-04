import { PageList } from "@/shared/components/page-list";
import { useNavigation } from "expo-router";
import { hashKey } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { AppState, StyleSheet, Text, View } from "react-native";
import type {
  ModeratedStreamContributionsResponse,
  ModeratedStreamContributionResponse,
  StreamModerationActionEnum,
} from "../../../../.generated/schemas/index.zod";
import { isAccessDenied } from "@/shared/api/access-denied";
import { BottomContentSpacer } from "@/shared/components/bottom-content-inset";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { ListSeparator } from "@/shared/components/list-separator";
import { ListContinuation } from "@/shared/components/list-continuation";
import {
  Page,
  PageContent,
  PageScrollView,
  pageContentStyle,
} from "@/shared/components/page";
import { FormScrollView } from "@/shared/components/form-scroll-view";
import { PagedTabs } from "@/shared/components/paged-tabs";
import { PageHeader } from "@/shared/components/page-header";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { useActionConfirmation } from "@/shared/forms/use-action-confirmation";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { AccountSessionFeedback } from "@/features/accounts/current-account";
import { useModerationMatch, useModerationVersions } from "../api/moderation";
import { ContributionHistory } from "../components/contribution-history";
import { ModerationMatchContext } from "../components/moderation-match-context";
import { ModerationMatchLoading } from "../components/moderation-loading";
import {
  ModerationPublicationForm,
  type ModerationPublicationFormHandle,
} from "../forms/moderation-publication-form";

/** Exact retained match identity; no public dated F03 wrapper authorizes this private route. */
export interface ModerationMatchScreenProps {
  matchId: string;
}

type Action = StreamModerationActionEnum | "reactivate";
/** A decision takes its editing revision from the same native page that displayed its exact version. */
type Decide = (
  version: ModeratedStreamContributionResponse,
  action: Action,
  revision: string,
  activeUrl?: string,
) => void;

/** Reuses the application's native pager; its retained active scene owns the ordinary address editor. */
export function ModerationMatchScreen({
  matchId,
}: Readonly<ModerationMatchScreenProps>) {
  const [tab, setTab] = useState("active");
  const [confirmed, setConfirmed] = useState(false);
  const editing = useModerationMatch(matchId, "active", tab === "active");
  const pending = useModerationVersions(matchId, "pending", tab === "pending");
  const historical = useModerationVersions(
    matchId,
    "historical",
    tab === "historical",
  );

  /** Selects the committed moderation tab without changing independent query ownership. */
  function selectedVersions() {
    if (tab === "pending") {
      return pending;
    }
    if (tab === "historical") {
      return historical;
    }
    return editing;
  }

  const selected = selectedVersions();
  const current =
    selected.canRetain && !isAccessDenied(selected.query.error)
      ? (selected.query.data?.pages[0] ?? editing.query.data?.pages[0])
      : undefined;
  const activeCurrent =
    editing.canRetain && !isAccessDenied(editing.query.error)
      ? editing.query.data?.pages[0]
      : undefined;
  const canPreview = selected.canRetain && !hasReadError(selected.account);
  const versionsPreview = canPreview ? (
    <PageContent>
      <ModerationMatchLoading />
    </PageContent>
  ) : undefined;
  const feedback = useActionFeedback();
  const confirmation = useActionConfirmation();
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => {
      mounted.current = false;
    };
  }, []);
  const busy =
    !editing.canRetain ||
    editing.change.isPending ||
    editing.reactivate.isPending ||
    editing.publish.isPending;
  const pendingDecision = editing.change.isPending
    ? {
        versionId: editing.change.variables.versionId,
        action: editing.change.variables.body.action,
      }
    : editing.reactivate.isPending
      ? {
          versionId: editing.reactivate.variables.versionId,
          action: "reactivate" as const,
        }
      : undefined;

  /** Captures exact target, original actor and the displayed page revision before native confirmation. */
  function decide(
    version: ModeratedStreamContributionResponse,
    action: Action,
    revision: string,
    activeUrl?: string,
  ) {
    const actorAccountId = editing.session.accountId;
    if (!actorAccountId || busy) {
      return;
    }
    const label = {
      approve: "Approuver",
      reject: "Refuser",
      withdraw: "Retirer",
      reactivate: "Réactiver",
    }[action];
    confirmation({
      title: `${label} ce lien ?`,
      message: `${version.url}${(action === "approve" || action === "reactivate") && activeUrl ? `\n\nLien remplacé : ${activeUrl}` : ""}`,
      confirmLabel: label,
      destructive: action === "reject" || action === "withdraw",
    })
      .then(async (actionConfirmed) => {
        if (!actionConfirmed || !mounted.current) {
          return;
        }
        setConfirmed(false);
        feedback.clear();
        if (action === "reactivate") {
          await editing.reactivate.mutateAsync({
            versionId: version.id,
            body: { actorAccountId, revision },
          });
        } else {
          await editing.change.mutateAsync({
            versionId: version.id,
            body: { actorAccountId, revision, action },
          });
        }
        setConfirmed(true);
      })
      .catch(() => feedback.error());
  }

  return (
    <Page fullBleed>
      <PagedTabs
        selected={tab}
        onSelect={setTab}
        header={<PageHeader title="Liens du match" />}
        tabs={[
          {
            id: "active",
            label: "Actif",
            preview: canPreview ? (
              <PageContent>
                <ModerationMatchLoading editor />
              </PageContent>
            ) : undefined,
            content: (
              <ActiveScene
                matchId={matchId}
                editing={editing}
                active={tab === "active"}
                current={activeCurrent}
                busy={busy}
                onAction={decide}
                confirmed={confirmed}
                onConfirmationChange={setConfirmed}
              />
            ),
          },
          {
            id: "pending",
            label: current
              ? `Propositions (${current.counts.pending})`
              : "Propositions",
            preview: versionsPreview,
            content: (
              <VersionScene
                matchId={matchId}
                state="pending"
                reading={pending}
                confirmed={confirmed}
                pendingDecision={pendingDecision}
                active={tab === "pending"}
                busy={busy}
                onAction={decide}
                refreshContext={editing.refresh}
                contextFetching={editing.query.isFetching}
              />
            ),
          },
          {
            id: "historical",
            label: "Historique",
            preview: versionsPreview,
            content: (
              <VersionScene
                matchId={matchId}
                state="historical"
                reading={historical}
                confirmed={confirmed}
                pendingDecision={pendingDecision}
                active={tab === "historical"}
                busy={busy}
                onAction={decide}
                refreshContext={editing.refresh}
                contextFetching={editing.query.isFetching}
              />
            ),
          },
        ]}
      />
    </Page>
  );
}

/** The stable active tab retains RHF input across tab switches/outages; F05 owns recovery before private reads. */
function ActiveScene({
  matchId,
  active,
  editing,
  current,
  busy,
  onAction,
  onConfirmationChange,
  confirmed,
}: Readonly<{
  matchId: string;
  active: boolean;
  editing: ReturnType<typeof useModerationMatch>;
  current: ModeratedStreamContributionsResponse | undefined;
  busy: boolean;
  onAction: Decide;
  onConfirmationChange: (confirmed: boolean) => void;
  confirmed: boolean;
}>) {
  const form = useRef<ModerationPublicationFormHandle>(null);
  const { colors } = useTheme();
  const feedback = useActionFeedback();

  /** Refreshes published context and any open reports while retaining the mounted editor on outages. */
  async function refresh() {
    if (!active || busy) {
      return;
    }
    feedback.clear();
    try {
      await (form.current ? form.current.refresh() : editing.refresh());
    } catch {
      // The exhausted required read owns its shared Error/Retry presentation.
    }
  }

  const published = current?.activeContribution;
  const requiredRead =
    editing.account.isError || editing.account.isPending
      ? editing.account
      : editing.query;
  const blocked = !current || hasReadError(requiredRead);
  const initialLoading = !hasReadError(requiredRead) && requiredRead.isLoading;
  const FeedbackLayout = initialLoading ? View : ScreenState;

  /** Session recovery stays with F05; this destination presents its own required private read. */
  function renderReadState() {
    if (editing.session.status !== "authenticated") {
      return (
        <AccountSessionFeedback
          loadingContent={<ModerationMatchLoading editor />}
        />
      );
    }
    if (!editing.canRetain && editing.account.isSuccess) {
      return (
        <Text style={[tokens.typography.body, { color: colors.text }]}>
          La modération des liens vidéo n’est pas autorisée.
        </Text>
      );
    }
    return (
      <ReadFeedback
        loadingContent={<ModerationMatchLoading editor />}
        query={requiredRead}
        onRetry={
          active
            ? () => requiredRead.refetch({ cancelRefetch: false })
            : undefined
        }
      />
    );
  }

  return (
    <FormScrollView
      contentContainerStyle={pageContentStyle}
      refreshControl={
        <DataRefreshControl
          enabled={active && !busy && !blocked}
          onRefresh={refresh}
          fetching={editing.query.isFetching}
        />
      }
    >
      <View style={styles.header}>
        {blocked && (
          <FeedbackLayout style={initialLoading ? undefined : styles.feedback}>
            {renderReadState()}
          </FeedbackLayout>
        )}
        <View style={[styles.content, blocked && styles.hidden]}>
          {confirmed && (
            <Text
              accessibilityLiveRegion="polite"
              style={[tokens.typography.strong, { color: colors.text }]}
            >
              Décision confirmée
            </Text>
          )}
          {current && <ModerationMatchContext match={current.match} />}
          {current && !published && (
            <Text
              style={[tokens.typography.body, { color: colors.secondaryText }]}
            >
              Aucun lien actif
            </Text>
          )}
          <ModerationPublicationForm
            key={`${editing.session.subject}:${editing.session.accountId}:${matchId}`}
            ref={form}
            current={current}
            editing={editing}
            onWithdraw={() => {
              if (published && current) {
                onAction(published, "withdraw", current.revision);
              }
            }}
            onConfirmationChange={onConfirmationChange}
          >
            {published && (
              <ContributionHistory
                key={published.id}
                matchId={matchId}
                contribution={published}
                detailsOnly
                busy={busy}
              />
            )}
          </ModerationPublicationForm>
        </View>
      </View>
    </FormScrollView>
  );
}

/** Each history scene retains its list/footer independently; failed F05 sessions recover before disabled queries. */
function VersionScene({
  matchId,
  state,
  reading,
  confirmed,
  pendingDecision,
  active,
  busy,
  onAction,
  refreshContext,
  contextFetching,
}: Readonly<{
  matchId: string;
  state: "pending" | "historical";
  reading: ReturnType<typeof useModerationVersions>;
  confirmed: boolean;
  pendingDecision?: { versionId: string; action: Action };
  active: boolean;
  busy: boolean;
  onAction: Decide;
  refreshContext: () => Promise<unknown>;
  contextFetching: boolean;
}>) {
  const [refreshing, setRefreshing] = useState(false);
  const { query } = reading;
  const current =
    reading.canRetain && !isAccessDenied(query.error)
      ? query.data?.pages[0]
      : undefined;
  const rows = current
    ? [
        ...new Map(
          (query.data?.pages ?? [])
            .flatMap((page) => page.items)
            .map((item) => [item.id, item]),
        ).values(),
      ]
    : [];
  const navigation = useNavigation();
  const identity = hashKey([
    reading.session.subject,
    reading.session.accountId,
    matchId,
    state,
  ]);
  const feedback = useActionFeedback();
  const { colors } = useTheme();

  /** Rereads this traversal and shared active context; independent read failures never discard authorized rows. */
  async function refresh() {
    if (refreshing || !active || busy) {
      return;
    }
    feedback.clear();
    setRefreshing(true);
    try {
      await Promise.allSettled([reading.refresh(), refreshContext()]);
    } finally {
      setRefreshing(false);
    }
  }

  /** Only the current scene continues; its footer owns failures and retries the original cursor. */
  async function more() {
    if (
      !active ||
      refreshing ||
      !navigation.isFocused() ||
      AppState.currentState !== "active" ||
      busy ||
      !reading.canRetain ||
      !query.hasNextPage ||
      query.isFetching ||
      (query.isError && !query.isFetchNextPageError)
    ) {
      return;
    }
    feedback.clear();
    await query.fetchNextPage({ cancelRefetch: false });
  }

  const failed =
    hasReadError(reading.account) ||
    (hasReadError(query) && !query.isFetchNextPageError);
  if (
    !current &&
    !failed &&
    (reading.session.status === "restoring" ||
      !!reading.session.operation ||
      (reading.session.status === "authenticated" &&
        (reading.account.isLoading || (reading.canRetain && query.isLoading))))
  ) {
    return (
      <PageScrollView
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode="on-drag"
      >
        <View style={pageContentStyle}>
          <ModerationMatchLoading />
        </View>
      </PageScrollView>
    );
  }
  if (!current || failed) {
    /** Renders exact-tab admission and read feedback while Query retains authorized versions. */
    function renderVersionsState() {
      if (reading.session.status !== "authenticated") {
        return (
          <AccountSessionFeedback loadingContent={<ModerationMatchLoading />} />
        );
      }
      if (!reading.canRetain && reading.account.isSuccess) {
        return (
          <Text style={[tokens.typography.body, { color: colors.text }]}>
            La modération des liens vidéo n’est pas autorisée.
          </Text>
        );
      }
      const read =
        reading.account.isError || reading.account.isPending
          ? reading.account
          : query;
      return (
        <ReadFeedback
          loadingContent={<ModerationMatchLoading />}
          query={read}
          onRetry={
            active ? () => read.refetch({ cancelRefetch: false }) : undefined
          }
        />
      );
    }

    return (
      <PageScrollView
        keyboardShouldPersistTaps="handled"
        keyboardDismissMode="on-drag"
      >
        <ScreenState
          style={
            reading.session.status === "authenticated" &&
            !reading.canRetain &&
            reading.account.isSuccess
              ? styles.centered
              : undefined
          }
        >
          {renderVersionsState()}
        </ScreenState>
      </PageScrollView>
    );
  }
  return (
    <PageList
      key={identity}
      recycleItems={false}
      accessibilityLabel={
        state === "pending" ? "Propositions de liens" : "Historique des liens"
      }
      data={rows}
      keyExtractor={(item) => item.id}
      contentContainerStyle={pageContentStyle}
      ItemSeparatorComponent={ListSeparator}
      onEndReached={() => {
        if (!query.isError) {
          void more();
        }
      }}
      refreshControl={
        <DataRefreshControl
          enabled={active && !busy}
          onRefresh={refresh}
          fetching={query.isFetching || contextFetching}
        />
      }
      ListHeaderComponent={
        <View style={styles.header}>
          {confirmed && (
            <Text
              accessibilityLiveRegion="polite"
              style={[tokens.typography.strong, { color: colors.text }]}
            >
              Décision confirmée
            </Text>
          )}
          <ModerationMatchContext match={current.match} />
        </View>
      }
      renderItem={({ item }) => (
        <ContributionHistory
          key={item.id}
          matchId={matchId}
          contribution={item}
          historical={state === "historical"}
          busy={busy}
          pendingAction={
            pendingDecision?.versionId === item.id
              ? pendingDecision.action
              : undefined
          }
          onAction={(version, action) =>
            onAction(
              version,
              action,
              current.revision,
              current.activeContribution?.url,
            )
          }
        />
      )}
      ListEmptyComponent={
        <View style={styles.empty}>
          <Text
            style={[tokens.typography.body, { color: colors.secondaryText }]}
          >
            Aucune version dans cette sélection
          </Text>
        </View>
      }
      ListFooterComponent={
        <>
          <ListContinuation
            loading={query.isFetchingNextPage}
            failed={query.isFetchNextPageError}
            disabled={!active || query.isFetching || busy}
            onRetry={() => void more()}
          />
          <BottomContentSpacer />
        </>
      }
    />
  );
}

const styles = StyleSheet.create({
  feedback: { padding: 0 },
  hidden: { display: "none" },
  content: { gap: tokens.layout.list.gap },
  empty: { alignItems: "center" },
  centered: { justifyContent: "center" },
  header: {
    gap: tokens.layout.list.gap,
    paddingBottom: tokens.layout.list.gap,
  },
});
