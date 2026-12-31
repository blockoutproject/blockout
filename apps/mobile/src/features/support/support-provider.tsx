import {
  useRootNavigationState,
  usePathname,
  useRouter,
  useSegments,
} from "expo-router";
import {
  findFocusedRoute,
  NavigationContext,
  type InitialState,
} from "expo-router/react-navigation";
import {
  createContext,
  use,
  useLayoutEffect,
  useRef,
  useState,
  type Dispatch,
  type SetStateAction,
  type PropsWithChildren,
} from "react";
import { useActionConfirmation } from "@/shared/forms/use-action-confirmation";
import { routeOrigin, type SupportOrigin } from "./model/support-context";
import { useShake } from "./use-shake";

interface SupportAccess {
  origin?: SupportOrigin;
  action?: SupportOrigin;
  active: boolean;
  open(origin: SupportOrigin): void;
}
const Access = createContext<SupportAccess>({ active: false, open: () => {} });
const CurrentAction = createContext<Dispatch<
  SetStateAction<SupportOrigin | undefined>
> | null>(null);

export function useSupportAccess() {
  return use(Access);
}

/** Only a focused screen can contribute transient facts, such as a failed link opening. */
export function useSupportOrigin(origin?: SupportOrigin) {
  const setAction = use(CurrentAction);
  const navigation = use(NavigationContext);
  const { screen, targetId, action, failureStage, failureReason } =
    origin ?? {};
  useLayoutEffect(() => {
    if (!navigation || !setAction || !screen) {
      return;
    }
    const current = { screen, targetId, action, failureStage, failureReason };
    const focus = () => setAction(current);
    const clear = () =>
      setAction((value) => (value === current ? undefined : value));
    if (navigation.isFocused()) {
      focus();
    }
    const unsubscribeFocus = navigation.addListener("focus", focus);
    const unsubscribeBlur = navigation.addListener("blur", clear);
    return () => {
      unsubscribeFocus();
      unsubscribeBlur();
      clear();
    };
  }, [
    navigation,
    setAction,
    screen,
    targetId,
    action,
    failureStage,
    failureReason,
  ]);
}

/** The form can open only from a new in-app request or as a context-free link. */
export function SupportProvider({ children }: PropsWithChildren) {
  const router = useRouter();
  const support = useSegments().includes("support");
  const [origin, open] = useState<SupportOrigin>();
  const [action, setAction] = useState<SupportOrigin>();

  // Give the discovery guard the request before pushing the protected destination.
  useLayoutEffect(() => {
    if (origin) {
      router.push("/support");
    }
  }, [origin, router]);
  useLayoutEffect(() => {
    if (support) {
      return () => open(undefined);
    }
  }, [support]);

  return (
    <Access value={{ origin, action, open, active: !!origin || support }}>
      <CurrentAction value={setAction}>{children}</CurrentAction>
    </Access>
  );
}

/** One foreground listener above the changing screens and below native presentation guards. */
export function SupportGesture({
  enabled = true,
  confirming = false,
  subject,
  accountId,
}: Readonly<{
  enabled?: boolean;
  confirming?: boolean;
  subject?: string | null;
  accountId?: string | null;
}>) {
  const { active, action, open } = useSupportAccess();
  const pathname = usePathname();
  const state = useRootNavigationState();
  const key = state?.routes && findFocusedRoute(state)?.key;
  const confirm = useActionConfirmation();
  const eligible = enabled && !active;
  const pending = useRef(false);

  // The dialog stays occupied until native dismissal, even if its answer is no longer valid.
  useLayoutEffect(() => {
    return () => {
      pending.current = false;
    };
  }, [key, pathname, eligible, subject, accountId, action]);

  useShake(eligible && !confirming, () => {
    if (!eligible || pending.current || confirming) {
      return;
    }
    pending.current = true;
    const current =
      action ??
      (pathname === "/season" ? seasonOrigin(state) : routeOrigin(pathname));
    void confirm({
      title: "Signaler cet écran ?",
      message:
        "Décrivez le problème dans le formulaire. Aucune capture d’écran ne sera prise.",
      confirmLabel: "Ouvrir",
    }).then((accepted) => {
      if (accepted && pending.current) {
        open(current);
      }
      pending.current = false;
    });
  });

  return null;
}

/** Only the personal screen directly beneath the shared sheet can identify its opener. */
function seasonOrigin(state: InitialState): SupportOrigin {
  const index = state.index ?? 0;
  const child = state.routes[index]?.state;
  if (child) {
    return seasonOrigin(child);
  }
  const previous = state.routes[index - 1];
  const tabs = previous?.name === "(tabs)" ? previous.state : undefined;
  const tab = tabs?.routes[tabs.index ?? 0]?.name;
  const page = tabs && findFocusedRoute(tabs)?.name;
  if (tab === "(home)" && page === "index") {
    return { screen: "home", action: "season" };
  }
  if (tab === "(following)" && page === "following") {
    return { screen: "following", action: "season" };
  }
  return routeOrigin("/season");
}
