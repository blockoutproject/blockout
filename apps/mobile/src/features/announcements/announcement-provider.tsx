import AsyncStorage from "@react-native-async-storage/async-storage";
import { useSegments } from "expo-router";
import { Megaphone } from "lucide-react-native";
import {
  createContext,
  useContext,
  useEffect,
  useEffectEvent,
  useLayoutEffect,
  useRef,
  useState,
  useSyncExternalStore,
  type PropsWithChildren,
  type ReactNode,
} from "react";
import { AppState, Keyboard } from "react-native";
import { useAccessAdmission } from "@/features/access/admission";
import { useAccountSession } from "@/features/accounts/current-account";
import type { createInstallationAdvertisingPrivacy } from "@/features/advertising/advertising-privacy";
import { useDiscovery } from "@/features/onboarding/discovery-provider";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { IconButton } from "@/shared/components/icon-button";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import {
  activeAnnouncement,
  useCurrentAnnouncement,
  type Announcement,
} from "./api/reader";
import { AnnouncementPreviewVisibility } from "./components/announcement-card";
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

type Host = "home" | "search";
interface ReaderContext {
  host?: Host;
  available: boolean;
  priority: boolean;
  reader: ReactNode;
  check(): void;
  refresh(): Promise<Announcement | undefined>;
  open(announcement: Announcement): void;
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
    segments.includes("(sheets)") || segments.includes("sign-in-invitation");
  const enabled =
    ordinary &&
    discovery.complete &&
    segments[0] === "(ordinary)" &&
    (status === "guest" || status === "authenticated");
  const [preview, setPreview] = useState(false);
  const display = useAutomaticDisplay(enabled);
  const { query, prefetch } = useCurrentAnnouncement(enabled);
  const announcement = activeAnnouncement(query.data?.announcement);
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
  const occupied = opening || sheet || preview || presentingConsent;
  if (!enabled && opening) {
    setOpening(undefined);
  } else if (due && !occupied) {
    setOpening({ announcement: due, automatic: true });
  }

  return (
    <Reader
      value={{
        host: enabled ? (status === "guest" ? "search" : "home") : undefined,
        available: !!announcement,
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
          void prefetch();
        },
        async refresh() {
          const result = await query.refetch({ throwOnError: true });
          setManualRead(result.dataUpdatedAt);
          return activeAnnouncement(result.data?.announcement);
        },
        open(value) {
          if (AppState.currentState === "active") {
            setOpening({ announcement: value, automatic: false });
          }
        },
      }}
    >
      <AnnouncementPreviewVisibility value={setPreview}>
        {children}
      </AnnouncementPreviewVisibility>
    </Reader>
  );
}

export function useAnnouncementEntry(host: Host, focused: boolean) {
  const reader = useContext(Reader);
  const { colors } = useTheme();
  const feedback = useActionFeedback();
  const eligible = reader?.host === host;
  const enabled = focused && eligible;
  const request = useRef<Promise<Announcement | undefined> | null>(null);
  const check = useEffectEvent(() => reader?.check());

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
    if (!enabled || !reader || request.current || reader.reader) {
      return;
    }
    Keyboard.dismiss();
    feedback.clear();
    const current = reader.refresh();
    request.current = current;
    try {
      const fresh = await current;
      if (current === request.current && fresh) {
        reader.open(fresh);
      }
    } catch {
      if (current === request.current) {
        feedback.error();
      }
    } finally {
      if (current === request.current) {
        request.current = null;
      }
    }
  }

  return {
    badge: eligible && reader.available && (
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
    ),
  };
}
