import { TextAction } from "@/shared/components/text-action";
import { FileText } from "lucide-react-native";
import { StyleSheet, View, type PressableProps } from "react-native";
import { EntryRow } from "@/shared/components/entry-row";
import { tokens } from "@/shared/theme/tokens";
import {
  useSupportAccess,
  useSupportOrigin,
  type SupportOrigin,
} from "@/features/support";
import { useLegalDocuments } from "@/features/privacy/use-legal-documents";

/** Existing account consumers supply only known navigation or safe failed-sign-in facts. */
export interface PublicAccountLinksProps {
  supportOrigin?: SupportOrigin;
}

/** Public sign-in footer opens legal HTML in the native browser and retains the shared support route. */
export function PublicAccountLinks({
  supportOrigin = { screen: "sign-in" },
}: Readonly<PublicAccountLinksProps> = {}) {
  const open = useLegalDocuments();
  const support = useSupportAccess();
  useSupportOrigin(supportOrigin);
  return (
    <View style={styles.links}>
      <PublicLinkAction
        label="Conditions d’utilisation"
        onPress={() => open("terms")}
      />
      <PublicLinkAction
        label="Confidentialité"
        onPress={() => open("privacy")}
      />
      <PublicLinkAction
        label="Besoin d’aide ?"
        onPress={() => support.open(supportOrigin)}
      />
    </View>
  );
}

/** Existing profile grouping opens the three public documents independently of account and Pro status. */
export function ProfileLegalLinks() {
  const open = useLegalDocuments();
  return (
    <>
      {(
        [
          { label: "Mentions légales", kind: "imprint" },
          { label: "Conditions d’utilisation", kind: "terms" },
          { label: "Politique de confidentialité", kind: "privacy" },
        ] as const
      ).map(({ label, kind }) => (
        <EntryRow
          key={label}
          label={label}
          accessibilityRole="link"
          icon={FileText}
          disclosure
          onPress={() => open(kind)}
        />
      ))}
    </>
  );
}

/** Keeps the public footer links accessible. */
function PublicLinkAction({
  label,
  onPress,
}: Readonly<Pick<PressableProps, "onPress"> & { label: string }>) {
  return (
    <TextAction
      label={label}
      onPress={onPress}
      accessibilityRole="link"
      typography="metadata"
      underlined
      size="compact"
      style={styles.link}
    />
  );
}

const styles = StyleSheet.create({
  links: {
    flexDirection: "row",
    flexWrap: "wrap",
    alignItems: "center",
    justifyContent: "center",
  },
  link: {
    paddingHorizontal: tokens.spacing.sm,
    flexShrink: 1,
    maxWidth: "100%",
  },
});
