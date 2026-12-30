import { Image } from "expo-image";
import { ArtworkHalo } from "@/shared/components/artwork-halo";
import { ImageFallback } from "@/shared/components/image-fallback";
import { useEffect, type ReactNode } from "react";
import { StyleSheet, View } from "react-native";
import type { SportingIdentityResponse } from "../../../.generated/schemas/index.zod";
import { useNativeImageLifecycle } from "@/shared/images/use-native-image-lifecycle";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

/** Optional sports artwork keeps its fixed slot and native lifecycle; absent or failed artwork uses the nominal fallback. */
export interface SportingMediaProps {
  identity: Pick<SportingIdentityResponse, "name">;
  uri?: string;
  readRevision?: number;
  /** Only versioned public URLs can reuse decoded images across native views. */
  cacheInMemory?: boolean;
  loading?: boolean;
  /** Failure uses the nominal fallback; only its accessible alternative distinguishes absence. */
  error?: boolean;
  /** Diameter of the circular logo slot. */
  size?: number;
  /** Non-card presentations can retain their active media skeleton. */
  pendingPlaceholder?: "fallback" | "skeleton";
  /** A neutral plate follows the page theme until the artwork is visible. */
  themedFallback?: boolean;
  /** A native map marker snapshots its child after the fallback or decoded image is committed. */
  onArtworkSettled?: () => void;
  /** The owner places both layers. A failed sharp source withdraws its decoration as well. */
  renderWithAtmosphere?: (logo: ReactNode, atmosphere: ReactNode) => ReactNode;
}

/** Keeps the readable plate in place until the native foreground has drawn. */
export function SportingMedia({
  identity,
  uri,
  readRevision,
  cacheInMemory = false,
  loading = false,
  error = false,
  size = tokens.size.media.row,
  pendingPlaceholder = "fallback",
  themedFallback = false,
  onArtworkSettled,
  renderWithAtmosphere,
}: Readonly<SportingMediaProps>) {
  const { colors } = useTheme();
  const image = useNativeImageLifecycle(uri, readRevision);
  const failed = image.status === "failed";
  const available = !!uri && !failed;
  const displayed = available && image.status === "displayed";
  const busy = available ? !displayed : loading;
  useEffect(() => {
    if (!busy) {
      onArtworkSettled?.();
    }
  }, [busy, displayed, onArtworkSettled, uri]);
  const label = available
    ? error
      ? "Logo non actualisé"
      : "Logo"
    : loading
      ? "Chargement du logo"
      : error || failed
        ? "Logo indisponible"
        : "Logo absent";
  // An inscribed square keeps even the corners of a square logo inside the circle.
  const imageSize = size / Math.SQRT2;
  const showSkeleton = busy && pendingPlaceholder === "skeleton";
  // Updating the slot's accessibility state keeps Expo Image's native props stable after display.
  const logo = (
    <View
      accessible
      accessibilityRole="image"
      accessibilityLabel={`${label} : ${identity.name}`}
      accessibilityState={{ busy }}
      style={[
        styles.slot,
        {
          width: size,
          height: size,
          // Only the visible layer paints the circular edge.
          backgroundColor: displayed ? colors.logoSurface : undefined,
        },
      ]}
    >
      {available && (
        <Image
          key={image.attemptKey}
          accessible={false}
          testID="sporting-logo-image"
          source={{ uri }}
          cachePolicy={cacheInMemory ? "memory" : "none"}
          contentFit="contain"
          onDisplay={image.onDisplay}
          onError={image.onError}
          style={{
            width: imageSize,
            height: imageSize,
          }}
        />
      )}
      {!displayed && (
        <View
          pointerEvents="none"
          testID={showSkeleton ? undefined : "sporting-logo-fallback"}
          style={[
            StyleSheet.absoluteFill,
            styles.fallback,
            {
              backgroundColor: showSkeleton
                ? colors.skeleton
                : themedFallback
                  ? colors.neutralSelection
                  : colors.logoSurface,
            },
          ]}
        >
          {!showSkeleton && (
            <ImageFallback
              color={themedFallback ? colors.icon : colors.logoInk}
              size={
                size <= tokens.size.media.row
                  ? tokens.size.icon.md
                  : tokens.size.icon.lg
              }
            />
          )}
        </View>
      )}
    </View>
  );
  if (!renderWithAtmosphere) {
    return logo;
  }
  const halo = available ? <ArtworkHalo uri={uri} visible={displayed} /> : null;
  return renderWithAtmosphere(logo, halo);
}

const styles = StyleSheet.create({
  fallback: { alignItems: "center", justifyContent: "center" },
  slot: {
    alignItems: "center",
    justifyContent: "center",
    borderRadius: tokens.radius.full,
    overflow: "hidden",
  },
});
