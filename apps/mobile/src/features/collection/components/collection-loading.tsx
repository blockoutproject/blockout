import { StyleSheet, View, type DimensionValue } from "react-native";
import { ButtonPairSkeleton } from "@/shared/components/button-skeleton";
import { FieldSkeleton } from "@/shared/components/form-loading";
import { LoadingGroup } from "@/shared/components/loading-group";
import { Surface } from "@/shared/components/surface";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { tokens } from "@/shared/theme/tokens";
import { CollectionDestinationLinkSkeleton } from "./collection-destination-link";
import { collectionLayout } from "./collection-layout";
import { CollectionLinkSkeleton } from "./collection-link";

/** Match the heading and separate status without implying a lifecycle or outcome. */
export function CollectionHeadingSkeleton({
  width = "38%",
}: Readonly<{ width?: DimensionValue }>) {
  return (
    <View style={collectionLayout.heading}>
      <TextSkeleton role="navigation" width={width} />
      <TextSkeleton role="metadata" width="24%" />
    </View>
  );
}

/** Shows two decorative destination rows while the season catalogue is unknown. */
export function CollectionLoading({
  season = false,
}: Readonly<{ season?: boolean }>) {
  return (
    <LoadingGroup label="Chargement des collectes" style={styles.rows}>
      {season && <CollectionHeadingSkeleton width="56%" />}
      <CollectionDestinationLinkSkeleton />
      <CollectionDestinationLinkSkeleton />
    </LoadingGroup>
  );
}

/** Both providers start with catalogue evidence and a Bilan link above the discovered rows. */
export function SourceCatalogueLoading() {
  return (
    <LoadingGroup label="Chargement du catalogue">
      <View style={styles.summary}>
        <Surface raised style={styles.catalogue}>
          <CollectionHeadingSkeleton />
          <TextSkeleton role="metadata" width="64%" />
          <CollectionLinkSkeleton width="62%" />
        </Surface>
        <TextSkeleton role="navigation" width="54%" />
      </View>
      {[0, 1, 2].map((row) => (
        <Surface raised key={row} style={collectionLayout.catalogueRow}>
          <TextSkeleton width="65%" />
        </Surface>
      ))}
    </LoadingGroup>
  );
}

/** Reserves the common exact-label form while its season is loading. */
export function SeasonConfirmationLoading() {
  return (
    <LoadingGroup
      label="Chargement de la confirmation de saison"
      style={styles.rows}
    >
      <TextSkeleton width="85%" />
      <FieldSkeleton labelWidth="58%" />
      <ButtonPairSkeleton />
    </LoadingGroup>
  );
}

const styles = StyleSheet.create({
  rows: { gap: tokens.spacing.lg },
  summary: { gap: tokens.spacing.xl, marginBottom: tokens.spacing.sm },
  catalogue: { gap: tokens.spacing.sm },
});
