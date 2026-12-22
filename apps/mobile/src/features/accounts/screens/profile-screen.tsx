import { homeHref } from "@/shared/native/home-href";
import {
  Page,
  PageContent,
  PageScrollView,
  type PageScrollViewProps,
} from "@/shared/components/page";
import { useIsFocused, useRouter } from "expo-router";
import { SquarePen } from "lucide-react-native";
import { IconButton } from "@/shared/components/icon-button";
import type { ReactNode } from "react";
import type { AccountResponse } from "../../../../.generated/schemas/index.zod";
import { useProfilePhoto } from "../api/use-profile-editing";
import { StyleSheet, Text, View } from "react-native";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { ActionGroup } from "@/shared/components/action-group";
import { Button } from "@/shared/components/button";
import { AdministrationEntry } from "@/features/access/entry";
import { useAnnouncementEntry } from "@/features/announcements/announcement-provider";
import { useCurrentAccount } from "../api/use-current-account";
import { useProfileRefresh } from "../api/use-profile-refresh";
import { ProfileLegalLinks } from "../components/public-account-links";
import { AppVersionLabel } from "../components/app-version-label";
import { ProfileLoading } from "../components/profile-loading";
import { profileReadFeedback } from "../components/profile-read-feedback";
import { ProfileIdentity } from "../components/profile-identity";
import { useContextualSignIn } from "../hooks/use-contextual-sign-in";
import { ProfileSignIn } from "../components/profile-sign-in";
import { ProfileSupportAction } from "../components/profile-support-action";
import { useAccountSession } from "../session/account-session-provider";
import { PageHeader } from "@/shared/components/page-header";

import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

/** Ordinary account overview; route-owned account controls and membership retain their independent authorities. */
export interface ProfileScreenProps {
  admitted: boolean;
  proEntry: ReactNode;
}

/** Only the account body depends on the profile read. */
export function ProfileScreen({
  admitted,
  proEntry,
}: Readonly<ProfileScreenProps>) {
  const session = useAccountSession();
  const account = useCurrentAccount();
  const router = useRouter();
  const feedback = useActionFeedback();

  /** Uses SDK browser logout; cancellation preserves the signed-in account and safe retry feedback. */
  async function signOut() {
    feedback.clear();
    try {
      await session.signOut();
      router.replace(homeHref);
    } catch {
      feedback.error();
    }
  }

  const { saving, refresh } = useProfileRefresh(account);
  const signIn = useContextualSignIn(admitted);
  const showInvitation = admitted && signIn.visible;
  const connected = session.status === "authenticated" && !showInvitation;
  const focused = useIsFocused();
  const announcement = useAnnouncementEntry(admitted && focused);
  const support = (
    <ProfileSection title="Aide">
      <ProfileSupportAction />
    </ProfileSection>
  );
  const blockingContent = showInvitation
    ? null
    : profileReadFeedback({
        admitted,
        session,
        account,
        loadingContent: <ProfileLoading>{support}</ProfileLoading>,
        errorFooter: support,
      });
  const header = (
    <ProfileHeader
      announcement={admitted && announcement}
      onEdit={
        admitted && connected && account.data
          ? () => router.push("/profile/edit")
          : undefined
      }
    />
  );
  if (blockingContent) {
    return (
      <Page header={header}>
        <PageScrollView>{blockingContent}</PageScrollView>
      </Page>
    );
  }
  return (
    <ProfileContent
      key={`${session.subject}:${account.data?.accountId ?? "guest"}`}
      refreshControl={
        connected ? (
          <DataRefreshControl
            enabled={!saving}
            fetching={account.isFetching}
            onRefresh={refresh}
          />
        ) : undefined
      }
      account={connected ? (account.data ?? undefined) : undefined}
      disabled={!account.isSuccess}
      header={header}
      onSignIn={signIn.start}
      signingIn={signIn.pending}
    >
      {support}
      <AdministrationEntry />
      <ProfileSection title="Informations légales">
        <ProfileLegalLinks />
      </ProfileSection>
      <ProfileSection title="Mon compte">{proEntry}</ProfileSection>
      {connected && (
        <ActionGroup>
          <Button
            label="Se déconnecter"
            variant="secondary"
            fullWidth
            onPress={() => void signOut()}
            loading={session.operation === "signing-out"}
          />
          <Button
            label="Supprimer mon compte"
            variant="destructive"
            fullWidth
            disabled={!account.isSuccess}
            onPress={() => router.push("/profile/erase")}
          />
        </ActionGroup>
      )}
      <AppVersionLabel />
    </ProfileContent>
  );
}

function ProfileSection({
  title,
  children,
}: Readonly<{ title: string; children: ReactNode }>) {
  const { colors } = useTheme();
  return (
    <View style={styles.group}>
      <Text
        accessibilityRole="header"
        style={[tokens.typography.label, { color: colors.secondaryText }]}
      >
        {title}
      </Text>
      {children}
    </View>
  );
}

/** Keeps known account content and native refresh usable while its independent photo read loads or fails. */
function ProfileContent({
  refreshControl,
  account,
  disabled,
  header,
  onSignIn,
  signingIn,
  children,
}: Readonly<{
  refreshControl: PageScrollViewProps["refreshControl"];
  account?: AccountResponse;
  disabled: boolean;
  header: ReactNode;
  onSignIn: () => void;
  signingIn: boolean;
  children: ReactNode;
}>) {
  const photo = useProfilePhoto(
    account?.accountId ?? "",
    !!account?.hasPhoto && !disabled,
  );
  return (
    <Page header={header}>
      <PageScrollView refreshControl={refreshControl}>
        <PageContent>
          {account ? (
            <ProfileIdentity account={account} photo={photo} />
          ) : (
            <ProfileSignIn onSignIn={onSignIn} loading={signingIn} />
          )}
          {children}
        </PageContent>
      </PageScrollView>
    </Page>
  );
}

/** Editing depends on the account, independently of optional media readiness. */
function ProfileHeader({
  onEdit,
  announcement,
}: Readonly<{
  onEdit?: () => void;
  announcement: ReactNode;
}>) {
  const { colors } = useTheme();
  return (
    <PageHeader
      title="Mon profil"
      back={false}
      action={
        <View style={styles.actions}>
          {onEdit && (
            <IconButton
              surface="header"
              label="Modifier mon profil"
              onPress={onEdit}
            >
              <SquarePen
                accessible={false}
                size={tokens.size.icon.lg}
                color={colors.icon}
              />
            </IconButton>
          )}
          {announcement}
        </View>
      }
    />
  );
}

const styles = StyleSheet.create({
  group: { alignSelf: "stretch", gap: tokens.spacing.md },
  actions: { flexDirection: "row", gap: tokens.layout.actions.gap },
});
