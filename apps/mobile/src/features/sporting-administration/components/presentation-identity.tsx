import { StyleSheet, Text, View } from "react-native";
import {
  SportingMedia,
  type SportingMediaProps,
} from "@/features/sporting/media";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";

export function presentationLogoSize(isDivision: boolean) {
  return isDivision ? 38 : tokens.size.media.profile;
}

/** The retained draft preview uses current artwork, editable division colors and optional public season context. */
export interface PresentationIdentityProps extends Pick<
  SportingMediaProps,
  "uri" | "readRevision" | "loading" | "error"
> {
  isDivision: boolean;
  name: string;
  title: string;
  seasonLabel?: string;
  color: string;
  gradient: readonly string[];
}

/** Keeps the form's context logo slot through missing/failed native artwork without changing selection or editable state. */
export function PresentationIdentity({
  isDivision,
  name,
  title,
  seasonLabel,
  color,
  gradient,
  ...artwork
}: Readonly<PresentationIdentityProps>) {
  const { colors } = useTheme();
  const identityName = isDivision ? name.trim() || "Nouvelle division" : title;
  return (
    <>
      <SportingMedia
        identity={{ name: identityName }}
        size={presentationLogoSize(isDivision)}
        {...artwork}
        pendingPlaceholder="skeleton"
      />
      <View style={styles.contextName}>
        <Text style={[tokens.typography.strong, { color: colors.text }]}>
          {identityName}
        </Text>
        {(isDivision || seasonLabel) && (
          <Text
            style={[
              tokens.typography.metadata,
              { color: colors.secondaryText },
            ]}
          >
            {isDivision ? "Aperçu" : seasonLabel}
          </Text>
        )}
      </View>
      {isDivision && (
        <View style={styles.palette}>
          {(gradient.some((value) => value !== "")
            ? gradient
            : [color, color, color]
          ).map((value, index) => (
            <View
              key={index}
              style={[
                styles.paletteColor,
                {
                  backgroundColor: /^#[0-9a-fA-F]{6}$/.test(value)
                    ? value
                    : color,
                },
              ]}
            />
          ))}
        </View>
      )}
    </>
  );
}

export const presentationLayout = StyleSheet.create({
  row: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.md,
  },
  division: {
    padding: tokens.spacing.compact,
    borderRadius: tokens.radius.control,
  },
});

const styles = StyleSheet.create({
  contextName: { flex: 1, gap: tokens.spacing.xs },
  palette: { flexDirection: "row", gap: tokens.spacing.xs },
  paletteColor: { width: 8, height: 18, borderRadius: 2 },
});
