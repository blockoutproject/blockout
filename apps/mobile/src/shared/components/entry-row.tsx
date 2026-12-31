import { actionState } from "./action";
import { controlOpacity } from "./control-styles";
import type { ReactElement, ReactNode } from "react";
import { ChevronRight, type LucideIcon } from "lucide-react-native";
import {
  Pressable,
  StyleSheet,
  Text,
  View,
  type PressableProps,
  type ViewProps,
} from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { LoadingIndicator } from "./loading-indicator";
import { DisclosureChevron } from "./disclosure-chevron";

/** Basic native list row; the caller owns navigation or selection semantics and unavailable state. */
export interface EntryRowProps extends PressableProps {
  style?: ViewProps["style"];
  label: string;
  /** A formatted label or product signature can replace the default text without changing its accessible name. */
  labelContent?: ReactElement;
  /** A non-interactive badge sits beside the label or underneath it for open choices. */
  labelAccessory?: ReactNode;
  /** Open choices have compact insets, a larger leading slot and stacked wording. */
  choice?: boolean;
  icon?: LucideIcon;
  /** Logos and checkboxes supply their own shape instead of a navigation icon. */
  leading?: ReactNode;
  /** Decorative radio/check or other existing row status; never a separate nested action. */
  trailing?: ReactNode;
  disclosure?: boolean;
  loading?: boolean;
}

/** The row grows with text; Link can forward its native activation unchanged. */
export function EntryRow({
  label,
  labelContent,
  labelAccessory,
  choice = false,
  icon: Icon,
  leading,
  trailing,
  disclosure = false,
  loading = false,
  disabled,
  style,
  ...props
}: Readonly<EntryRowProps>) {
  const { colors } = useTheme();
  const loadingWithoutIcon = loading && !Icon && !leading;
  let disclosureIcon: ReactNode = null;
  if (typeof props.accessibilityState?.expanded === "boolean" && !trailing) {
    disclosureIcon = (
      <DisclosureChevron expanded={props.accessibilityState.expanded} />
    );
  } else if (disclosure) {
    disclosureIcon = (
      <ChevronRight
        accessible={false}
        size={tokens.size.icon.sm}
        color={colors.icon}
      />
    );
  }
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      {...props}
      {...actionState(disabled, loading, props.accessibilityState)}
      style={[
        entryRowLayout.row,
        choice && entryRowLayout.choice,
        { opacity: controlOpacity(disabled, loading) },
        style,
      ]}
    >
      {(Icon || leading) && (
        <View
          style={[
            entryRowLayout.icon,
            choice && entryRowLayout.choiceIcon,
            Icon &&
              (choice
                ? {
                    borderWidth: tokens.border.subtle,
                    borderColor: colors.border,
                  }
                : { backgroundColor: colors.subtle }),
          ]}
          aria-hidden
        >
          {loading ? (
            <LoadingIndicator color={colors.icon} />
          ) : Icon ? (
            <Icon
              accessible={false}
              color={colors.icon}
              size={choice ? tokens.size.icon.lg : tokens.size.icon.entry}
            />
          ) : (
            leading
          )}
        </View>
      )}
      <View
        style={[
          styles.labelGroup,
          choice && entryRowLayout.choiceGroup,
          loadingWithoutIcon && styles.hidden,
        ]}
      >
        {labelContent ?? (
          <Text
            style={[
              entryRowLayout.label,
              choice && tokens.typography.navigation,
              { color: colors.text },
            ]}
          >
            {label}
          </Text>
        )}
        {labelAccessory}
      </View>
      {loadingWithoutIcon && (
        <LoadingIndicator color={colors.icon} style={StyleSheet.absoluteFill} />
      )}
      {trailing && (
        <View
          accessible={false}
          importantForAccessibility="no-hide-descendants"
        >
          {trailing}
        </View>
      )}
      {disclosureIcon}
    </Pressable>
  );
}

export const entryRowLayout = StyleSheet.create({
  row: {
    flexDirection: "row",
    alignItems: "center",
    minHeight: tokens.size.control.compact + 2 * tokens.spacing.sm,
    paddingVertical: tokens.spacing.sm,
    gap: tokens.spacing.md,
  },
  label: { ...tokens.typography.row, flexShrink: 1, minWidth: 0 },
  choice: {
    minHeight: tokens.size.control.default,
    paddingHorizontal: tokens.spacing.xs,
    paddingVertical: tokens.spacing.xs,
  },
  choiceIcon: { width: tokens.size.media.row, height: tokens.size.media.row },
  icon: {
    width: tokens.size.control.compact,
    height: tokens.size.control.compact,
    borderRadius: tokens.radius.full,
    alignItems: "center",
    justifyContent: "center",
  },
  choiceGroup: {
    flexDirection: "column",
    flexWrap: "nowrap",
    alignItems: "flex-start",
    gap: tokens.spacing.optical,
  },
});

const styles = StyleSheet.create({
  hidden: { opacity: 0 },
  labelGroup: {
    flex: 1,
    minWidth: 0,
    flexDirection: "row",
    flexWrap: "wrap",
    alignItems: "center",
    gap: tokens.spacing.sm,
  },
});
