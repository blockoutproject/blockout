import { randomUUID } from "expo-crypto";
import Constants from "expo-constants";
import * as Notifications from "expo-notifications";
import { AndroidImportance } from "expo-notifications";
import { Platform } from "react-native";
import {
  deletePushSubscription,
  replacePushSubscription,
} from "../../../../.generated/mobile";
import { PushSubscriptionResponse } from "../../../../.generated/schemas/index.zod";
import type { InboxOwner, InboxRequest } from "../api/inbox-queries";
import { readPushInstallation } from "./installation-identity";

type GetCredentials = () => Promise<{ accessToken: string } | undefined>;

const projectId: unknown =
  Constants.easConfig?.projectId ?? Constants.expoConfig?.extra?.eas?.projectId;

export const pushProjectId =
  typeof projectId === "string" ? projectId : undefined;

export function needsPushPermissionPrompt(
  permission: Notifications.NotificationPermissionsStatus,
) {
  return !permission.granted && permission.canAskAgain;
}

interface Connection extends InboxOwner {
  readonly accountId: string;
  id: string;
  putDispatched: boolean;
  credentials: GetCredentials;
}

interface RegistrationRequest {
  controller: AbortController;
  projectId: string;
  devicePushToken?: Notifications.DevicePushToken;
}

export type PushRegistration = ReturnType<typeof createPushRegistration>;

/** One connection per sign-in. Registration failures wait for the next ordinary occasion. */
export function createPushRegistration() {
  let connection: Connection | undefined;
  let currentRequest: RegistrationRequest | undefined;
  // One storage read/write per process owner also prevents competing first-registration UUID creation.
  let installation: Promise<string> | undefined;

  /** Stops obsolete work without claiming that an already transmitted PUT can be recalled. */
  function cancel() {
    currentRequest?.controller.abort();
    currentRequest = undefined;
  }

  function takeConnection() {
    const original = connection;
    cancel();
    connection = undefined;
    return original;
  }

  /** Drop the association when either the native principal or the business account changes. */
  function reset(owner: InboxOwner) {
    if (
      connection &&
      (connection.subject !== owner.subject ||
        connection.accountId !== owner.accountId)
    ) {
      takeConnection();
    }
  }

  return {
    cancel,
    reset,
    /** Converts the acquired or listener-supplied native token for the current sign-in. */
    async register(
      owner: InboxOwner,
      projectId: string,
      request: InboxRequest,
      credentials: GetCredentials,
      devicePushToken?: Notifications.DevicePushToken,
    ) {
      if (!owner.accountId) {
        return;
      }
      reset(owner);
      connection ??= {
        subject: owner.subject,
        accountId: owner.accountId,
        id: randomUUID(),
        putDispatched: false,
        credentials,
      };

      // Only a known matching token is an echo. A new token can supersede an unfinished read.
      const activeToken = currentRequest?.devicePushToken;
      if (
        currentRequest?.projectId === projectId &&
        (!devicePushToken ||
          (activeToken?.type === devicePushToken.type &&
            activeToken.data === devicePushToken.data))
      ) {
        return;
      }

      cancel();
      const original = connection;
      const pending = {
        controller: new AbortController(),
        projectId,
        devicePushToken,
      };
      currentRequest = pending;
      const { signal } = pending.controller;
      try {
        if (Platform.OS === "android") {
          await Notifications.setNotificationChannelAsync("default", {
            name: "Notifications",
            importance: AndroidImportance.DEFAULT,
          });
          signal.throwIfAborted();
        }
        let permission = await Notifications.getPermissionsAsync();
        signal.throwIfAborted();
        if (needsPushPermissionPrompt(permission)) {
          permission = await Notifications.requestPermissionsAsync();
          signal.throwIfAborted();
        }
        if (!permission.granted) {
          return;
        }
        installation ??= readPushInstallation().catch((error: unknown) => {
          installation = undefined;
          throw error;
        });
        const installationId = await installation;
        signal.throwIfAborted();
        if (!pending.devicePushToken) {
          pending.devicePushToken =
            await Notifications.getDevicePushTokenAsync();
          signal.throwIfAborted();
        }
        const token = await Notifications.getExpoPushTokenAsync({
          projectId,
          devicePushToken: pending.devicePushToken,
        });
        signal.throwIfAborted();
        const options = await request(signal);
        signal.throwIfAborted();
        await replacePushSubscription(
          original.accountId,
          original.id,
          { installationId, expoPushToken: token.data },
          {
            ...options,
            signal: options.signal ?? signal,
            schema: PushSubscriptionResponse,
            onDispatch() {
              original.putDispatched = true;
            },
          },
        );
      } catch {
        // Best effort only: no replay, provider payload logging or new unavailable-account state.
      } finally {
        if (currentRequest === pending) {
          currentRequest = undefined;
        }
      }
    },
    /** Account erasure owns remote deletion. Retire only the erased account's local connection. */
    abandon(accountId: string) {
      if (connection?.accountId === accountId) {
        takeConnection();
      }
    },
    /** Captures the old association before waiting and bounds all cleanup I/O to three seconds. */
    async remove(): Promise<void> {
      const original = takeConnection();
      if (!original?.putDispatched) {
        return;
      }
      const controller = new AbortController();
      let timer: ReturnType<typeof setTimeout> | undefined;
      const deadline = new Promise<void>((resolve) => {
        timer = setTimeout(() => {
          controller.abort();
          resolve();
        }, 3000);
      });
      /** Credentials remain SDK-owned and are never retained solely to retry cleanup. */
      const deleteOriginal = async () => {
        const credentials = await original.credentials();
        if (!credentials || controller.signal.aborted) {
          return;
        }
        await deletePushSubscription(original.accountId, original.id, {
          signal: controller.signal,
          headers: { Authorization: `Bearer ${credentials.accessToken}` },
        });
      };
      try {
        await Promise.race([deleteOriginal().catch(() => undefined), deadline]);
      } finally {
        clearTimeout(timer);
        controller.abort();
      }
    },
  };
}
