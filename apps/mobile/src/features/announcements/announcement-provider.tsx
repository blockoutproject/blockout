import AsyncStorage from "@react-native-async-storage/async-storage";
import * as Notifications from "expo-notifications";
import { usePathname } from "expo-router";
import { Megaphone } from "lucide-react-native";
import {
  createContext,
  useContext,
  useEffect,
  useEffectEvent,
  useLayoutEffect,
  useRef,
  useState,
  type PropsWithChildren,
} from "react";
import { AppState, Keyboard } from "react-native";
import { useAccessAdmission } from "@/features/access/queries/use-access-admission";
import { useAccountSession } from "@/features/accounts/current-account";
import {
  needsPushPermissionPrompt,
  pushProjectId,
} from "@/features/notifications/native/push-registration";
import { useDiscovery } from "@/features/onboarding/discovery-provider";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { IconButton } from "@/shared/components/icon-button";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { useCurrentAnnouncement, type Announcement } from "./api/reader";
import { AnnouncementReader } from "./components/announcement-reader";

const marker = "blockout:last-announcement";

interface Launch {
  phase: "initial" | "requested" | "done";
  interrupted: boolean;
  seen?: string | null;
  promptPossible: boolean;
}

/** The installation read and the single decision outlive all account providers. */
export function useAnnouncementLaunch() {
  const launch = useRef<Launch>({
    phase: "initial",
    interrupted: false,
    promptPossible: !!pushProjectId,
  });
  useEffect(() => {
    const run = launch.current;
    void AsyncStorage.getItem(marker)
      .then((id) => {
        run.seen ??= id;
      })
      .catch(() => undefined);
    if (pushProjectId) {
      void Notifications.getPermissionsAsync()
        .then((permission) => {
          run.promptPossible = needsPushPermissionPrompt(permission);
        })
        .catch(() => undefined);
    }
    const subscription = AppState.addEventListener("change", (state) => {
      if (state !== "active") {
        run.interrupted = true;
      }
    });
    return () => subscription.remove();
  }, []);

  function skip() {
    launch.current.phase = "done";
  }

  return {
    skip,
    onTouchStart() {
      if (launch.current.phase === "requested") {
        launch.current.interrupted = true;
      }
    },
    request(read: () => Promise<unknown>) {
      if (launch.current.phase === "initial") {
        launch.current.phase = "requested";
        void read();
      }
    },
    take() {
      const { phase, interrupted, seen, promptPossible } = launch.current;
      skip();
      return {
        prepared: phase === "requested",
        interrupted,
        seen,
        promptPossible,
      };
    },
    markSeen(id: string) {
      launch.current.seen = id;
      void AsyncStorage.setItem(marker, id).catch(() => undefined);
    },
  };
}

type Host = "home" | "search";
interface ReaderContext {
  host?: Host;
  available: boolean;
  bypass: boolean;
  continueAsGuest(): void;
  skip(): void;
  enter(show: (announcement: Announcement) => void): void;
  refresh(): Promise<Announcement | undefined>;
  beginAnnouncement(automatic: boolean): boolean;
  markSeen(id: string): void;
}

const Reader = createContext<ReaderContext | null>(null);

export function useGuestAnnouncement() {
  return useContext(Reader);
}

function active(announcement?: Announcement) {
  return announcement && Date.parse(announcement.endsAt) > Date.now()
    ? announcement
    : undefined;
}

