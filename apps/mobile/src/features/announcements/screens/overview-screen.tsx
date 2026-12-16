import { useIsFocused, useNavigation, useRouter } from "expo-router";
import { History, Plus, SquarePen } from "lucide-react-native";
import { useState } from "react";
import { StyleSheet, Text, View } from "react-native";
import { SafeAreaView } from "react-native-safe-area-context";
import type { AnnouncementImageResponse } from "../../../../.generated/schemas/index.zod";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { ActionGroup } from "@/shared/components/action-group";
import { Button } from "@/shared/components/button";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { EntryGroup } from "@/shared/components/entry-group";
import { IconButton } from "@/shared/components/icon-button";
import { ListLoading } from "@/shared/components/list-loading";
import { ListSeparator } from "@/shared/components/list-separator";
import { Page, PageContent, pageContentStyle } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { PageList } from "@/shared/components/page-list";
import { PageReadState } from "@/shared/components/page-read-state";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ReloadButton } from "@/shared/components/reload-button";
import { EmptyState } from "@/shared/components/state-card";
import { TextAction } from "@/shared/components/text-action";
import { useActionConfirmation } from "@/shared/forms/use-action-confirmation";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import {
  useAnnouncementOverview,
  useEditableAnnouncement,
  useRemoveAnnouncement,
} from "../api/administration";
import { announcementFailure } from "../api/announcement-failure";
import { announcementLabel, publicationPeriod } from "../calendar";
import { AnnouncementCard } from "../components/announcement-card";
import { AnnouncementResults } from "../components/announcement-results";
import { AnnouncementSummary } from "../components/announcement-summary";

export function AnnouncementOverviewScreen() {
  const { colors } = useTheme();
  const router = useRouter();
  const query = useAnnouncementOverview();
  const focused = useIsFocused();
  const navigation = useNavigation();
  const [previewId, setPreviewId] = useState<string>();
  const scheduledId =
    previewId && query.data?.scheduled.some((item) => item.id === previewId)
      ? previewId
      : undefined;
  const upcoming = useEditableAnnouncement(scheduledId);
  const remove = useRemoveAnnouncement();
  const confirm = useActionConfirmation();
  const feedback = useActionFeedback();
  const header = (
    <PageHeader
      title="Annonces"
      action={
        <IconButton
          surface="header"
          label="Historique"
          onPress={() => router.push("/administration/announcements/history")}
        >
          <History
            accessible={false}
            color={colors.icon}
            size={tokens.size.icon.lg}
          />
        </IconButton>
      }
    />
  );
  if (
    previewId &&
    (!focused ||
      hasReadError(query) ||
      (!scheduledId && query.data?.active?.id !== previewId))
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
            loadingContent={
              <EntryGroup raised>
                <ListLoading label="Chargement des annonces" />
              </EntryGroup>
            }
          />
        </PageReadState>
      </Page>
    );
  }
  const { active, hasDraft, scheduled } = query.data;
  const sponsor = active?.message.sponsorName?.trim();
  const previewFailed = hasReadError(upcoming);
  const preview =
    active && active.id === previewId
      ? active
      : scheduledId && !previewFailed
        ? upcoming.data
        : undefined;

  function row(
    id: string,
    label: string,
    period: string,
    cover?: AnnouncementImageResponse,
  ) {
    const failed = scheduledId === id && previewFailed;
    const live = active?.id === id;
    const target = live ? label : `${label}, ${period}`;
    const removeLabel = live
      ? "Retirer maintenant"
      : "Annuler la programmation";
    const pending = remove.isPending && remove.variables.id === id;

    async function removePublication() {
      setPreviewId(undefined);
      const confirmed = await confirm({
        title: live ? "Retirer l’annonce ?" : "Annuler la programmation ?",
        message: `« ${label} » ${
          live
            ? "ne sera plus proposée. Ses résultats resteront dans l’historique."
            : "ne sera pas publiée. Ses dates seront libérées."
        }\n\n${period}`,
        confirmLabel: removeLabel,
        cancelLabel: live ? "Annuler" : "Conserver",
        destructive: true,
      });
      if (!confirmed) {
        return;
      }
      feedback.clear();
      remove.mutate(
        { id, stage: live ? "active" : "scheduled" },
        {
          onSettled: (_, error) => {
            if (!navigation.isFocused()) {
              return;
            }
            if (error) {
              feedback.error(announcementFailure(error));
            } else {
              feedback.success(
                live ? "Annonce retirée." : "Programmation annulée.",
              );
            }
          },
        },
      );
    }

    return (
      <EntryGroup raised>
        <AnnouncementSummary
          label={label}
          details={
            live
              ? [
                  ...(sponsor ? [`Sponsorisé par ${sponsor}`] : []),
                  "Tout le monde, invités compris",
                  period,
                ]
              : [period]
          }
          cover={cover}
          disabled={remove.isPending || failed}
          loading={scheduledId === id && !failed && upcoming.isLoading}
          onPress={() => setPreviewId(id)}
        />
        {failed && (
          <ReadFeedback
            query={upcoming}
            onRetry={upcoming.refetch}
            loadingContent={null}
          />
        )}
        {live && <AnnouncementResults totals={active.totals} />}
        <ActionGroup adaptive>
          <TextAction
            label="Modifier"
            accessibilityLabel={`Modifier - ${target}`}
            disabled={remove.isPending}
            onPress={() =>
              router.push({
                pathname: "/administration/announcements/editor",
                params: { id },
              })
            }
          />
          <TextAction
            tone="destructive"
            label={removeLabel}
            accessibilityLabel={`${removeLabel} - ${target}`}
            disabled={remove.isPending}
            loading={pending}
            onPress={() => void removePublication()}
          />
        </ActionGroup>
      </EntryGroup>
    );
  }

  const title = [tokens.typography.headingSm, { color: colors.text }];

  return (
    <Page header={header} edges={["top", "right", "left"]}>
      <PageList
        data={scheduled}
        keyExtractor={(item) => item.id}
        contentContainerStyle={pageContentStyle}
        refreshControl={
          active || scheduled.length > 0 ? (
            <DataRefreshControl
              fetching={query.isFetching}
              onRefresh={() => query.refetch()}
            />
          ) : undefined
        }
        ListHeaderComponent={
          <View style={styles.header}>
            {active ? (
              <View style={styles.section}>
                <Text accessibilityRole="header" style={title}>
                  En ligne
                </Text>
                {row(
                  active.id,
                  announcementLabel(active.message),
                  publicationPeriod(active),
                  active.message.images[0],
                )}
              </View>
            ) : (
              <EmptyState
                title="Aucune annonce en ligne"
                description={
                  scheduled.length === 0
                    ? "Aucune annonce n’est programmée pour le moment."
                    : undefined
                }
              >
                {scheduled.length === 0 && <ReloadButton query={query} />}
              </EmptyState>
            )}
            {scheduled.length > 0 ? (
              <Text accessibilityRole="header" style={[title, styles.upcoming]}>
                À venir
              </Text>
            ) : (
              active && <EmptyState title="Aucune annonce programmée" />
            )}
          </View>
        }
        ItemSeparatorComponent={ListSeparator}
        renderItem={({ item }) =>
          row(item.id, item.label, publicationPeriod(item), item.cover)
        }
      />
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
      {preview && (
        <AnnouncementCard
          key={preview.id}
          message={preview.message}
          onClose={() => setPreviewId(undefined)}
        />
      )}
    </Page>
  );
}

const styles = StyleSheet.create({
  section: { gap: tokens.spacing.sm },
  header: { gap: tokens.spacing.lg },
  upcoming: { marginBottom: tokens.spacing.sm },
});
