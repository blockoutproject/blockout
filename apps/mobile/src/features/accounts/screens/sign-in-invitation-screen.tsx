import { homeHref } from "@/shared/native/home-href";
import { useIsFocused, useRouter } from "expo-router";
import { useCallback, useEffect } from "react";
import { SignInInvitationSheet } from "../components/sign-in-invitation";
import { useContextualSignIn } from "../hooks/use-contextual-sign-in";
import { useAccountSession } from "../session/account-session-provider";

/** F12 owns admission and the originating feature supplies the invitation copy. */
export interface SignInInvitationScreenProps {
  admitted: boolean;
  message: string;
  /** Validated internal destination used if the native stack no longer retains the origin. */
  returnTo?: string;
}

/** Presents the explicit connection on the invitation and dismisses it when the ordinary context is admitted. */
export function SignInInvitationScreen({
  admitted,
  message,
  returnTo,
}: Readonly<SignInInvitationScreenProps>) {
  const { status } = useAccountSession();
  const ready = admitted && status !== "restoring";
  const router = useRouter();
  const focused = useIsFocused();
  const signIn = useContextualSignIn(ready);

  /** Use the captured internal destination if a new native subject remounted the stack. */
  const close = useCallback(() => {
    if (router.canGoBack()) {
      router.back();
    } else {
      router.replace(returnTo ?? homeHref);
    }
  }, [returnTo, router]);

  useEffect(() => {
    if (ready && focused && !signIn.visible) {
      close();
    }
  }, [ready, focused, signIn.visible, close]);

  if (!ready || !signIn.visible) {
    return null;
  }
  return (
    <SignInInvitationSheet
      message={message}
      onClose={close}
      onSignIn={signIn.start}
      loading={signIn.pending}
    />
  );
}
