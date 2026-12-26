import { useContext, type ReactNode } from "react";
import { genderLabel, formatLabel } from "../classification-presentation";
import { SportingLink } from "../link";
import { ChevronRight } from "lucide-react-native";
import { StyleSheet, Text, View } from "react-native";
import type {
  SportingIdentityResponse,
  SportingClassificationResponse,
  SportingSeasonResponse,
  SportingDivisionResponse,
} from "../../../../.generated/schemas/index.zod";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { useSportingLogo } from "../api/use-sporting-logo";
import {
  SportingMedia,
  SportingCover,
  type SportingMediaProps,
} from "./sporting-media";
import Animated from "react-native-reanimated";
import { identityFact } from "@/shared/theme/finishes";
import { solidForeground } from "@/shared/theme/solid-foreground";
import { SportingIdentityRevealContext } from "./sporting-initial-composition";

/** Addressed sporting identity; public native artwork and explicit bypass share the owning resource guard. */
export type SportingLogoProps = Pick<
  SportingMediaProps,
  | "kind"
  | "size"
  | "nativeSize"
  | "presentation"
  | "pendingPlaceholder"
  | "onArtworkSettled"
  | "renderWithAtmosphere"
  | "atmosphere"
> & {
  identity: SportingIdentityResponse;
};

/** Native image failure keeps a readable identity; known resource restriction withdraws foreground and atmosphere. */
export function SportingLogo({
  identity,
  ...media
}: Readonly<SportingLogoProps>) {
  const logo = useSportingLogo(
    identity,
    media.kind,
    !!media.renderWithAtmosphere,
  );
  return (
    <SportingMedia key={identity.id} identity={identity} {...media} {...logo} />
  );
}

/** The match heading and team scores anchor the same halo to their logo slot. */
export function MatchLogo({
  haloTestID,
  ...logo
}: Readonly<
  Pick<SportingLogoProps, "identity" | "kind" | "size"> & {
    haloTestID?: string;
  }
>) {
  return (
    <SportingLogo
      {...logo}
      atmosphere={{ treatment: "crest", testID: haloTestID }}
      renderWithAtmosphere={(image, halo) => (
        <View style={styles.matchLogo}>
          {halo}
          {image}
        </View>
      )}
    />
  );
}

/** The contextual division crest and cover use the same admitted image. */
export function SportingCoveredLogo({
  division,
}: Readonly<{
  division: SportingDivisionResponse;
}>) {
  const logo = useSportingLogo(division, "division", true);
  return (
    <>
      {logo.uri && <SportingCover uri={logo.uri} primary={division.color} />}
      <SportingMedia identity={division} kind="division" {...logo} />
    </>
  );
}

interface IdentityLogoProps {
  identity: SportingIdentityResponse;
  kind: "club" | "team" | "pool";
  division?: SportingDivisionResponse;
  compact?: boolean;
  size?: number;
}

/** A pool uses the division's artwork, never the pool ID as an artwork source. */
export function IdentityLogo({
  identity,
  kind,
  division,
  compact,
  size = compact
    ? tokens.size.media.sportingCompact
    : tokens.size.media.sportingIdentity,
}: Readonly<IdentityLogoProps>) {
  const logo = kind === "pool" ? division : identity;
  if (!logo) {
    return (
      <SportingMedia
        identity={identity}
        kind="division"
        presentation="identity"
        size={size}
      />
    );
  }
  return (
    <SportingLogo
      identity={logo}
      kind={kind === "pool" ? "division" : kind}
      presentation="identity"
      size={size}
      pendingPlaceholder={compact ? "skeleton" : "fallback"}
    />
  );
}

/** Only the background leans. Division labels stay on one line in both headers. */
export function IdentityBadge({
  label,
  variant = "fact",
  color,
}: Readonly<{
  label: string;
  variant?: "division" | "compact" | "fact" | "neutral" | "club" | "value";
  color?: string;
}>) {
  const { colors, scheme } = useTheme();
  const compact = variant === "compact";
  const club = variant === "club";
  const division = variant === "division" || compact;
  const fact = variant === "neutral" ? colors.subtle : identityFact[scheme];
  const backgroundColor = color ?? (club ? colors.inverse : fact);
  const ink = color
    ? solidForeground(color)
    : club
      ? colors.onInverse
      : colors.text;
  return (
    <View
      pointerEvents="none"
      style={[
        styles.badge,
        compact && styles.compact,
        variant === "value" && styles.value,
      ]}
    >
      <View style={[styles.slant, { backgroundColor }]} />
      <Text
        accessibilityLabel={label}
        numberOfLines={division ? 1 : undefined}
        ellipsizeMode="tail"
        style={[
          styles.label,
          division && tokens.typography.strong,
          variant === "value" && tokens.typography.title,
          compact && styles.small,
          { color: ink },
        ]}
      >
        {label}
      </Text>
      {club && (
        <ChevronRight
          accessible={false}
          size={tokens.size.icon.sm}
          color={ink}
        />
      )}
    </View>
  );
}

