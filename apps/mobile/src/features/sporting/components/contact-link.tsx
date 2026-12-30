import { useNativeHandoff } from "@/shared/native/use-native-handoff";
import { Platform, Pressable, StyleSheet, Text, View } from "react-native";
import { ChevronRight, type LucideIcon } from "lucide-react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { actionState } from "@/shared/components/action";
import { tokens } from "@/shared/theme/tokens";
import { LoadingIndicator } from "@/shared/components/loading-indicator";
import { EntryRow } from "@/shared/components/entry-row";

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
  /** Match information keeps its compact label and value columns. */
  presentation?: "contact" | "information";
}

/** Approved match-information row; an explicit host action alone makes it a navigation control. */
export interface InformationRowProps {
  label: string;
  value: string;
  supporting?: string;
  accessibilityHint?: string;
  icon?: LucideIcon;
  onPress?: () => void;
  pending?: boolean;
  separated?: boolean;
}

/** Labels and values wrap while the whole row remains actionable. */
export function InformationRow({
  label,
  value,
  supporting,
  accessibilityHint,
  icon: Icon,
  onPress,
  pending = false,
  separated = true,
}: Readonly<InformationRowProps>) {
  const { colors } = useTheme();
  const content = (
    <>
      <Text style={[styles.informationLabel, { color: colors.secondaryText }]}>
        {label}
      </Text>
      <View style={styles.informationValue}>
        {Icon && (
          <Icon
            accessible={false}
            size={tokens.size.icon.sm}
            color={colors.icon}
          />
        )}
        <View style={[styles.value, styles.informationCopy]}>
          <Text style={[styles.known, { color: colors.text }]}>{value}</Text>
          {supporting && (
            <Text style={[styles.label, { color: colors.secondaryText }]}>
              {supporting}
            </Text>
          )}
        </View>
      </View>
      {onPress && (
        <View style={styles.disclosure}>
          {pending ? (
            <LoadingIndicator color={colors.icon} />
          ) : (
            <ChevronRight
              accessible={false}
              size={tokens.size.icon.sm}
              color={colors.icon}
            />
          )}
        </View>
      )}
    </>
  );
  const name = `${label} : ${[value, supporting].filter(Boolean).join(" - ")}`;
  return (
    <View>
      {separated && (
        <View
          accessible={false}
          style={[
            styles.informationSeparator,
            { backgroundColor: colors.border },
          ]}
        />
      )}
      {onPress ? (
        <Pressable
          accessibilityRole="link"
          accessibilityLabel={name}
          accessibilityHint={accessibilityHint}
          onPress={onPress}
          {...actionState(false, pending)}
          style={styles.informationRow}
        >
          {content}
        </Pressable>
      ) : (
        <View
          accessible
          accessibilityLabel={name}
          style={styles.informationRow}
        >
          {content}
        </View>
      )}
    </View>
  );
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
  presentation = "contact",
}: Readonly<ContactLinkProps>) {
  const { colors } = useTheme();
  const handoff = useNativeHandoff(destination);
  const onPress = destination ? () => void handoff.open() : undefined;

  if (presentation === "information") {
    return (
      <InformationRow
        label={label}
        value={value ?? "-"}
        icon={icon}
        onPress={onPress}
        pending={handoff.pending}
      />
    );
  }
  return (
    <EntryRow
      accessibilityRole={destination ? "link" : "text"}
      label={`${label} : ${value}`}
      labelContent={
        <>
          <Text style={[styles.label, { color: colors.secondaryText }]}>
            {label}
          </Text>
          {"\n"}
          <Text style={styles.known}>{value}</Text>
        </>
      }
      icon={icon}
      disclosure={!!destination}
      onPress={onPress}
      loading={handoff.pending}
    />
  );
}

const styles = StyleSheet.create({
  disclosure: {
    width: tokens.size.icon.md,
    height: tokens.size.icon.md,
    alignItems: "center",
    justifyContent: "center",
  },
  informationRow: {
    flexDirection: "row",
    alignItems: "center",
    minHeight: tokens.size.control.default,
    paddingHorizontal: tokens.layout.surface.inset,
    paddingVertical: tokens.spacing.compact,
    gap: tokens.spacing.compact,
  },
  informationLabel: {
    ...tokens.typography.metadata,
    width: tokens.sporting.informationLabelWidth,
  },
  informationValue: {
    flex: 1,
    minWidth: 0,
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
  },
  informationCopy: { gap: tokens.spacing.optical },
  informationSeparator: {
    position: "absolute",
    left: 0,
    right: 0,
    top: 0,
    height: tokens.border.thin,
  },
  value: { flex: 1, gap: tokens.spacing.xs },
  known: { ...tokens.typography.strong },
  label: { ...tokens.typography.metadata },
});
