import type {
  SportingIdentityResponse,
  SportingDivisionResponse,
} from "../../../../.generated/schemas/index.zod";
import { useSportingLogo } from "../api/use-sporting-logo";
import { SportingMedia, type SportingMediaProps } from "../media";

/** Addressed sporting identity; public native artwork and explicit bypass share the owning resource guard. */
export type SportingLogoProps = Pick<
  SportingMediaProps,
  | "size"
  | "pendingPlaceholder"
  | "themedFallback"
  | "onArtworkSettled"
  | "renderWithAtmosphere"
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
