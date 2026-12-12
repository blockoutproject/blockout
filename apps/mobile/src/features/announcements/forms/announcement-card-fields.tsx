import { Button } from "@/shared/components/button";
import { ImageField } from "@/shared/components/image-field";
import { SelectField } from "@/shared/components/select-field";
import { SelectionList } from "@/shared/components/selection-list";
import { Surface } from "@/shared/components/surface";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { useState } from "react";
import type { UseFormReturn } from "react-hook-form";
import { Keyboard, StyleSheet, Text, View } from "react-native";
import { DraftOptions, DraftText } from "./announcement-fields";
import {
  MAX_ANNOUNCEMENT_PAGES,
  type AnnouncementActionKind,
  type AnnouncementValues,
} from "./announcement-values";
import type { useAnnouncementImages } from "./use-announcement-images";

const textModes = [
  ["shared", "Texte partagé"],
  ["per-image", "Texte par visuel"],
] as const;
const actionKinds: readonly { value: AnnouncementActionKind; label: string }[] =
  [
    { value: "none", label: "Aucune" },
    { value: "https", label: "Lien externe" },
    { value: "pro", label: "Blockout Pro" },
    { value: "match", label: "Match" },
    { value: "team", label: "Équipe" },
    { value: "pool", label: "Poule" },
    { value: "club", label: "Club" },
  ];

/** Edits ordered artwork and the separate footer without replacing the mounted draft owner. */
export function AnnouncementCardFields({
  card,
  form,
  images,
  disabled,
}: Readonly<{
  card: AnnouncementValues["card"];
  form: UseFormReturn<AnnouncementValues>;
  images: ReturnType<typeof useAnnouncementImages>;
  disabled: boolean;
}>) {
  const { colors } = useTheme();
  const { control, getFieldState, setValue, formState } = form;
  const { pages, textMode, action } = card;
  const imageError = getFieldState("card.pages", formState).error?.message;
  const [choosingAction, setChoosingAction] = useState(false);

  return (
    <>
      <Surface style={styles.group}>
        <Text
          accessibilityRole="header"
          style={[tokens.typography.heading, { color: colors.text }]}
        >
          Visuels
        </Text>
        <DraftOptions
          label="Texte de la carte"
          options={textModes}
          value={textMode}
          disabled={disabled}
          onChange={(value) =>
            setValue("card.textMode", value, { shouldDirty: true })
          }
        />
        {pages.map((page, index) => {
          const position = index + 1;
          return (
            <View key={page.file.uri} style={styles.group}>
              <ImageField
                images={[
                  {
                    id: page.file.uri,
                    uri: page.file.uri,
                    label: `Visuel ${position}`,
                  },
                ]}
                selection={images.selection}
                onRemove={images.remove}
                disabled={disabled}
                size="compact"
              />
              {pages.length > 1 && (
                <View style={styles.options}>
                  <Button
                    variant="secondary"
                    size="compact"
                    label="Monter"
                    accessibilityLabel={`Monter le visuel ${position}`}
                    onPress={() => images.move(index, -1)}
                    disabled={disabled || index === 0}
                  />
                  <Button
                    variant="secondary"
                    size="compact"
                    label="Descendre"
                    accessibilityLabel={`Descendre le visuel ${position}`}
                    onPress={() => images.move(index, 1)}
                    disabled={disabled || index === pages.length - 1}
                  />
                </View>
              )}
              <DraftText
                control={control}
                name={`card.pages.${index}.altText`}
                label={`Texte alternatif du visuel ${position}`}
                editable={!disabled}
              />
              {textMode === "per-image" && (
                <>
                  <DraftText
                    control={control}
                    name={`card.pages.${index}.copy.title`}
                    label={`Titre du visuel ${position}`}
                    editable={!disabled}
                  />
                  <DraftText
                    control={control}
                    name={`card.pages.${index}.copy.secondaryText`}
                    label={`Sous-texte du visuel ${position}`}
                    multiline
                    editable={!disabled}
                  />
                </>
              )}
            </View>
          );
        })}
        {pages.length < MAX_ANNOUNCEMENT_PAGES || imageError ? (
          <ImageField
            images={[]}
            selection={images.selection}
            size="compact"
            chooseLabel="Ajouter des visuels"
            disabled={disabled || pages.length >= MAX_ANNOUNCEMENT_PAGES}
            error={imageError}
          />
        ) : null}
      </Surface>
      <Surface style={styles.group}>
        <Text
          accessibilityRole="header"
          style={[tokens.typography.heading, { color: colors.text }]}
        >
          Pied de la carte
        </Text>
        {textMode === "shared" && (
          <>
            <DraftText
              control={control}
              name="card.sharedCopy.title"
              label="Titre"
              editable={!disabled}
            />
            <DraftText
              control={control}
              name="card.sharedCopy.secondaryText"
              label="Sous-texte"
              multiline
              editable={!disabled}
            />
          </>
        )}
        <SelectField
          label="Action"
          value={actionKinds.find(({ value }) => value === action.kind)?.label}
          disabled={disabled}
          onPress={() => {
            if (!choosingAction) {
              Keyboard.dismiss();
            }
            setChoosingAction(!choosingAction);
          }}
        />
        {choosingAction && !disabled && (
          <SelectionList
            options={actionKinds}
            selected={action.kind}
            onSelect={(value) => {
              setChoosingAction(false);
              if (value !== action.kind) {
                form.clearErrors("card.action");
                setValue(
                  "card.action",
                  { ...action, kind: value, destination: "" },
                  { shouldDirty: true },
                );
              }
            }}
          />
        )}
        {action.kind !== "none" && (
          <DraftText
            control={control}
            name="card.action.label"
            label="Libellé de l’action"
            editable={!disabled}
          />
        )}
        {action.kind !== "none" && action.kind !== "pro" && (
          <DraftText
            control={control}
            name="card.action.destination"
            label={
              action.kind === "https"
                ? "Adresse HTTPS"
                : "Identifiant du contenu"
            }
            autoCapitalize="none"
            autoCorrect={false}
            inputMode={action.kind === "https" ? "url" : undefined}
            editable={!disabled}
          />
        )}
        <DraftText
          control={control}
          name="card.palette.footerColor"
          label="Couleur du pied"
          placeholder="#RRGGBB"
          autoCapitalize="characters"
          autoCorrect={false}
          editable={!disabled}
        />
        {action.kind !== "none" && (
          <DraftText
            control={control}
            name="card.palette.actionColor"
            label="Couleur du bouton"
            placeholder="#RRGGBB"
            autoCapitalize="characters"
            autoCorrect={false}
            editable={!disabled}
          />
        )}
      </Surface>
    </>
  );
}

const styles = StyleSheet.create({
  group: { gap: tokens.layout.form.gap },
  options: {
    flexDirection: "row",
    flexWrap: "wrap",
    gap: tokens.layout.actions.gap,
  },
});
