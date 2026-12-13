import { MapPin, ExternalLink } from "lucide-react-native";
import { Platform, Pressable, StyleSheet, Text, View } from "react-native";
import MapView, { PROVIDER_GOOGLE } from "react-native-maps";
import type { ClubDetailResponse } from "../../../../.generated/schemas/index.zod";
import { Surface } from "@/shared/components/surface";
import { LoadingIndicator } from "@/shared/components/loading-indicator";
import { useNativeHandoff } from "@/shared/native/use-native-handoff";
import { useTheme } from "@/shared/theme/theme-provider";
import { actionState } from "@/shared/components/action";
import { controlOpacity } from "@/shared/components/control-styles";
import { tokens } from "@/shared/theme/tokens";
import { mapDestination } from "./contact-link";
import { SportingMapMarker } from "./sporting-map-marker";

/** The permitted club point supplies a passive preview; opening Maps never guesses a venue. */
export function ClubLocation({
  detail,
}: Readonly<{ detail: ClubDetailResponse }>) {
  const { colors, scheme } = useTheme();
  const location = detail.location;
  const municipality =
    [detail.contacts.postalCode, detail.contacts.city]
      .filter(Boolean)
      .join(" ") ||
    location?.label ||
    "Commune non renseignée";
  const handoff = useNativeHandoff(
    location
      ? mapDestination(`${location.latitude},${location.longitude}`)
      : undefined,
  );

  return (
    <Surface raised style={styles.card}>
      <View style={styles.municipality}>
        <MapPin
          accessible={false}
          size={tokens.size.icon.md}
          color={colors.icon}
        />
        <View style={styles.identity}>
          <Text style={[tokens.typography.label, { color: colors.text }]}>
            {municipality}
          </Text>
          {detail.contacts.address && (
            <Text
              style={[
                tokens.typography.metadata,
                { color: colors.secondaryText },
              ]}
            >
              {detail.contacts.address}
            </Text>
          )}
        </View>
      </View>
      {location && (
        <>
          <MapView
            style={styles.map}
            provider={Platform.OS === "android" ? PROVIDER_GOOGLE : undefined}
            userInterfaceStyle={scheme}
            region={{
              latitude: location.latitude,
              longitude: location.longitude,
              latitudeDelta: 0.02,
              longitudeDelta: 0.02,
            }}
            scrollEnabled={false}
            zoomEnabled={false}
            rotateEnabled={false}
            pitchEnabled={false}
            showsUserLocation={false}
            showsPointsOfInterests={false}
            toolbarEnabled={false}
            accessibilityLabel={`Localisation du club : ${location.label}`}
          >
            <SportingMapMarker
              identity={detail.club}
              kind="club"
              coordinate={{
                latitude: location.latitude,
                longitude: location.longitude,
              }}
            />
          </MapView>
          <Pressable
            accessibilityRole="link"
            accessibilityLabel="Ouvrir la commune sur la carte"
            onPress={handoff.open}
            {...actionState(false, handoff.pending)}
            style={({ pressed }) => [
              styles.action,
              { opacity: controlOpacity(false, pressed, handoff.pending) },
            ]}
          >
            <Text style={[tokens.typography.metadata, { color: colors.text }]}>
              Ouvrir la carte
            </Text>
            <View style={styles.disclosure}>
              {handoff.pending ? (
                <LoadingIndicator color={colors.icon} />
              ) : (
                <ExternalLink
                  accessible={false}
                  size={tokens.size.icon.sm}
                  color={colors.icon}
                />
              )}
            </View>
          </Pressable>
        </>
      )}
    </Surface>
  );
}

const styles = StyleSheet.create({
  disclosure: {
    width: tokens.size.icon.md,
    height: tokens.size.icon.md,
    alignItems: "center",
    justifyContent: "center",
  },
  card: { padding: 0, gap: 0 },
  municipality: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
    padding: tokens.spacing.lg,
  },
  identity: { flex: 1, gap: tokens.spacing.xs },
  map: { height: tokens.sporting.clubMapHeight },
  action: {
    minHeight: tokens.touch.minimum,
    paddingHorizontal: tokens.spacing.lg,
    paddingVertical: tokens.spacing.xs,
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "center",
    gap: tokens.spacing.xs,
  },
});
