import type { LucideIcon } from "lucide-react-native";
import type { PropsWithChildren } from "react";
import { StyleSheet, View } from "react-native";
import { solidForeground } from "@/shared/theme/solid-foreground";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { ActionGroup } from "./action-group";
import { Button } from "./button";
import { ButtonSkeleton } from "./button-skeleton";
import { EntryRow } from "./entry-row";
import { EntryRowSkeleton } from "./list-loading";
import { LoadingGroup } from "./loading-group";
import { StatusBadge } from "./status-badge";

/** One accessible action exposes the current value, including any global choice. */
export function FilterField({
  label,
  value,
  icon,
  fill,
  onPress,
}: Readonly<{
  label: string;
  value: string;
  icon: LucideIcon;
  fill?: string;
  onPress: () => void;
}>) {
  const { colors } = useTheme();
  const paint = fill
    ? { backgroundColor: fill, color: solidForeground(fill) }
    : { color: colors.text };
  return (
    <EntryRow
      choice
      icon={icon}
      label={label}
      accessibilityValue={{ text: value }}
      labelAccessory={
        <StatusBadge
          label={value}
          tone="neutral"
          outlined={false}
          style={[styles.badge, paint]}
        />
      }
      disclosure
      onPress={onPress}
    />
  );
}

/** SheetContent owns spacing and scrolling. Each feature keeps its draft and commit rules. */
export function FilterSheetForm({
  children,
  onApply,
  onReset,
}: Readonly<PropsWithChildren<{ onApply: () => void; onReset: () => void }>>) {
  return (
    <>
      <View>{children}</View>
      <ActionGroup adaptive="spread">
        <Button
          label="Réinitialiser"
          accessibilityLabel="Réinitialiser les filtres"
          fullWidth
          variant="secondary"
          onPress={onReset}
        />
        <Button
          label="Appliquer"
          accessibilityLabel="Appliquer les filtres"
          fullWidth
          onPress={onApply}
        />
      </ActionGroup>
    </>
  );
}

/** The pending summary reserves the same rows and adaptive actions as the form. */
export function FilterSheetLoading({
  label = "Chargement des filtres",
  count,
}: Readonly<{ label?: string; count: number }>) {
  return (
    <LoadingGroup label={label} style={styles.loading}>
      <View>
        {Array.from({ length: count }, (_, index) => (
          <EntryRowSkeleton key={index} choice />
        ))}
      </View>
      <ActionGroup adaptive="spread">
        <View style={styles.action}>
          <ButtonSkeleton />
        </View>
        <View style={styles.action}>
          <ButtonSkeleton />
        </View>
      </ActionGroup>
    </LoadingGroup>
  );
}

/** An open choice list has no separators, disclosure arrows or actions. */
export function FilterChoicesLoading({
  label = "Chargement des choix",
}: Readonly<{ label?: string }>) {
  return (
    <LoadingGroup label={label}>
      {Array.from({ length: 3 }, (_, index) => (
        <EntryRowSkeleton key={index} choice trailing={false} />
      ))}
    </LoadingGroup>
  );
}

const styles = StyleSheet.create({
  badge: { borderWidth: 0, paddingHorizontal: tokens.spacing.tight },
  loading: { gap: tokens.layout.section.gap },
  action: { minWidth: tokens.layout.actions.minColumnWidth },
});
