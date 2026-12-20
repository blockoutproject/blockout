import { Stack } from "expo-router";
import { useAdministrationCapabilities } from "@/features/access/api/use-administration-capabilities";
import {
  AccessFeedback,
  isAccessLoading,
} from "@/features/access/components/access-feedback";
import { ListLoading } from "@/shared/components/list-loading";
import { Page } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { PageReadState } from "@/shared/components/page-read-state";
import { useStackScreenOptions } from "@/shared/native/stack-screen-options";

/** Only ordinary admission reaches this stack. A new owner never inherits its draft or preview. */
export default function AnnouncementsLayout() {
  const options = useStackScreenOptions();
  const { permissions, account, sessionStatus } =
    useAdministrationCapabilities();
  if (permissions?.manageAnnouncements !== true) {
    return (
      <Page header={<PageHeader title="Annonces" />}>
        <PageReadState pending={isAccessLoading({ account, sessionStatus })}>
          <AccessFeedback
            account={account}
            sessionStatus={sessionStatus}
            enabled={false}
            loadingContent={<ListLoading label="Chargement des annonces" />}
          />
        </PageReadState>
      </Page>
    );
  }
  return (
    <Stack key={account.data?.accountId} screenOptions={options}>
      <Stack.Screen name="index" options={{ title: "Annonces" }} />
    </Stack>
  );
}
