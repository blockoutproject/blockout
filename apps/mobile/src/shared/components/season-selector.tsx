import { compactTarget, controlOpacity } from "./control-styles";
import { CalendarDays, ChevronDown } from "lucide-react-native";
import {
  Pressable,
  StyleSheet,
  Text,
  View,
  useWindowDimensions,
} from "react-native";
import { IconButton } from "./icon-button";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";

/** Controlled season trigger; callers own the displayed choice, available options and presentation. */
export interface SeasonSelectorProps {
  label: string;
  /** Home and Following share a fixed row with their tabs. The full value stays accessible. */
  compactLabel?: string;
  accessibilityLabel: string;
  disabled?: boolean;
  onPress: () => void;
}

/** Shares the compact season pill and native touch target without owning selection or navigation. */
export function SeasonSelector({
  label,
  compactLabel,
  accessibilityLabel,
  disabled = false,
  onPress,
}: Readonly<SeasonSelectorProps>) {
  const { colors } = useTheme();
  const { width, fontScale } = useWindowDimensions();
  const personal = compactLabel !== undefined;
  if (personal && width / fontScale <= tokens.layout.width.compact) {
    return (
      <IconButton
        label={accessibilityLabel}
        accessibilityValue={{ text: label }}
        surface="header"
        disabled={disabled}
        onPress={onPress}
      >
        <CalendarDays
          accessible={false}
          color={colors.icon}
          size={tokens.size.icon.lg}
        />
      </IconButton>
    );
  }
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel}
      accessibilityValue={{ text: label }}
      accessibilityState={{ disabled }}
      disabled={disabled}
      onPress={onPress}
      style={({ pressed }) => [
        compactTarget,
        !personal && styles.target,
        pressed && { opacity: tokens.opacity.pressed },
      ]}
    >
      <View
        style={[
          styles.pill,
          personal && styles.personal,
          colors.command,
          { opacity: controlOpacity(disabled) },
        ]}
      >
        <Text
          style={[
            personal ? tokens.typography.season : tokens.typography.label,
            { color: colors.text, flexShrink: 1 },
          ]}
        >
          {compactLabel ?? label}
        </Text>
        {!personal && (
          <ChevronDown
            accessible={false}
            size={tokens.size.icon.sm}
            color={colors.icon}
          />
        )}
      </View>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  personal: {
    minWidth: tokens.layout.width.personalControl,
    minHeight: tokens.touch.minimum,
    justifyContent: "center",
  },
  target: {
    flexShrink: 1,
  },
  pill: {
    minHeight: tokens.size.control.season,
    paddingHorizontal: tokens.layout.actions.compactInset,
    paddingVertical: tokens.spacing.xs,
    borderRadius: tokens.layout.actions.radius,
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.layout.actions.iconGap,
  },
});
