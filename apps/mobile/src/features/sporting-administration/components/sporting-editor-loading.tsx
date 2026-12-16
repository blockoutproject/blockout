import { StyleSheet, View } from "react-native";
import { FieldSkeleton } from "@/shared/components/form-loading";
import { EntryGroup } from "@/shared/components/entry-group";
import { EntryRowSkeleton } from "@/shared/components/list-loading";
import { LoadingGroup } from "@/shared/components/loading-group";
import { ButtonSkeleton } from "@/shared/components/button-skeleton";
import { Skeleton } from "@/shared/components/skeleton";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { SingleImageFieldSkeleton } from "@/shared/components/single-image-field";
import { Surface } from "@/shared/components/surface";
import { tokens } from "@/shared/theme/tokens";
import type { PresentationTarget } from "../api/presentation";
import { presentationLayout } from "./presentation-identity";
import { clubContactKeys } from "../forms/club-contact-values";

/** Keeps the pack and pool sheet's stacked field slots during the first required read. */
export function ClassificationLoading({ pool }: Readonly<{ pool: boolean }>) {
  return (
    <LoadingGroup label="Chargement de la classification" style={styles.form}>
      {pool && (
        <EntryGroup>
          <EntryRowSkeleton icon={false} trailing={false} />
          <EntryRowSkeleton icon={false} />
        </EntryGroup>
      )}
      <FieldSkeleton labelWidth="30%" />
      <FieldSkeleton />
      <FieldSkeleton />
      <ButtonSkeleton />
    </LoadingGroup>
  );
}

/** The addressed editor keeps its known media/name anatomy; pools have no remote media field. */
export function PresentationLoading({
  kind,
}: Readonly<{
  kind: PresentationTarget["kind"];
}>) {
  const division = kind === "division";
  return (
    <LoadingGroup label="Chargement de la présentation" style={styles.form}>
      <Surface
        style={[
          presentationLayout.row,
          division && presentationLayout.division,
        ]}
      >
        <Skeleton
          width={division ? 38 : 64}
          height={division ? 38 : 64}
          shape="rectangle"
          radius={
            division ? tokens.media.radius.tile : tokens.media.radius.preview
          }
        />
        <View style={styles.column}>
          <TextSkeleton width="70%" />
          {division && <TextSkeleton role="metadata" width="40%" />}
        </View>
      </Surface>
      <Surface>
        <View style={styles.form}>
          {kind !== "pool" && <SingleImageFieldSkeleton />}
          <FieldSkeleton labelWidth="45%" />
          {(kind === "team" || kind === "pool") && (
            <FieldSkeleton labelWidth="38%" />
          )}
        </View>
      </Surface>
      {kind === "club" && (
        <Surface style={styles.form}>
          <TextSkeleton width="40%" />
          {clubContactKeys.map((key) => (
            <FieldSkeleton key={key} />
          ))}
        </Surface>
      )}
      {division && (
        <>
          <Surface>
            <TextSkeleton width="48%" />
            <FieldSkeleton labelWidth="35%" />
            <TextSkeleton role="metadata" width="72%" />
          </Surface>
          <Surface>
            <TextSkeleton width="35%" />
            <Skeleton height={126} shape="rectangle" />
            <FieldSkeleton labelWidth="25%" />
            <FieldSkeleton labelWidth="25%" />
            <FieldSkeleton labelWidth="25%" />
            <ButtonSkeleton />
          </Surface>
        </>
      )}
      <ButtonSkeleton />
    </LoadingGroup>
  );
}

const styles = StyleSheet.create({
  form: { gap: tokens.layout.form.gap },
  column: { flex: 1, minWidth: 0, gap: tokens.spacing.xs },
});
