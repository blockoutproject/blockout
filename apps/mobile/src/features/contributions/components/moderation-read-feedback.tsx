import type {
  UseInfiniteQueryResult,
  UseQueryResult,
} from "@tanstack/react-query";
import type { ReactNode } from "react";
import { Text } from "react-native";
import {
  AccountSessionFeedback,
  type AccountSession,
} from "@/features/accounts/current-account";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

interface ModerationRead {
  session: AccountSession;
  account: UseQueryResult;
  query: UseInfiniteQueryResult;
  canRetain: boolean;
}

/** The account read takes precedence. An append failure belongs to the list footer. */
export function moderationReadState({
  session,
  account,
  query,
  canRetain,
}: Readonly<ModerationRead>) {
  const authenticated = session.status === "authenticated";
  const denied = authenticated && !canRetain && account.isSuccess;
  const requiredRead = account.isError || account.isPending ? account : query;
  const listFailed =
    hasReadError(account) ||
    (hasReadError(query) && !query.isFetchNextPageError);
  const listLoading =
    !listFailed &&
    (session.status === "restoring" ||
      !!session.operation ||
      (authenticated && (account.isLoading || (canRetain && query.isLoading))));
  return { authenticated, denied, requiredRead, listFailed, listLoading };
}

/** Session recovery stays with F05. Only the active scene can restart a disabled private read. */
export function ModerationReadFeedback({
  state: { authenticated, denied, requiredRead },
  active = true,
  loadingContent,
}: Readonly<{
  state: ReturnType<typeof moderationReadState>;
  active?: boolean;
  loadingContent: ReactNode;
}>) {
  const { colors } = useTheme();
  if (!authenticated) {
    return <AccountSessionFeedback loadingContent={loadingContent} />;
  }
  if (denied) {
    return (
      <Text style={[tokens.typography.body, { color: colors.text }]}>
        La modération des liens vidéo n’est pas autorisée.
      </Text>
    );
  }
  return (
    <ReadFeedback
      loadingContent={loadingContent}
      query={requiredRead}
      onRetry={
        active
          ? () => requiredRead.refetch({ cancelRefetch: false })
          : undefined
      }
    />
  );
}
