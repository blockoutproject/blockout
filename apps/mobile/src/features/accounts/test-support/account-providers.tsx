import { useLayoutEffect, type PropsWithChildren } from "react";
import {
  QueryClientProvider,
  useQueryClient,
  type QueryClient,
} from "@tanstack/react-query";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import { AccountSessionProvider } from "../session/account-session-provider";
import { AccountFeedbackProvider } from "./account-feedback-provider";

type ClientObserver = { onClient(client: QueryClient): void };

/** Account interactions keep the public cache separate from the current session's cache. */
export function AccountProviders({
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
            <PrivateAccountQueries onClient={onClient}>
              <AccountFeedbackProvider>{children}</AccountFeedbackProvider>
            </PrivateAccountQueries>
          </AccountSessionProvider>
        </ApplicationAccessProvider>
      </ThemeProvider>
    </QueryClientProvider>
  );
}

/** Surface failures on the first read and leave cache disposal to each fixture. */
export function PrivateAccountQueries({
  children,
  onClient,
}: Readonly<PropsWithChildren<ClientObserver>>) {
  const client = useQueryClient();
  client.setQueryDefaults([], { retry: false, gcTime: Infinity });
  client.setMutationDefaults([], { gcTime: Infinity });
  useLayoutEffect(() => onClient(client), [client, onClient]);
  return children;
}
