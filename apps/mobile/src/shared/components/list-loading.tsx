import { Fragment } from "react";
import { StyleSheet, View } from "react-native";
import { LoadingGroup } from "./loading-group";
import { Skeleton } from "./skeleton";
import { TextSkeleton } from "./text-skeleton";
import { entryRowStyle } from "./entry-row";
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
  icon = true,
  trailing = true,
}: Readonly<{ icon?: boolean; trailing?: boolean }>) {
  return (
    <View style={entryRowStyle}>
      {icon && (
        <Skeleton
          width={tokens.size.control.compact}
          height={tokens.size.control.compact}
          radius={tokens.radius.full}
        />
      )}
      <View style={styles.copy}>
        <TextSkeleton width="65%" />
      </View>
      {trailing && (
        <Skeleton width={tokens.size.icon.sm} height={tokens.size.icon.sm} />
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  copy: { flex: 1, minWidth: 0 },
});
