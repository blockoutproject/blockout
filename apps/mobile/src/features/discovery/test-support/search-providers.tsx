import { useLayoutEffect, useState, type PropsWithChildren } from "react";
import {
  QueryClientProvider,
  useQueryClient,
  type QueryClient,
} from "@tanstack/react-query";
import { GestureHandlerRootView } from "react-native-gesture-handler";
import { SafeAreaProvider } from "react-native-safe-area-context";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import { AccountSessionProvider } from "@/features/accounts/session/account-session-provider";
import { AccountFeedbackProvider } from "@/features/accounts/test-support/account-feedback-provider";

type ClientObserver = { onClient(client: QueryClient): void };

/** Search suites share real session and query owners, with their own advertising and navigation boundaries. */
export function SearchProviders({
  children,
  publicClient,
  onClient,
}: Readonly<
  PropsWithChildren<ClientObserver & { publicClient: QueryClient }>
>) {
  return (
    <GestureHandlerRootView>
      <SafeAreaProvider
        initialMetrics={{
          frame: { x: 0, y: 0, width: 390, height: 844 },
          insets: { top: 0, right: 0, bottom: 0, left: 0 },
        }}
      >
        <QueryClientProvider client={publicClient}>
          <ThemeProvider>
            <ApplicationAccessProvider>
              <AccountSessionProvider>
                <PrivateQueries onClient={onClient}>
                  <AccountFeedbackProvider>{children}</AccountFeedbackProvider>
                </PrivateQueries>
              </AccountSessionProvider>
            </ApplicationAccessProvider>
          </ThemeProvider>
        </QueryClientProvider>
      </SafeAreaProvider>
    </GestureHandlerRootView>
  );
}

/** Disable automatic retries before the first Search observer starts its read. */
function PrivateQueries({
  children,
  onClient,
}: Readonly<PropsWithChildren<ClientObserver>>) {
  const client = useQueryClient();
  useState(() => {
    client.setQueryDefaults([], { retry: false });
    return true;
  });
  useLayoutEffect(() => onClient(client), [client, onClient]);
  return children;
}
