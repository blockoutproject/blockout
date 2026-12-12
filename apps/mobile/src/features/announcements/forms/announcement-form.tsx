import { useLayoutEffect, useRef, useState } from "react";
import { useForm, useWatch } from "react-hook-form";
import {
  Keyboard,
  Modal,
  StyleSheet,
  Text,
  View,
  useWindowDimensions,
} from "react-native";
import { SafeAreaProvider, SafeAreaView } from "react-native-safe-area-context";
import { ApiError } from "@/shared/api/api-fetch";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { Button } from "@/shared/components/button";
import { StatusBadge } from "@/shared/components/status-badge";
import { Surface } from "@/shared/components/surface";
import {
  useActionConfirmation,
  type ActionConfirmation,
} from "@/shared/forms/use-action-confirmation";
import { useDiscardChanges } from "@/shared/forms/use-discard-changes";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import type { GetAnnouncementSettings200 } from "../../../../.generated/schemas/index.zod";
import type { useAnnouncementSettings } from "../api/use-announcement-settings";
import { AnnouncementBanner } from "../components/announcement-banner";
import { AnnouncementCard } from "../components/announcement-card";
import { AnnouncementCardFields } from "./announcement-card-fields";
import { DraftOptions, DraftText } from "./announcement-fields";
import {
  cardPreview,
  initialAnnouncementValues,
  MAX_BANNER_TEXT,
  publicationDraft,
  type AnnouncementFormat,
  type AnnouncementValues,
} from "./announcement-values";
import { useAnnouncementImages } from "./use-announcement-images";

const formats = [
  ["card", "Carte"],
  ["banner", "Bandeau"],
] as const;
const publicationChanged =
  "La publication a changé. Vérifiez son état, puis réessayez.";

const tones = [
  ["informational", "Information"],
  ["disruption", "Perturbation"],
] as const;

