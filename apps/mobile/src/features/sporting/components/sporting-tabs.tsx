import { useContext, type ReactNode } from "react";
import { ChevronRight } from "lucide-react-native";
import { StyleSheet, Text, View } from "react-native";
import Animated from "react-native-reanimated";
import type {
  SportingClassificationResponse,
  SportingIdentityResponse,
  SportingSeasonResponse,
} from "../../../../.generated/schemas/index.zod";
import { PresentationEntry } from "@/features/sporting-administration/entry";
import { compactTarget } from "@/shared/components/control-styles";
import { PageHeader } from "@/shared/components/page-header";
import { PagedTabs, type PagedTabsProps } from "@/shared/components/paged-tabs";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { formatLabel, genderLabel } from "../classification-presentation";
import { SportingLink } from "../link";
import { divisionTextColor } from "../presentation";
import { SportingCrest } from "./sporting-identity";
import { SportingIdentityRevealContext } from "./sporting-initial-composition";

type SportingTabsProps = Pick<
  PagedTabsProps,
  "selected" | "onSelect" | "tabs"
> & {
  kind: "team" | "pool" | "club";
  identity: SportingIdentityResponse;
  classification?: SportingClassificationResponse;
  season?: SportingSeasonResponse;
  subtitle?: string;
  clubId?: string;
  follow?: ReactNode;
};

/** One admitted identity supplies both sizes, the navigation tint and the exact edit target. */
export function SportingTabs({
  kind,
  identity,
  classification,
  season,
  subtitle,
  clubId,
  follow,
  ...pager
}: Readonly<SportingTabsProps>) {
  const { colors } = useTheme();
  const reveal = useContext(SportingIdentityRevealContext);
  const division = classification?.division;
  const crest = { kind, identity, division };
  const attributes = [
    genderLabel(classification?.gender),
    formatLabel(classification?.format),
    season?.label,
  ].filter(Boolean);
  const backgroundImage =
    kind === "club"
      ? colors.sporting.club
      : division && colors.sporting.division;
  const attributeColor = division ? colors.sporting.attribute : colors.subtle;
  return (
    <PagedTabs
      {...pager}
      contextColor={division?.color}
      expandedBackground={
        backgroundImage
          ? { backgroundColor: division?.color, backgroundImage }
          : undefined
      }
      header={
        <PageHeader
          title={identity.name}
          subtitle={division?.name}
          subtitleBackgroundColor={division?.color}
          titleArtwork={
            <SportingCrest
              {...crest}
              size={tokens.sporting.identity.compactLogo}
              pendingPlaceholder="skeleton"
            />
          }
          action={<PresentationEntry target={{ kind, id: identity.id }} />}
        />
      }
      collapsibleHeader={
        <Animated.View pointerEvents="box-none" style={reveal}>
          <View pointerEvents="none" style={styles.identity}>
            <SportingCrest
              {...crest}
              size={tokens.sporting.identity.logo}
              themedFallback
            />
            <Text
              accessibilityRole="header"
              style={[styles.name, { color: colors.text }]}
            >
              {identity.name}
            </Text>
            {division && (
              <Text
                numberOfLines={1}
                accessibilityLabel={division.name}
                style={[
                  styles.badge,
                  styles.division,
                  {
                    backgroundColor: division.color,
                    color: divisionTextColor(division.color),
                  },
                ]}
              >
                {division.name}
              </Text>
            )}
            {attributes.length > 0 && (
              <View style={styles.attributes}>
                {attributes.map((label) => (
                  <Text
                    key={label}
                    style={[
                      styles.badge,
                      { color: colors.text, backgroundColor: attributeColor },
                    ]}
                  >
                    {label}
                  </Text>
                ))}
              </View>
            )}
            {!!subtitle && (
              <Text
                style={[
                  kind === "club"
                    ? [styles.badge, { backgroundColor: attributeColor }]
                    : styles.subtitle,
                  { color: colors.text },
                ]}
              >
                {subtitle}
              </Text>
            )}
          </View>
          {clubId && (
            <SportingLink
              kind="club"
              id={clubId}
              label="Le club"
              style={[compactTarget, styles.clubTarget]}
            >
              <View style={styles.link}>
                <View
                  style={[
                    styles.linkSurface,
                    { backgroundColor: colors.accentPrimary },
                  ]}
                />
                <Text
                  style={[
                    tokens.typography.sportingDetail,
                    styles.linkLabel,
                    { color: colors.onAccent },
                  ]}
                >
                  Le club
                </Text>
                <ChevronRight
                  accessible={false}
                  color={colors.onAccent}
                  size={tokens.size.icon.sm}
                />
              </View>
            </SportingLink>
          )}
          {follow ? (
            <View pointerEvents="box-none" style={styles.follow}>
              <View
                pointerEvents="none"
                style={[
                  styles.join,
                  styles.lowerHalf,
                  { backgroundColor: colors.page },
                ]}
              />
              <View style={[styles.curve, { backgroundColor: colors.page }]}>
                {follow}
              </View>
            </View>
          ) : (
            <View
              pointerEvents="none"
              style={[
                styles.join,
                styles.level,
                { backgroundColor: colors.page },
              ]}
            />
          )}
        </Animated.View>
      }
    />
  );
}

const styles = StyleSheet.create({
  identity: {
    alignItems: "center",
    paddingHorizontal: tokens.spacing.lg,
    paddingBottom: tokens.spacing.xs,
    gap: tokens.spacing.sm,
  },
  name: {
    ...tokens.typography.sportingTitle,
    marginTop: tokens.spacing.xs,
    textAlign: "center",
  },
  attributes: {
    flexDirection: "row",
    flexWrap: "wrap",
    justifyContent: "center",
    gap: tokens.spacing.sm,
  },
  badge: {
    ...tokens.typography.sportingDetail,
    maxWidth: "100%",
    overflow: "hidden",
    borderRadius: tokens.radius.badge,
    paddingHorizontal: tokens.spacing.sm,
    paddingVertical: tokens.spacing.xs,
    transform: tokens.slant,
    textAlign: "center",
  },
  division: {
    ...tokens.typography.strong,
    paddingHorizontal: tokens.spacing.md,
    paddingVertical: tokens.sporting.identity.divisionInset,
  },
  subtitle: { ...tokens.typography.strong, textAlign: "center" },
  clubTarget: { alignSelf: "center" },
  link: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.xs,
    paddingVertical: tokens.spacing.xs,
    paddingHorizontal: tokens.spacing.md,
  },
  linkSurface: {
    ...StyleSheet.absoluteFill,
    borderRadius: tokens.radius.badge,
    transform: tokens.slant,
  },
  linkLabel: { flexShrink: 1, transform: tokens.slant },
  follow: {
    alignItems: "center",
    paddingHorizontal: tokens.spacing.lg,
    marginTop: tokens.spacing.sm,
  },
  level: { height: tokens.spacing.lg, marginTop: tokens.spacing.lg },
  join: {
    borderTopLeftRadius: tokens.radius.panel,
    borderTopRightRadius: tokens.radius.panel,
  },
  lowerHalf: {
    position: "absolute",
    left: 0,
    right: 0,
    bottom: 0,
    top: "50%",
  },
  curve: {
    borderRadius: tokens.radius.full,
    padding: tokens.spacing.sm,
    maxWidth: "100%",
  },
});
