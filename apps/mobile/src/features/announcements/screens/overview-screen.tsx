import { useRouter } from "expo-router";
import { Plus, SquarePen } from "lucide-react-native";
import { useState } from "react";
import { StyleSheet, Text, View } from "react-native";
import { SafeAreaView } from "react-native-safe-area-context";
import { Button } from "@/shared/components/button";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { EntryGroup } from "@/shared/components/entry-group";
import { EntryRow } from "@/shared/components/entry-row";
import { ListLoading } from "@/shared/components/list-loading";
import { Page, PageContent, PageScrollView } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { PageReadState } from "@/shared/components/page-read-state";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { EmptyState } from "@/shared/components/state-card";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { useAnnouncementOverview } from "../api/administration";
import { announcementLabel, publicationPeriod } from "../calendar";
import {
  AnnouncementCard,
  AnnouncementMedia,
} from "../components/announcement-card";

export function AnnouncementOverviewScreen() {
  const { colors } = useTheme();
  const router = useRouter();
  const query = useAnnouncementOverview();
  const [previewId, setPreviewId] = useState<string>();
  const header = <PageHeader title="Annonces" />;
  if (
    previewId &&
    (hasReadError(query) || query.data?.active?.id !== previewId)
  ) {
    setPreviewId(undefined);
  }
  if (!query.data || hasReadError(query)) {
    return (
      <Page header={header}>
        <PageReadState pending={!hasReadError(query)}>
          <ReadFeedback
            query={query}
            onRetry={query.refetch}
            loadingContent={<ListLoading label="Chargement des annonces" />}
          />
        </PageReadState>
      </Page>
    );
  }
  const { active, hasDraft, scheduled } = query.data;
  const title = [tokens.typography.headingSm, { color: colors.text }];
  const detail = [tokens.typography.metadata, { color: colors.secondaryText }];
  const label = active && announcementLabel(active.message);
  const cover = active?.message.images[0];
  const sponsor = active?.message.sponsorName;
  return (
    <Page header={header} edges={["top", "right", "left"]}>
      <PageScrollView
        refreshControl={
          active || scheduled.length > 0 ? (
            <DataRefreshControl
              fetching={query.isFetching}
              onRefresh={() => query.refetch()}
            />
          ) : undefined
        }
      >
        <PageContent>
          {active && label ? (
            <View style={styles.section}>
              <Text accessibilityRole="header" style={title}>
                En ligne
              </Text>
              <EntryGroup>
                <EntryRow
                  label={label}
                  accessibilityLabel={[
                    label,
                    sponsor,
                    "Tout le monde",
                    publicationPeriod(active),
                  ]
                    .filter(Boolean)
                    .join(", ")}
                  trailing={
                    cover && (
                      <AnnouncementMedia image={cover} style={styles.cover} />
                    )
                  }
                  labelContent={
                    <>
                      {label}
                      {!!sponsor && (
                        <Text style={detail}>
                          {"\n"}Sponsorisé par {sponsor}
                        </Text>
                      )}
                      <Text style={detail}>
                        {"\n"}Tout le monde, invités compris{"\n"}
                        {publicationPeriod(active)}
                      </Text>
                    </>
                  }
                  disclosure
                  onPress={() => setPreviewId(active.id)}
                />
              </EntryGroup>
            </View>
          ) : (
            <EmptyState
              title="Aucune annonce en ligne"
              description={
                scheduled.length === 0
                  ? "Aucune annonce n’est programmée pour le moment."
                  : undefined
              }
            />
          )}
          {scheduled.length > 0 ? (
            <View style={styles.section}>
              <Text accessibilityRole="header" style={title}>
                À venir
              </Text>
              <EntryGroup>
                {scheduled.map((item) => (
                  <View key={item.id} style={styles.row}>
                    <Text
                      style={[tokens.typography.strong, { color: colors.text }]}
                    >
                      {item.label}
                    </Text>
                    <Text style={detail}>{publicationPeriod(item)}</Text>
                  </View>
                ))}
              </EntryGroup>
            </View>
          ) : (
            active && <EmptyState title="Aucune annonce programmée" />
          )}
        </PageContent>
      </PageScrollView>
      <SafeAreaView edges={["bottom"]}>
        <PageContent>
          <Button
            fullWidth
            label={hasDraft ? "Reprendre le brouillon" : "Créer une annonce"}
            leadingIcon={hasDraft ? SquarePen : Plus}
            onPress={() => router.push("/administration/announcements/editor")}
          />
        </PageContent>
      </SafeAreaView>
      {active && active.id === previewId && (
        <AnnouncementCard
          message={active.message}
          period={publicationPeriod(active)}
          onClose={() => setPreviewId(undefined)}
        />
      )}
    </Page>
  );
}

const styles = StyleSheet.create({
  section: { gap: tokens.spacing.sm },
  cover: {
    width: tokens.size.control.default,
    height: tokens.size.control.default,
  },
  row: { padding: tokens.spacing.md, gap: tokens.spacing.xs },
});
