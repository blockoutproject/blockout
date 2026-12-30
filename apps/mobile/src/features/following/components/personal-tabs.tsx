import { FixedNavigation } from "@/shared/components/native-stack-page";
import { useIsFocused, useRouter } from "expo-router";
import { Activity, useState, type ReactNode } from "react";
import { StyleSheet, View } from "react-native";
import {
  useAccountSession,
  useCurrentAccount,
  AccountSessionFeedback,
  AccountRecovery,
} from "@/features/accounts/current-account";
import { CalendarLoading } from "@/features/sporting/calendar";
import { SportingRowsLoading } from "@/features/sporting/sporting-row";
import { Page, PageContent, PageScrollView } from "@/shared/components/page";
import { PagedTabs } from "@/shared/components/paged-tabs";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { tokens } from "@/shared/theme/tokens";
import type { FollowingTarget } from "../api/following-keys";
import { FollowedList } from "./followed-lists";
import {
  PersonalCalendar,
  type PersonalCalendarProps,
} from "./personal-calendar";
import { usePersonalSeasonScope } from "./personal-season-provider";
import { PersonalSeasonSelector } from "./personal-season-selector";

type PersonalTab = PersonalCalendarProps["category"] | FollowingTarget["type"];

interface PersonalTabsProps {
  tabs: readonly { id: PersonalTab; label: string }[];
  action?: ReactNode;
}

/** Both destinations retain the same account and season checks, with independent native pagers. */
export function PersonalTabs(props: Readonly<PersonalTabsProps>) {
  const { accountId, status, subject } = useAccountSession();
  const [pager, setPager] = useState({ accountId, key: 0 });
  // Resolving the first account keeps the current tab and any gesture in progress.
  if (accountId !== pager.accountId) {
    setPager({ accountId, key: pager.accountId ? pager.key + 1 : pager.key });
  }
  if (status === "guest") {
    return null;
  }
  const departing = status === "signing-out";
  if (status === "authenticated" || departing) {
    // The browser can dismiss logout. Hide the same pager and suspend its reads until the outcome.
    return (
      <Activity mode={departing ? "hidden" : "visible"}>
        <PersonalSpace
          key={`${subject}:${pager.key}`}
          {...props}
          departing={departing}
        />
      </Activity>
    );
  }
  const pending = status === "restoring" || status === "authenticating";
  const FeedbackLayout = pending ? PageContent : ScreenState;
  return (
    <Page>
      <PageScrollView>
        <FeedbackLayout>
          <AccountSessionFeedback
            loadingContent={loadingFor(props.tabs[0].id, true)}
          />
        </FeedbackLayout>
      </PageScrollView>
    </Page>
  );
}

/** Keep both pages available before the business account and its season options resolve. */
function PersonalSpace({
  tabs,
  action,
  departing,
}: Readonly<PersonalTabsProps & { departing: boolean }>) {
  const profile = useCurrentAccount();
  const scope = usePersonalSeasonScope();
  const season = scope?.season;
  const router = useRouter();
  const [tab, setTab] = useState<string>(tabs[0].id);
  const focused = useIsFocused();
  const retained = scope?.usable || (departing && scope?.admitted);
  const blockingQuery =
    !retained || hasReadError(profile) ? profile : scope.season.options;
  const failed = hasReadError(blockingQuery);
  const ready =
    retained && !!scope.season.options.data && !scope.blocked && !failed;
  const FeedbackLayout =
    blockingQuery.isPending && !failed ? PageContent : ScreenState;

  function controls(tabBar: ReactNode) {
    return (
      <View style={styles.controls}>
        <View style={styles.tabs}>{tabBar}</View>
        <View style={styles.actions}>
          <PersonalSeasonSelector
            options={scope?.blocked ? undefined : season?.options.data}
            seasonId={season?.seasonId}
            onPress={() => router.push("/season")}
            disabled={!ready}
          />
          {action}
        </View>
      </View>
    );
  }

  function content(id: PersonalTab) {
    if (!ready) {
      return (
        <PageScrollView>
          <FeedbackLayout>
            <AccountRecovery error={profile.error}>
              <ReadFeedback
                query={{
                  ...blockingQuery,
                  isEnabled:
                    (!scope || scope.admitted) && blockingQuery.isEnabled,
                }}
                loadingContent={loadingFor(id, !scope)}
              />
            </AccountRecovery>
          </FeedbackLayout>
        </PageScrollView>
      );
    }
    const props = {
      owner: scope.owner,
      request: scope.request,
      seasonId: scope.season.seasonId,
      active: !departing && focused && tab === id,
      bypass: scope.bypass,
    };
    return id === "team" || id === "pool" ? (
      <FollowedList {...props} type={id} />
    ) : (
      <PersonalCalendar {...props} category={id} />
    );
  }

  return (
    <FixedNavigation>
      <Page fullBleed>
        <PagedTabs
          selected={tab}
          onSelect={setTab}
          renderTabBar={controls}
          tabBarMinHeight={tokens.touch.minimum + 2 * tokens.spacing.sm}
          tabs={tabs.map(({ id, label }) => ({
            id,
            label,
            resetKey: season?.seasonId,
            preview: ready ? (
              <PageContent>{loadingFor(id)}</PageContent>
            ) : undefined,
            content: content(id),
          }))}
        />
      </Page>
    </FixedNavigation>
  );
}

function loadingFor(id: PersonalTab, awaitingAccount = false) {
  return id === "team" || id === "pool" ? (
    <SportingRowsLoading label="Chargement des suivis" />
  ) : (
    <CalendarLoading
      label={awaitingAccount ? "Chargement de l'accueil" : undefined}
    />
  );
}

const styles = StyleSheet.create({
  controls: {
    paddingVertical: tokens.spacing.sm,
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "space-between",
    paddingRight: tokens.spacing.screen,
  },
  tabs: {
    flex: 1,
    maxWidth: 2 * (tokens.layout.width.personalControl + tokens.spacing.screen),
  },
  actions: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
  },
});
