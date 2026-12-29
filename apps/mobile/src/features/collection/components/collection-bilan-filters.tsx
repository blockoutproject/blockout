import { useQueries } from "@tanstack/react-query";
import { usePreventRemove } from "expo-router";
import { Database, Layers, ListChecks } from "lucide-react-native";
import { useState } from "react";
import {
  CollectionOutcomeEnum,
  type CollectionProviderEnum,
  type CollectionStageEnum,
} from "../../../../.generated/schemas/index.zod";
import { AccessFeedback } from "@/features/access/admission";
import {
  FilterChoicesLoading,
  FilterField,
  FilterSheetForm,
  FilterSheetLoading,
} from "@/shared/components/filter-sheet-form";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { SelectionList } from "@/shared/components/selection-list";
import { Sheet, SheetContent } from "@/shared/components/sheet";
import {
  createCollectionQueries,
  type CollectionResultCriteria,
} from "../api/collection-queries";
import { useCollectionAuthority } from "../api/use-collection-season";
import {
  outcomeLabels,
  stageLabels,
} from "../model/collection-result-presentation";

type FilterDraft = Omit<CollectionResultCriteria, "query">;

const seasonStages: readonly CollectionStageEnum[] = [
  "discovery",
  "calendar",
  "details",
  "standings",
  "logo",
];
const stageOptions = seasonStages.map((value) => ({
  value,
  label: stageLabels[value],
}));
const statusOptions = CollectionOutcomeEnum.options.map((value) => ({
  value,
  label: outcomeLabels[value],
}));

export interface CollectionBilanFiltersProps {
  competition?: Readonly<{
    seasonId: string;
    provider: CollectionProviderEnum;
  }>;
  initial: CollectionResultCriteria;
  onApply: (criteria: CollectionResultCriteria) => void;
  onClose: () => void;
}

/** The sheet owns its unapplied values. Source choices come from the current provider's retained bindings. */
export function CollectionBilanFilters({
  competition,
  initial,
  onApply,
  onClose,
}: Readonly<CollectionBilanFiltersProps>) {
  const authority = useCollectionAuthority();
  const { query, ...initialDraft } = initial;
  const [choice, setChoice] = useState<keyof FilterDraft>();
  const closeChoice = () => setChoice(undefined);
  usePreventRemove(authority.enabled && choice !== undefined, closeChoice);
  const [draft, setDraft] = useState(initialDraft);
  const queries = competition
    ? [
        {
          ...createCollectionQueries(authority).sources(competition.seasonId),
          enabled:
            authority.enabled && (choice === "sourceId" || !!draft.sourceId),
        },
      ]
    : [];
  const [sources] = useQueries({ queries });
  const sourceChoices =
    sources?.data?.items.filter(
      (source) => source.provider === competition?.provider,
    ) ?? [];
  const fields = {
    status: {
      label: "Statut",
      icon: ListChecks,
      all: "Tous les statuts",
      options: statusOptions,
    },
    sourceId: {
      label: "Source",
      icon: Database,
      all: "Toutes les sources",
      options: sourceChoices.map(({ id, label }) => ({ value: id, label })),
    },
    stage: {
      label: "Étape",
      icon: Layers,
      all: "Toutes les étapes",
      options: stageOptions,
    },
  };

  function renderContent() {
    if (!authority.enabled) {
      return (
        <AccessFeedback
          {...authority}
          loadingContent={<FilterSheetLoading count={competition ? 3 : 1} />}
        />
      );
    }
    if (!choice) {
      return (
        <FilterSheetForm
          onApply={() => onApply({ ...draft, query })}
          onReset={() => setDraft({})}
        >
          <FilterField
            label={fields.status.label}
            icon={fields.status.icon}
            value={
              draft.status ? outcomeLabels[draft.status] : fields.status.all
            }
            onPress={() => setChoice("status")}
          />
          {competition && (
            <>
              <FilterField
                label={fields.sourceId.label}
                icon={fields.sourceId.icon}
                value={
                  draft.sourceId
                    ? (sourceChoices.find(
                        (source) => source.id === draft.sourceId,
                      )?.label ?? "Source sélectionnée")
                    : fields.sourceId.all
                }
                onPress={() => setChoice("sourceId")}
              />
              <FilterField
                label={fields.stage.label}
                icon={fields.stage.icon}
                value={
                  draft.stage ? stageLabels[draft.stage] : fields.stage.all
                }
                onPress={() => setChoice("stage")}
              />
            </>
          )}
        </FilterSheetForm>
      );
    }
    if (
      choice === "sourceId" &&
      sources &&
      (!sources.data || hasReadError(sources))
    ) {
      return (
        <ReadFeedback
          query={sources}
          loadingContent={
            <FilterChoicesLoading label="Chargement des sources" />
          }
        />
      );
    }
    const field = fields[choice];
    return (
      <SelectionList
        variant="open"
        icon={field.icon}
        options={[{ value: undefined, label: field.all }, ...field.options]}
        selected={draft[choice]}
        onSelect={(value) => {
          setDraft((current) => ({ ...current, [choice]: value }));
          setChoice(undefined);
        }}
      />
    );
  }

  return (
    <Sheet
      back={!!choice}
      title={choice ? fields[choice].label : "Filtres"}
      onClose={choice ? closeChoice : onClose}
    >
      <SheetContent compact>{renderContent()}</SheetContent>
    </Sheet>
  );
}
