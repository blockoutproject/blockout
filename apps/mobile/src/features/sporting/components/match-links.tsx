import { useNavigation } from "expo-router";
import {
  ArrowUpRight,
  ChevronRight,
  Play,
  type LucideIcon,
} from "lucide-react-native";
import { Pressable, StyleSheet, Text, View } from "react-native";
import type { MatchDetailResponse } from "../../../../.generated/schemas/index.zod";
import {
  ContributionEntryLoading,
  streamPlatform,
  streamPlatformLabels,
  type useContributionEntry,
} from "@/features/contributions/entry";
import { useSupportOrigin } from "@/features/support";
import { actionState, type ActionProps } from "@/shared/components/action";
import { LoadingIndicator } from "@/shared/components/loading-indicator";
import { TextAction } from "@/shared/components/text-action";
import { safeWebsite } from "@/shared/native/safe-website";
import { useNativeHandoff } from "@/shared/native/use-native-handoff";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { SportingAction } from "./sporting-action";

/** One primary action at the identity edge. History and reporting keep separate destinations. */
export function MatchLinks({
  detail,
  contribution,
}: Readonly<{
  detail: MatchDetailResponse;
  contribution: ReturnType<typeof useContributionEntry>;
}>) {
  const { colors } = useTheme();
  const {
    personalRead,
    publicOwnershipUnknown,
    primaryAction,
    manage,
    report,
  } = contribution;
  const url = safeWebsite(detail.streamUrl);
  let primary;
  if (publicOwnershipUnknown) {
    if (personalRead?.isLoading && personalRead.isEnabled) {
      primary = (
        <View style={styles.pending}>
          <ContributionEntryLoading />
        </View>
      );
    }
  } else if (primaryAction) {
    primary = <StreamButton {...primaryAction} />;
  } else if (url) {
    primary = (
      <OpenStreamButton
        key={`${detail.match.id}:${detail.streamContributionId ?? "professional"}:${url}`}
        matchId={detail.match.id}
        url={url}
        label={
          detail.match.category === "completed"
            ? "Regarder la rediffusion"
            : "Regarder le live"
        }
      />
    );
  }
  return (
    <>
      <SportingAction>{primary}</SportingAction>
      {(manage || report) && (
        <View style={[styles.secondary, { backgroundColor: colors.page }]}>
          {manage && (
            <TextAction
              label="Gérer mes propositions"
              onPress={manage}
              trailingIcon={ChevronRight}
            />
          )}
          {report && (
            <TextAction
              label="Signaler ce lien"
              onPress={report}
              trailingIcon={ChevronRight}
            />
          )}
        </View>
      )}
    </>
  );
}

/** Changing the published target unmounts its native handoff and feedback. */
function OpenStreamButton({
  matchId,
  url,
  label,
}: Readonly<{ matchId: string; url: string; label: string }>) {
  const navigation = useNavigation();
  const { open, pending, failed } = useNativeHandoff(url, () =>
    navigation.isFocused(),
  );
  useSupportOrigin(
    failed
      ? { screen: "match", targetId: matchId, action: "stream" }
      : undefined,
  );
  return (
    <StreamButton
      label={label}
      leadingIcon={Play}
      url={url}
      onPress={open}
      loading={pending}
    />
  );
}

/** Only an external destination carries provider colors and the outgoing arrow. */
function StreamButton({
  label,
  leadingIcon: Icon,
  onPress,
  url,
  loading = false,
}: Readonly<
  Pick<ActionProps, "label" | "onPress" | "loading"> & {
    leadingIcon: LucideIcon;
    url?: string;
  }
>) {
  const { colors } = useTheme();
  const { stream } = tokens.sporting;
  const platform = url && streamPlatform(new URL(url).hostname);
  const backgroundColor = platform ? stream[platform] : colors.accentPrimary;
  const color = platform ? stream.foreground : colors.onAccent;
  const provider = platform ? ` sur ${streamPlatformLabels[platform]}` : "";
  return (
    <Pressable
      accessibilityRole={url ? "link" : "button"}
      accessibilityLabel={label}
      accessibilityHint={
        url
          ? `Ouvrir le lien de diffusion${provider} en dehors de Blockout`
          : undefined
      }
      {...actionState(!onPress, loading)}
      onPress={onPress}
      style={({ pressed }) => [
        styles.button,
        !!url && styles.external,
        { backgroundColor, opacity: pressed ? tokens.opacity.pressed : 1 },
      ]}
    >
      <Icon accessible={false} color={color} size={tokens.size.icon.md} />
      <Text style={[styles.label, { color }]}>{label}</Text>
      {url && (
        <View style={[styles.arrow, { backgroundColor: color }]}>
          <ArrowUpRight
            accessible={false}
            color={backgroundColor}
            size={tokens.size.icon.entry}
            opacity={loading ? 0 : 1}
          />
          {loading && (
            <LoadingIndicator
              color={backgroundColor}
              style={StyleSheet.absoluteFill}
            />
          )}
        </View>
      )}
    </Pressable>
  );
}

const styles = StyleSheet.create({
  pending: { minWidth: tokens.layout.actions.minColumnWidth },
  secondary: {
    alignItems: "center",
    paddingHorizontal: tokens.spacing.screen,
    paddingTop: tokens.spacing.xs,
  },
  button: {
    minHeight: Math.max(
      tokens.touch.minimum,
      tokens.sporting.match.actionHeight,
    ),
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "center",
    gap: tokens.layout.actions.iconGap,
    paddingHorizontal: tokens.layout.actions.inset,
    paddingVertical: tokens.spacing.tight,
    borderRadius: tokens.layout.actions.radius,
  },
  external: { paddingRight: tokens.spacing.tight },
  label: { ...tokens.typography.headingSm, flexShrink: 1, textAlign: "center" },
  arrow: {
    borderRadius: tokens.radius.full,
    padding: tokens.spacing.sm,
  },
});
