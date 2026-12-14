import { useIsFocused, useNavigation, useRouter } from "expo-router";
import { History, Plus, SquarePen } from "lucide-react-native";
import { useState } from "react";
import { StyleSheet, Text, View } from "react-native";
import { SafeAreaView } from "react-native-safe-area-context";
import type {
  AnnouncementImageResponse,
  EditableAnnouncementResponse,
} from "../../../../.generated/schemas/index.zod";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { ActionGroup } from "@/shared/components/action-group";
import { Button } from "@/shared/components/button";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { EntryGroup } from "@/shared/components/entry-group";
import { EntryRow } from "@/shared/components/entry-row";
import { IconButton } from "@/shared/components/icon-button";
import { ListLoading } from "@/shared/components/list-loading";
import { Page, PageContent, PageScrollView } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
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
import {
  AnnouncementCard,
  AnnouncementMedia,
} from "../components/announcement-card";
import { AnnouncementResults } from "../components/announcement-results";

export function AnnouncementOverviewScreen() {
  const { colors } = useTheme();
  const router = useRouter();
  const query = useAnnouncementOverview();
  const focused = useIsFocused();
  const navigation = useNavigation();
  const [previewId, setPreviewId] = useState<string>();
  const scheduledId = query.data?.scheduled.find(
    (item) => item.id === previewId,
  )?.id;
  const upcoming = useEditableAnnouncement(scheduledId);
  const remove = useRemoveAnnouncement();
  const feedback = useActionFeedback();
  const header = (
    <PageHeader
      title="Annonces"
      action={
        <IconButton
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
            loadingContent={<ListLoading label="Chargement des annonces" />}
          />
        </PageReadState>
      </Page>
    );
  }
  const { active, hasDraft, scheduled } = query.data;
  const preview =
    active && active.id === previewId
      ? { ...active, stage: "active" as const }
      : scheduledId && !hasReadError(upcoming)
        ? upcoming.data
        : undefined;

  function removePublication({ id, stage }: EditableAnnouncementResponse) {
    feedback.clear();
    remove.mutate(
      { id, stage },
      {
        onSettled: (_, error) => {
          setPreviewId(undefined);
          if (!navigation.isFocused()) {
            return;
          }
          if (error) {
            feedback.error(announcementFailure(error));
          } else {
            feedback.success(
              stage === "active"
                ? "Annonce retirée."
                : "Programmation annulée.",
            );
          }
        },
      },
    );
  }

  const title = [tokens.typography.headingSm, { color: colors.text }];
  const detail = [tokens.typography.metadata, { color: colors.secondaryText }];
  const label = active && announcementLabel(active.message);
  const sponsor = active?.message.sponsorName?.trim();

  function row(
    id: string,
    label: string,
    details: string[],
    cover?: AnnouncementImageResponse,
  ) {
    if (scheduledId === id && hasReadError(upcoming)) {
      return (
        <ReadFeedback
          key={id}
          query={upcoming}
          onRetry={upcoming.refetch}
          loadingContent={null}
        />
      );
    }
    return (
      <EntryRow
        key={id}
        label={label}
        accessibilityLabel={[label, ...details].join(", ")}
        trailing={
          cover && <AnnouncementMedia image={cover} style={styles.cover} />
        }
        labelContent={
          <>
            {label}
            <Text style={detail}>
              {"\n"}
              {details.join("\n")}
            </Text>
          </>
        }
        disclosure
        disabled={remove.isPending}
        loading={scheduledId === id && upcoming.isLoading}
        onPress={() => setPreviewId(id)}
      />
    );
  }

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
                {row(
                  active.id,
                  label,
                  [
                    ...(sponsor ? [`Sponsorisé par ${sponsor}`] : []),
                    "Tout le monde, invités compris",
                    publicationPeriod(active),
                  ],
                  active.message.images[0],
                )}
                <AnnouncementResults totals={active.totals} />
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
            >
              {scheduled.length === 0 && <ReloadButton query={query} />}
            </EmptyState>
          )}
          {scheduled.length > 0 ? (
            <View style={styles.section}>
              <Text accessibilityRole="header" style={title}>
                À venir
              </Text>
              <EntryGroup>
                {scheduled.map((item) =>
                  row(item.id, item.label, [publicationPeriod(item)]),
                )}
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
      {preview && (
        <AnnouncementPreview
          key={preview.id}
          publication={preview}
          onClose={() => setPreviewId(undefined)}
          onRemove={removePublication}
          removing={remove.isPending}
        />
      )}
    </Page>
  );
}

function AnnouncementPreview({
  publication,
  onClose,
  onRemove,
  removing,
}: Readonly<{
  removing: boolean;
  publication: EditableAnnouncementResponse;
  onClose(): void;
  onRemove(publication: EditableAnnouncementResponse): void;
}>) {
  const confirm = useActionConfirmation();
  const router = useRouter();
  const { id, stage, message } = publication;
  const live = stage === "active";
  const removeLabel = live ? "Retirer maintenant" : "Annuler la programmation";

  async function remove() {
    const confirmed = await confirm({
      title: live ? "Retirer l’annonce ?" : "Annuler la programmation ?",
      message: `« ${announcementLabel(message)} » ${
        live
          ? "ne sera plus proposée. Ses résultats resteront dans l’historique."
          : "ne sera pas publiée. Ses dates seront libérées."
      }`,
      confirmLabel: removeLabel,
      cancelLabel: live ? "Annuler" : "Conserver",
      destructive: true,
    });
    if (confirmed) {
      onRemove(publication);
    }
  }

  return (
    <AnnouncementCard
      message={message}
      period={publicationPeriod(publication)}
      onClose={onClose}
      actions={
        <ActionGroup>
          <Button
            fullWidth
            label="Modifier"
            disabled={removing}
            onPress={() => {
              onClose();
              router.push({
                pathname: "/administration/announcements/editor",
                params: { id },
              });
            }}
          />
          <TextAction
            tone="destructive"
            loading={removing}
            label={removeLabel}
            onPress={() => void remove()}
          />
        </ActionGroup>
      }
    />
  );
}

const styles = StyleSheet.create({
  section: { gap: tokens.spacing.sm },
  cover: {
    width: tokens.size.control.default,
    height: tokens.size.control.default,
  },
});
