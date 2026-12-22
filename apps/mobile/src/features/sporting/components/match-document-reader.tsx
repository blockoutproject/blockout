import {
  useCallback,
  useContext,
  useLayoutEffect,
  useState,
  useEffectEvent,
} from "react";
import { useFocusEffect, useIsFocused, useRouter } from "expo-router";
import { ScrollView, StyleSheet, Text, View } from "react-native";
import Pdf from "react-native-pdf";
import { SafeAreaView } from "react-native-safe-area-context";
import { X } from "lucide-react-native";
import type { File } from "expo-file-system";
import type { MatchDocumentKindEnum } from "../../../../.generated/schemas/index.zod";
import { useAccountSession } from "@/features/accounts/current-account";
import { useOrdinaryRequest } from "@/features/access/ordinary-request";
import { MatchDocumentContext } from "./match-document-provider";
import { ApiError } from "@/shared/api/api-fetch";
import { Page } from "@/shared/components/page";
import { ScreenState } from "@/shared/components/screen-state";
import { ErrorState } from "@/shared/components/state-card";
import { LoadingGroup } from "@/shared/components/loading-group";
import { Skeleton } from "@/shared/components/skeleton";
import { IconButton } from "@/shared/components/icon-button";
import { useReportOrigin } from "@/features/support";
import { hiddenScrollIndicators } from "@/shared/native/scroll-indicators";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import {
  downloadMatchDocument,
  matchDocumentLabels,
  releaseMatchDocument,
} from "../api/match-document";

/** Closing removes the reader. If eligibility is lost under assistance, only the file is released immediately. */
export function MatchDocumentReader() {
  const { opening, setOpening } = useContext(MatchDocumentContext) ?? {};
  const router = useRouter();
  const admission = useOrdinaryRequest();
  const [openingBypass] = useState(admission.bypass);
  const current =
    admission.admitted && openingBypass === admission.bypass && opening;
  const focused = useIsFocused();
  useReportOrigin(
    current && focused
      ? {
          screen: "match",
          targetType: "match",
          targetId: current.matchId,
          action: "document",
        }
      : undefined,
  );
  useLayoutEffect(() => () => setOpening?.(undefined), [setOpening]);
  useFocusEffect(
    useCallback(() => {
      if (!current) {
        if (router.canGoBack()) {
          router.back();
        } else {
          router.replace("/");
        }
      }
    }, [current, router]),
  );
  const { colors } = useTheme();
  if (!current) {
    return null;
  }
  const { matchId, kind } = current;
  return (
    <Page accessibilityViewIsModal>
      <View style={styles.header}>
        <IconButton
          surface="header"
          label="Fermer le document"
          onPress={() => router.back()}
        >
          <X
            accessible={false}
            size={tokens.size.icon.lg}
            color={colors.icon}
          />
        </IconButton>
        <Text
          accessibilityRole="header"
          accessibilityLabel={matchDocumentLabels[kind]}
          numberOfLines={1}
          ellipsizeMode="tail"
          style={[styles.title, { color: colors.text }]}
        >
          {matchDocumentLabels[kind]}
        </Text>
      </View>
      <SafeAreaView edges={["bottom"]} style={styles.pdf}>
        <DocumentAttempt matchId={matchId} kind={kind} />
      </SafeAreaView>
    </Page>
  );
}

/** Owns cancellable file attempts and decoding; Retry retains its card until the native reader completes. */
function DocumentAttempt({
  matchId,
  kind,
}: Readonly<{ matchId: string; kind: MatchDocumentKindEnum }>) {
  const session = useAccountSession();
  const admission = useOrdinaryRequest();
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<{
    file?: File;
    status: "loading" | "failed" | "ready";
  }>({
    status: "loading",
  });
  const { colors } = useTheme();
  /** Captures only the current admission/credentials for this native attempt, without restarting it on rerenders. */
  const request = useEffectEvent(async (signal: AbortSignal) => {
    if (!admission.admitted) {
      throw new ApiError("http", 403);
    }
    const credentials = admission.bypass
      ? await session.getCredentials()
      : undefined;
    signal.throwIfAborted();
    if (admission.bypass && !credentials) {
      throw new ApiError("http", 401);
    }
    return admission.request({
      signal,
      headers: credentials
        ? { Authorization: `Bearer ${credentials.accessToken}` }
        : undefined,
    });
  });
  useLayoutEffect(() => {
    const controller = new AbortController();
    let file: File | undefined;

    /** Ordinary public reads never request credentials; bypass uses the captured principal once. */
    async function open() {
      try {
        file = await downloadMatchDocument(
          matchId,
          kind,
          await request(controller.signal),
        );
        if (controller.signal.aborted) {
          releaseMatchDocument(file);
        } else {
          setState({ file, status: "loading" });
        }
      } catch {
        if (!controller.signal.aborted) {
          setState({ status: "failed" });
        }
      }
    }

    void open();
    return () => {
      controller.abort();
      if (file) {
        releaseMatchDocument(file);
      }
    };
  }, [matchId, kind, attempt]);
  const retrying = attempt > 0 && state.status === "loading";
  const showError = state.status === "failed" || retrying;
  return (
    <View style={styles.pdf}>
      {state.file && (
        <View
          style={[styles.pdf, showError && styles.hiddenReader]}
          pointerEvents={showError ? "none" : "auto"}
          accessibilityElementsHidden={showError}
          importantForAccessibility={showError ? "no-hide-descendants" : "auto"}
        >
          <Pdf
            key={state.file.uri}
            style={[styles.pdf, { backgroundColor: colors.canvas }]}
            source={{ uri: state.file.uri }}
            renderActivityIndicator={() =>
              showError ? <></> : <DocumentLoading />
            }
            onLoadComplete={() =>
              setState((current) => ({ ...current, status: "ready" }))
            }
            onError={() => {
              if (state.file) {
                releaseMatchDocument(state.file);
              }
              setState({ status: "failed" });
            }}
          />
        </View>
      )}
      {showError ? (
        <ScrollView
          {...hiddenScrollIndicators}
          style={styles.stateOverlay}
          contentContainerStyle={styles.stateContent}
        >
          <ScreenState>
            <ErrorState
              retrying={retrying}
              onRetry={() => {
                setState({ status: "loading" });
                setAttempt((value) => value + 1);
              }}
            />
          </ScreenState>
        </ScrollView>
      ) : (
        !state.file && <DocumentLoading />
      )}
    </View>
  );
}

/** Both native pending slots use the approved reader's shared text skeletons. */
function DocumentLoading() {
  return (
    <LoadingGroup label="Chargement du document" style={styles.loading}>
      <Skeleton width="64%" height={tokens.typography.heading.lineHeight} />
      <Skeleton height={tokens.typography.body.lineHeight} />
      <Skeleton width="76%" height={tokens.typography.body.lineHeight} />
    </LoadingGroup>
  );
}

const styles = StyleSheet.create({
  header: {
    flexDirection: "row",
    alignItems: "center",
    paddingHorizontal: tokens.spacing.lg,
    minHeight: tokens.layout.header,
  },
  title: {
    ...tokens.typography.navigation,
    flex: 1,
    textAlign: "center",
    marginRight: tokens.touch.minimum,
  },
  pdf: { flex: 1 },
  hiddenReader: { opacity: 0 },
  stateOverlay: StyleSheet.absoluteFill,
  stateContent: { flexGrow: 1 },
  loading: {
    flex: 1,
    width: "100%",
    padding: tokens.spacing.screen,
    gap: tokens.spacing.lg,
  },
});
