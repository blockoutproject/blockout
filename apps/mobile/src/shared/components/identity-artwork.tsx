import { Image } from "expo-image";
import { useNativeImageLifecycle } from "@/shared/images/use-native-image-lifecycle";
import type { ReactNode } from "react";
import { StyleSheet, View } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";

/** The profile supplies an authorized portrait and its named fallback. */
export interface IdentityArtworkProps {
  uri?: string;
  loading?: boolean;
  label: string;
  fallback: ReactNode;
}

/** Fills the clipped IdentityCard slot and covers a new source until native display. */
export function IdentityArtwork({
  uri,
  loading = false,
  label,
  fallback,
}: Readonly<IdentityArtworkProps>) {
  const { colors } = useTheme();
  const image = useNativeImageLifecycle(uri);
  const pending = uri ? image.status === "pending" : loading;
  return (
    <View
      style={[styles.artwork, { backgroundColor: colors.mediaPlaceholder }]}
    >
      {uri && image.status !== "failed" ? (
        <Image
          key={image.attemptKey}
          accessible
          accessibilityRole="image"
          accessibilityLabel={label}
          accessibilityState={{ busy: pending }}
          source={{ uri }}
          cachePolicy="none"
          contentFit="cover"
          style={StyleSheet.absoluteFill}
          onDisplay={image.onDisplay}
          onError={image.onError}
        />
      ) : (
        !pending && fallback
      )}
      {pending && (
        <View
          pointerEvents="none"
          accessible={!uri}
          accessibilityRole={!uri ? "image" : undefined}
          accessibilityLabel={!uri ? label : undefined}
          accessibilityState={{ busy: true }}
          style={[
            StyleSheet.absoluteFill,
            { backgroundColor: colors.skeleton },
          ]}
        />
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  artwork: {
    ...StyleSheet.absoluteFill,
    alignItems: "center",
    justifyContent: "center",
  },
});
