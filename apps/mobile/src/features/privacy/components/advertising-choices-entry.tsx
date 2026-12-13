import { ShieldCheck } from "lucide-react-native";
import { useNativeHandoff } from "@/shared/native/use-native-handoff";
import { EntryRow } from "@/shared/components/entry-row";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

type AdvertisingChoicesEntryProps = {
  pending: boolean;
  showPrivacyOptions(): Promise<void>;
};

/** Opens the provider's privacy options form directly from Profile. */
export function AdvertisingChoicesEntry({
  pending,
  showPrivacyOptions,
}: Readonly<AdvertisingChoicesEntryProps>) {
  const { colors } = useTheme();
  const handoff = useNativeHandoff({
    open: showPrivacyOptions,
    errorMessage:
      "Impossible de mettre à jour vos choix publicitaires. Réessayez.",
  });

  return (
    <EntryRow
      label="Choix publicitaires"
      disclosure
      disabled={pending}
      loading={handoff.pending}
      onPress={handoff.open}
      icon={
        <ShieldCheck
          accessible={false}
          size={tokens.size.icon.md}
          color={colors.icon}
        />
      }
    />
  );
}
