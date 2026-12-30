import type { ReactNode } from "react";
import { StyleSheet, View, useWindowDimensions } from "react-native";
import { ButtonPairSkeleton } from "@/shared/components/button-skeleton";
import { PageContent } from "@/shared/components/page";
import { FieldSkeleton } from "@/shared/components/form-loading";
import { EntryRowSkeleton } from "@/shared/components/list-loading";
import { LoadingGroup } from "@/shared/components/loading-group";
import { SingleImageFieldSkeleton } from "@/shared/components/single-image-field";
import { Surface } from "@/shared/components/surface";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { tokens } from "@/shared/theme/tokens";
import { ProfileIdentitySkeleton } from "./profile-identity";

/** Keep Help available between the two decorative groups while the account loads. */
export function ProfileLoading({ help }: Readonly<{ help: ReactNode }>) {
  return (
    <>
      <LoadingGroup label="Chargement du profil">
        <ProfileIdentitySkeleton />
      </LoadingGroup>
      <PageContent style={styles.body}>
        <View style={styles.group}>
          <TextSkeleton role="section" width={134} />
          <View>
            <EntryRowSkeleton />
            <EntryRowSkeleton />
          </View>
        </View>
        {help}
        <View style={styles.group}>
          <TextSkeleton role="section" width={134} />
          <View>
            <EntryRowSkeleton />
            <EntryRowSkeleton />
            <EntryRowSkeleton />
          </View>
        </View>
        <ButtonPairSkeleton />
        <View style={styles.version}>
          <TextSkeleton role="metadata" width={72} />
        </View>
      </PageContent>
    </>
  );
}

export function ProfileEditorLoading() {
  return (
    <PageContent>
      <LoadingGroup label="Chargement du profil" style={styles.form}>
        <SingleImageFieldSkeleton />
        <EditorFieldsSkeleton />
        <ButtonPairSkeleton />
      </LoadingGroup>
    </PageContent>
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
  body: { gap: tokens.layout.section.gap },
  group: { gap: tokens.layout.section.titleGap },
  version: { alignItems: "center" },
  form: { gap: tokens.layout.form.gap },
  field: { gap: tokens.layout.form.labelGap },
  readOnly: { opacity: tokens.opacity.disabled },
});
