import { zodResolver } from "@hookform/resolvers/zod";
import { Check } from "lucide-react-native";
import { useState } from "react";
import { Controller, useForm, useFormState, useWatch } from "react-hook-form";
import { Platform, Pressable, StyleSheet, Text, View } from "react-native";
import type { ApplicationVersionsResponse } from "../../../../.generated/schemas/index.zod";
import { controlOpacity } from "@/shared/components/control-styles";
import { DisclosureChevron } from "@/shared/components/disclosure-chevron";
import { Surface } from "@/shared/components/surface";
import { TextField } from "@/shared/components/text-field";
import { useDiscardChanges } from "@/shared/forms/use-discard-changes";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { toApplicationVersionsRequest } from "../api/application-versions-request";
import { type useApplicationVersionsSettings } from "../api/use-application-versions-settings";
import { applicationUpdateMessage } from "../application-update-message";
import { SettingsContent } from "../components/settings-content";
import {
  VersionPlatformSummary,
  versionPlatformLayout,
} from "../components/version-platform-summary";
import {
  applicationVersionsSchema,
  raisesMinimum,
  type ApplicationVersionsValues,
} from "../schemas/application-versions-schema";
import { applicationVersionsValues } from "./application-versions-values";
import { useSettingsSaveFeedback } from "./use-settings-save-feedback";

/** Keeps one local draft; background reads preserve its editable values. */
export interface ApplicationVersionsFormProps {
  settings: ApplicationVersionsResponse;
  editing: ReturnType<typeof useApplicationVersionsSettings>;
  disabled?: boolean;
}

