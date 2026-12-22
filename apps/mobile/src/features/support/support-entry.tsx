import {
  useNavigationContainerRef,
  usePathname,
  useRouter,
  useSegments,
} from "expo-router";
import {
  createContext,
  useContext,
  useCallback,
  useLayoutEffect,
  useRef,
  useState,
} from "react";
import { AppState } from "react-native";
import { useActionConfirmation } from "@/shared/forms/use-action-confirmation";
import { screenOrigin, type SupportOrigin } from "./model/support-context";
import { useReportShake } from "./use-report-shake";

interface Entry {
  origin?: SupportOrigin;
  setOrigin(origin: SupportOrigin | undefined): void;
  registerOrigin(origin: SupportOrigin): () => void;
}

export const SupportEntry = createContext<Entry | null>(null);

/** Only an in-app action can pass an origin. Links to the same route have no context. */
export function useOpenSupport() {
  const entry = useContext(SupportEntry);
  const router = useRouter();
  return (origin: SupportOrigin) => {
    entry?.setOrigin(origin);
    router.push("/support");
  };
}

/** Only the active visit can supply context that is absent from the pathname. */
export function useReportOrigin(origin: SupportOrigin | undefined) {
  const register = useContext(SupportEntry)?.registerOrigin;
  useLayoutEffect(() => {
    if (origin) {
      return register?.(origin);
    }
  }, [register, origin]);
}

interface ReportOptions {
  enabled: boolean;
  accountId: string | null;
  setReportPending?: (pending: boolean) => void;
}

/** One native confirmation is bound to the focused route and the current account lifetime. */
export function useSupportEntry({
  enabled,
  accountId,
  setReportPending,
}: ReportOptions) {
  const router = useRouter();
  const navigation = useNavigationContainerRef();

  function currentRoute(): { key: string } | undefined {
    return navigation.getCurrentRoute();
  }

  const [group] = useSegments();
  const pathname = usePathname();
  const confirm = useActionConfirmation();
  const [origin, setOrigin] = useState<SupportOrigin>();
  const activeOrigin = useRef<SupportOrigin | undefined>(undefined);
  const pending = useRef(false);
  const eligible = enabled && group !== "support";

  const registerOrigin = useCallback((value: SupportOrigin) => {
    activeOrigin.current = value;
    return () => {
      if (activeOrigin.current === value) {
        activeOrigin.current = undefined;
      }
    };
  }, []);

  useLayoutEffect(() => {
    if (group === "support") {
      setReportPending?.(false);
    }
    return () => {
      pending.current = false;
    };
  }, [eligible, group, pathname, setReportPending]);

  // A first account resolution preserves the visit. Losing a known owner invalidates it.
  useLayoutEffect(
    () => () => {
      if (accountId !== null) {
        pending.current = false;
      }
    },
    [accountId],
  );

  useReportShake(eligible, () => {
    const route = currentRoute();
    if (!eligible || pending.current || !route) {
      return;
    }
    const source = screenOrigin(pathname, activeOrigin.current);
    pending.current = true;
    setReportPending?.(true);
    void confirm({
      title: "Signaler cet écran ?",
      message:
        "Décrivez le problème dans le formulaire. Aucune capture d’écran ne sera prise.",
      confirmLabel: "Ouvrir",
    }).then((accepted) => {
      const current = pending.current && currentRoute()?.key === route.key;
      pending.current = false;
      if (accepted && current && AppState.currentState === "active") {
        setOrigin(source);
        router.push("/support");
      } else {
        setReportPending?.(false);
      }
    });
  });
  return { origin, setOrigin, registerOrigin };
}