export interface SportingIdentityProps {
  identity: SportingIdentityResponse;
  kind: "club" | "team" | "pool";
  classification?: SportingClassificationResponse;
  season?: SportingSeasonResponse;
  subtitle?: string;
  clubId?: string;
  children?: ReactNode;
}

/** A single centered column sizes itself to the known facts and the user's text size. */
export function SportingIdentity({
  identity,
  kind,
  classification,
  season,
  subtitle,
  clubId,
  children,
}: Readonly<SportingIdentityProps>) {
  const { colors } = useTheme();
  const revealStyle = useContext(SportingIdentityRevealContext);
  const division = classification?.division;
  const facts =
    kind === "club"
      ? [subtitle]
      : [
          season?.label,
          formatLabel(classification?.format),
          genderLabel(classification?.gender),
        ];
  return (
    <Animated.View pointerEvents="box-none" style={revealStyle}>
      <View pointerEvents="box-none" style={styles.column}>
        <View pointerEvents="none" style={styles.details}>
          <IdentityLogo identity={identity} kind={kind} division={division} />
          {division && (
            <IdentityBadge
              label={division.name}
              variant="division"
              color={division.color}
            />
          )}
          <Text
            accessibilityRole="header"
            style={[styles.name, { color: colors.text }]}
          >
            {identity.name}
          </Text>
          {facts.some(Boolean) && (
            <View style={styles.facts}>
              {facts.map(
                (label) =>
                  label && (
                    <IdentityBadge
                      key={label}
                      label={label}
                      variant={division ? "fact" : "neutral"}
                    />
                  ),
              )}
            </View>
          )}
          {kind === "pool" && !!subtitle && (
            <Text style={[styles.support, { color: colors.text }]}>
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
            <IdentityBadge variant="club" label="Le club" />
          </SportingLink>
        )}
      </View>
      {children ?? (
        <View
          pointerEvents="none"
          style={[styles.join, { backgroundColor: colors.solidCanvas }]}
        />
      )}
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  matchLogo: { alignItems: "center", flexShrink: 1 },
  column: {
    alignItems: "center",
    paddingHorizontal: tokens.spacing.screen,
    paddingBottom: tokens.spacing.lg,
  },
  details: {
    alignItems: "center",
    gap: tokens.spacing.tight,
    maxWidth: "100%",
  },
  name: { ...tokens.typography.headingXl, textAlign: "center" },
  support: { ...tokens.typography.metadata, textAlign: "center" },
  facts: {
    flexDirection: "row",
    flexWrap: "wrap",
    justifyContent: "center",
    gap: tokens.spacing.sm,
  },
  badge: {
    flexDirection: "row",
    alignItems: "center",
    maxWidth: "100%",
    minHeight: tokens.size.icon.lg,
    paddingHorizontal: tokens.spacing.compact,
    paddingVertical: tokens.spacing.optical,
    gap: tokens.spacing.xs,
  },
  slant: {
    ...StyleSheet.absoluteFill,
    borderRadius: tokens.radius.media,
    transform: [{ skewX: "-6deg" }],
  },
  label: { ...tokens.typography.label, flexShrink: 1, textAlign: "center" },
  value: {
    paddingHorizontal: tokens.spacing.tight,
    paddingVertical: tokens.spacing.tight,
  },
  compact: {
    alignSelf: "flex-start",
    paddingHorizontal: tokens.spacing.sm,
    minHeight: tokens.size.icon.sm,
    paddingVertical: 0,
  },
  small: {
    ...tokens.typography.navigationLabel,
    fontFamily: tokens.typography.strong.fontFamily,
  },
  clubTarget: {
    minHeight: tokens.touch.minimum,
    minWidth: tokens.touch.minimum,
    justifyContent: "center",
  },
  join: {
    height: tokens.radius.panel,
    borderTopLeftRadius: tokens.radius.panel,
    borderTopRightRadius: tokens.radius.panel,
  },
});
