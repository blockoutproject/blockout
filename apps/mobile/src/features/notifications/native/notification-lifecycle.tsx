import { MutationObserver, useQueryClient } from "@tanstack/react-query";
import * as Notifications from "expo-notifications";
import { useRootNavigationState, useRouter, useSegments } from "expo-router";
import { useEffect, useEffectEvent, useLayoutEffect, useRef } from "react";
import { AppState } from "react-native";
import { z } from "zod";
import { currentAccountFor } from "@/features/accounts/current-account";
import { createReadNotificationOptions } from "../api/inbox-mutations";
import { refreshRetainedInbox } from "../api/inbox-queries";
import { useInboxQueries } from "../api/use-inbox-queries";
import { pushProjectId, type PushRegistration } from "./push-registration";
import { useActionFeedback } from "@/shared/components/action-feedback";

// SDK 58 otherwise presents foreground messages while F14/native authentication is still initializing.
Notifications.setNotificationHandler({
  handleNotification: async () => ({
    shouldShowBanner: false,
    shouldShowList: false,
    shouldPlaySound: false,
    shouldSetBadge: false,
  }),
});
const routing = z.object({
  ownerAccountId: z.string().uuid(),
  notificationId: z.string().uuid(),
  matchId: z.string().uuid(),
});

/** Root-owned SDK subscriptions; current ordinary navigation is supplied by the existing access/discovery owners. */
export interface NotificationLifecycleProps {
  registration: PushRegistration;
  enabled: boolean;
  deferRegistration?: boolean;
}

/** Keeps registration and receipt with their session/Query owners, consuming taps only after root gate redirects settle. */
export function NotificationLifecycle({
  registration,
  enabled,
  deferRegistration,
}: Readonly<NotificationLifecycleProps>) {
  const { session, owner, queries } = useInboxQueries();
  useEffect(() => {
    // A prior app version may have left a count; unsupported native clearing never blocks startup.
    void Notifications.setBadgeCountAsync(0).catch(() => undefined);
  }, []);
  const { subject, accountId } = session;
  const client = useQueryClient();
  const router = useRouter();
  const navigation = useRootNavigationState();
  const [rootGroup] = useSegments();
  const feedback = useActionFeedback();
  const handled = useRef<string | undefined>(undefined);
  const ready =
    enabled &&
    !!navigation?.key &&
    // Protected-route redirects settle before a remembered tap is consumed; operations retain ordinary tap access.
    (rootGroup === "(ordinary)" || rootGroup === "(operations)") &&
    !["restoring", "authenticating", "signing-out"].includes(session.status);
  const available = enabled && !!queries;
  const registrationPending = useRef(false);
  useLayoutEffect(() => {
    registration.reset({ subject, accountId });
    return () => registration.reset({ subject: null, accountId: null });
  }, [registration, subject, accountId]);
  /** Current registration credentials stay with the original inbox owner and existing push boundary. */
  const register = useEffectEvent(
    (devicePushToken?: Notifications.DevicePushToken) => {
      if (!enabled || !queries || !pushProjectId) {
        return;
      }
      registrationPending.current = !!deferRegistration;
      if (deferRegistration) {
        return;
      }
      void registration.register(
        owner,
        pushProjectId,
        queries.request,
        session.getCredentials,
        devicePushToken,
      );
    },
  );
  const refresh = useEffectEvent(() => {
    refreshRetainedInbox(client, queries);
  });
  /** Consumes each remembered response once; reading and navigation stay independent under one tap's feedback. */
  const open = useEffectEvent(
    (response: Notifications.NotificationResponse) => {
      if (
        !ready ||
        response.actionIdentifier !== Notifications.DEFAULT_ACTION_IDENTIFIER
      ) {
        return;
      }
      const key = response.notification.request.identifier;
      if (handled.current === key) {
        return;
      }
      handled.current = key;
      const data = routing.safeParse(
        response.notification.request.content.data,
      );
      // Consume remembered tap context without inspecting or dismissing presented notifications.
      Notifications.clearLastNotificationResponse();
      if (!data.success) {
        return;
      }
      let reported = false;

      /** The consumed native tap owns both outcomes; its second failure never repeats the same notice. */
      function reportFailure() {
        if (reported) {
          return;
        }
        reported = true;
        feedback.error();
      }

      if (queries && data.data.ownerAccountId === owner.accountId) {
        const observer = new MutationObserver(client, {
          ...createReadNotificationOptions(client, owner, queries),
          gcTime: 0,
        });
        void observer
          .mutate(data.data.notificationId)
          .catch(() => {
            if (currentAccountFor(client, owner.accountId)) {
              reportFailure();
            }
          })
          .finally(() => observer.reset());
      }
      try {
        router.push({
          pathname: "/matches/[matchId]",
          params: { matchId: data.data.matchId },
        });
      } catch {
        reportFailure();
      }
    },
  );
  useEffect(() => {
    if (!available) {
      return;
    }

    register();
    const token = Notifications.addPushTokenListener((devicePushToken) => {
      register(devicePushToken);
    });
    const foreground = AppState.addEventListener("change", (state) => {
      if (state === "active") {
        register();
      }
    });
    return () => {
      token.remove();
      foreground.remove();
      registrationPending.current = false;
      registration.cancel();
    };
  }, [available, subject, accountId, registration]);
  // Dismissing a card resumes a deferred request without restarting active subscriptions.
  useEffect(() => {
    if (!deferRegistration && registrationPending.current) {
      register();
    }
  }, [deferRegistration]);
  useEffect(() => {
    if (!ready) {
      return;
    }

    const receive = Notifications.addNotificationReceivedListener(() => {
      refresh();
    });
    const tap = Notifications.addNotificationResponseReceivedListener(
      (response) => {
        open(response);
      },
    );
    const initial = Notifications.getLastNotificationResponse();
    if (initial) {
      open(initial);
    }
    return () => {
      receive.remove();
      tap.remove();
    };
  }, [ready, subject]);
  return null;
}
