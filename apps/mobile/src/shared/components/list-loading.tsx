import { Fragment } from "react";
import { StyleSheet, View } from "react-native";
import { LoadingGroup } from "./loading-group";
import { LogoSkeleton, Skeleton } from "./skeleton";
import { TextSkeleton } from "./text-skeleton";
import { entryRowLayout } from "./entry-row";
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

/** Keep the same leading slot and text origin as the entry being loaded. */
export function EntryRowSkeleton({
  icon = true,
  trailing = true,
  choice = false,
}: Readonly<{ icon?: boolean; trailing?: boolean; choice?: boolean }>) {
  const slot = choice ? entryRowLayout.choiceIcon : entryRowLayout.icon;
  return (
    <View style={[entryRowLayout.row, choice && entryRowLayout.choice]}>
      {icon && <LogoSkeleton size={slot.width} />}
      <View style={[styles.copy, choice && entryRowLayout.choiceGroup]}>
        <TextSkeleton role={choice ? "navigation" : "body"} width="65%" />
        {choice && trailing && (
          <View style={styles.value}>
            <TextSkeleton role="metadata" />
          </View>
        )}
      </View>
      {trailing && (
        <Skeleton width={tokens.size.icon.sm} height={tokens.size.icon.sm} />
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  copy: { flex: 1, minWidth: 0 },
  value: { width: "40%", paddingVertical: tokens.spacing.optical },
});