export function AnnouncementProvider({
  children,
  launch,
  beginAnnouncement,
}: Readonly<
  PropsWithChildren<{
    launch: ReturnType<typeof useAnnouncementLaunch>;
    beginAnnouncement: ReaderContext["beginAnnouncement"];
  }>
>) {
  const { ordinary, gate } = useAccessAdmission();
  const { status } = useAccountSession();
  const discovery = useDiscovery();
  const path = usePathname();
  const { data, refetch, prefetch, ready, bypass } = useCurrentAnnouncement();
  const host =
    status === "guest"
      ? "search"
      : status === "authenticated"
        ? "home"
        : undefined;

  useLayoutEffect(() => {
    const blocked = !ordinary && gate !== "checking";
    const discovering = !discovery.loading && !discovery.complete;
    const initialRoute =
      path === "/" ||
      path === "/sign-in" ||
      (host === "search" && path === "/search");
    const interrupted =
      !host && status !== "restoring" && status !== "signing-out";
    if (blocked || discovering || !initialRoute || interrupted) {
      launch.skip();
    } else if (ordinary && host === "home" && path === "/") {
      launch.request(prefetch);
    }
  }, [
    ordinary,
    gate,
    status,
    host,
    discovery.loading,
    discovery.complete,
    path,
    launch,
    prefetch,
  ]);

  /** Read Query directly so a batched React notification cannot move the entry deadline. */
  function enter(show: (announcement: Announcement) => void) {
    const { prepared, interrupted, seen, promptPossible } = launch.take();
    if (!prepared) {
      void prefetch();
      return;
    }
    const announcement = active(ready()?.announcement);
    if (
      !interrupted &&
      seen !== undefined &&
      announcement &&
      announcement.id !== seen &&
      AppState.currentState === "active" &&
      !(host === "home" && promptPossible) &&
      !Notifications.getLastNotificationResponse()
    ) {
      show(announcement);
    }
  }

  return (
    <Reader
      value={{
        host: ordinary && discovery.complete ? host : undefined,
        available: !!active(data?.announcement),
        bypass,
        beginAnnouncement,
        skip: launch.skip,
        enter,
        continueAsGuest() {
          if (host === "search") {
            launch.request(prefetch);
          }
        },
        async refresh() {
          const result = await refetch({ throwOnError: true });
          return active(result.data?.announcement);
        },
        markSeen: launch.markSeen,
      }}
    >
      {children}
    </Reader>
  );
}

/** Stay above the keyed personal calendar so resolving an account cannot remount the reader. */
export function useAnnouncementEntry(host: Host, focused: boolean) {
  const reader = useContext(Reader);
  const { colors } = useTheme();
  const feedback = useActionFeedback();
  const enabled = focused && reader?.host === host;
  const [opening, setOpening] = useState<{
    announcement: Announcement;
    automatic: boolean;
  }>();
  const [pending, setPending] = useState(false);
  const request = useRef<Promise<Announcement | undefined> | null>(null);

  function present(announcement: Announcement | undefined, automatic: boolean) {
    if (announcement && reader?.beginAnnouncement(automatic)) {
      setOpening({ announcement, automatic });
    }
  }

  const enter = useEffectEvent(() => {
    reader?.enter((announcement) => present(announcement, true));
  });
  const refresh = useEffectEvent(() => {
    void reader?.refresh().catch(() => undefined);
  });
  useLayoutEffect(() => {
    if (!enabled) {
      return;
    }
    enter();
    return () => {
      request.current = null;
      setPending(false);
    };
  }, [enabled, reader?.bypass]);

  useLayoutEffect(() => {
    if (!enabled) {
      return;
    }
    const subscription = AppState.addEventListener("change", (state) => {
      request.current = null;
      setPending(false);
      if (state === "active") {
        refresh();
      }
    });
    return () => {
      subscription.remove();
      setOpening(undefined);
    };
  }, [enabled]);

  async function reopen() {
    if (!reader || request.current || opening) {
      return;
    }
    Keyboard.dismiss();
    feedback.clear();
    setPending(true);
    const current = reader.refresh();
    request.current = current;
    try {
      const fresh = await current;
      if (current === request.current && AppState.currentState === "active") {
        present(fresh, false);
      }
    } catch {
      if (current === request.current) {
        feedback.error();
      }
    } finally {
      if (current === request.current) {
        request.current = null;
        setPending(false);
      }
    }
  }

  return {
    badge: enabled && reader?.available && (
      <IconButton
        label="Annonce du moment"
        loading={pending}
        onPress={() => void reopen()}
      >
        <Megaphone
          accessible={false}
          color={colors.icon}
          size={tokens.size.icon.lg}
        />
      </IconButton>
    ),
    reader: enabled && opening && reader && (
      <AnnouncementReader
        {...opening}
        markSeen={reader.markSeen}
        onClose={() => setOpening(undefined)}
      />
    ),
  };
}
