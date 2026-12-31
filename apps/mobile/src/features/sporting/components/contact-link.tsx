import { useNativeHandoff } from "@/shared/native/use-native-handoff";
import { Platform, StyleSheet, Text } from "react-native";
import { ArrowUpRight, type LucideIcon } from "lucide-react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { EntryRow, entryRowLayout } from "@/shared/components/entry-row";

/** Preserves the effective phone's digits and leading plus without allowing dial-service instructions. */
export function phoneDestination(value?: string): string | undefined {
  if (!value || !/^\+?[\d\s().-]+$/.test(value)) {
    return undefined;
  }
  const number = value.replace(/[\s().-]/g, "");
  return /\d/.test(number) ? `tel:${number}` : undefined;
}

/** Native platform map action from exact accepted coordinates or a known venue address. */
export function mapDestination(query: string): string {
  return Platform.OS === "ios"
    ? `https://maps.apple.com/?q=${encodeURIComponent(query)}`
    : `geo:0,0?q=${encodeURIComponent(query)}`;
}

/** A published value can be readable without a safe native destination. */
export interface ContactLinkProps {
  label: string;
  value?: string;
  destination?: string;
  icon?: LucideIcon;
  external?: boolean;
}

/** Whole-row native link with honest opening failure; a later explicit press is the only retry. */
export function ContactLink(props: Readonly<ContactLinkProps>) {
  return <ContactHandoff key={props.destination} {...props} />;
}

/** Keeps native failure with one mounted destination; changing it discards old feedback and late completion. */
function ContactHandoff({
  label,
  value,
  destination,
  icon,
  external,
}: Readonly<ContactLinkProps>) {
  const { colors } = useTheme();
  const handoff = useNativeHandoff(destination);
  const onPress = destination ? () => void handoff.open() : undefined;

  return (
    <EntryRow
      accessibilityRole={destination ? "link" : "text"}
      label={value ? `${label} : ${value}` : label}
      labelContent={
        value ? (
          <Text style={[entryRowLayout.label, { color: colors.text }]}>
            <Text
              style={[
                tokens.typography.metadata,
                { color: colors.secondaryText },
              ]}
            >
              {label}
            </Text>
            {"\n"}
            <Text style={styles.value}>{value}</Text>
          </Text>
        ) : undefined
      }
      icon={icon}
      disclosure={!!destination && !external}
      trailing={
        destination && external ? (
          <ArrowUpRight
            size={tokens.size.icon.sm}
            color={colors.secondaryText}
          />
        ) : undefined
      }
      onPress={onPress}
      loading={handoff.pending}
    />
  );
}

const styles = StyleSheet.create({
  value: { fontFamily: tokens.typography.strong.fontFamily },
});
