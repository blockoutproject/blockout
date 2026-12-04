import { useImperativeHandle, type Ref } from "react";
import { View } from "react-native";
import type { MapViewProps, MapMarkerProps } from "react-native-maps";

/** Controlled native commands; fixture suites do not reproduce camera geometry or provider tile rendering. */
export const nativeMapCommands = {
  fitToCoordinates: jest.fn(),
  animateCamera: jest.fn(),
  setCamera: jest.fn(),
  getCamera: jest.fn().mockResolvedValue({ altitude: 10000, zoom: 8 }),
};

/** Preserves native map inputs and commands without announcing readiness or simulating a provider. */
function NativeMap({
  ref,
  ...props
}: Readonly<MapViewProps & { ref?: Ref<typeof nativeMapCommands> }>) {
  useImperativeHandle(ref, () => nativeMapCommands);
  return (
    <View onLayout={() => undefined} {...props} testID="native-map-boundary" />
  );
}

export const nativeMarkerCommands = { redraw: jest.fn() };

/** Exposes marker events and the native bitmap redraw command without simulating hit testing. */
function NativeMarker({
  ref,
  ...props
}: Readonly<MapMarkerProps & { ref?: Ref<typeof nativeMarkerCommands> }>) {
  useImperativeHandle(ref, () => nativeMarkerCommands);
  return <View {...props} />;
}

/** Shared native-only boundary for sporting maps and other screens importing their pool composition. */
export const nativeMaps = {
  __esModule: true,
  default: NativeMap,
  Marker: NativeMarker,
  PROVIDER_GOOGLE: "google",
  PROVIDER_DEFAULT: undefined,
};
