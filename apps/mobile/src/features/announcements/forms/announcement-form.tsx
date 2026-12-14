import { zodResolver } from "@hookform/resolvers/zod";
import { useNavigation, useRouter } from "expo-router";
import { Eye, Users } from "lucide-react-native";
import { useRef, useState } from "react";
import { useForm, useWatch } from "react-hook-form";
import { Keyboard, ScrollView, StyleSheet, Text, View } from "react-native";
import { SafeAreaView } from "react-native-safe-area-context";
import type {
  AnnouncementDraftResponse,
  AnnouncementOverviewResponse,
  EditableAnnouncementResponse,
} from "../../../../.generated/schemas/index.zod";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { ActionGroup } from "@/shared/components/action-group";
import { Button } from "@/shared/components/button";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { FieldMessage } from "@/shared/components/field-message";
import { FormScrollView } from "@/shared/components/form-scroll-view";
import { IconButton } from "@/shared/components/icon-button";
import { Page, PageContent } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import {
  ReadFeedback,
  type ReadFeedbackQuery,
} from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { Surface } from "@/shared/components/surface";
import { TextAction } from "@/shared/components/text-action";
import { useActionConfirmation } from "@/shared/forms/use-action-confirmation";
import { useDiscardChanges } from "@/shared/forms/use-discard-changes";
import { hiddenScrollIndicators } from "@/shared/native/scroll-indicators";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { useAnnouncementActions } from "../api/administration";
import { announcementFailure } from "../api/announcement-failure";
import {
  changeBody,
  draftBody,
  publicationBody,
} from "../api/announcement-body";
import {
  announcementLabel,
  isoDate,
  period,
  publicationDays,
} from "../calendar";
import {
  AnnouncementCard,
  defaultActionLabel,
} from "../components/announcement-card";
import {
  announcementDay,
  announcementSchema,
} from "../schemas/announcement-schema";
import { AnnouncementField } from "./announcement-field";
import {
  AnnouncementImages,
  useAnnouncementImages,
} from "./announcement-images";
import {
  announcementValues,
  type AnnouncementValues,
} from "./announcement-values";

interface FormProps {
  draft?: AnnouncementDraftResponse;
  publication?: EditableAnnouncementResponse;
  overview: AnnouncementOverviewResponse;
  failed?: ReadFeedbackQuery;
  fetching: boolean;
  refresh(): Promise<unknown>;
}

