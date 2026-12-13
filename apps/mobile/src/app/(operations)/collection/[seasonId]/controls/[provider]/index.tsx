import { useLocalSearchParams } from "expo-router";
import {
  collectionProviderFromRoute,
  sourceFiltersFromRoute,
} from "@/features/collection/model/collection-route-params";
import { CollectionProviderScreen } from "@/features/collection/screens/collection-provider-screen";
import { Page } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { PageReadState } from "@/shared/components/page-read-state";
import { ErrorState } from "@/shared/components/state-card";

/** Both provider tabs share the selected canonical season. */
export default function CollectionProviderRoute() {
  const params = useLocalSearchParams<{
    seasonId: string;
    provider: string;
    tab?: string;
    status?: string;
    scope?: string;
  }>();
  const provider = collectionProviderFromRoute(params.provider);
  return provider ? (
    <CollectionProviderScreen
      filters={sourceFiltersFromRoute(params, provider)}
      provider={provider}
      seasonId={params.seasonId}
      tab={params.tab === "sources" ? "sources" : "suivi"}
    />
  ) : (
    <Page header={<PageHeader title="Collectes" />}>
      <PageReadState>
        <ErrorState />
      </PageReadState>
    </Page>
  );
}
