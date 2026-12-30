import { StyleSheet } from "react-native";
import Animated from "react-native-reanimated";
import Svg, {
  Defs,
  LinearGradient,
  Mask,
  RadialGradient,
  Rect,
  Stop,
} from "react-native-svg";
import { useId } from "react";
import { useNativeImageLifecycle } from "@/shared/images/use-native-image-lifecycle";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { BlurredArtwork, useArtworkOpacity } from "./blurred-artwork";
import { MaskedView } from "./masked-view";

const halo = tokens.media.halo;
const leadingFade =
  halo.leadingFadeWidth / (halo.width + halo.leadingFadeWidth);
const artworkWidth = 1 - leadingFade;
const fadeEnd = 0.8;

export type ArtworkHaloTreatment = "identity" | "crest";

interface ArtworkHaloProps {
  uri: string;
  treatment?: ArtworkHaloTreatment;
  testID?: string;
  /** Sporting halos blend after decoding and any required foreground display. */
  visible?: boolean;
}

/** Uses the host's media alignment and keeps decode failure local to the current source. */
export function ArtworkHalo({
  uri,
  treatment = "identity",
  testID = "sporting-logo-atmosphere",
  visible,
}: Readonly<ArtworkHaloProps>) {
  const image = useNativeImageLifecycle(uri);
  const id = useId();
  const { scheme } = useTheme();
  const shown =
    visible === undefined || (visible && image.status === "displayed");
  const opacity = useArtworkOpacity(
    shown ? halo.opacity[scheme] : 0,
    visible !== undefined,
  );
  if (image.status === "failed") {
    return null;
  }

  const fade = `${id}-fade`;
  const mask = `${id}-mask`;
  const radial = id + "-radial";
  const crest = treatment === "crest";
  const center = `${(leadingFade + artworkWidth * (crest ? 0.5 : 0.3)) * 100}%`;
  const radiusX = `${artworkWidth * (crest ? 0.5 / fadeEnd : 0.78) * 100}%`;
  return (
    <Animated.View
      accessible={false}
      pointerEvents="none"
      style={[
        styles.halo,
        opacity,
        {
          // MaskedView's legacy native manager cannot apply the Fabric blend mode.
          mixBlendMode: scheme === "dark" ? "screen" : "normal",
        },
      ]}
    >
      <MaskedView
        accessible={false}
        pointerEvents="none"
        style={styles.mask}
        maskElement={
          <Svg accessible={false} width="100%" height="100%">
            <Defs>
              <RadialGradient
                id={radial}
                cx={center}
                cy="50%"
                rx={radiusX}
                ry="60%"
              >
                <Stop offset={0} stopColor="white" stopOpacity={1} />
                <Stop offset={fadeEnd} stopColor="white" stopOpacity={0} />
              </RadialGradient>
              <LinearGradient id={fade} x1="0%" y1="0%" x2="100%" y2="0%">
                <Stop offset={0} stopColor="white" stopOpacity={0} />
                <Stop offset={leadingFade} stopColor="white" stopOpacity={1} />
              </LinearGradient>
              <Mask id={mask} x={0} y={0} width="100%" height="100%">
                <Rect width="100%" height="100%" fill={`url(#${fade})`} />
              </Mask>
            </Defs>
            <Rect
              mask={`url(#${mask})`}
              width="100%"
              height="100%"
              fill={`url(#${radial})`}
            />
          </Svg>
        }
      >
        <BlurredArtwork
          key={image.attemptKey}
          testID={testID}
          uri={uri}
          blurRadius={halo.blur}
          onLoad={visible === undefined ? undefined : image.onDisplay}
          onError={image.onError}
          style={styles.image}
        />
      </MaskedView>
    </Animated.View>
  );
}

const styles = StyleSheet.create({
  halo: {
    position: "absolute",
    width: halo.width,
    top: "50%",
    marginTop: -halo.height / 2,
    height: halo.height,
  },
  // The fade can extend outside the artwork frame. The surface clips it at its own outline.
  mask: {
    ...StyleSheet.absoluteFill,
    left: -halo.leadingFadeWidth,
  },
  image: {
    ...StyleSheet.absoluteFill,
    left: halo.leadingFadeWidth,
    transform: [{ scale: halo.scale }],
  },
});
