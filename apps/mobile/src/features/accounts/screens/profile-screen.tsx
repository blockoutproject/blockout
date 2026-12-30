import { FixedNavigation } from "@/shared/components/native-stack-page";
import { homeHref } from "@/shared/native/home-href";
import { Page, PageContent, PageScrollView } from "@/shared/components/page";
import { useAnnouncementEntry } from "@/features/announcements/announcement-provider";
import { useSupportAccess } from "@/features/support";
import { EntryRow } from "@/shared/components/entry-row";
import { useIsFocused, useRouter } from "expo-router";
import { Flag, SquarePen } from "lucide-react-native";
import { IconButton } from "@/shared/components/icon-button";
import type { ReactNode } from "react";
import { useProfilePhoto } from "../api/use-profile-editing";
import { EntrySection } from "@/shared/components/entry-group";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { ActionGroup } from "@/shared/components/action-group";
import { Button } from "@/shared/components/button";
import { AdministrationEntry } from "@/features/access/entry";
import { useCurrentAccount } from "../api/use-current-account";
import { useProfileRefresh } from "../api/use-profile-refresh";
import { ProfileLegalLinks } from "../components/public-account-links";
import { ProfileFooter } from "../components/profile-footer";
import { ProfileLoading } from "../components/profile-loading";
import { profileReadFeedback } from "../components/profile-read-feedback";
import { ProfileIdentity } from "../components/profile-identity";
import { useContextualSignIn } from "../hooks/use-contextual-sign-in";
import { ProfileSignIn } from "../components/profile-sign-in";
import { useAccountSession } from "../session/account-session-provider";
import { PageHeader } from "@/shared/components/page-header";

import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

/** Ordinary account overview; route-owned account controls and membership retain their independent authorities. */
export interface ProfileScreenProps {
  admitted: boolean;
  proEntry: ReactNode;
  proStatus?: ReactNode;
  advertisingChoices?: ReactNode;
}

/** Admits the authorized account overview independently of its optional photo; account/session failures own whole-page recovery. */
export function ProfileScreen({
  admitted,
  proEntry,
  proStatus,
  advertisingChoices,
}: Readonly<ProfileScreenProps>) {
  const { colors } = useTheme();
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
  const support = useSupportAccess();
  const help = (
    <EntrySection title="Aide">
      <EntryRow
        icon={Flag}
        label="Signaler un problème"
        disclosure
        onPress={() => support.open({ screen: "profile" })}
      />
    </EntrySection>
  );
  const blockingContent = showInvitation
    ? null
    : profileReadFeedback({
        admitted,
        session,
        account,
        loadingContent: <ProfileLoading help={help} />,
        afterFailure: (
          <PageContent style={{ gap: tokens.layout.section.gap }}>
            {help}
            {advertisingChoices}
          </PageContent>
        ),
      });
  const member = connected && admitted ? account.data : undefined;
  const photo = useProfilePhoto(
    member?.accountId ?? "",
    !!member?.hasPhoto && account.isSuccess,
  );
  const accountSection = (proEntry || advertisingChoices) && (
    <EntrySection title="Mon compte">
      {proEntry}
      {advertisingChoices}
    </EntrySection>
  );
  return (
    <FixedNavigation>
      <Page
        header={
          <ProfileHeader
            onEdit={member ? () => router.push("/profile/edit") : undefined}
          />
        }
      >
        <PageScrollView
          key={`${session.subject}:${member?.accountId ?? "guest"}`}
          style={{ backgroundColor: colors.page }}
          contentContainerStyle={{ paddingTop: tokens.spacing.xs }}
          refreshControl={
            connected && !blockingContent ? (
              <DataRefreshControl
                enabled={!saving}
                fetching={account.isFetching}
                onRefresh={refresh}
              />
            ) : undefined
          }
        >
          {blockingContent || (
            <PageContent style={{ gap: tokens.layout.section.gap }}>
              {member ? (
                <ProfileIdentity
                  account={member}
                  photo={photo}
                  proStatus={proStatus}
                />
              ) : (
                <ProfileSignIn
                  onSignIn={signIn.start}
                  loading={signIn.pending}
                />
              )}
              {connected && accountSection}
              {help}
              <AdministrationEntry />
              <EntrySection title="Informations légales">
                <ProfileLegalLinks />
              </EntrySection>
              {!connected && accountSection}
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
              <ProfileFooter />
            </PageContent>
          )}
        </PageScrollView>
      </Page>
    </FixedNavigation>
  );
}

/** Shared profile chrome keeps authorized account editing beside the active announcement, independently of optional media readiness. */
function ProfileHeader({
  onEdit,
}: Readonly<{
  onEdit?: () => void;
}>) {
  const { colors } = useTheme();
  const announcement = useAnnouncementEntry(useIsFocused());
  return (
    <PageHeader
      title="Mon profil"
      back={false}
      action={
        <>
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
        </>
      }
    />
  );
}
