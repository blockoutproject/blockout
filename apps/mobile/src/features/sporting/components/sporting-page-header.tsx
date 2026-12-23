import { PageHeader } from "@/shared/components/page-header";
import {
  IdentityBadge,
  IdentityLogo,
  type SportingIdentityProps,
} from "./sporting-identity";
import { PresentationEntry } from "@/features/sporting-administration/entry";
import { usePagedTabCollapseProgress } from "@/shared/components/paged-tab-context";

/** Native collapse reveals the logo and available division with authorized editing still reachable. */
export function SportingPageHeader({
  identity,
  kind,
  classification,
}: Readonly<SportingIdentityProps>) {
  const division = classification?.division;
  const progress = usePagedTabCollapseProgress();
  return (
    <PageHeader
      sportingIdentity
      title={identity.name}
      subtitle={
        division && {
          label: division.name,
          content: (
            <IdentityBadge
              label={division.name}
              variant="compact"
              color={division.color}
            />
          ),
        }
      }
      revealProgress={progress}
      titleArtwork={
        <IdentityLogo
          identity={identity}
          kind={kind}
          division={division}
          compact
        />
      }
      action={<PresentationEntry target={{ kind, id: identity.id }} />}
    />
  );
}