/** Owns both local drafts and dispatches only the command explicitly confirmed for the current slot. */
export function AnnouncementForm({
  settings,
  editing,
  disabled,
}: Readonly<{
  settings: GetAnnouncementSettings200;
  editing: ReturnType<typeof useAnnouncementSettings>;
  disabled: boolean;
}>) {
  const { colors } = useTheme();
  const { fontScale } = useWindowDimensions();
  const feedback = useActionFeedback();
  const confirm = useActionConfirmation();
  const form = useForm<AnnouncementValues>({
    defaultValues: initialAnnouncementValues,
  });
  const {
    control,
    formState: { isDirty },
  } = form;
  const card = useWatch({ control, name: "card" });
  const banner = useWatch({ control, name: "banner" });
  const acceptedValues = useRef(initialAnnouncementValues);
  const [format, setFormat] = useState<AnnouncementFormat>("card");
  const [preview, setPreview] = useState(false);
  const locked = editing.publish.isPending || editing.withdraw.isPending;
  const upload = useRef<Promise<unknown> | undefined>(undefined);
  const latest = useRef({ settings, format, disabled, mounted: false });
  useLayoutEffect(() => {
    latest.current = { settings, format, disabled, mounted: true };
    return () => {
      latest.current.mounted = false;
    };
  }, [settings, format, disabled]);

  const images = useAnnouncementImages(
    form,
    card.pages.length,
    () => {
      const current = latest.current;
      return (
        current.mounted &&
        current.format === "card" &&
        !current.disabled &&
        !upload.current
      );
    },
    upload,
  );
  useDiscardChanges(isDirty && !locked, () => form.reset());

  const slot = settings[format];
  const inactive = disabled || locked || images.selection.pending;
  const expired =
    !!slot.endsAt && Date.parse(slot.endsAt) <= editing.query.dataUpdatedAt;
  const publishLabel = slot.publicationId ? "Remplacer" : "Publier";
  const canPreview =
    format === "card" ? card.pages.length > 0 : !!banner.text.trim();
  const closePreview = () => setPreview(false);

  function canWrite(publicationId: string | null) {
    const current = latest.current;
    return (
      current.mounted &&
      !current.disabled &&
      current.format === format &&
      current.settings[format].publicationId === publicationId &&
      !upload.current &&
      !images.selection.isPending()
    );
  }

  async function confirmWrite(
    publicationId: string | null,
    options: ActionConfirmation,
  ) {
    if (!(await confirm(options))) {
      return false;
    }
    if (!canWrite(publicationId)) {
      feedback.error(publicationChanged);
      return false;
    }
    feedback.clear();
    return true;
  }

  async function run(
    pending: Promise<unknown>,
    success: string,
    onSuccess?: () => void,
  ) {
    upload.current = pending;
    try {
      await pending;
      if (latest.current.mounted) {
        onSuccess?.();
      }
      feedback.success(success);
    } catch (error) {
      feedback.error(
        error instanceof ApiError && error.status === 409
          ? publicationChanged
          : undefined,
      );
    } finally {
      upload.current = undefined;
    }
  }

  async function publish() {
    const publicationId = slot.publicationId;
    if (!canWrite(publicationId)) {
      return;
    }
    form.clearErrors(format);
    const values = form.getValues();
    const draft = publicationDraft(values, format, publicationId);
    if ("issue" in draft) {
      form.setError(
        draft.issue,
        { message: draft.message },
        { shouldFocus: true },
      );
      return;
    }
    if (
      !(await confirmWrite(publicationId, {
        title: `${publishLabel} l’annonce ?`,
        message: publicationId
          ? "Cette publication remplacera l’annonce actuelle de ce format."
          : "Cette annonce sera disponible dans Blockout.",
        confirmLabel: publishLabel,
      }))
    ) {
      return;
    }
    await run(
      editing.publish.mutateAsync({
        format,
        metadata: draft.metadata,
        images:
          format === "card"
            ? values.card.pages.map(({ file }) => file)
            : undefined,
      }),
      "Annonce publiée.",
      () => {
        const other = format === "card" ? "banner" : "card";
        const otherDraft = form.getValues(other);
        acceptedValues.current = {
          ...acceptedValues.current,
          [format]: form.getValues(format),
        };
        form.reset(acceptedValues.current);
        form.setValue(other, otherDraft, { shouldDirty: true });
      },
    );
  }

  async function withdraw() {
    const publicationId = slot.publicationId;
    if (!publicationId || !canWrite(publicationId)) {
      return;
    }
    if (
      !(await confirmWrite(publicationId, {
        title: "Retirer l’annonce ?",
        message: "Cette publication ne sera plus disponible dans Blockout.",
        confirmLabel: "Retirer",
        destructive: true,
      }))
    ) {
      return;
    }
    await run(
      editing.withdraw.mutateAsync({ format, publicationId }),
      "Annonce retirée.",
    );
  }

  return (
    <View style={styles.form}>
      <DraftOptions<AnnouncementFormat>
        label="Format"
        value={format}
        options={formats}
        onChange={(value) => setFormat(value)}
        disabled={inactive}
      />
      <Surface style={styles.form}>
        <View style={styles.publication}>
          <Text
            accessibilityRole="header"
            style={[tokens.typography.heading, { color: colors.text }]}
          >
            Publication
          </Text>
          <StatusBadge
            label={
              slot.publicationId
                ? expired
                  ? "Expirée"
                  : "En ligne"
                : "Aucune publication"
            }
            tone={slot.publicationId && !expired ? "success" : "neutral"}
            style={styles.badge}
          />
        </View>
        {slot.endsAt && (
          <Text
            style={[tokens.typography.body, { color: colors.secondaryText }]}
          >
            Fin :{" "}
            {new Date(slot.endsAt).toLocaleString("fr-FR", {
              dateStyle: "short",
              timeStyle: "short",
            })}
          </Text>
        )}
        {slot.publicationId && (
          <Button
            label="Retirer"
            variant="secondary"
            fullWidth
            loading={editing.withdraw.isPending}
            disabled={inactive}
            onPress={withdraw}
          />
        )}
      </Surface>
      {format === "card" ? (
        <AnnouncementCardFields
          card={card}
          form={form}
          images={images}
          disabled={inactive}
        />
      ) : (
        <Surface style={styles.form}>
          <DraftText
            control={control}
            name="banner.text"
            label="Texte du bandeau"
            maxLength={MAX_BANNER_TEXT}
            editable={!inactive}
          />
          <DraftOptions
            label="Ton"
            value={banner.tone}
            options={tones}
            onChange={(value) =>
              form.setValue("banner.tone", value, { shouldDirty: true })
            }
            disabled={inactive}
          />
        </Surface>
      )}
      <Surface style={styles.form}>
        <Text
          accessibilityRole="header"
          style={[tokens.typography.heading, { color: colors.text }]}
        >
          Expiration facultative
        </Text>
        <DraftText
          control={control}
          name={`${format}.end.date`}
          label="Date de fin"
          placeholder="JJ/MM/AAAA"
          editable={!inactive}
        />
        <DraftText
          control={control}
          name={`${format}.end.time`}
          label="Heure de fin (heure locale)"
          placeholder="HH:mm"
          editable={!inactive}
        />
      </Surface>
      <View style={[styles.actions, fontScale > 1 && styles.stackedActions]}>
        <View style={[styles.action, fontScale > 1 && styles.stackedAction]}>
          <Button
            fullWidth
            label="Aperçu"
            variant="secondary"
            disabled={inactive || !canPreview}
            onPress={() => {
              Keyboard.dismiss();
              feedback.clear();
              setPreview(true);
            }}
          />
        </View>
        <View style={[styles.action, fontScale > 1 && styles.stackedAction]}>
          <Button
            fullWidth
            label={publishLabel}
            loading={editing.publish.isPending}
            disabled={inactive}
            onPress={publish}
          />
        </View>
      </View>
      {preview && !disabled && (
        <Modal transparent animationType="none" onRequestClose={closePreview}>
          <SafeAreaProvider>
            <SafeAreaView
              style={[styles.preview, { backgroundColor: colors.overlayScrim }]}
            >
              <View accessibilityViewIsModal style={styles.previewContent}>
                {format === "card" ? (
                  <AnnouncementCard
                    {...cardPreview(card)}
                    cachePolicy="none"
                    onClose={closePreview}
                  />
                ) : (
                  <>
                    <AnnouncementBanner
                      text={banner.text.trim()}
                      tone={banner.tone}
                    />
                    <Button label="Fermer l’aperçu" onPress={closePreview} />
                  </>
                )}
              </View>
            </SafeAreaView>
          </SafeAreaProvider>
        </Modal>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  form: { gap: tokens.spacing.lg },
  publication: { gap: tokens.spacing.sm },
  badge: { alignSelf: "flex-start" },
  actions: {
    flexDirection: "row",
    flexWrap: "wrap",
    gap: tokens.layout.actions.gap,
  },
  stackedActions: { flexDirection: "column" },
  action: { flexGrow: 1, flexBasis: 128 },
  stackedAction: { flexBasis: "auto", width: "100%" },
  preview: { flex: 1, justifyContent: "center" },
  previewContent: { alignItems: "center", gap: tokens.spacing.lg },
});
