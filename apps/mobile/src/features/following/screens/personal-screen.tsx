import { useState, type ReactNode } from "react";
import { useRouter, useIsFocused } from "expo-router";
import { createLucideIcon } from "lucide-react-native";
import { StyleSheet, useWindowDimensions, View } from "react-native";
import Animated from "react-native-reanimated";
import {
  useAccountSession,
  useCurrentAccount,
  AccountSessionFeedback,
  AccountRecovery,
  useOpenSignInInvitation,
} from "@/features/accounts/current-account";

import { Page, PageContent, PageScrollView } from "@/shared/components/page";
import { useSingleContentReveal } from "@/shared/components/content-reveal";
import { BrandHeader } from "@/shared/components/brand-header";
import { IconButton } from "@/shared/components/icon-button";
import { SupportFlagAction } from "@/features/support";
import { useAnnouncementEntry } from "@/features/announcements/announcement-provider";
import { useTheme } from "@/shared/theme/theme-provider";
import { PagedTabs } from "@/shared/components/paged-tabs";
import { PersonalCalendar } from "../components/personal-calendar";
import {
  FollowedLists,
  FollowedListsPreview,
} from "../components/followed-lists";
import { ScreenState } from "@/shared/components/screen-state";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { CalendarLoading } from "@/features/sporting/calendar";
import { SportingEntityCardLoading } from "@/features/sporting/entity-card";
import { Button } from "@/shared/components/button";
import { tokens } from "@/shared/theme/tokens";
import { safeWebsite } from "@/shared/native/safe-website";
import { useNativeHandoff } from "@/shared/native/use-native-handoff";
import {
  usePersonalSeasonScope,
  type PersonalSeasonScope,
} from "../components/personal-season-provider";
import { PersonalSeasonSelector } from "../components/personal-season-selector";

// The installed icon set has no Instagram glyph; the public factory keeps Lucide's stroke defaults.
const Instagram = createLucideIcon({
  name: "instagram",
  size: 24,
  node: [
    [
      "rect",
      {
        x: "2",
        y: "2",
        width: "20",
        height: "20",
        rx: "5",
        ry: "5",
        key: "frame",
      },
    ],
    ["circle", { cx: "12", cy: "12", r: "4", key: "lens" }],
    ["path", { d: "M17.5 6.5h.01", key: "flash" }],
  ],
});

/**
 * Composes account-owned personal calendars with the shared season and native F03 presentation.
 * F05/F12 retain profile/admission ownership; calendars and follow lists consume one personal season.
 */
export function PersonalScreen() {
  const session = useAccountSession();
  const focused = useIsFocused();
  const announcement = useAnnouncementEntry("home", focused);
  const { motion: guestRevealStyle } = useSingleContentReveal(
    focused && session.status === "guest",
  );
  const openSignInInvitation = useOpenSignInInvitation();
  const scope = usePersonalSeasonScope();
  const authenticated = session.status === "authenticated";
  const pending =
    session.status === "restoring" ||
    session.status === "authenticating" ||
    session.status === "signing-out";
  const FeedbackLayout = pending ? PageContent : ScreenState;
  if (session.status === "guest") {
    return (
      <Page header={<PersonalHeader />}>
        <PageScrollView>
          <ScreenState style={styles.guest}>
            <Animated.View style={guestRevealStyle}>
              <Button
                label="Se connecter"
                onPress={() => openSignInInvitation("follow")}
              />
            </Animated.View>
          </ScreenState>
        </PageScrollView>
      </Page>
    );
  }
  if (authenticated) {
    return (
      <>
        <PersonalSpace
          key={`${session.subject}:${scope?.owner.accountId ?? ""}`}
          scope={scope}
          badge={announcement.badge}
        />
        {announcement.reader}
      </>
    );
  }
  return (
    <Page header={<PersonalHeader />}>
      <PageScrollView>
        <FeedbackLayout>
          <AccountSessionFeedback
            loadingContent={<CalendarLoading label="Chargement de l'accueil" />}
          />
        </FeedbackLayout>
      </PageScrollView>
    </Page>
  );
}

