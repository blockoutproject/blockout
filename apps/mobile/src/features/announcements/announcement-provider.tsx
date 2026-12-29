import AsyncStorage from "@react-native-async-storage/async-storage";
import { useSegments } from "expo-router";
import { Megaphone } from "lucide-react-native";
import {
  createContext,
  useContext,
  useEffect,
  useEffectEvent,
  useLayoutEffect,
  useReducer,
  useRef,
  useState,
  useSyncExternalStore,
  type PropsWithChildren,
  type ReactNode,
} from "react";
import { AppState } from "react-native";
import { useAccessAdmission } from "@/features/access/admission";
import { useAccountSession } from "@/features/accounts/current-account";
import type { createInstallationAdvertisingPrivacy } from "@/features/advertising/advertising-privacy";
import { useSupportAccess } from "@/features/support";
import { useDiscovery } from "@/features/onboarding/discovery-provider";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { IconButton } from "@/shared/components/icon-button";
import { ConfirmationVisibility } from "@/shared/forms/use-action-confirmation";
import { ContentModalVisibility } from "@/shared/native/content-modal";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import {
  activeAnnouncement,
  useCurrentAnnouncement,
  type Announcement,
} from "./api/reader";
import { AnnouncementReader } from "./components/announcement-reader";

// The former key also recorded voluntary visits, which do not prove an automatic display.
const marker = "blockout:last-automatic-announcement";

/** Only native visibility commits the installation marker, independently of account changes. */
function useAutomaticDisplay(enabled: boolean) {
  const [last, setLast] = useState<string | null>();
  useEffect(() => {
    if (enabled && last === undefined) {
      void AsyncStorage.getItem(marker).then(setLast, () => setLast(null));
    }
  }, [enabled, last]);
  return {
    last,
    markSeen(id: string) {
      setLast(id);
      void AsyncStorage.setItem(marker, id).catch(() => undefined);
    },
  };
}

interface ReaderContext {
  blocked: boolean;
  confirming: boolean;
  available: boolean;
  priority: boolean;
  reader: ReactNode;
  check(): void;
  reopen(isCurrent: () => boolean): Promise<void>;
}

const Reader = createContext<ReaderContext | null>(null);

export function useAnnouncementPresentation() {
  return useContext(Reader);
}

type Privacy = Pick<
  ReturnType<typeof createInstallationAdvertisingPrivacy>,
  "getSnapshot" | "subscribe"
>;

