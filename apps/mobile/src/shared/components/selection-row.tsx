import type { ReactNode } from "react";
import { Check } from "lucide-react-native";
import { EntryRow } from "./entry-row";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

/** Native single choice; callers retain the selected value and any navigation or commit behavior. */
export interface SelectionRowProps {
  label: string;
  icon?: ReactNode;
  selected: boolean;
  onPress: () => void;
  disabled?: boolean;
}

/** Uses the shared entry anatomy with a semantic radio state and a decorative trailing check. */
export function SelectionRow({
  label,
  icon,
  selected,
  onPress,
  disabled,
}: Readonly<SelectionRowProps>) {
  const { colors } = useTheme();
  return (
    <EntryRow
      label={label}
      icon={icon}
      labelStyle={icon ? tokens.typography.headingSm : undefined}
      accessibilityRole="radio"
      accessibilityState={{ checked: selected }}
      onPress={onPress}
      disabled={disabled}
      trailing={
        selected ? (
          <Check
            accessible={false}
            size={tokens.size.icon.md}
            color={colors.icon}
          />
        ) : undefined
      }
    />
  );
}
