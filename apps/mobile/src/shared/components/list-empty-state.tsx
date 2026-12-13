import { Eraser } from "lucide-react-native";
import type { ComponentProps } from "react";
import { Button } from "./button";
import { ReloadButton } from "./reload-button";
import { EmptyState, type EmptyStateProps } from "./state-card";

type ListEmptyStateProps = Pick<EmptyStateProps, "title" | "description"> &
  ComponentProps<typeof ReloadButton> & {
    onClearCriteria?: () => void;
  };

/** A successful empty list offers one action, scoped to its current criteria. */
export function ListEmptyState({
  title,
  description,
  onClearCriteria,
  ...reload
}: Readonly<ListEmptyStateProps>) {
  return (
    <EmptyState title={title} description={description}>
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
