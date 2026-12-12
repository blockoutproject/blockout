import { ErrorState } from "@/shared/components/state-card";
import { Page, PageScrollView } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { ScreenState } from "@/shared/components/screen-state";
import { useOperationalAdmission } from "@/features/access/queries/use-access-admission";
import { AnnouncementSettingsScreen } from "@/features/announcements/screens/announcement-settings-screen";

/** Requires the current operational admission before mounting the authorized settings editor. */
export default function AnnouncementsRoute() {
  return useOperationalAdmission() ? (
    <AnnouncementSettingsScreen />
  ) : (
    <Page header={<PageHeader title="Annonces" />}>
      <PageScrollView>
        <ScreenState>
          <ErrorState />
        </ScreenState>
      </PageScrollView>
    </Page>
  );
}
