import { FieldSkeleton } from "@/shared/components/form-loading";
import { LoadingGroup } from "@/shared/components/loading-group";
import { Page } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { PageReadState } from "@/shared/components/page-read-state";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import {
  useAnnouncementDraft,
  useAnnouncementOverview,
  useEditableAnnouncement,
} from "../api/administration";
import { AnnouncementForm } from "../forms/announcement-form";

/** Direct entry also needs the Paris day and schedule before enabling publication. */
export function AnnouncementEditorScreen({ id }: Readonly<{ id?: string }>) {
  const overview = useAnnouncementOverview();
  const draft = useAnnouncementDraft(!id);
  const target = useEditableAnnouncement(id);
  const source = id ? target : draft;
  const failed = hasReadError(overview)
    ? overview
    : hasReadError(source)
      ? source
      : undefined;

  function refresh() {
    return Promise.all([source.refetch(), overview.refetch()]);
  }

  if (!overview.data || !source.data) {
    return (
      <Page header={<PageHeader title="Annonce" />}>
        <PageReadState pending={!failed}>
          <ReadFeedback
            query={failed ?? (overview.data ? source : overview)}
            onRetry={failed?.refetch}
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
      draft={id ? undefined : draft.data?.draft}
      publication={target.data}
      failed={failed}
      fetching={overview.isFetching || source.isFetching}
      refresh={refresh}
    />
  );
}
