import { Link, type Href } from "expo-router";
import type { PressableProps } from "react-native";
import { Button } from "./button";

/** A caller-authorized route destination with its full accessible label. */
export interface NavigationLinkProps {
  href: Href;
  label: string;
}

/** Bordered navigation action shared by administration destinations and contextual sporting editors. */
export function NavigationLink({ href, label }: Readonly<NavigationLinkProps>) {
  return (
    <Link href={href} asChild>
      <NavigationAction label={label} />
    </Link>
  );
}

/** Router supplies the native press handler through its child. */
function NavigationAction({
  label,
  onPress,
}: Readonly<Pick<PressableProps, "onPress"> & { label: string }>) {
  return (
    <Button
      label={label}
      onPress={onPress}
      accessibilityRole="link"
      variant="secondary"
      fullWidth
    />
  );
}
