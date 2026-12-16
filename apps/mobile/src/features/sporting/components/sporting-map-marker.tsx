import { useCallback, useRef } from "react";
import { Platform, StyleSheet, View } from "react-native";
import { Marker, type MapMarker, type MapMarkerProps } from "react-native-maps";
import { mediaRadius } from "@/shared/theme/media-radius";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { SportingLogo, type SportingLogoProps } from "./sporting-identity";

/** The transparent inset keeps the logo shadow inside the native marker bitmap. */
export function SportingMapMarker({
  identity,
  kind,
  ...props
}: Readonly<
  Pick<SportingLogoProps, "identity"> &
    Omit<MapMarkerProps, "anchor" | "centerOffset" | "children"> & {
      kind: "club" | "team";
    }
>) {
  const { colors } = useTheme();
  const marker = useRef<MapMarker>(null);
  const redraw = useCallback(() => marker.current?.redraw(), []);
  return (
    <Marker
      {...props}
      ref={marker}
      anchor={{ x: 0.5, y: 0.5 }}
      centerOffset={{ x: 0, y: 0 }}
    >
      <View collapsable={false} style={styles.marker}>
        <View
          style={[
            styles.plate,
            {
              backgroundColor: colors.logoSurface,
              boxShadow: colors.card.nestedShadow,
            },
          ]}
        >
          <SportingLogo
            identity={identity}
            kind={kind}
            pendingPlaceholder="skeleton"
            onArtworkSettled={Platform.OS === "android" ? redraw : undefined}
            presentation="entity"
            size={tokens.size.media.mapMarker}
          />
        </View>
      </View>
    </Marker>
  );
}

const styles = StyleSheet.create({
  marker: { padding: tokens.spacing.sm },
  plate: { borderRadius: mediaRadius(tokens.size.media.mapMarker) },
});
