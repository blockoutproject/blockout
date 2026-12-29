import type { LucideIcon } from "lucide-react-native";
import { View } from "react-native";
import { EntryGroup } from "./entry-group";
import { SelectionRow } from "./selection-row";

export function SelectionList<Value extends string | boolean | undefined>({
  options,
  selected,
  icon,
  variant = "grouped",
  disabled,
  onSelect,
}: Readonly<{
  options: readonly { value: Value; label: string }[];
  selected: Value | undefined;
  icon?: LucideIcon;
  variant?: "open" | "grouped";
  disabled?: boolean;
  onSelect: (value: Value) => void;
}>) {
  const Group = variant === "open" ? View : EntryGroup;
  return (
    <Group>
      {options.map(({ value, label }) => (
        <SelectionRow
          key={String(value ?? "")}
          icon={icon}
          disabled={disabled}
          label={label}
          selected={selected === value}
          onPress={() => onSelect(value)}
        />
      ))}
    </Group>
  );
}
