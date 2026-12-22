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
}: Readonly<Pick<ButtonProps, "size">>) {
  const { fontScale } = useWindowDimensions();
  const compact = size === "compact";
  const height = Math.max(
    compact ? tokens.size.control.compact : tokens.size.control.default,
    tokens.typography.strong.lineHeight * fontScale +
      tokens.layout.actions.verticalInset * 2,
  );
  const shape = (
    <Skeleton height={height} radius={tokens.layout.actions.radius} />
  );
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
  return (
    <ActionGroup adaptive={adaptive}>
      <ButtonSkeleton size={size} />
      <ButtonSkeleton size={size} />
    </ActionGroup>
  );
}
