import { Eraser } from "lucide-react-native";
import type { ComponentProps } from "react";
import { Button } from "./button";
import { ReloadButton } from "./reload-button";
import { EmptyState } from "./state-card";

type ListEmptyStateProps = ComponentProps<typeof ReloadButton> & {
  title: string;
  onClearCriteria?: () => void;
};

/** A successful empty list offers one action, scoped to its current criteria. */
export function ListEmptyState({
  title,
  onClearCriteria,
  ...reload
}: Readonly<ListEmptyStateProps>) {
  return (
    <EmptyState title={title}>
      {onClearCriteria ? (
        <Button
          label="Effacer les critères"
          leadingIcon={Eraser}
          fullWidth
          onPress={onClearCriteria}
          disabled={reload.disabled}
        />
      ) : (
        <ReloadButton {...reload} />
      )}
    </EmptyState>
  );
}
