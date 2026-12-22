import { actionState } from "./action";
import { controlOpacity, filterRow } from "./control-styles";
import type { ReactNode } from "react";
import { ChevronRight } from "lucide-react-native";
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
  /** Wrapping second line of a single named control. */
  value?: string;
  /** Optional visible text inside the row label. The string label remains its accessible name. */
  labelContent?: ReactNode;
  variant?: "filter";
  /** A non-interactive badge stays beside the label, independently of the trailing disclosure. */
  labelAccessory?: ReactNode;
  icon?: ReactNode;
  /** Decorative radio/check or other existing row status; never a separate nested action. */
  trailing?: ReactNode;
  disclosure?: boolean;
  loading?: boolean;
}

/** Shared 48-point minimum grows with text; Link can forward its native activation unchanged. */
export function EntryRow({
  label,
  value,
  labelContent,
  variant,
  labelAccessory,
  icon,
  trailing,
  disclosure = false,
  loading = false,
  disabled,
  style,
  ...props
}: Readonly<EntryRowProps>) {
  const { colors } = useTheme();
  const filter = variant === "filter";
  const loadingWithoutIcon = loading && !icon;
  let disclosureIcon: ReactNode = null;
  if (typeof props.accessibilityState?.expanded === "boolean" && !trailing) {
    disclosureIcon = (
      <DisclosureChevron expanded={props.accessibilityState.expanded} />
    );
  } else if (disclosure) {
    disclosureIcon = (
      <ChevronRight
        accessible={false}
        size={filter ? tokens.size.icon.disclosure : tokens.size.icon.sm}
        color={colors.icon}
      />
    );
  }
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityValue={value ? { text: value } : undefined}
      {...props}
      {...actionState(disabled, loading, props.accessibilityState)}
      style={[
        styles.row,
        filter && filterRow,
        { opacity: controlOpacity(disabled, loading) },
        style,
      ]}
    >
      {icon && (
        <View
          style={styles.icon}
          accessible={false}
          importantForAccessibility="no-hide-descendants"
        >
          {loading ? <LoadingIndicator color={colors.icon} /> : icon}
        </View>
      )}
      <View
        style={[
          value ? styles.valueGroup : styles.labelGroup,
          loadingWithoutIcon && styles.hidden,
        ]}
      >
        <Text
          style={[
            styles.label,
            filter && tokens.typography.headingSm,
            { color: colors.text },
          ]}
        >
          {labelContent ?? label}
        </Text>
        {value && (
          <Text
            style={[tokens.typography.body, { color: colors.secondaryText }]}
          >
            {value}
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

const styles = StyleSheet.create({
  row: {
    flexDirection: "row",
    alignItems: "center",
    minHeight: tokens.size.control.default,
    paddingHorizontal: tokens.spacing.sm,
    paddingVertical: tokens.spacing.md,
    gap: tokens.spacing.md,
  },
  icon: {
    minWidth: tokens.size.icon.lg,
    minHeight: tokens.size.icon.lg,
    alignItems: "center",
    justifyContent: "center",
  },
  hidden: { opacity: 0 },
  valueGroup: { flex: 1, gap: tokens.spacing.optical },
  labelGroup: {
    flex: 1,
    minWidth: 0,
    flexDirection: "row",
    flexWrap: "wrap",
    alignItems: "center",
    gap: tokens.spacing.sm,
  },
  label: { ...tokens.typography.strong, flexShrink: 1, minWidth: 0 },
});
