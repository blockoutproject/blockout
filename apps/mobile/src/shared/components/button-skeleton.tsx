import type { ComponentProps } from "react";
import { useWindowDimensions, View } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import { ActionGroup } from "./action-group";
import type { ButtonProps } from "./button";
import { compactTarget } from "./control-styles";
import { Skeleton } from "./skeleton";

/** Reserves the action's visible shape, scaled label height and compact touch slot. */
export function ButtonSkeleton({
  size = "regular",
  surface,
}: Readonly<Pick<ButtonProps, "size" | "surface">>) {
  const { fontScale } = useWindowDimensions();
  const compact = size === "compact";
  const label =
    surface === "search" ? tokens.typography.bodyLg : tokens.typography.strong;
  const height = Math.max(
    compact ? tokens.size.control.compact : tokens.size.control.default,
    label.lineHeight * fontScale + tokens.layout.actions.verticalInset * 2,
  );
  const shape = (
    <Skeleton height={height} radius={tokens.layout.actions.radius} />
  );
  if (surface === "search") {
    return (
      <View style={{ minWidth: tokens.layout.actions.minColumnWidth }}>
        {shape}
      </View>
    );
  }
  return compact ? <View style={compactTarget}>{shape}</View> : shape;
}

/** Keeps both loading slots in the same layout as the commands they replace. */
export function ButtonPairSkeleton({
  size,
  adaptive,
}: Readonly<
  Pick<ButtonProps, "size"> &
    Pick<ComponentProps<typeof ActionGroup>, "adaptive">
>) {
  const surface = adaptive === "spaced" ? "search" : undefined;
  return (
    <ActionGroup adaptive={adaptive}>
      <ButtonSkeleton size={size} surface={surface} />
      <ButtonSkeleton size={size} surface={surface} />
    </ActionGroup>
  );
}
