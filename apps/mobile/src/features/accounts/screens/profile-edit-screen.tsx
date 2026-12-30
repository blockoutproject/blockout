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
  const showInvitation = admitted && signIn.visible;
  const blockingContent = showInvitation ? (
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

  let content;
  if (
    admitted &&
    !showInvitation &&
    session.status === "authenticated" &&
    account.data
  ) {
    content = (
      <ProfileForm
        key={`${session.subject}:${account.data.accountId}`}
        refreshControl={
          <DataRefreshControl
            enabled={!saving && !hasReadError(account)}
            fetching={account.isFetching}
            onRefresh={refresh}
          />
        }
        account={account.data}
        disabled={!account.isSuccess}
        readFeedback={blockingContent}
        onCancel={close}
        onSaved={close}
      />
    );
  } else {
    content = <FormScrollView>{blockingContent}</FormScrollView>;
  }
  return (
    <Page header={<PageHeader title="Modifier mon profil" onBack={close} />}>
      {content}
    </Page>
  );
}
