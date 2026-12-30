import type { ReactNode } from "react";
import { Pressable, type ViewProps } from "react-native";
import { useSportingNavigation, type SportingResourceKind } from "./navigation";

interface SportingLinkProps {
  kind: SportingResourceKind;
  id: string;
  label: string;
  active?: boolean;
  selected?: boolean;
  style?: ViewProps["style"];
  children: ReactNode;
}

/** A native resource link keeps every exact destination behind the shared sporting transition. */
export function SportingLink(props: Readonly<SportingLinkProps>) {
  // A recycled row can display another resource while the original opening is pending.
  return <ResourceLink key={`${props.kind}:${props.id}`} {...props} />;
}

function ResourceLink({
  kind,
  id,
  label,
  active,
  selected,
  style,
  children,
}: Readonly<SportingLinkProps>) {
  const sporting = useSportingNavigation(active);
  return (
    <Pressable
      accessibilityRole="link"
      accessibilityLabel={label}
      accessibilityState={selected === undefined ? undefined : { selected }}
      onPress={() => sporting.navigate(kind, id)}
      style={style}
    >
      {children}
    </Pressable>
  );
}