/** The current publication belongs to ordinary navigation. Only its shortcuts belong to pages. */
export function AnnouncementProvider({
  children,
  privacy,
}: Readonly<
  PropsWithChildren<{
    privacy: Privacy;
  }>
>) {
  const { ordinary } = useAccessAdmission();
  const { status } = useAccountSession();
  const discovery = useDiscovery();
  const segments = useSegments();
  const sheet =
    segments.includes("(sheets)") ||
    segments.includes("sign-in-invitation") ||
    segments.at(-1) === "filters";
  const { active: support } = useSupportAccess();
  const confirming = !!useContext(ConfirmationVisibility)?.visible;
  const [ordinaryVisit, setOrdinaryVisit] = useState(false);
  const inOrdinary = segments[0] === "(ordinary)";
  if (!support && inOrdinary !== ordinaryVisit) {
    setOrdinaryVisit(inOrdinary);
  }
  const enabled =
    ordinary &&
    discovery.complete &&
    (inOrdinary || (ordinaryVisit && support)) &&
    (status === "guest" || status === "authenticated");
  const [contentModal, setContentModal] = useState(false);
  const display = useAutomaticDisplay(enabled);
  const { query, prefetch } = useCurrentAnnouncement(enabled);
  const announcement = activeAnnouncement(query.data?.announcement);
  const [expiryCheck, refreshExpiry] = useReducer(
    (tick: number) => tick + 1,
    0,
  );
  useEffect(() => {
    if (!announcement) {
      return;
    }
    const timeout = setTimeout(
      refreshExpiry,
      Math.min(2_147_483_647, Date.parse(announcement.endsAt) - Date.now()),
    );
    return () => clearTimeout(timeout);
  }, [announcement, expiryCheck]);
  const [opening, setOpening] = useState<{
    announcement: Announcement;
    automatic: boolean;
  }>();
  const { presentingAdOrConsent } = useSyncExternalStore(
    privacy.subscribe,
    privacy.getSnapshot,
  );
  const [active, setActive] = useState(AppState.currentState === "active");
  // A manual refresh may discover a replacement. Only a separate automatic check can reopen it.
  const [manualRead, setManualRead] = useState<number>();

  const foreground = useEffectEvent(() => {
    if (enabled) {
      void prefetch(true);
    }
  });
  useEffect(() => {
    const subscription = AppState.addEventListener("change", (state) => {
      if (state === "active") {
        foreground();
      }
      setActive(state === "active");
    });
    return () => subscription.remove();
  }, []);

  const due =
    enabled &&
    active &&
    query.isSuccess &&
    !query.isFetching &&
    display.last !== undefined &&
    announcement?.id !== display.last &&
    manualRead !== query.dataUpdatedAt
      ? announcement
      : undefined;
  // Freeze each opening until dismissal, even if a newer publication arrives.
  const blocked = !!opening || contentModal || presentingAdOrConsent;
  const occupied =
    blocked ||
    sheet ||
    support ||
    confirming ||
    segments.includes("match-document");
  if (!enabled && opening) {
    setOpening(undefined);
  } else if (due && !occupied) {
    setOpening({ announcement: due, automatic: true });
  }

  return (
    <Reader
      value={{
        blocked,
        confirming,
        available: enabled && !!announcement,
        priority:
          enabled &&
          (query.isPending ||
            display.last === undefined ||
            !!due ||
            !!opening?.automatic),
        reader: enabled && opening && (
          <AnnouncementReader
            key={opening.announcement.id}
            {...opening}
            markSeen={display.markSeen}
            onClose={() => setOpening(undefined)}
          />
        ),
        check() {
          if (enabled) {
            void prefetch();
          }
        },
        async reopen(isCurrent) {
          const result = await query.refetch({ throwOnError: true });
          const fresh = activeAnnouncement(result.data?.announcement);
          if (fresh && isCurrent() && AppState.currentState === "active") {
            setManualRead(result.dataUpdatedAt);
            setOpening({ announcement: fresh, automatic: false });
          }
        },
      }}
    >
      <ContentModalVisibility value={setContentModal}>
        {children}
      </ContentModalVisibility>
    </Reader>
  );
}

export function useAnnouncementEntry(focused: boolean) {
  const presentation = useAnnouncementPresentation();
  const { colors } = useTheme();
  const feedback = useActionFeedback();
  const enabled =
    focused &&
    !!presentation &&
    !presentation.blocked &&
    !presentation.confirming;
  const request = useRef<symbol | null>(null);
  const check = useEffectEvent(() => presentation?.check());

  useLayoutEffect(() => {
    if (!enabled) {
      return;
    }
    check();
    const subscription = AppState.addEventListener("change", () => {
      request.current = null;
    });
    return () => {
      request.current = null;
      subscription.remove();
    };
  }, [enabled]);

  async function reopen() {
    if (!enabled || !presentation || request.current || presentation.reader) {
      return;
    }
    feedback.clear();
    const current = Symbol();
    request.current = current;
    const isCurrent = () => request.current === current;
    try {
      await presentation.reopen(isCurrent);
    } catch {
      if (isCurrent()) {
        feedback.error();
      }
    } finally {
      if (isCurrent()) {
        request.current = null;
      }
    }
  }

  return (
    presentation?.available && (
      <IconButton
        surface="announcement"
        label="Annonce du moment"
        onPress={() => void reopen()}
      >
        <Megaphone
          accessible={false}
          color={colors.icon}
          size={tokens.size.icon.lg}
        />
      </IconButton>
    )
  );
}
