import { View } from "react-native";
import { LoadingGroup } from "@/shared/components/loading-group";
import { LogoSkeleton, Skeleton } from "@/shared/components/skeleton";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { tokens } from "@/shared/theme/tokens";
import { useStandingRankWidth } from "./standing-rank";
import { standingsLayout } from "./standing-table";

export function StandingsLoading() {
  return (
    <LoadingGroup label="Chargement du classement">
      <StandingsSkeleton />
    </LoadingGroup>
  );
}

/** Team and Pool also use these rows under their own initial read announcement. */
export function StandingsSkeleton() {
  const rankWidth = useStandingRankWidth();
  return (
    <View>
      {Array.from({ length: 6 }, (_, index) => (
        <View key={index} style={standingsLayout.row}>
          <Skeleton
            width={rankWidth}
            height={tokens.sporting.standingsRankHeight}
          />
          <LogoSkeleton size={tokens.sporting.standingsLogoSize} />
          <View style={standingsLayout.copy}>
            <TextSkeleton width="75%" />
            <View style={standingsLayout.counts}>
              {[0, 1, 2].map((key) => (
                <Skeleton
                  key={key}
                  width="15%"
                  height={tokens.typography.strong.fontSize}
                  radius={tokens.radius.xs}
                />
              ))}
            </View>
          </View>
          <Skeleton
            width={tokens.sporting.standingsPointsWidth}
            height={tokens.sporting.standingsPointsHeight}
          />
        </View>
      ))}
    </View>
  );
}
