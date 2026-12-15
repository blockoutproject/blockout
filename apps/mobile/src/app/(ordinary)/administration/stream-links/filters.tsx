import { useLocalSearchParams } from "expo-router";
import { useAccountSession } from "@/features/accounts/current-account";
import { ModerationFilters } from "@/features/contributions/components/moderation-filters";
import { moderationRouteFilters } from "@/features/contributions/model/moderation-route-filters";

/** One short contextual sheet owns its local criteria draft until explicit apply or dismissal. */
export default function ModerationFiltersRoute() {
  const { accountId } = useAccountSession();
  return (
    <ModerationFilters
      key={accountId}
      initial={moderationRouteFilters(useLocalSearchParams())}
    />
  );
}
