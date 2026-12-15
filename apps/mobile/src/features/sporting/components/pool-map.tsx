import { useQuery } from "@tanstack/react-query";
import { Image } from "expo-image";
import {
  ChevronRight,
  Minus,
  Plus,
  RefreshCw,
  RotateCcw,
  X,
} from "lucide-react-native";
import {
  useEffect,
  useEffectEvent,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from "react";
import { Platform, ScrollView, StyleSheet, Text, View } from "react-native";
import MapView, { PROVIDER_GOOGLE, type LatLng } from "react-native-maps";
import type {
  PoolParticipantResponse,
  PoolStandingsResponse,
  PoolSummaryResponse,
} from "../../../../.generated/schemas/index.zod";
import { useActionFeedback } from "@/shared/components/action-feedback";
import { useBottomContentInset } from "@/shared/components/bottom-content-inset";
import { Button } from "@/shared/components/button";
import { EntryGroup } from "@/shared/components/entry-group";
import { EntryRow } from "@/shared/components/entry-row";
import { IconButton } from "@/shared/components/icon-button";
import { PageScrollView } from "@/shared/components/page";

import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { EmptyState } from "@/shared/components/state-card";
import { hiddenScrollIndicators } from "@/shared/native/scroll-indicators";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { consultationOpeningPolicy } from "../api/consultation-queries";
import { useConsultationQueries } from "../api/use-consultation-queries";
import { useSportingNavigation } from "../navigation";
import {
  publishedMapRecord,
  type PublishedMapRecord,
} from "../model/published-map-record";
import { SportingLogo } from "./sporting-identity";
import { SportingMapMarker } from "./sporting-map-marker";
import { WinLossBar } from "./standing-performance-bar";
import { LoadingGroup } from "@/shared/components/loading-group";
import { Skeleton } from "@/shared/components/skeleton";

/** Before this much clear height, a single row keeps more of the map and team card reachable. */
const compactControlsHeight = 340;

/** The visited scene and pager share one read and its current gesture availability. */
export function usePoolMapParticipants(poolId: string, visited = true) {
  const queries = useConsultationQueries();
  const query = useQuery({
    ...queries.participants(poolId),
    ...consultationOpeningPolicy,
    subscribed: visited,
  });
  const failed = hasReadError(query);
  const hasLocations = query.data?.items.some((item) => item.location) ?? false;
  return { query, failed, hasLocations, interactive: hasLocations && !failed };
}

/** One exact pool's participant map; active permits its retained pane's explicit actions. */
export interface PoolMapProps {
  pool: PoolSummaryResponse;
  active?: boolean;
  participantRead: ReturnType<typeof usePoolMapParticipants>;
}

export function PoolMapLoading() {
  return (
    <LoadingGroup label="Chargement des participants" style={styles.fill}>
      <Skeleton height="100%" shape="rectangle" radius={0} />
    </LoadingGroup>
  );
}

/**
 * Keeps authorized camera and team selection mounted through a participant read failure.
 * The basemap owns gestures while the overlay offers one explicit refresh for both resources.
 */
export function PoolMap({
  pool,
  active = true,
  participantRead,
}: Readonly<PoolMapProps>) {
  const queries = useConsultationQueries();
  const {
    query: participants,
    failed,
    hasLocations,
    interactive,
  } = participantRead;
  const standings = useQuery({
    ...queries.standings(pool.pool.id),
    refetchOnMount: false,
    retryOnMount: false,
  });
  const [refreshing, setRefreshing] = useState(false);
  const data = participants.data;
  const recordUnavailable =
    hasReadError(standings) || standings.data?.availability === "unavailable";
  // Observe fetching before the gesture so the shared read publishes its active progress.
  const refreshLoading =
    (participants.isFetching || standings.isFetching) && refreshing;

  /** Refetches both existing resources; optional statistics never condition map identity or navigation. */
  async function refresh() {
    if (!active || refreshing) {
      return;
    }
    setRefreshing(true);
    try {
      await Promise.all([
        participants.refetch({ cancelRefetch: false }),
        standings.refetch({ cancelRefetch: false }),
      ]);
    } finally {
      setRefreshing(false);
    }
  }

  return (
    <View style={styles.fill}>
      {data && hasLocations && (
        <View
          style={[StyleSheet.absoluteFill, !interactive && styles.hidden]}
          pointerEvents={interactive ? "auto" : "none"}
          accessibilityElementsHidden={!interactive}
          importantForAccessibility={
            interactive ? "auto" : "no-hide-descendants"
          }
        >
          <ParticipantMap
            items={data.items}
            standings={standings.data}
            recordUnavailable={recordUnavailable}
            active={active && interactive}
            onRefresh={() => void refresh()}
            refreshing={refreshLoading}
          />
        </View>
      )}
      {failed || (data && !hasLocations) ? (
        <PageScrollView style={styles.fill}>
          <ScreenState>
            {failed ? (
              <ReadFeedback
                key={pool.pool.id}
                query={participants}
                onRetry={async () => {
                  if (active) {
                    await participants.refetch({ cancelRefetch: false });
                  }
                }}
                loadingContent={null}
              />
            ) : (
              <EmptyState
                title="Pas de lieu à afficher"
                description="La localisation des équipes n’est pas renseignée."
              >
                <Button
                  label="Actualiser"
                  leadingIcon={RefreshCw}
                  fullWidth
                  onPress={() => void refresh()}
                  loading={refreshLoading}
                  disabled={!active}
                />
              </EmptyState>
            )}
          </ScreenState>
        </PageScrollView>
      ) : participants.isLoading ? (
        <PoolMapLoading />
      ) : null}
    </View>
  );
}

/** Exact coordinate equivalence only; every source participant and club location label is retained. */
interface ParticipantPoint {
  key: string;
  coordinate: LatLng;
  items: PoolParticipantResponse[];
}

/** Groups identical numerical coordinates without rounding, displacement or proximity clustering. */
function participantPoints(
  items: readonly PoolParticipantResponse[],
): ParticipantPoint[] {
  const groups = new Map<string, ParticipantPoint>();
  for (const item of items) {
    if (!item.location) {
      continue;
    }
    const { latitude, longitude } = item.location;
    const key = `${latitude}:${longitude}`;
    const existing = groups.get(key);
    if (existing) {
      existing.items.push(item);
    } else {
      groups.set(key, {
        key,
        coordinate: { latitude, longitude },
        items: [item],
      });
    }
  }
  return [...groups.values()];
}

/** Owns only map interaction; selected data is derived from the latest admitted participants. */
function ParticipantMap({
  items,
  standings,
  recordUnavailable,
  active,
  onRefresh,
  refreshing,
}: Readonly<{
  active: boolean;
  recordUnavailable: boolean;
  items: PoolParticipantResponse[];
  standings: PoolStandingsResponse | undefined;
  onRefresh: () => void;
  refreshing: boolean;
}>) {
  const { colors, reducedMotion, scheme } = useTheme();
  const bottomInset = useBottomContentInset();
  const feedback = useActionFeedback();
  const currentActive = useRef(active);
  useLayoutEffect(() => {
    currentActive.current = active;
  }, [active]);
  const map = useRef<MapView>(null);
  const [ready, setReady] = useState(false);
  const [mapHeight, setMapHeight] = useState(0);
  const cameraAvailable = ready && mapHeight > 0;
  const cameraActionsDisabled = !active || !cameraAvailable;
  const compactControls =
    mapHeight > 0 && mapHeight - bottomInset <= compactControlsHeight;
  const controlSurface = [
    styles.surfaceControl,
    { backgroundColor: colors.surface, borderColor: colors.border },
  ];
  const bottomAttribution = { left: 0, top: 0, right: 0, bottom: bottomInset };
  const mapAttribution =
    Platform.OS === "android"
      ? { mapPadding: bottomAttribution }
      : {
          legalLabelInsets: { ...bottomAttribution, right: tokens.spacing.md },
          appleLogoInsets: { ...bottomAttribution, left: tokens.spacing.md },
        };
  const [selection, setSelection] = useState<
    { teamId: string } | { pointKey: string }
  >();
  const points = useMemo(() => participantPoints(items), [items]);
  const point =
    selection && "pointKey" in selection
      ? points.find((group) => group.key === selection.pointKey)
      : undefined;
  const selected =
    selection && "teamId" in selection
      ? items.find(
          (item) => item.location && item.team.team.id === selection.teamId,
        )
      : point?.items.length === 1
        ? point.items[0]
        : undefined;
  const choosing = point && point.items.length > 1;

  /** Frames current points only at initial readiness or an explicit command, without text geometry. */
  function fit() {
    if (!cameraAvailable || !map.current || !points.length) {
      return;
    }
    const coordinate = points[0].coordinate;
    // A lone marker keeps the existing viewport envelope; these camera bounds create no markers.
    const viewport =
      points.length === 1
        ? [
            {
              latitude: Math.min(90, coordinate.latitude + 0.075),
              longitude: Math.min(180, coordinate.longitude + 0.075),
            },
            {
              latitude: Math.max(-90, coordinate.latitude - 0.075),
              longitude: Math.max(-180, coordinate.longitude - 0.075),
            },
          ]
        : points.map((group) => group.coordinate);
    map.current.fitToCoordinates(viewport, {
      edgePadding: {
        top: tokens.spacing.md + 1.5 * tokens.touch.minimum + tokens.spacing.xs,
        // Keep the marker's full touch target clear of the right-hand control column.
        right: tokens.spacing["2xl"] + 1.5 * tokens.touch.minimum,
        // Google Maps already adds mapPadding to this command; MapKit's attribution insets do not affect it.
        bottom: 64 + (Platform.OS === "ios" ? bottomInset : 0),
        left: 40,
      },
      animated: false,
    });
  }

  const frameInitialPoints = useEffectEvent(() => fit());
  // Readiness and layout may arrive in either order; later content changes retain the native camera.
  useEffect(() => {
    frameInitialPoints();
  }, [cameraAvailable]);

  /** Lets the native camera own position and scale; no region mirror or tile-state detector is stored. */
  async function zoom(direction: 1 | -1) {
    if (!active) {
      return;
    }
    try {
      const camera = await map.current?.getCamera();
      if (!currentActive.current || !camera || !map.current) {
        return;
      }
      let change;
      if (Platform.OS === "ios" && camera.altitude !== undefined) {
        change = { altitude: camera.altitude / 2 ** direction };
      } else if (Platform.OS === "android" && camera.zoom !== undefined) {
        change = { zoom: camera.zoom + direction };
      } else {
        change = undefined;
      }
      if (!change) {
        return;
      }
      if (reducedMotion) {
        map.current.setCamera(change);
      } else {
        map.current.animateCamera(change);
      }
    } catch {
      if (currentActive.current) {
        feedback.error();
      }
    }
  }

  return (
    <View style={styles.fill}>
      <MapView
        ref={map}
        style={StyleSheet.absoluteFill}
        provider={Platform.OS === "android" ? PROVIDER_GOOGLE : undefined}
        userInterfaceStyle={scheme}
        showsUserLocation={false}
        showsMyLocationButton={false}
        showsPointsOfInterests={false}
        {...mapAttribution}
        toolbarEnabled={false}
        moveOnMarkerPress={false}
        zoomControlEnabled={false}
        rotateEnabled={false}
        pitchEnabled={false}
        onMapReady={() => setReady(true)}
        onLayout={({ nativeEvent }) => {
          const { width, height } = nativeEvent.layout;
          if (width > 0 && height > 0) {
            setMapHeight(height);
          }
        }}
        onPress={() => setSelection(undefined)}
      >
        {points.map((group) => {
          const first = group.items[0];
          const labels = [
            ...new Set(group.items.map((item) => item.location?.label)),
          ].join(" - ");
          return (
            <SportingMapMarker
              key={group.key}
              identity={first.team.team}
              kind="team"
              coordinate={group.coordinate}
              accessible
              accessibilityRole="button"
              accessibilityLabel={`${labels}: ${group.items.map((item) => item.team.team.name).join(", ")}`}
              accessibilityHint="Sélectionner une équipe à cette localisation"
              onPress={(event) => {
                event.stopPropagation();
                setSelection(
                  group.items.length > 1
                    ? { pointKey: group.key }
                    : { teamId: first.team.team.id },
                );
              }}
            />
          );
        })}
      </MapView>
      <View
        pointerEvents="box-none"
        style={[
          styles.overlay,
          { paddingBottom: bottomInset + tokens.spacing["2xl"] },
        ]}
      >
        <View pointerEvents="box-none" style={styles.mapActions}>
          <View style={controlSurface}>
            <IconButton
              label="Actualiser la carte"
              onPress={onRefresh}
              loading={refreshing}
              disabled={!active}
            >
              <RotateCcw color={colors.icon} size={tokens.size.icon.lg} />
            </IconButton>
          </View>
          <View
            pointerEvents="box-none"
            style={[styles.controls, compactControls && styles.compactControls]}
          >
            <View
              style={[controlSurface, !compactControls && styles.fitControl]}
            >
              <IconButton
                label="Afficher toutes les équipes"
                disabled={cameraActionsDisabled}
                onPress={() => {
                  setSelection(undefined);
                  fit();
                }}
              >
                <Image
                  source={require("../../../../assets/sporting/map-fit.svg")}
                  tintColor={colors.icon}
                  style={styles.glyph}
                />
              </IconButton>
            </View>
            <View style={controlSurface}>
              <IconButton
                label="Zoomer"
                disabled={cameraActionsDisabled}
                onPress={() => void zoom(1)}
              >
                <Plus color={colors.icon} size={tokens.size.icon.lg} />
              </IconButton>
            </View>
            <View style={controlSurface}>
              <IconButton
                label="Dézoomer"
                disabled={cameraActionsDisabled}
                onPress={() => void zoom(-1)}
              >
                <Minus color={colors.icon} size={tokens.size.icon.lg} />
              </IconButton>
            </View>
          </View>
        </View>
        {(selected || choosing) && (
          <View
            style={[
              styles.selection,
              { backgroundColor: colors.surface, boxShadow: colors.cardShadow },
            ]}
            testID="pool-map-selection"
          >
            <ScrollView
              key={selected?.team.team.id ?? point?.key}
              {...hiddenScrollIndicators}
              nestedScrollEnabled
              style={styles.summaryViewport}
              contentContainerStyle={styles.summary}
            >
              {selected ? (
                <ParticipantSummary
                  participant={selected}
                  active={active}
                  recordUnavailable={recordUnavailable}
                  record={
                    recordUnavailable
                      ? undefined
                      : publishedMapRecord(standings, selected.team.team.id)
                  }
                />
              ) : (
                <>
                  <View style={styles.summaryIdentity}>
                    <Text
                      accessibilityRole="header"
                      style={[styles.teamName, { color: colors.text }]}
                    >
                      Équipes à cette localisation
                    </Text>
                  </View>
                  <EntryGroup>
                    {point?.items.map(({ team: { team } }) => (
                      <EntryRow
                        key={team.id}
                        label={team.name}
                        disabled={!active}
                        icon={
                          <SportingLogo
                            identity={team}
                            kind="team"
                            size={tokens.size.media.match}
                          />
                        }
                        onPress={() => setSelection({ teamId: team.id })}
                      />
                    ))}
                  </EntryGroup>
                </>
              )}
            </ScrollView>
            <View
              style={[
                styles.selectionClose,
                { backgroundColor: colors.surface },
              ]}
            >
              <IconButton
                surface="header"
                label="Fermer"
                onPress={() => setSelection(undefined)}
              >
                <X
                  accessible={false}
                  color={colors.icon}
                  size={tokens.size.icon.lg}
                />
              </IconButton>
            </View>
          </View>
        )}
      </View>
    </View>
  );
}

/** Keeps exact participant identity/navigation available independently of its optional published record. */
function ParticipantSummary({
  participant,
  active,
  record,
  recordUnavailable,
}: Readonly<{
  recordUnavailable: boolean;
  participant: PoolParticipantResponse;
  active: boolean;
  record: PublishedMapRecord | undefined;
}>) {
  const { colors } = useTheme();
  const sporting = useSportingNavigation(active);
  const identity = participant.team.team;
  const matches = record?.matches;
  return (
    <>
      <View style={styles.summaryIdentity}>
        {record && (
          <View
            accessible
            accessibilityLabel={`Rang ${record.rank}`}
            style={[styles.rank, { backgroundColor: colors.rank.neutral }]}
          >
            <Text style={[tokens.typography.headingSm, { color: colors.text }]}>
              {record.rank}
            </Text>
          </View>
        )}
        <SportingLogo
          identity={identity}
          kind="team"
          presentation="entity"
          size={tokens.size.media.entity}
        />
        <Text
          accessibilityRole="header"
          style={[styles.teamName, { color: colors.text }]}
        >
          {identity.name}
        </Text>
        {record?.points !== undefined && (
          <View
            accessible
            accessibilityLabel={`${record.points} points`}
            style={styles.points}
          >
            <Text style={[tokens.typography.headingLg, { color: colors.text }]}>
              {record.points}
            </Text>
            <Text
              style={[
                tokens.typography.metadata,
                { color: colors.secondaryText },
              ]}
            >
              pts
            </Text>
          </View>
        )}
      </View>
      {(recordUnavailable || matches) && (
        <View style={[styles.record, { borderTopColor: colors.border }]}>
          {recordUnavailable ? (
            <Text
              style={[
                tokens.typography.metadata,
                { color: colors.secondaryText },
              ]}
            >
              Bilan indisponible
            </Text>
          ) : (
            matches && (
              <>
                <View style={styles.statistics}>
                  {(
                    [
                      ["Joués", matches.played],
                      ["Gagnés", matches.won],
                      ["Perdus", matches.lost],
                    ] as const
                  ).map(([label, value]) => (
                    <View
                      key={label}
                      accessible
                      accessibilityLabel={`${label} : ${value ?? "indisponible"}`}
                      style={styles.statistic}
                    >
                      <Text
                        style={[
                          tokens.typography.metadata,
                          styles.statisticText,
                          { color: colors.secondaryText },
                        ]}
                      >
                        {label}
                      </Text>
                      <Text
                        style={[
                          tokens.typography.strong,
                          styles.statisticText,
                          { color: colors.text },
                        ]}
                      >
                        {value ?? "-"}
                      </Text>
                    </View>
                  ))}
                </View>
                {matches.proportion && <WinLossBar {...matches.proportion} />}
              </>
            )
          )}
        </View>
      )}
      <Button
        label="Voir l’équipe"
        accessibilityLabel={`Voir l’équipe : ${identity.name}`}
        accessibilityRole="link"
        fullWidth
        variant="inverse"
        trailingIcon={ChevronRight}
        onPress={() => sporting.navigate("team", identity.id)}
      />
    </>
  );
}

const styles = StyleSheet.create({
  fill: { flex: 1 },
  hidden: { opacity: 0 },
  overlay: {
    ...StyleSheet.absoluteFill,
    paddingTop: tokens.spacing.md,
    paddingHorizontal: tokens.spacing.md,
    gap: tokens.spacing.sm,
  },
  mapActions: {
    flexShrink: 0,
    flexDirection: "row",
    alignItems: "flex-start",
    justifyContent: "space-between",
  },
  controls: {
    gap: tokens.spacing.xs,
  },
  compactControls: { flexDirection: "row" },
  surfaceControl: {
    borderWidth: tokens.border.thin,
    borderRadius: tokens.radius.full,
  },
  fitControl: { marginBottom: tokens.spacing.xs },
  glyph: { width: tokens.size.icon.lg, height: tokens.size.icon.lg },
  selection: {
    marginTop: "auto",
    minHeight: 0,
    flexShrink: 1,
    overflow: "hidden",
    borderRadius: tokens.radius.lg,
    padding: tokens.spacing.md,
  },
  selectionClose: {
    position: "absolute",
    top: tokens.spacing.md,
    right: tokens.spacing.md,
    borderRadius: tokens.radius.full,
  },
  summaryViewport: { flexGrow: 0, flexShrink: 1, minHeight: 0 },
  summary: { gap: tokens.spacing.md },
  summaryIdentity: {
    minHeight: tokens.touch.minimum,
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
    paddingRight: tokens.touch.minimum + tokens.spacing.sm,
  },
  teamName: { ...tokens.typography.strong, flex: 1, minWidth: 0 },
  rank: {
    minWidth: tokens.size.media.match,
    minHeight: tokens.size.media.match,
    paddingHorizontal: tokens.spacing.xs,
    borderRadius: tokens.radius.control,
    alignItems: "center",
    justifyContent: "center",
  },
  points: { alignItems: "center", flexShrink: 1, maxWidth: "28%" },
  record: {
    borderTopWidth: tokens.border.thin,
    paddingTop: tokens.spacing.md,
    gap: tokens.spacing.sm,
  },
  statistics: { flexDirection: "row" },
  statistic: {
    flex: 1,
    minWidth: 0,
    alignItems: "center",
    gap: tokens.spacing.optical,
  },
  statisticText: { flexShrink: 1, textAlign: "center" },
});
