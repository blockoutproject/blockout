import { FieldSkeleton } from "@/shared/components/form-loading";
import { LoadingGroup } from "@/shared/components/loading-group";
import { Page } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { PageReadState } from "@/shared/components/page-read-state";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import {
  useAnnouncementDraft,
  useAnnouncementOverview,
} from "../api/administration";
import { AnnouncementForm } from "../forms/announcement-form";

/** Direct entry also needs the Paris day and schedule before enabling publication. */
export function AnnouncementEditorScreen() {
  const overview = useAnnouncementOverview();
  const draft = useAnnouncementDraft();
  const failed = hasReadError(overview)
    ? overview
    : hasReadError(draft)
      ? draft
      : undefined;

  function refresh() {
    const required = [draft, overview];
    const reads = failed ? required.filter(hasReadError) : required;
    return Promise.all(reads.map((query) => query.refetch()));
  }

  if (!overview.data || !draft.data) {
    return (
      <Page header={<PageHeader title="Annonce" />}>
        <PageReadState pending={!failed}>
          <ReadFeedback
            query={failed ?? (overview.data ? draft : overview)}
            onRetry={refresh}
            loadingContent={
              <LoadingGroup label="Chargement de l’annonce">
                <FieldSkeleton />
                <FieldSkeleton height={96} />
              </LoadingGroup>
            }
          />
        </PageReadState>
      </Page>
    );
  }

  return (
    <AnnouncementForm
      overview={overview.data}
      draft={draft.data.draft}
      failed={failed}
      fetching={overview.isFetching || draft.isFetching}
      refresh={refresh}
    />
  );
}
