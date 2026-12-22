import { useActionFeedback } from "@/shared/components/action-feedback";
import { useNavigation, useRouter } from "expo-router";

/** A covered editor accepts the saved values. Only the focused editor may navigate or show feedback. */
export function useSettingsSaveFeedback(disablePrevention: () => void) {
  const router = useRouter();
  const navigation = useNavigation();
  const feedback = useActionFeedback({ retainSuccessOnUnmount: true });

  function saved(resetDraft: () => void) {
    resetDraft();
    if (!navigation.isFocused()) {
      return;
    }
    disablePrevention();
    feedback.success("Modifications enregistrées.");
    if (router.canGoBack()) {
      router.back();
    } else {
      router.replace("/administration");
    }
  }

  function success(message: string) {
    if (navigation.isFocused()) {
      feedback.success(message);
    }
  }

  function error() {
    if (navigation.isFocused()) {
      feedback.error();
    }
  }

  return { clear: feedback.clear, error, success, saved };
}
