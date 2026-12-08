import { Image, type ImageProps } from "expo-image";
import { StyleSheet } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";

/** Configured card media respects the live reduced-motion preference. */
export function CardIllustration({
  uri,
  onError,
}: Readonly<{ uri: string; onError: ImageProps["onError"] }>) {
  const { colors, reducedMotion } = useTheme();
  return (
    <Image
      // Expo Image applies the autoplay preference when it loads the native image.
      key={reducedMotion ? "still" : "motion"}
      accessible={false}
      source={{ uri }}
      cachePolicy="memory"
      autoplay={!reducedMotion}
      contentFit="contain"
      style={[styles.frame, { backgroundColor: colors.mediaPlaceholder }]}
      onError={onError}
    />
  );
}

const styles = StyleSheet.create({
  frame: {
    width: "100%",
    aspectRatio: 16 / 9,
  },
});
