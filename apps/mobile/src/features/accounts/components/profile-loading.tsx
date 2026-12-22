import type { ReactNode } from "react";
import { StyleSheet, View, useWindowDimensions } from "react-native";
import { EntryGroup } from "@/shared/components/entry-group";
import { FieldSkeleton } from "@/shared/components/form-loading";
import { IdentityCard } from "@/shared/components/identity-card";
import { EntryRowSkeleton } from "@/shared/components/list-loading";
import { LoadingGroup } from "@/shared/components/loading-group";
import { ButtonPairSkeleton } from "@/shared/components/button-skeleton";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { SingleImageFieldSkeleton } from "@/shared/components/single-image-field";
import { Surface } from "@/shared/components/surface";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

/** Selects the account overview or its photo/fields editor for an initial read without content. */
export interface ProfileLoadingProps {
  editor?: boolean;
  children?: ReactNode;
}

/** Reserves one complete initial account body; the owning read retains content during later refreshes. */
export function ProfileLoading({
  editor = false,
  children,
}: Readonly<ProfileLoadingProps>) {
  if (editor) {
    return (
      <LoadingGroup label="Chargement du profil" style={styles.body}>
        <SingleImageFieldSkeleton />
        <EditorFieldsSkeleton />
        <ButtonPairSkeleton />
      </LoadingGroup>
    );
  }
  return (
    <>
      <LoadingGroup label="Chargement du profil">
        <ProfileIdentitySkeleton />
      </LoadingGroup>
      {children}
      <View aria-hidden pointerEvents="none" style={styles.body}>
        <View style={styles.group}>
          <TextSkeleton role="label" width={144} />
          <EntryGroup raised>
            <EntryRowSkeleton />
            <EntryRowSkeleton />
            <EntryRowSkeleton />
          </EntryGroup>
        </View>
        <View style={styles.group}>
          <TextSkeleton role="label" width={144} />
          <EntryGroup raised>
            <EntryRowSkeleton icon={false} trailing={false} />
          </EntryGroup>
        </View>
        <ButtonPairSkeleton />
        <View style={styles.version}>
          <TextSkeleton role="metadata" width={72} />
        </View>
      </View>
    </>
  );
}

/** Reserves the photo, name and email in the shared identity frame. */
function ProfileIdentitySkeleton() {
  const { colors } = useTheme();
  const { fontScale } = useWindowDimensions();
  return (
    <IdentityCard artwork={null} artworkBackgroundColor={colors.skeleton}>
      <TextSkeleton role="title" width={126 * fontScale} />
      <TextSkeleton role="label" width={132 * fontScale} />
    </IdentityCard>
  );
}

/** Keeps the editable username and disabled email group at the real text-field and helper sizes. */
function EditorFieldsSkeleton() {
  const { fontScale } = useWindowDimensions();
  const enlarged = fontScale >= 1.6;
  return (
    <Surface>
      <View style={styles.form}>
        <FieldSkeleton labelWidth={39 * fontScale} />
        <View style={[styles.field, styles.readOnly]}>
          <FieldSkeleton labelWidth={91 * fontScale} />
          <View>
            <TextSkeleton role="metadata" />
            {enlarged && <TextSkeleton role="metadata" />}
            <TextSkeleton role="metadata" width="74%" />
          </View>
        </View>
      </View>
    </Surface>
  );
}

const styles = StyleSheet.create({
  body: { gap: tokens.spacing.lg },
  group: { gap: tokens.spacing.md },
  version: { alignItems: "center" },
  form: { gap: tokens.layout.form.gap },
  field: { gap: tokens.layout.form.labelGap },
  readOnly: { opacity: tokens.opacity.disabled },
});
