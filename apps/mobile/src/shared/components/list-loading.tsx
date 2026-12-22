import { Fragment } from "react";
import { StyleSheet, View } from "react-native";
import { LoadingGroup } from "./loading-group";
import { Skeleton } from "./skeleton";
import { TextSkeleton } from "./text-skeleton";
import { EntryGroupSeparator } from "./entry-group";
import { tokens } from "@/shared/theme/tokens";

/** Three decorative native rows reserve the first read of an entry list. */
export function ListLoading({ label }: Readonly<{ label: string }>) {
  return (
    <LoadingGroup label={label}>
      {Array.from({ length: 3 }, (_, index) => (
        <Fragment key={index}>
          {index > 0 && <EntryGroupSeparator />}
          <EntryRowSkeleton />
        </Fragment>
      ))}
    </LoadingGroup>
  );
}

/** Decorative basic-row anatomy, reusable inside an already announced EntryGroup or page skeleton. */
export function EntryRowSkeleton({
  inset = true,
  icon = true,
  value = false,
  trailing = true,
}: Readonly<{
  inset?: boolean;
  icon?: boolean;
  value?: boolean;
  trailing?: boolean;
}>) {
  const size = value ? tokens.size.media.filter : tokens.size.icon.lg;
  return (
    <View style={[styles.row, inset && styles.inset]}>
      {icon && (
        <Skeleton
          width={size}
          height={size}
          radius={value ? tokens.radius.full : undefined}
        />
      )}
      <View style={[styles.copy, value && { gap: tokens.spacing.optical }]}>
        {value && <TextSkeleton width="40%" role="navigation" />}
        <TextSkeleton width="65%" />
      </View>
      {trailing && (
        <Skeleton width={tokens.size.icon.sm} height={tokens.size.icon.sm} />
      )}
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
