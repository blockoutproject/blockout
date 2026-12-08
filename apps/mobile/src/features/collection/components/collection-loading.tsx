import { StyleSheet } from "react-native";
import { ButtonSkeleton } from "@/shared/components/button-skeleton";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { LoadingGroup } from "@/shared/components/loading-group";
import { FieldSkeleton } from "@/shared/components/form-loading";
import { tokens } from "@/shared/theme/tokens";
import { CollectionDestinationLinkSkeleton } from "./collection-destination-link";

/** Shows two decorative destination rows while the season catalogue is unknown. */
export function CollectionLoading() {
  return (
    <LoadingGroup label="Chargement des collectes" style={styles.rows}>
      <CollectionDestinationLinkSkeleton />
      <CollectionDestinationLinkSkeleton />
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
      <ButtonSkeleton />
      <ButtonSkeleton />
    </LoadingGroup>
  );
}

const styles = StyleSheet.create({ rows: { gap: tokens.spacing.lg } });