/** Publishes atomic dirty-field changes without changing maintenance or replaying commands. */
export function ApplicationVersionsForm({
  settings,
  editing,
  disabled = false,
}: Readonly<ApplicationVersionsFormProps>) {
  const { colors } = useTheme();
  const [expanded, setExpanded] = useState({ ios: false, android: false });
  const [acknowledged, setAcknowledged] = useState<string>();
  const { control, handleSubmit, reset } = useForm<ApplicationVersionsValues>({
    resolver: zodResolver(applicationVersionsSchema),
    defaultValues: applicationVersionsValues(settings),
  });
  const { isDirty, dirtyFields, defaultValues } = useFormState({
    control,
  });
  const disablePrevention = useDiscardChanges(isDirty, () => reset());
  const actionFeedback = useSettingsSaveFeedback(disablePrevention);
  const [iosValues, androidValues, message] = useWatch({
    control,
    name: ["ios", "android", "message"],
  });
  const current = { ios: iosValues, android: androidValues, message };
  const raised = raisesMinimum(current, defaultValues);
  const storeChoice = JSON.stringify([current.ios, current.android]);
  const checked = acknowledged === storeChoice;
  const busy = disabled || editing.content.isPending;
  const canSave = isDirty && !busy && (!raised || checked);

  /** Maps only dirty fields, with null removals, into the generated atomic PATCH. */
  function submit(draft: ApplicationVersionsValues) {
    if (!canSave) {
      return;
    }
    actionFeedback.clear();
    editing.content.mutate(toApplicationVersionsRequest(draft, dirtyFields), {
      onSuccess(accepted) {
        actionFeedback.saved(() => {
          reset(applicationVersionsValues(accepted));
          setAcknowledged(undefined);
        });
      },
      onError: () => actionFeedback.error(),
    });
  }

  return (
    <View style={styles.form}>
      <View style={versionPlatformLayout.list}>
        {(["ios", "android"] as const).map((platform) => {
          const ios = platform === "ios";
          const name = ios ? "iOS" : "Android";
          const minimum = current[platform].minimumVersion || "Aucun minimum";
          const open = expanded[platform];
          return (
            <Surface key={platform} style={versionPlatformLayout.card}>
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={name}
                accessibilityValue={{ text: minimum }}
                accessibilityState={{ expanded: open }}
                onPress={() => setExpanded({ ...expanded, [platform]: !open })}
                style={({ pressed }) => ({
                  opacity: pressed ? tokens.opacity.pressed : 1,
                })}
              >
                <VersionPlatformSummary
                  chevron={<DisclosureChevron expanded={open} />}
                >
                  <Text
                    style={[tokens.typography.strong, { color: colors.text }]}
                  >
                    {name}
                  </Text>
                  <Text
                    style={[styles.minimum, { color: colors.secondaryText }]}
                  >
                    {minimum}
                  </Text>
                </VersionPlatformSummary>
              </Pressable>
              <View
                style={[styles.fields, !open && styles.hidden]}
                accessibilityElementsHidden={!open}
                importantForAccessibility={
                  open ? "auto" : "no-hide-descendants"
                }
              >
                <Controller
                  control={control}
                  name={`${platform}.minimumVersion`}
                  render={({ field, fieldState }) => (
                    <TextField
                      ref={field.ref}
                      label={`Version minimale ${name}`}
                      value={field.value}
                      onChangeText={field.onChange}
                      onBlur={field.onBlur}
                      autoCapitalize="none"
                      autoCorrect={false}
                      editable={!busy}
                      error={fieldState.error?.message}
                      helper="Facultatif. Trois nombres, par exemple 2.10.0. Videz le champ pour retirer le minimum."
                    />
                  )}
                />
                <Controller
                  control={control}
                  name={`${platform}.storeUrl`}
                  render={({ field, fieldState }) => (
                    <TextField
                      ref={field.ref}
                      label={
                        ios ? "URL App Store iOS" : "URL Google Play Android"
                      }
                      value={field.value}
                      onChangeText={field.onChange}
                      onBlur={field.onBlur}
                      autoCapitalize="none"
                      autoCorrect={false}
                      inputMode="url"
                      editable={!busy}
                      error={fieldState.error?.message}
                      helper="Lien requis si une version minimale est imposée."
                    />
                  )}
                />
              </View>
            </Surface>
          );
        })}
      </View>
      <SettingsContent
        dirty={isDirty}
        busy={busy}
        canSave={canSave}
        saving={editing.content.isPending}
        onPreview={(open) => {
          actionFeedback.clear();
          const platform = Platform.OS === "ios" ? "ios" : "android";
          const valid = applicationVersionsSchema.safeParse(current).success;
          open({
            gate: "update",
            updateMessage: current.message.trim() || null,
            storeUrl: valid ? current[platform].storeUrl || null : null,
          });
        }}
        onSave={() =>
          void handleSubmit(submit, (errors) =>
            setExpanded({
              ios: !!errors.ios || expanded.ios,
              android: !!errors.android || expanded.android,
            }),
          )()
        }
      >
        <Controller
          control={control}
          name="message"
          render={({ field, fieldState }) => (
            <TextField
              ref={field.ref}
              label="Message commun"
              multiline
              value={field.value}
              onChangeText={field.onChange}
              onBlur={field.onBlur}
              editable={!busy}
              error={fieldState.error?.message}
              helper={
                current.message.trim()
                  ? "Facultatif. Videz le champ pour utiliser le message standard."
                  : applicationUpdateMessage
              }
            />
          )}
        />
        {raised && (
          <Pressable
            accessibilityRole="checkbox"
            accessibilityLabel="J’ai vérifié que la version requise est disponible sur chaque store concerné."
            accessibilityState={{ checked, disabled: busy }}
            disabled={busy}
            onPress={() => setAcknowledged(checked ? undefined : storeChoice)}
            style={({ pressed }) => [
              styles.acknowledgement,
              { opacity: controlOpacity(busy, pressed) },
            ]}
          >
            <View
              style={[
                styles.check,
                {
                  borderColor: colors.fieldBorder,
                  backgroundColor: checked ? colors.text : colors.surface,
                },
              ]}
            >
              {checked && (
                <Check
                  accessible={false}
                  size={tokens.size.icon.md}
                  color={colors.canvas}
                />
              )}
            </View>
            <Text style={[styles.acknowledgementText, { color: colors.text }]}>
              J’ai vérifié que la version requise est disponible sur chaque
              store concerné.
            </Text>
          </Pressable>
        )}
      </SettingsContent>
    </View>
  );
}

const styles = StyleSheet.create({
  form: { gap: tokens.layout.form.gap },
  fields: {
    gap: tokens.layout.form.gap,
    paddingHorizontal: tokens.spacing.lg,
    paddingBottom: tokens.spacing.lg,
  },
  minimum: { ...tokens.typography.metadata, flexShrink: 1 },
  hidden: { display: "none" },
  acknowledgement: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.md,
    minHeight: tokens.touch.minimum,
  },
  acknowledgementText: { ...tokens.typography.body, flex: 1 },
  check: {
    width: tokens.size.icon.md,
    height: tokens.size.icon.md,
    borderRadius: tokens.radius.sm,
    borderWidth: tokens.border.thin,
  },
});
