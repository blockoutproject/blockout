import { useRouter } from "expo-router";
import { Power } from "lucide-react-native";
import { Text, View } from "react-native";
import { CollectionProviderEnum } from "../../../../.generated/schemas/index.zod";
import {
  AccessFeedback,
  isAccessLoading,
} from "@/features/access/components/access-feedback";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { IconButton } from "@/shared/components/icon-button";
import { Page, PageScrollView, PageContent } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { PageReadState } from "@/shared/components/page-read-state";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { StatusBadge } from "@/shared/components/status-badge";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { useCollectionSeason } from "../api/use-collection-season";
import { CollectionDestinationLink } from "../components/collection-destination-link";
import { collectionLayout } from "../components/collection-layout";
import { CollectionLoading } from "../components/collection-loading";
import { seasonStatus } from "../components/collection-season-summary";
import { collectionProviderHref } from "../model/collection-hrefs";
import { collectionOperatorSources } from "../model/collection-operator-source";
import {
  seasonActionsLabel,
  seasonCommandsByState,
} from "../model/season-command";

/** Opens provider journeys and the selected season's available lifecycle commands. */
export function CollectionSeasonScreen({
  seasonId,
}: Readonly<{ seasonId: string }>) {
  const { authority, season } = useCollectionSeason(seasonId);
  const router = useRouter();
  const { colors } = useTheme();
  const failed = hasReadError(season);
  const pending = !authority.enabled
    ? isAccessLoading(authority)
    : !failed && season.isLoading;
  const current = authority.enabled && !failed ? season.data : undefined;
  const hasActions = current && seasonCommandsByState[current.state].length > 0;

  return (
    <Page
      header={
        <PageHeader
          title={current?.label ?? "Saison"}
          action={
            hasActions && (
              <IconButton
                surface="header"
                label={seasonActionsLabel}
                onPress={() =>
                  router.push({
                    pathname: "/collection/[seasonId]/actions",
                    params: { seasonId },
                  })
                }
              >
                <Power
                  accessible={false}
                  color={colors.icon}
                  size={tokens.size.icon.lg}
                />
              </IconButton>
            )
          }
        />
      }
    >
      {current ? (
        <PageScrollView
          refreshControl={
            authority.sessionStatus === "authenticated" ? (
              <DataRefreshControl
                fetching={season.isFetching}
                onRefresh={() => season.refetch({ cancelRefetch: false })}
              />
            ) : undefined
          }
        >
          <PageContent>
            <View style={collectionLayout.heading}>
              <Text
                accessibilityRole="header"
                style={[tokens.typography.headingSm, { color: colors.text }]}
              >
                Collectes de la saison
              </Text>
              <StatusBadge
                {...seasonStatus(current)}
                style={collectionLayout.badge}
              />
            </View>
            {CollectionProviderEnum.options.map((provider) => {
              const { label, detail, icon } =
                collectionOperatorSources[provider];
              return (
                <CollectionDestinationLink
                  key={provider}
                  label={label}
                  detail={detail}
                  icon={icon}
                  onPress={() =>
                    router.push(collectionProviderHref(seasonId, provider))
                  }
                />
              );
            })}
          </PageContent>
        </PageScrollView>
      ) : (
        <PageReadState pending={pending}>
          {authority.enabled ? (
            <ReadFeedback
              query={season}
              loadingContent={<CollectionLoading season />}
            />
          ) : (
            <AccessFeedback
              {...authority}
              loadingContent={<CollectionLoading season />}
            />
          )}
        </PageReadState>
      )}
    </Page>
  );
}
