import { StyleSheet, View } from "react-native";
import {
  ButtonPairSkeleton,
  ButtonSkeleton,
} from "@/shared/components/button-skeleton";
import { FieldSkeleton } from "@/shared/components/form-loading";
import { LoadingGroup } from "@/shared/components/loading-group";
import { Skeleton } from "@/shared/components/skeleton";
import { Surface } from "@/shared/components/surface";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { tokens } from "@/shared/theme/tokens";
import {
  VersionPlatformSummary,
  versionPlatformLayout,
} from "./version-platform-summary";

/** Reserves the status, the saved screen editor and its image preview without implying maintenance is active. */
export function MaintenanceLoading() {
  return (
    <LoadingGroup
      label="Chargement des réglages de maintenance"
      style={styles.stack}
    >
      <Surface style={styles.stack}>
        <View style={styles.controlHeading}>
          <Skeleton
            width={tokens.size.icon.lg}
            height={tokens.size.icon.lg}
            shape="rectangle"
          />
          <View style={styles.state}>
            <TextSkeleton width="70%" />
            <TextSkeleton role="metadata" width={72} />
          </View>
        </View>
        <TextSkeleton width="68%" />
        <TextSkeleton width="86%" />
        <ButtonSkeleton />
      </Surface>
      <Surface style={styles.stack}>
        <TextSkeleton role="heading" width={152} />
        <FieldSkeleton labelWidth={150} height={96} />
        <View style={styles.field}>
          <FieldSkeleton labelWidth={94} />
          <TextSkeleton role="metadata" width="84%" />
        </View>
        <Skeleton height={96} radius={tokens.media.radius.profile} />
        <ButtonPairSkeleton adaptive />
      </Surface>
    </LoadingGroup>
  );
}

/** Preserves the closed platform disclosures and the shared editor's two action slots. */
export function ApplicationVersionsLoading() {
  return (
    <LoadingGroup
      label="Chargement des réglages de versions"
      style={styles.stack}
    >
      <View style={versionPlatformLayout.list}>
        <PlatformLoading nameWidth={24} />
        <PlatformLoading nameWidth={44} />
      </View>
      <Surface style={styles.stack}>
        <TextSkeleton role="heading" width={152} />
        <View style={styles.field}>
          <FieldSkeleton labelWidth={100} height={96} />
          <TextSkeleton role="metadata" width="74%" />
        </View>
        <ButtonPairSkeleton adaptive />
      </Surface>
    </LoadingGroup>
  );
}

function PlatformLoading({ nameWidth }: Readonly<{ nameWidth: number }>) {
  return (
    <Surface style={versionPlatformLayout.card}>
      <VersionPlatformSummary
        chevron={
          <Skeleton width={tokens.size.icon.md} height={tokens.size.icon.md} />
        }
      >
        <TextSkeleton width={nameWidth} />
        <TextSkeleton width={56} role="metadata" />
      </VersionPlatformSummary>
    </Surface>
  );
}

const styles = StyleSheet.create({
  stack: { gap: tokens.layout.form.gap },
  field: { gap: tokens.layout.form.labelGap },
  controlHeading: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.compact,
  },
  state: { flex: 1, gap: tokens.spacing.sm },
});
