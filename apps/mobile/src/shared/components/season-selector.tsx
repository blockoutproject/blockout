import {
  compactTarget,
  buttonFeedback,
  secondarySurface,
} from "./control-styles";
import { ChevronDown } from "lucide-react-native";
import { Pressable, StyleSheet, Text, View } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";

/** Controlled season trigger; callers own the displayed choice, available options and presentation. */
export interface SeasonSelectorProps {
  label: string;
  accessibilityLabel: string;
  disabled?: boolean;
  onPress: () => void;
}

/** Shares the compact season pill and native touch target without owning selection or navigation. */
export function SeasonSelector({
  label,
  accessibilityLabel,
  disabled = false,
  onPress,
}: Readonly<SeasonSelectorProps>) {
  const { colors } = useTheme();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel}
      accessibilityValue={{ text: label }}
      accessibilityState={{ disabled }}
      disabled={disabled}
      onPress={onPress}
      style={[compactTarget, styles.target]}
    >
      {({ pressed }) => (
        <View
          style={[
            styles.pill,
            secondarySurface(colors),
            buttonFeedback(disabled, pressed),
          ]}
        >
          <Text
            style={[
              tokens.typography.label,
              { color: colors.text, flexShrink: 1 },
            ]}
          >
            {label}
          </Text>
          <ChevronDown
            accessible={false}
            size={tokens.size.icon.sm}
            color={colors.icon}
          />
        </View>
      )}
    </Pressable>
  );
}

const styles = StyleSheet.create({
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
