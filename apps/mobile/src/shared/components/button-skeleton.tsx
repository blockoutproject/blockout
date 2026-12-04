import { useWindowDimensions } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import { Skeleton } from "./skeleton";

/** Reserves the standard action shape and its scaled single-line label height. */
export function ButtonSkeleton() {
  const { fontScale } = useWindowDimensions();
  const height = Math.max(
    tokens.size.control.default,
    tokens.typography.strong.lineHeight * fontScale + tokens.spacing.sm * 2,
  );
  return <Skeleton height={height} radius={tokens.radius.full} />;
}
