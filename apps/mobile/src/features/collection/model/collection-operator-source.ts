import { Globe, Trophy, type LucideIcon } from "lucide-react-native";
import {
  CollectionProviderEnum,
  type CollectionResultSourceResponse,
  type SourceCataloguePackResponse,
  type SourceCatalogueResponse,
} from "../../../../.generated/schemas/index.zod";

export type SourceCatalogueFocus = Pick<
  CollectionResultSourceResponse,
  "packId" | "poolId" | "phaseReference"
>;

export type CatalogueRow =
  SourceCataloguePackResponse | { id: string; label: string };

export const collectionOperatorSources: Record<
  CollectionProviderEnum,
  {
    label: string;
    detail: string;
    icon: LucideIcon;
    groupByScope: boolean;
    defaultHeading: string;
    catalogue: (
      source: SourceCatalogueResponse,
      focus: SourceCatalogueFocus,
    ) => {
      rows: CatalogueRow[];
      focusId?: string;
      heading: string;
      emptyTitle: string;
    };
  }
> = {
  ffvb: {
    label: "FFVB",
    detail: "National, régional et départemental",
    icon: Globe,
    groupByScope: true,
    defaultHeading: "Autres sources",
    catalogue: ({ packs }, { packId }) => ({
      rows: packs,
      focusId: packId,
      heading: `Packs découverts (${packs.length})`,
      emptyTitle: "Pas encore de pack découvert",
    }),
  },
  lnv: {
    label: "LNV",
    detail: "Les trois championnats professionnels",
    icon: Trophy,
    groupByScope: false,
    defaultHeading: "Championnats",
    catalogue: ({ phases }, { phaseReference }) => ({
      rows: phases.map(({ reference, label }) => ({
        id: reference,
        label: label ?? `Phase ${reference}`,
      })),
      focusId: phaseReference,
      heading: "Phases découvertes",
      emptyTitle: "Pas encore de phase découverte",
    }),
  },
};

/** Closure covers the same providers, in the same order, as the season menu. */
export const seasonProviderNames = CollectionProviderEnum.options
  .map((provider) => collectionOperatorSources[provider].label)
  .join(" et ");

export function collectionProviderSubtitle(
  provider: CollectionProviderEnum,
  seasonLabel?: string,
) {
  const { label } = collectionOperatorSources[provider];
  return seasonLabel ? `${label}  ${seasonLabel}` : label;
}
