import { EntryGroup } from "./entry-group";
import { SelectionRow } from "./selection-row";

export function SelectionList<Value extends string | boolean | undefined>({
  options,
  selected,
  disabled,
  onSelect,
}: Readonly<{
  options: readonly { value: Value; label: string }[];
  selected: Value | undefined;
  disabled?: boolean;
  onSelect: (value: Value) => void;
}>) {
  return (
    <EntryGroup>
      {options.map(({ value, label }) => (
        <SelectionRow
          key={String(value ?? "")}
          disabled={disabled}
          label={label}
          selected={selected === value}
          onPress={() => onSelect(value)}
        />
      ))}
    </EntryGroup>
  );
}