/** Keeps Home branding and its adjacent actions together in ordinary chrome and the pager's collapsible header. */
function PersonalHeader() {
  const { colors, proAccent } = useTheme();
  const configuredInstagram = safeWebsite(
    process.env.EXPO_PUBLIC_INSTAGRAM_URL?.trim(),
  );
  const instagram =
    configuredInstagram &&
    /^https:\/\/(?:www\.)?instagram\.com(?:\/|$)/i.test(configuredInstagram)
      ? "https://www.instagram.com/blockoutproject/"
      : undefined;
  const { open: openInstagram } = useNativeHandoff(instagram);
  return (
    <BrandHeader pro={proAccent}>
      <View style={styles.actions}>
        {instagram && (
          <IconButton label="Instagram" onPress={openInstagram}>
            <Instagram
              accessible={false}
              size={tokens.size.icon.lg}
              color={colors.icon}
            />
          </IconButton>
        )}
        <SupportFlagAction origin={{ screen: "home" }} />
      </View>
    </BrandHeader>
  );
}

/** Keeps the native pager before a business UUID exists; private reads retain their matching personal scope. */
function PersonalSpace({
  scope,
  badge,
}: Readonly<{
  scope: PersonalSeasonScope | null;
  badge: ReactNode;
}>) {
  const profile = useCurrentAccount();
  const season = scope?.season;
  const router = useRouter();
  const [tab, setTab] = useState("upcoming");
  const { width, fontScale } = useWindowDimensions();
  const stacked = !!badge && width < tokens.layout.width.compact * fontScale;
  const focused = useIsFocused();
  const profileFailed = hasReadError(profile);
  const ready =
    scope !== null &&
    scope.usable &&
    !!season?.options.data &&
    !scope.blocked &&
    !profileFailed &&
    !hasReadError(season.options);
  const blockingQuery =
    !scope?.usable || profileFailed ? profile : scope.season.options;
  const FeedbackLayout =
    blockingQuery.isPending && !hasReadError(blockingQuery)
      ? PageContent
      : ScreenState;

  /** Keeps shared tab navigation and the retained season beside their existing readiness guard. */
  function controls(tabBar: ReactNode) {
    return (
      <View style={styles.controls}>
        {stacked && <View>{tabBar}</View>}
        <View style={styles.row}>
          {!stacked && <View style={styles.fill}>{tabBar}</View>}
          {badge}
          <View style={stacked ? styles.fill : styles.season}>
            <PersonalSeasonSelector
              options={scope?.blocked ? undefined : season?.options.data}
              seasonId={season?.seasonId}
              onPress={() => router.push("/season")}
              disabled={!ready}
            />
          </View>
        </View>
      </View>
    );
  }

  return (
    <Page fullBleed>
      <PagedTabs
        selected={tab}
        onSelect={setTab}
        collapsibleHeader={<PersonalHeader />}
        fadeHeaderOnScroll
        renderTabBar={controls}
        tabBarMinHeight={tokens.spacing.sm + tokens.touch.minimum}
        tabs={tabs.map(({ id, label }) => ({
          id,
          label,
          resetKey: season?.seasonId,
          preview: ready ? (
            id === "following" ? (
              <FollowedListsPreview />
            ) : (
              <PageContent>
                <CalendarLoading category={id} />
              </PageContent>
            )
          ) : undefined,
          content:
            !ready || !scope ? (
              <PageScrollView>
                <FeedbackLayout>
                  <AccountRecovery error={profile.error}>
                    <ReadFeedback
                      query={{
                        ...blockingQuery,
                        isEnabled:
                          (!scope || scope.admitted) && blockingQuery.isEnabled,
                      }}
                      loadingContent={
                        id === "following" ? (
                          <SportingEntityCardLoading label="Chargement des suivis" />
                        ) : (
                          <CalendarLoading
                            category={id}
                            label={
                              scope ? undefined : "Chargement de l'accueil"
                            }
                          />
                        )
                      }
                    />
                  </AccountRecovery>
                </FeedbackLayout>
              </PageScrollView>
            ) : id === "upcoming" || id === "completed" ? (
              <PersonalCalendar
                owner={scope.owner}
                request={scope.request}
                seasonId={season?.seasonId}
                category={id}
                active={focused && tab === id}
                bypass={scope.bypass}
              />
            ) : (
              <FollowedLists
                owner={scope.owner}
                request={scope.request}
                seasonId={season?.seasonId}
                active={focused && tab === id}
                bypass={scope.bypass}
              />
            ),
        }))}
      />
    </Page>
  );
}

const tabs = [
  { id: "upcoming", label: "À venir" },
  { id: "completed", label: "Terminés" },
  { id: "following", label: "Suivis" },
] as const;
const styles = StyleSheet.create({
  guest: { justifyContent: "center" },
  actions: { flexDirection: "row", alignItems: "center" },
  controls: { paddingTop: tokens.spacing.sm, gap: tokens.spacing.sm },
  row: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
    paddingRight: tokens.spacing.screen,
  },
  fill: { flex: 1, minWidth: 0 },
  season: { maxWidth: "50%" },
});
