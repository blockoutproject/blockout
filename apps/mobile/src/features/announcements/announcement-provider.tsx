import AsyncStorage from "@react-native-async-storage/async-storage";
import { useRootNavigationState, useSegments } from "expo-router";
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
import { useDiscovery } from "@/features/onboarding/discovery-provider";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { IconButton } from "@/shared/components/icon-button";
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

/** Expire the known result even on an idle screen. Long periods can exceed the native timer range. */
function useActiveAnnouncement(current?: Announcement) {
  const [tick, checkExpiry] = useReducer((n: number) => n + 1, 0);
  const announcement = activeAnnouncement(current);
  const endsAt = announcement?.endsAt;
  useEffect(() => {
    if (!endsAt) {
      return;
    }
    const remaining = Date.parse(endsAt) - Date.now();
    const timer = setTimeout(checkExpiry, Math.min(remaining, 2_147_483_647));
    return () => clearTimeout(timer);
  }, [endsAt, tick]);
  return announcement;
}

interface ReaderContext {
  enabled: boolean;
  available: boolean;
  priority: boolean;
  contentModal: boolean;
  setReportPending(pending: boolean): void;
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

function coversJourney(name: string) {
  return name === "support" || name === "match-document";
}

/** Check the journey under a document or support, even when both are stacked. */
function useReaderNavigation() {
  const segments = useSegments();
  const root = useRootNavigationState();
  const covered = coversJourney(segments[0]);
  // Expo's active root slot contains the app Stack. Stop at the first other route, including sign-in.
  const stack = covered ? root.routes[root.index]?.state : undefined;
  const journey = covered
    ? stack?.routes
        .slice(0, stack.index)
        .findLast(({ name }) => !coversJourney(name))?.name
    : segments[0];
  return {
    ordinary: journey === "(ordinary)",
    covered:
      covered ||
      segments.includes("(sheets)") ||
      segments.includes("filters") ||
      segments.includes("sign-in-invitation"),
  };
}

/** Keep one installation reader, independently of the visible tab. */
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
  const navigation = useReaderNavigation();
  const [reportPending, setReportPending] = useState(false);
  const enabled =
    ordinary &&
    discovery.complete &&
    navigation.ordinary &&
    (status === "guest" || status === "authenticated");
  const [contentVisible, setContentVisible] = useState(false);
  const display = useAutomaticDisplay(enabled);
  const { query, prefetch } = useCurrentAnnouncement(enabled);
  const announcement = useActiveAnnouncement(query.data?.announcement);
  const [opening, setOpening] = useState<{
    announcement: Announcement;
    automatic: boolean;
  }>();
  const { presentingConsent } = useSyncExternalStore(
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
  const contentModal = contentVisible || presentingConsent;
  const covered = navigation.covered || reportPending || contentModal;
  if (!enabled && opening) {
    setOpening(undefined);
  } else if (due && !opening && !covered) {
    setOpening({ announcement: due, automatic: true });
  }

  return (
    <Reader
      value={{
        enabled: enabled && !covered,
        contentModal,
        setReportPending,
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
          if (!opening && !due) {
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
      <ContentModalVisibility value={setContentVisible}>
        {children}
      </ContentModalVisibility>
    </Reader>
  );
}

export function useAnnouncementEntry(focused: boolean) {
  const presentation = useAnnouncementPresentation();
  const { colors } = useTheme();
  const feedback = useActionFeedback();
  const enabled = focused && presentation?.enabled;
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