export function AnnouncementForm({
  draft,
  publication,
  overview,
  failed,
  fetching,
  refresh,
}: Readonly<FormProps>) {
  const { colors } = useTheme();
  const router = useRouter();
  const navigation = useNavigation();
  const confirm = useActionConfirmation();
  const feedback = useActionFeedback({ retainSuccessOnUnmount: true });
  const { save, publish, discard, change } = useAnnouncementActions();
  // Refreshes must not turn a scheduled edit into a live correction at midnight.
  const [target] = useState(publication);
  const live = target?.stage === "active";
  const [preview, setPreview] = useState<AnnouncementValues>();
  const submitting = useRef<"save" | "publish" | "discard" | null>(null);
  const form = useForm<AnnouncementValues>({
    defaultValues: announcementValues(
      target ? { message: target.message, ...publicationDays(target) } : draft,
      overview.today,
    ),
    resolver: (values, context, options) =>
      zodResolver(
        announcementSchema(overview, submitting.current === "publish", target),
      )(values, context, options),
  });
  const {
    control,
    getValues,
    reset,
    formState: { isDirty, errors },
  } = form;
  const disablePrevention = useDiscardChanges(isDirty, () => reset());
  const images = useAnnouncementImages(
    form,
    () => !submitting.current && !failed,
  );
  const [url, start] = useWatch({ control, name: ["url", "startDate"] });
  const hasLink = !!url.trim();
  const startDay = isoDate(start);
  const busy =
    save.isPending ||
    discard.isPending ||
    publish.isPending ||
    change.isPending ||
    images.pending ||
    !!failed;
  const heading = [tokens.typography.headingSm, { color: colors.text }];
  if (failed && preview) {
    setPreview(undefined);
  }

  function closePreview() {
    setPreview(undefined);
  }

  function accepted(message: string) {
    if (navigation.isFocused()) {
      reset(getValues());
      disablePrevention();
      feedback.success(message);
      router.dismissTo("/administration/announcements");
    }
  }

  function refused(error: unknown) {
    if (navigation.isFocused()) {
      feedback.error(announcementFailure(error));
    }
  }

  async function send(values: AnnouncementValues) {
    if (submitting.current === "save") {
      const attempt = save.mutateAsync(draftBody(values), {
        onSuccess: () => accepted("Brouillon enregistré."),
        onError: refused,
      });
      images.retainUntil(attempt);
      return attempt;
    }
    const body = publicationBody(values);
    const now = !live && body.metadata.startDate === overview.today;
    const replacement = now && overview.active;
    if (replacement && replacement.id !== target?.id) {
      const confirmed = await confirm({
        title: "Remplacer l’annonce ?",
        message: `« ${announcementLabel(replacement.message)} » prendra fin immédiatement. « ${announcementLabel(values)} » sera visible par tous.`,
        confirmLabel: "Remplacer et publier",
      });
      if (!confirmed) {
        return;
      }
      body.metadata.expectedActiveId = replacement.id;
    }
    const callbacks = {
      onSuccess: () =>
        accepted(
          now
            ? "Annonce publiée."
            : target
              ? "Modifications enregistrées."
              : "Annonce programmée.",
        ),
      onError: refused,
    };
    const attempt = target
      ? change.mutateAsync(
          { id: target.id, data: changeBody(body, target.stage) },
          callbacks,
        )
      : publish.mutateAsync(body, callbacks);
    images.retainUntil(attempt);
    return attempt;
  }

  /** Lock from the initial press through validation, the native question and the one explicit write. */
  async function submit(action: "publish" | "save" | "discard") {
    if (submitting.current || busy || images.isPending()) {
      return;
    }
    submitting.current = action;
    feedback.clear();
    try {
      if (action !== "discard") {
        await form.handleSubmit(send, (invalid) => {
          if (invalid.root?.schedule) {
            Keyboard.dismiss();
          }
        })();
      } else if (
        await confirm({
          title: "Supprimer le brouillon partagé ?",
          message:
            "Il ne sera plus disponible pour les autres administrateurs. Les publications restent inchangées.",
          confirmLabel: "Supprimer",
          destructive: true,
        })
      ) {
        await discard.mutateAsync(undefined, {
          onSuccess: () => accepted("Brouillon supprimé."),
          onError: refused,
        });
      }
    } catch {
      // Only the mounted mutation observer reports the failure.
    } finally {
      submitting.current = null;
    }
  }

  return (
    <Page
      edges={["top", "right", "left"]}
      header={
        <PageHeader
          title={
            live
              ? "Annonce en ligne"
              : target
                ? "Annonce programmée"
                : draft
                  ? "Brouillon"
                  : "Nouvelle annonce"
          }
          action={
            !failed && (
              <IconButton
                label="Aperçu"
                disabled={busy}
                onPress={() => {
                  Keyboard.dismiss();
                  setPreview(getValues());
                }}
              >
                <Eye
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
      <FormScrollView
        refreshControl={
          <DataRefreshControl
            enabled={!busy}
            fetching={fetching}
            onRefresh={refresh}
          />
        }
      >
        {failed && (
          <ScreenState>
            <ReadFeedback
              query={failed}
              loadingContent={null}
              onRetry={failed.refetch}
            />
          </ScreenState>
        )}
        <PageContent
          style={failed && styles.hidden}
          accessibilityElementsHidden={!!failed}
          importantForAccessibility={failed ? "no-hide-descendants" : "auto"}
        >
          <AnnouncementImages form={form} images={images} disabled={busy} />
          <Surface style={styles.fields}>
            <Text accessibilityRole="header" style={heading}>
              Bouton et sponsor
            </Text>
            <AnnouncementField
              form={form}
              name="url"
              label="Adresse du lien (facultatif)"
              placeholder="https://"
              inputMode="url"
              autoCapitalize="none"
              autoCorrect={false}
              editable={!busy}
            />
            <AnnouncementField
              form={form}
              name="actionLabel"
              label="Texte du bouton"
              placeholder={defaultActionLabel(hasLink)}
              helper={
                hasLink
                  ? "Le bouton ouvre le lien."
                  : "Sans lien, le bouton ferme l’annonce."
              }
              editable={!busy}
            />
            <AnnouncementField
              form={form}
              name="sponsorName"
              label="Nom du sponsor (facultatif)"
              helper="Ce nom apparaît après « Sponsorisé par » sur toute l’annonce."
              editable={!busy}
            />
          </Surface>
          <Surface style={styles.fields}>
            <Text accessibilityRole="header" style={heading}>
              Diffusion
            </Text>
            <View style={styles.audience}>
              <Users
                accessible={false}
                size={tokens.size.icon.md}
                color={colors.icon}
              />
              <Text
                style={[
                  tokens.typography.body,
                  { flex: 1, color: colors.text },
                ]}
              >
                Tout le monde, invités compris
              </Text>
            </View>
            <ActionGroup adaptive>
              {live ? (
                <Text style={[tokens.typography.body, { color: colors.text }]}>
                  En ligne depuis le {start}
                </Text>
              ) : (
                <AnnouncementField
                  form={form}
                  name="startDate"
                  label="Début"
                  placeholder="JJ/MM/AAAA"
                  inputMode="numeric"
                  editable={!busy}
                />
              )}
              <AnnouncementField
                form={form}
                name="endDate"
                label="Fin incluse"
                placeholder="JJ/MM/AAAA"
                inputMode="numeric"
                editable={!busy}
              />
            </ActionGroup>
            <FieldMessage helper="Les dates suivent l’heure de Paris." />
          </Surface>
          {draft && (
            <TextAction
              tone="destructive"
              label="Supprimer le brouillon"
              disabled={busy}
              loading={discard.isPending}
              onPress={() => void submit("discard")}
            />
          )}
        </PageContent>
      </FormScrollView>
      {!failed && (
        <SafeAreaView edges={["bottom"]}>
          <PageContent style={styles.actions}>
            <ActionGroup>
              {errors.root?.schedule?.message && (
                <ScrollView
                  {...hiddenScrollIndicators}
                  style={styles.conflict}
                  alwaysBounceVertical={false}
                >
                  <FieldMessage error={errors.root.schedule.message} />
                </ScrollView>
              )}
              <Button
                fullWidth
                label={
                  !live && startDay === overview.today
                    ? "Publier maintenant"
                    : target
                      ? "Enregistrer les modifications"
                      : startDay > overview.today &&
                          announcementDay.safeParse(startDay).success
                        ? "Programmer"
                        : "Publier"
                }
                disabled={busy || (!!target && !isDirty)}
                loading={publish.isPending || change.isPending}
                onPress={() => void submit("publish")}
              />
              {!target && (
                <Button
                  fullWidth
                  variant="secondary"
                  label="Enregistrer le brouillon"
                  disabled={busy || !isDirty}
                  loading={save.isPending}
                  onPress={() => void submit("save")}
                />
              )}
            </ActionGroup>
          </PageContent>
        </SafeAreaView>
      )}
      {preview && (
        <AnnouncementCard
          message={preview}
          period={period(preview.startDate, preview.endDate)}
          onClose={closePreview}
          actions={
            <Button
              fullWidth
              variant="secondary"
              label="Retour à l’éditeur"
              onPress={closePreview}
            />
          }
        />
      )}
    </Page>
  );
}

const styles = StyleSheet.create({
  hidden: { display: "none" },
  fields: { gap: tokens.layout.form.gap },
  audience: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
  },
  conflict: {
    flexGrow: 0,
    maxHeight: tokens.typography.metadata.lineHeight * 8,
  },
  actions: { paddingVertical: tokens.spacing.md },
});
