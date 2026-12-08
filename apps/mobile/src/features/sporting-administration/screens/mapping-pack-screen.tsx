import { useInfiniteQuery } from "@tanstack/react-query";
import { useRouter } from "expo-router";
import type { ReactNode } from "react";
import { StyleSheet, Text, View } from "react-native";
import type { MappingPoolResponse } from "../../../../.generated/schemas/index.zod";
import {
  AccessFeedback,
  isAccessLoading,
} from "@/features/access/components/access-feedback";
import {
  formatLabel,
  sportingGenderLabels,
} from "@/features/sporting/classification-presentation";
import { Button } from "@/shared/components/button";
import { ButtonSkeleton } from "@/shared/components/button-skeleton";
import { Page } from "@/shared/components/page";
import { PageReadState } from "@/shared/components/page-read-state";
import { StatusBadge } from "@/shared/components/status-badge";
import { Surface } from "@/shared/components/surface";
import { Skeleton } from "@/shared/components/skeleton";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { useSportingAuthority } from "../api/classification";
import { createMappingQueries } from "../api/mapping-queries";
import { MappingHeader } from "../components/mapping-header";
import { MappingList, MappingLoading } from "../components/mapping-list";
import { MappingRow } from "../components/mapping-row";

const loading = (
  <MappingLoading
    label="Chargement de la classification et des poules"
    header={<MappingPackHeaderSkeleton />}
  />
);

export function MappingPackScreen({ packId }: Readonly<{ packId: string }>) {
  const router = useRouter();
  const { colors } = useTheme();
  const authority = useSportingAuthority("classification");
  const query = useInfiniteQuery(createMappingQueries(authority).pack(packId));
  const pack = query.data?.pages[0]?.pack;
  const classification = pack?.defaultClassification;
  const subtitle = pack
    ? `${pack.seasonLabel} - ${pack.sourceLabel}`
    : undefined;
  if (!authority.enabled) {
    return (
      <Page header={<MappingHeader />}>
        <PageReadState pending={isAccessLoading(authority)}>
          <AccessFeedback {...authority} loadingContent={loading} />
        </PageReadState>
      </Page>
    );
  }

  return (
    <Page header={<MappingHeader title={pack?.label} subtitle={subtitle} />}>
      <MappingList<MappingPoolResponse>
        query={query}
        loading={loading}
        emptyLabel="Pas de poule dans ce pack"
        header={
          pack && (
            <MappingPackSections
              heading={
                <Text
                  accessibilityRole="header"
                  style={[tokens.typography.navigation, { color: colors.text }]}
                >
                  Poules ({pack.poolCount})
                </Text>
              }
            >
              <View style={styles.packTitle}>
                <Text
                  accessibilityRole="header"
                  style={[
                    tokens.typography.navigation,
                    styles.title,
                    { color: colors.text },
                  ]}
                >
                  Classification du pack
                </Text>
                <StatusBadge
                  label={classification ? "Classé" : "À classer"}
                  tone={classification ? "success" : "strong-warning"}
                />
              </View>
              {classification && (
                <View style={styles.classification}>
                  <Text
                    style={[tokens.typography.strong, { color: colors.text }]}
                  >
                    {classification.divisionName}
                  </Text>
                  <Text
                    style={[
                      tokens.typography.metadata,
                      { color: colors.secondaryText },
                    ]}
                  >
                    {formatLabel(classification.format)} -{" "}
                    {sportingGenderLabels[classification.gender]}
                  </Text>
                </View>
              )}
              <Text
                style={[
                  tokens.typography.metadata,
                  { color: colors.secondaryText },
                ]}
              >
                Les poules en mode « Du pack » reprennent ce réglage.
              </Text>
              <Button
                label={
                  classification
                    ? "Modifier la classification"
                    : "Classer le pack"
                }
                variant={classification ? "secondary" : "primary"}
                fullWidth
                onPress={() =>
                  router.push({
                    pathname: "/administration/classification/[kind]/[id]",
                    params: {
                      kind: "pack",
                      id: pack.id,
                      subtitle: `${pack.seasonLabel} - ${pack.label} - ${pack.sourceLabel}`,
                    },
                  })
                }
              />
            </MappingPackSections>
          )
        }
        renderItem={({ item: pool }) => {
          const effective = pool.effectiveClassification;
          return (
            <MappingRow
              label={pool.label}
              detail={
                effective
                  ? `${effective.divisionName} - ${formatLabel(effective.format)} - ${sportingGenderLabels[effective.gender]}`
                  : undefined
              }
              badges={[
                effective
                  ? {
                      label:
                        pool.mode === "custom" ? "Personnalisée" : "Du pack",
                      tone: "neutral",
                    }
                  : { label: "À classer", tone: "strong-warning" },
              ]}
              onPress={() => {
                if (pack) {
                  router.push({
                    pathname: "/administration/classification/[kind]/[id]",
                    params: {
                      kind: "pool",
                      id: pool.id,
                      title: pool.label,
                      subtitle: `${pack.seasonLabel} - ${pack.label} - ${pack.sourceLabel}`,
                    },
                  });
                }
              }}
            />
          );
        }}
      />
    </Page>
  );
}

function MappingPackHeaderSkeleton() {
  return (
    <MappingPackSections
      heading={<TextSkeleton role="navigation" width="30%" />}
    >
      <View style={styles.packTitle}>
        <View style={styles.title}>
          <TextSkeleton role="navigation" width="81%" />
        </View>
        <Skeleton width={72} height={tokens.size.icon.md} />
      </View>
      <TextSkeleton role="metadata" width="89%" />
      <ButtonSkeleton />
    </MappingPackSections>
  );
}

function MappingPackSections({
  children,
  heading,
}: Readonly<{ children: ReactNode; heading: ReactNode }>) {
  return (
    <View style={styles.sections}>
      <Surface raised style={styles.pack}>
        {children}
      </Surface>
      {heading}
    </View>
  );
}

const styles = StyleSheet.create({
  sections: { gap: tokens.spacing.xl, paddingBottom: tokens.spacing.sm },
  pack: { gap: tokens.spacing.sm },
  packTitle: {
    flexDirection: "row",
    gap: tokens.spacing.sm,
    alignItems: "center",
  },
  title: { flex: 1 },
  classification: { gap: tokens.spacing.xs },
});
