import { useContext, type ReactNode } from "react";
import { ChevronRight } from "lucide-react-native";
import { StyleSheet, Text, View } from "react-native";
import Animated from "react-native-reanimated";
import Svg, { Path } from "react-native-svg";
import type {
  SportingClassificationResponse,
  SportingIdentityResponse,
  SportingSeasonResponse,
} from "../../../../.generated/schemas/index.zod";
import { PresentationEntry } from "@/features/sporting-administration/entry";
import { compactButtonTarget } from "@/shared/components/control-styles";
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
  const ink = division ? colors.sporting.ink : colors.text;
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
              style={[styles.name, { color: ink }]}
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
                      { color: ink, backgroundColor: attributeColor },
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
                  { color: ink },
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
              style={styles.clubTarget}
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
            <View
              pointerEvents="box-none"
              style={[styles.follow, !clubId && styles.beforeFollow]}
            >
              <View
                pointerEvents="none"
                style={[
                  styles.join,
                  styles.lowerHalf,
                  { backgroundColor: colors.page },
                ]}
              />
              <View style={styles.followInset}>
                <View
                  pointerEvents="none"
                  style={[styles.curve, { backgroundColor: colors.page }]}
                >
                  <FollowShoulder color={colors.page} />
                  <FollowShoulder color={colors.page} right />
                </View>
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

/** Mirror the short concave join at each end, independently of the count width. */
function FollowShoulder({
  color,
  right,
}: Readonly<{ color: string; right?: boolean }>) {
  return (
    <Svg
      width={23}
      height={15}
      style={[styles.shoulder, right ? styles.right : styles.left]}
    >
      <Path fill={color} d="M0 14C13 14 15 9 20 0H23V15H0Z" />
    </Svg>
  );
}

const styles = StyleSheet.create({
  identity: {
    alignItems: "center",
    paddingHorizontal: tokens.sporting.identity.inset,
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
    gap: tokens.spacing.tight,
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
    lineHeight: tokens.typography.label.lineHeight,
    paddingHorizontal: tokens.spacing.md,
    paddingVertical: tokens.sporting.identity.divisionInset,
  },
  subtitle: { ...tokens.typography.strong, textAlign: "center" },
  // The gaps belong to the touch target so its native minimum never shifts the visible badge.
  clubTarget: {
    alignSelf: "center",
    minHeight: tokens.touch.minimum,
    paddingTop: tokens.spacing.sm,
    paddingBottom: tokens.sporting.identity.followGap,
  },
  link: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.xs,
    paddingVertical: tokens.sporting.identity.linkInset,
    paddingLeft: tokens.spacing.md,
    paddingRight: tokens.spacing.sm,
  },
  linkSurface: {
    ...StyleSheet.absoluteFill,
    borderRadius: tokens.radius.sm,
    transform: tokens.slant,
  },
  linkLabel: { flexShrink: 1, transform: tokens.slant },
  follow: {
    alignItems: "center",
    paddingHorizontal: tokens.spacing.lg,
  },
  beforeFollow: { marginTop: tokens.sporting.identity.followGap },
  level: { height: tokens.spacing.lg, marginTop: tokens.spacing.xl },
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
    marginTop: 1,
  },
  followInset: {
    paddingHorizontal: tokens.sporting.identity.followRim,
    paddingVertical:
      tokens.sporting.identity.followRim - compactButtonTarget.paddingVertical,
    maxWidth: "100%",
  },
  curve: { ...StyleSheet.absoluteFill, borderRadius: tokens.radius.full },
  shoulder: { position: "absolute", top: "50%", marginTop: -13 },
  left: { left: -16.5 },
  right: { right: -16.5, transform: [{ scaleX: -1 }] },
});
