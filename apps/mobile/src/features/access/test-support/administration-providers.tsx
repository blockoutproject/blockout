import { useLayoutEffect, type PropsWithChildren } from "react";
import {
  QueryClientProvider,
  useQueryClient,
  type QueryClient,
} from "@tanstack/react-query";
import { AccountSessionProvider } from "@/features/accounts/session/account-session-provider";
import { AccountFeedbackProvider } from "@/features/accounts/test-support/account-feedback-provider";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { ApplicationAccessProvider } from "../queries/use-application-access";

type ClientObserver = { onClient(client: QueryClient): void };

/** Administration editors use the real public and account caches. Each suite controls its own I/O. */
export function AdministrationProviders({
  children,
  publicClient,
  onClient,
}: Readonly<
  PropsWithChildren<ClientObserver & { publicClient: QueryClient }>
>) {
  return (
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
  );
}

/** Exposes the current account cache for refresh and cleanup, without automatic read retries. */
function PrivateQueries({
  children,
  onClient,
}: Readonly<PropsWithChildren<ClientObserver>>) {
  const client = useQueryClient();
  useLayoutEffect(() => {
    client.setQueryDefaults([], { retry: false });
    client.setMutationDefaults([], { gcTime: Infinity });
    onClient(client);
  }, [client, onClient]);
  return children;
}
