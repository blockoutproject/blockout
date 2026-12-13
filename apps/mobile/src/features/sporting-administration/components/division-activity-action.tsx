import { TextAction } from "@/shared/components/text-action";
import type { DivisionResponse } from "../../../../.generated/schemas/index.zod";

/** The editor owns the exact target and confirmation; Query owns recovery. This control presents and delegates the action. */
export interface DivisionActivityActionProps {
  division: DivisionResponse;
  executing: boolean;
  disabled: boolean;
  onPress(): void;
}

/** The confirmed lifecycle command follows the presentation save. */
export function DivisionActivityAction({
  division,
  executing,
  disabled,
  onPress,
}: Readonly<DivisionActivityActionProps>) {
  return (
    <TextAction
      label={
        division.active ? "Désactiver la division" : "Réactiver la division"
      }
      underlined
      tone={division.active ? "destructive" : "plain"}
      typography="metadata"
      disabled={disabled}
      loading={executing}
      onPress={onPress}
    />
  );
}
