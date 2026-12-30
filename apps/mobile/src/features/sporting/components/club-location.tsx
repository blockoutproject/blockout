import { ChevronRight, MapPin } from "lucide-react-native";
import { Platform, StyleSheet, Text, View } from "react-native";
import MapView, { PROVIDER_GOOGLE } from "react-native-maps";
import type { ClubDetailResponse } from "../../../../.generated/schemas/index.zod";
import { EntrySection } from "@/shared/components/entry-group";
import { RevealSection } from "@/shared/components/section-content-reveal";
import { TextAction } from "@/shared/components/text-action";
import { useNativeHandoff } from "@/shared/native/use-native-handoff";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { mapDestination } from "./contact-link";

/** A published address alone never implies a map destination. */
export function ClubLocation({
  detail,
}: Readonly<{ detail: ClubDetailResponse }>) {
  const { colors, scheme } = useTheme();
  const { location, contacts } = detail;
  const locality =
    [contacts.postalCode, contacts.city].filter(Boolean).join(" ") ||
    location?.label;
  if (!contacts.address && !locality && !location) {
    return null;
  }

  const destination =
    location && mapDestination(`${location.latitude},${location.longitude}`);
  return (
    <RevealSection sectionKey="location">
      <EntrySection title="Localisation">
        <View style={styles.row}>
          {location && (
            <View
              accessible
              accessibilityRole="image"
              accessibilityLabel={`Localisation du club : ${location.label}`}
              pointerEvents="none"
              style={styles.preview}
            >
              <MapView
                style={StyleSheet.absoluteFill}
                provider={
                  Platform.OS === "android" ? PROVIDER_GOOGLE : undefined
                }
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
                showsPointsOfInterests={false}
                toolbarEnabled={false}
                zoomControlEnabled={false}
              />
              <View
                style={[
                  styles.pin,
                  { backgroundColor: colors.inverse, borderColor: colors.page },
                ]}
              >
                <MapPin
                  accessible={false}
                  size={tokens.size.icon.md}
                  color={colors.onInverse}
                />
              </View>
            </View>
          )}
          <View style={styles.description}>
            <Text style={[tokens.typography.strong, { color: colors.text }]}>
              {contacts.address || locality}
            </Text>
            {contacts.address && locality && (
              <Text
                style={[
                  tokens.typography.body,
                  { color: colors.secondaryText },
                ]}
              >
                {locality}
              </Text>
            )}
            {destination && (
              <MapLink key={destination} destination={destination} />
            )}
          </View>
        </View>
      </EntrySection>
    </RevealSection>
  );
}

function MapLink({ destination }: Readonly<{ destination: string }>) {
  const handoff = useNativeHandoff(destination);
  return (
    <TextAction
      accessibilityRole="link"
      label="Ouvrir la carte"
      size="compact"
      trailingIcon={ChevronRight}
      style={styles.action}
      onPress={handoff.open}
      loading={handoff.pending}
    />
  );
}

const styles = StyleSheet.create({
  row: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.md,
  },
  preview: {
    ...tokens.sporting.clubMapPreview,
    borderRadius: tokens.radius.lg,
    overflow: "hidden",
    alignItems: "center",
    justifyContent: "center",
  },
  pin: {
    width: tokens.size.control.compact,
    height: tokens.size.control.compact,
    alignItems: "center",
    justifyContent: "center",
    borderRadius: tokens.radius.full,
    borderWidth: tokens.border.thin,
  },
  description: { flex: 1 },
  action: { alignSelf: "flex-start" },
});
