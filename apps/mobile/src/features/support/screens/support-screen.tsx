import { useRouter } from "expo-router";
import { X } from "lucide-react-native";
import { Text } from "react-native";
import { FormScrollView } from "@/shared/components/form-scroll-view";
import { IconButton } from "@/shared/components/icon-button";
import { Page, PageContent } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { Surface } from "@/shared/components/surface";
import { backOrHome } from "@/shared/native/home-href";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { useSupportSubmission } from "../api/use-support-submission";
import { SupportConfirmation } from "../forms/support-confirmation";
import { SupportForm } from "../forms/support-form";
import { useSupportVisit } from "../forms/support-visit";

export function SupportScreen() {
  const router = useRouter();
  const { colors } = useTheme();
  const { context } = useSupportVisit();
  const { mutation, send } = useSupportSubmission();
  const close = () => backOrHome(router);
  const metadata = [
    tokens.typography.metadata,
    { color: colors.secondaryText },
  ];
  const header = (
    <PageHeader
      title="Assistance et suggestions"
      back={false}
      action={
        <IconButton surface="header" label="Fermer" onPress={close}>
          <X
            accessible={false}
            size={tokens.size.icon.lg}
            color={colors.icon}
          />
        </IconButton>
      }
    />
  );

  return (
    <Page header={header}>
      <FormScrollView>
        <PageContent>
          {mutation.isSuccess ? (
            <SupportConfirmation onClose={close} />
          ) : (
            <>
              {context.screen && (
                <Surface>
                  <Text style={metadata}>DEPUIS CET ÉCRAN</Text>
                  <Text
                    style={[tokens.typography.strong, { color: colors.text }]}
                  >
                    {context.screen}
                  </Text>
                  <Text style={metadata}>
                    Le contexte de cet écran accompagne votre demande.
                  </Text>
                </Surface>
              )}
              <SupportForm sending={mutation.isPending} onSubmit={send} />
            </>
          )}
        </PageContent>
      </FormScrollView>
    </Page>
  );
}
