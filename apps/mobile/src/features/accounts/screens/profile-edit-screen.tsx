import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { FormScrollView } from "@/shared/components/form-scroll-view";
import { Page } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { hasReadError } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { useCloseEditor } from "@/shared/forms/use-close-editor";
import { useCurrentAccount } from "../api/use-current-account";
import { useProfileRefresh } from "../api/use-profile-refresh";
import { ProfileEditorLoading } from "../components/profile-loading";
import { profileReadFeedback } from "../components/profile-read-feedback";
import { SignInInvitationCard } from "../components/sign-in-invitation";
import { ProfileForm } from "../forms/profile-form";
import { useContextualSignIn } from "../hooks/use-contextual-sign-in";
import { useAccountSession } from "../session/account-session-provider";

/** Ordinary admission gates editing independently from identity-only account reads. */
export interface ProfileEditScreenProps {
  admitted: boolean;
}

/** Separate editor retains its original account draft through read failures and ordinary save errors. */
export function ProfileEditScreen({
  admitted,
}: Readonly<ProfileEditScreenProps>) {
  const session = useAccountSession();
  const account = useCurrentAccount();
  const close = useCloseEditor();
  const { saving, refresh } = useProfileRefresh(account);
  const signIn = useContextualSignIn(admitted);
  const member = signIn.connected ? account.data : undefined;
  const blockingContent = signIn.visible ? (
    <ScreenState>
      <SignInInvitationCard
        message="Connectez-vous pour modifier votre profil."
        onSignIn={signIn.start}
        loading={signIn.pending}
      />
    </ScreenState>
  ) : (
    profileReadFeedback({
      admitted,
      session,
      account,
      loadingContent: <ProfileEditorLoading />,
    })
  );

  return (
    <Page header={<PageHeader title="Modifier mon profil" onBack={close} />}>
      {member ? (
        <ProfileForm
          key={`${session.subject}:${member.accountId}`}
          account={member}
          disabled={!account.isSuccess}
          readFeedback={blockingContent}
          onClose={close}
          refreshControl={
            <DataRefreshControl
              enabled={!saving && !hasReadError(account)}
              fetching={account.isFetching}
              onRefresh={refresh}
            />
          }
        />
      ) : (
        <FormScrollView>{blockingContent}</FormScrollView>
      )}
    </Page>
  );
}
