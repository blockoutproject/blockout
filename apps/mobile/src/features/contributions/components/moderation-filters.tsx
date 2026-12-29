import { usePreventRemove, useRouter } from "expo-router";
import { CalendarDays, Link2, Tv } from "lucide-react-native";
import { useEffect, useState } from "react";
import { useForm, useWatch } from "react-hook-form";
import { Text } from "react-native";
import {
  StreamModerationFilterEnum,
  StreamPlatformEnum,
} from "../../../../.generated/schemas/index.zod";
import { AccountSessionFeedback } from "@/features/accounts/current-account";
import {
  FilterChoicesLoading,
  FilterField,
  FilterSheetForm,
  FilterSheetLoading,
} from "@/shared/components/filter-sheet-form";
import { ReadFeedback } from "@/shared/components/read-feedback";
import { SelectionList } from "@/shared/components/selection-list";
import { Sheet, SheetContent } from "@/shared/components/sheet";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import {
  useModerationQueue,
  type ModerationFilters as Filters,
} from "../api/moderation";
import {
  contributionStateLabels,
  streamPlatformLabels,
} from "../model/moderation-presentation";
import { moderationTab } from "../model/moderation-route-filters";

const fields = {
  seasonId: { label: "Saison", icon: CalendarDays },
  platform: { label: "Plateforme", icon: Tv },
  state: { label: "État du lien", icon: Link2 },
};

const stateLabels = {
  ...contributionStateLabels,
  "to-review": "À traiter",
  all: "Tous",
};
const stateOptions = (
  [
    "to-review",
    "all",
    "active",
    "pending",
    "hidden",
    "rejected",
    "cancelled",
    "withdrawn",
    "replaced",
    "superseded",
  ] as const
).map((value) => ({ value, label: stateLabels[value] }));

/** Current committed route criteria initialize only this contextual sheet's local RHF draft. */
export interface ModerationFiltersProps {
  initial: Filters;
}

/** Selects private criteria with existing F13 controls; F05 recovers the session before private choices load. */
export function ModerationFilters({
  initial,
}: Readonly<ModerationFiltersProps>) {
  const router = useRouter();
  const { colors } = useTheme();
  const reading = useModerationQueue({ state: "all" });
  const seasons = reading.query.data?.pages[0]?.seasons ?? [];
  const { control, setValue, reset, handleSubmit, getValues } =
    useForm<Filters>({
      defaultValues: initial,
    });
  const values = useWatch({ control });
  const state = values.state ?? "to-review";
  // Like search, reconcile only a disappeared canonical season; other draft criteria survive rereads.
  useEffect(() => {
    if (!reading.query.data) {
      return;
    }
    const available = reading.query.data.pages[0]?.seasons ?? [];
    const seasonId = getValues("seasonId");
    if (seasonId && !available.some((season) => season.id === seasonId)) {
      setValue("seasonId", undefined, { shouldDirty: true });
    }
  }, [reading.query.data, getValues, setValue]);
  const [choice, setChoice] = useState<keyof typeof fields>();
  const loading = choice ? (
    <FilterChoicesLoading />
  ) : (
    <FilterSheetLoading label="Chargement des filtres des liens" count={3} />
  );
  const closeChoice = () => setChoice(undefined);
  usePreventRemove(reading.canRetain && choice !== undefined, closeChoice);

  /** Builds only the selected contextual filter choices. */
  function choiceOptions() {
    if (choice === "seasonId") {
      return [
        { value: "", label: "Toutes les saisons" },
        ...seasons.map((season) => ({
          value: season.id,
          label: season.label,
        })),
      ];
    }
    if (choice === "platform") {
      return [
        { value: "", label: "Toutes les plateformes" },
        ...Object.entries(streamPlatformLabels).map(([value, label]) => ({
          value,
          label,
        })),
      ];
    }
    return stateOptions;
  }

  /** Applies only the user's explicit sheet draft, preserving literal search text. */
  function apply(filters: Filters) {
    router.dismissTo({
      pathname: "/administration/stream-links",
      params: {
        query: filters.query ?? "",
        seasonId: filters.seasonId ?? "",
        platform: filters.platform ?? "",
        state: filters.state ?? "to-review",
      },
    });
  }

  /** Recovers private-read admission before rendering the current filter draft. */
  function renderFilterContent() {
    if (reading.session.status !== "authenticated") {
      return <AccountSessionFeedback loadingContent={loading} />;
    }
    if (!reading.canRetain && reading.account.isSuccess) {
      return (
        <Text style={[tokens.typography.body, { color: colors.text }]}>
          La modération des liens vidéo n’est pas autorisée.
        </Text>
      );
    }
    if (
      !reading.canRetain ||
      !reading.query.data ||
      reading.query.isError ||
      reading.account.isError
    ) {
      const read =
        reading.account.isError || reading.account.isPending
          ? reading.account
          : reading.query;
      return (
        <ReadFeedback
          loadingContent={loading}
          query={read}
          onRetry={() => read.refetch({ cancelRefetch: false })}
        />
      );
    }
    if (choice) {
      return (
        <SelectionList
          variant="open"
          icon={fields[choice].icon}
          options={choiceOptions()}
          selected={choice === "state" ? state : (values[choice] ?? "")}
          onSelect={(value) => {
            if (choice === "platform") {
              setValue(
                "platform",
                value ? StreamPlatformEnum.parse(value) : undefined,
              );
            } else if (choice === "state") {
              setValue("state", StreamModerationFilterEnum.parse(value));
            } else {
              setValue("seasonId", value || undefined);
            }
            setChoice(undefined);
          }}
        />
      );
    }
    return (
      <FilterSheetForm
        onApply={() => void handleSubmit(apply)()}
        onReset={() =>
          reset({ query: initial.query, state: moderationTab(initial.state) })
        }
      >
        <FilterField
          {...fields.seasonId}
          value={
            seasons.find((season) => season.id === values.seasonId)?.label ??
            "Toutes les saisons"
          }
          onPress={() => setChoice("seasonId")}
        />
        <FilterField
          {...fields.platform}
          value={
            values.platform
              ? streamPlatformLabels[values.platform]
              : "Toutes les plateformes"
          }
          onPress={() => setChoice("platform")}
        />
        <FilterField
          {...fields.state}
          value={
            state === "all"
              ? "Tous les états de la sélection"
              : stateLabels[state]
          }
          onPress={() => setChoice("state")}
        />
      </FilterSheetForm>
    );
  }

  return (
    <Sheet
      title={choice ? fields[choice].label : "Filtres"}
      back={!!choice}
      onClose={choice ? closeChoice : router.back}
    >
      <SheetContent compact>{renderFilterContent()}</SheetContent>
    </Sheet>
  );
}
