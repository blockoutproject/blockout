import { StyleSheet, View } from "react-native";
import type {
  SportingIdentityResponse,
  SportingDivisionResponse,
} from "../../../../.generated/schemas/index.zod";
import { useSportingLogo } from "../api/use-sporting-logo";
import {
  SportingMedia,
  SportingCover,
  type SportingMediaProps,
} from "../media";

/** Addressed sporting identity; public native artwork and explicit bypass share the owning resource guard. */
export type SportingLogoProps = Pick<
  SportingMediaProps,
  | "size"
  | "pendingPlaceholder"
  | "themedFallback"
  | "onArtworkSettled"
  | "renderWithAtmosphere"
  | "atmosphere"
> & {
  identity: SportingIdentityResponse;
  kind: "club" | "team" | "division";
};

/** Native image failure keeps a readable identity; known resource restriction withdraws foreground and atmosphere. */
export function SportingLogo({
  identity,
  kind,
  ...media
}: Readonly<SportingLogoProps>) {
  const logo = useSportingLogo(identity, kind, !!media.renderWithAtmosphere);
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
      <SportingMedia identity={division} {...logo} />
    </>
  );
}

/** Pools use their division crest. An absent division never starts a logo read. */
export function SportingCrest({
  kind,
  identity,
  division,
  ...media
}: Readonly<
  Pick<
    SportingLogoProps,
    "size" | "pendingPlaceholder" | "themedFallback" | "identity"
  > & {
    kind: "club" | "team" | "pool";
    division?: SportingDivisionResponse;
  }
>) {
  if (kind !== "pool") {
    return <SportingLogo identity={identity} kind={kind} {...media} />;
  }
  return division ? (
    <SportingLogo identity={division} kind="division" {...media} />
  ) : (
    <SportingMedia identity={identity} {...media} />
  );
}

const styles = StyleSheet.create({
  matchLogo: { alignItems: "center", flexShrink: 1 },
});
