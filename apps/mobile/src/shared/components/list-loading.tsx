import { filterRow } from "./control-styles";
import { Fragment } from "react";
import { StyleSheet, View } from "react-native";
import { LoadingGroup } from "./loading-group";
import { Skeleton } from "./skeleton";
import { TextSkeleton } from "./text-skeleton";
import { EntryGroupSeparator } from "./entry-group";
import { tokens } from "@/shared/theme/tokens";

/** Three decorative native rows reserve the first read of an entry list. */
export function ListLoading({
  label,
  variant,
}: Readonly<{ label: string; variant?: "choice" }>) {
  return (
    <LoadingGroup label={label}>
      {Array.from({ length: 3 }, (_, index) => (
        <Fragment key={index}>
          {!variant && index > 0 && <EntryGroupSeparator />}
          <EntryRowSkeleton variant={variant} />
        </Fragment>
      ))}
    </LoadingGroup>
  );
}

/** Decorative basic-row anatomy, reusable inside an already announced EntryGroup or page skeleton. */
export function EntryRowSkeleton({
  inset = true,
  icon = true,
  variant,
  trailing = variant !== "choice",
}: Readonly<{
  inset?: boolean;
  icon?: boolean;
  variant?: "filter" | "choice";
  trailing?: boolean;
}>) {
  const size = variant ? tokens.size.media.filter : tokens.size.icon.lg;
  const disclosure = variant
    ? tokens.size.icon.disclosure
    : tokens.size.icon.sm;
  return (
    <View style={[styles.row, variant ? filterRow : inset && styles.inset]}>
      {icon && (
        <Skeleton
          width={size}
          height={size}
          radius={variant ? tokens.radius.full : undefined}
        />
      )}
      <View style={[styles.copy, variant && { gap: tokens.spacing.optical }]}>
        {variant && (
          <TextSkeleton
            width={variant === "choice" ? "65%" : "40%"}
            role="navigation"
          />
        )}
        {variant !== "choice" && <TextSkeleton width="65%" />}
      </View>
      {trailing && <Skeleton width={disclosure} height={disclosure} />}
    </View>
  );
}

const styles = StyleSheet.create({
  row: {
    flexDirection: "row",
    alignItems: "center",
    minHeight: tokens.size.control.default,
    paddingVertical: tokens.spacing.md,
    gap: tokens.spacing.md,
  },
  copy: { flex: 1, minWidth: 0 },
  inset: { paddingHorizontal: tokens.spacing.sm },
});
