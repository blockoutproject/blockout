import { Platform, type TextStyle } from "react-native";
import { cardSurfaces } from "./card-surfaces";
import {
  actionFinish,
  lightSelection,
  capsuleFinish,
  neutralSurface,
  raisedDark,
} from "./finishes";

/** Shared design roles are stable across appearances. Palette values are implementation details. */
const reference = {
  white: "#FFFFFF",
  darkCanvas: "#0D0D0E",
  neutral900: "#171717",
};
const overlayScrim = "#050508AD";
const border = { thin: 1, subtle: 1.5, medium: 2 };

/** Sporting owners supply both approved appearances; the theme never derives division colors. */
export interface ContextColors {
  primary: string;
  onAction: string;
}

/** These action and count badge pairs keep the same contrast in both appearances. */
const actionColors = {
  dangerAction: "#B42340",
  onDangerAction: reference.white,
  successAction: "#287E63",
  onSuccessAction: reference.white,
};

/** Semantic color roles retain identical keys in light and dark modes. */
export const appearanceColors = {
  light: {
    action: actionFinish.light,
    capsule: capsuleFinish.light,
    card: cardSurfaces(false, border.thin),
    canvas: "#FCFCFD",
    solidCanvas: reference.white,
    canvasHighlight: "#7E8FB2",
    canvasHighlightStart: 0.025,
    canvasTintStart: 0.01,
    canvasHighlightEnd: 0.05,
    canvasTintEnd: 0.05,
    surface: reference.white,
    subtle: "#2021240F",
    // Soft grouped surface approved through the native moderation review; its designated-library projection is tracked by F08.
    insetSurface: "#20212408",
    mediaPlaceholder: "#EDEDEE",
    // UI Library media/logo-surface stays white in both appearances; fallback content retains neutral ink.
    logoSurface: reference.white,
    logoInk: reference.neutral900,
    // UI Library rank/* semantic aliases; only an explicitly published position selects a medal.
    rank: {
      first: "#EDD79C",
      firstContent: "#4E3911",
      second: "#DCE2EC",
      secondContent: "#283344",
      third: "#EBBD9F",
      thirdContent: "#513423",
      neutral: "#EDEDF0",
    },
    // UI Library performance/*; the source must supply qualified won/lost counts.
    performance: { won: "#287E63", lost: "#C7CBD3" },
    skeleton: "#EDEDEE",
    // Published UI Library surface/skeleton-header; ink remains surface/skeleton in both regions.
    skeletonHeader: "#EBEBEB",
    onDarkAccent: reference.white,
    onLightAccent: "#000000",
    raised: "#FFFFFFF7",
    // Neutral primary and inverse actions share this contrast pair.
    inverse: reference.neutral900,
    onInverse: "#F7F7F8",
    sportingSurfaceAlpha: "0C",
    border: "#20212424",
    fieldBorder: "#83868D",
    capsuleShadow: "0px 3px 12px #1424412B",
    text: "#1C1C1E",
    accentPrimary: reference.neutral900,
    onAccentPrimary: reference.white,
    secondaryText: "#414958",
    icon: "#1C1C1E",
    error: "#B42340",
    ...actionColors,
    focus: "#555555",
    overlayScrim,
    onScrim: reference.white,
    successSubtle: "#287E6314",
    onSuccessSubtle: "#287E63",
    warning: "#F4C66A",
    onWarning: reference.neutral900,
    // F01 Bilan uses the UI Library status/warning-subtle and icon/warning-on-surface roles.
    warningSubtle: "#FFF3D6",
    warningOnSurface: "#9A6112",
    // Informational treatments include source status.
    info: "#52697A",
    onInfo: reference.white,
    errorSubtle: "#B4234014",
    // Error toasts layer this fill over the ordinary surface.
    errorToastSubtle: "#B4234010",
    // The top confirmation layers its tint over an opaque surface and keeps 4.5:1 text contrast.
    successToastSubtle: "#287E6311",
  },
  dark: {
    action: actionFinish.dark,
    capsule: capsuleFinish.dark,
    card: cardSurfaces(true, border.thin),
    canvas: reference.darkCanvas,
    solidCanvas: reference.darkCanvas,
    canvasHighlight: "#7885A5",
    canvasHighlightStart: 0.05,
    canvasTintStart: 0.01,
    canvasHighlightEnd: 0.075,
    canvasTintEnd: 0.08,
    surface: neutralSurface.dark,
    subtle: "#FFFFFF14",
    insetSurface: "#FFFFFF08",
    mediaPlaceholder: "#2B2B2D",
    logoSurface: reference.white,
    logoInk: reference.neutral900,
    rank: {
      first: "#E8CD87",
      firstContent: "#4E3911",
      second: "#C5CFDE",
      secondContent: "#283344",
      third: "#D6A17F",
      thirdContent: "#513423",
      neutral: "#242528",
    },
    performance: { won: "#76BCA6", lost: "#565A63" },
    skeleton: "#2B2B2D",
    skeletonHeader: "#121212",
    onDarkAccent: reference.white,
    onLightAccent: "#000000",
    raised: raisedDark,
    inverse: "#F7F7F8",
    onInverse: reference.neutral900,
    sportingSurfaceAlpha: "1C",
    border: "#FFFFFF2E",
    fieldBorder: "#74777F",
    capsuleShadow: "0px 3px 12px #00000073",
    text: "#F7F7F8",
    accentPrimary: lightSelection,
    onAccentPrimary: reference.neutral900,
    secondaryText: "#E1E4EB",
    icon: "#F7F7F8",
    error: "#FFB3C3",
    ...actionColors,
    focus: "#F7F7F8",
    overlayScrim,
    onScrim: reference.white,
    // The action remains the same green; subtle feedback follows the dark semantic mode.
    successSubtle: "#76BCA614",
    onSuccessSubtle: "#76BCA6",
    warning: "#F4C66A",
    onWarning: reference.neutral900,
    warningSubtle: "#4A2F08",
    warningOnSurface: "#F4C66A",
    info: "#A9BBC7",
    onInfo: reference.neutral900,
    errorSubtle: "#FFB3C314",
    errorToastSubtle: "#FFB3C314",
    successToastSubtle: "#76BCA614",
  },
};

/** Context Color/Neutral aliases resolved through the current Semantic Color appearance. */
export const neutralContext: { light: ContextColors; dark: ContextColors } = {
  light: {
    primary: appearanceColors.light.accentPrimary,
    onAction: appearanceColors.light.onAccentPrimary,
  },
  dark: {
    primary: appearanceColors.dark.accentPrimary,
    onAction: appearanceColors.dark.onAccentPrimary,
  },
};

/** Membership aliases retain both Semantic Color appearances; eligibility never changes sporting context. */
export const membershipColors = {
  light: {
    fill: reference.neutral900,
    content: reference.white,
    border: "#20212424",
  },
  dark: {
    fill: lightSelection,
    content: reference.neutral900,
    border: "#FFFFFF2E",
  },
  pro: {
    light: {
      fill: "#E7D39B",
      content: "#201E19",
      border: "#C1AA68",
      text: "#886820",
      wordmark: "#9E844C",
    },
    dark: {
      fill: "#E2C985",
      content: "#201E19",
      border: "#A99662",
      text: "#E2C985",
      wordmark: "#CFAE70",
    },
  },
};

/** Semantic spacing roles reuse these core values rather than introducing parallel numbers. */
const spacing = {
  none: 0,
  xs: 4,
  tight: 6,
  sm: 8,
  compact: 10,
  md: 12,
  lg: 16,
  xl: 20,
  "2xl": 24,
  optical: 2,
};

/** Active Core radius values; media roles below project their existing aliases by frame size. */
const radius = {
  xs: 4,
  sm: 8,
  control: 12,
  lg: 16,
  media: 6,
  panelInset: 18,
  panel: 22,
  full: 999,
};

/** Platform touch/minimum: the native OS is fixed for the application's lifetime. */
const touch = { minimum: Platform.OS === "android" ? 48 : 44 };

/** Core, Typography, Motion and Platform roles share a typed token structure. */
export const tokens = {
  spacing: { ...spacing, screen: spacing.lg },
  // Safe-area and keyboard measurements remain native; these are content roles only.
  layout: {
    header: 48,
    accessHeaderClearance: 69,
    width: { narrow: 256, compact: 320 },
    content: { start: spacing.sm, end: spacing.lg },
    form: { gap: spacing.lg, labelGap: spacing.tight },
    actions: {
      gap: spacing.sm,
      minColumnWidth: 128,
      radius: radius.full,
      inset: spacing.lg,
      compactInset: spacing.md,
      verticalInset: spacing.sm,
      iconGap: spacing.sm,
    },
    announcement: {
      inset: spacing.md,
      frameGutter: spacing.xs,
      copyGap: spacing.xs,
    },
    search: {
      headerInset: 14,
      gap: spacing.tight,
      headingMinHeight: 28,
      rowMinHeight: 64,
    },
    selection: {
      tabRadius: radius.control,
      tabInset: spacing.lg,
      compactTabInset: spacing.md,
      tabVerticalInset: spacing.optical,
      capsuleRadius: radius.panelInset,
      layoutRadius: radius.control,
      checkedStroke: 2.75,
      gap: spacing.sm,
    },
    list: { gap: spacing.md },
    section: { gap: spacing["2xl"] },
    surface: { inset: spacing.lg, gap: spacing.md },
    // UI Library Core layout/identity/rail-width and min-height; public card dimensions include its border.
    identity: { railWidth: 84, minHeight: 136 },
  },
  radius,
  media: {
    radius: {
      inline: radius.xs,
      compact: radius.media,
      list: radius.sm,
      tile: radius.control,
      preview: radius.lg,
      profile: radius.panelInset,
    },
    // The original identity card supplies the common artwork frame and intensity.
    halo: {
      width: 150,
      height: 168,
      compactHeight: 120,
      leadingFadeWidth: 15,
      blur: 14,
      scale: 3,
      opacity: { light: 0.34, dark: 0.42 },
    },
  },
  size: {
    control: { default: 48, compact: 36, season: 34 },
    icon: { sm: 16, disclosure: 18, md: 20, lg: 24 },
    media: {
      row: 40,
      filter: 46,
      division: 34,
      entity: 48,
      match: 32,
      profile: 64,
      sportingIdentity: 96,
      sportingCompact: 32,
      mapMarker: 52,
    },
  },
  touch,
  border,
  opacity: { disabled: 0.45, searchIcon: 0.78 },
  // Native presets own their tint. The header fallback projects overlay/header-scroll from the UI Library.
  blur: {
    navigation: {
      intensity: 100,
      headerIntensity: 85,
      androidReduction: 2.8125,
      headerTint: {
        light:
          Platform.OS === "android"
            ? "default"
            : "systemUltraThinMaterialLight",
        dark: "systemUltraThinMaterialDark",
      } as const,
      headerVeil: {
        light: "rgba(255, 255, 255, 0.5)",
        dark: "rgba(17, 17, 18, 0.5)",
      },
      tint: {
        light: "systemThickMaterialLight" as const,
        dark: "systemThickMaterialDark" as const,
      },
    },
  },
  motion: {
    compact: { duration: 220, easing: [0.2, 0.7, 0.2, 1] as const },
    // Stagger the first visible content units.
    contentReveal: {
      initialTranslateY: 8,
      duration: 220,
      stagger: 60,
    },
    slow: 480,
    // Selection remains immediate while its decoration follows.
    navigation: {
      duration: 280,
      headerRevealDistance: 240,
      iconScale: 1.04,
      iconLift: 1,
      accentEntryDuration: 330,
      accentReturnDuration: 420,
      accentReturnInkDuration: 140,
    },
  },
  sporting: {
    divisionRingAlpha: "B0",
    headerMinHeight: 72,
    teamMinHeight: 64,
    scoreSize: 40,
    calendarShadowGutter: 12,
    calendarMatch: { teamMinHeight: 56, timeWidth: 56 },
    dateMinWidth: 120,
    statusDot: 4,
    informationLabelWidth: 76,
    // The basemap remains native and dynamic.
    clubMapHeight: 210,
    setTeamBottom: 18,
    coverSize: 574,
    coverBlur: 20,
    coverOpacity: 0.32,
    coverVeilOpacity: 0.28,
    entityRow: { minHeight: 81, inset: 13, crestSize: 52, ringWidth: 4 },
    standingsRowMinHeight: 68,
    standingsRankWidth: 28,
    standingsRankHeight: 32,
    standingsMarkerWidth: 3,
    standingsMarkerHeight: 40,
    standingsPointsWidth: 34,
    standingsCard: {
      firstMinHeight: 256,
      secondMinHeight: 236,
      thirdMinHeight: 216,
      rowMinHeight: 128,
      podiumRankWidth: 30,
      podiumRankHeight: 36,
      nameMinHeight: 40,
      tintOpacity: 0.16,
      performanceHeight: 3,
    },
  } as const,
  // Select the bundled static face explicitly so approved weights stay consistent across platforms.
  typography: {
    bodyLg: { fontFamily: "Outfit-Regular", fontSize: 16, lineHeight: 24 },
    body: { fontFamily: "Outfit-Regular", fontSize: 14, lineHeight: 20 },
    strong: { fontFamily: "Outfit-SemiBold", fontSize: 14, lineHeight: 20 },
    title: { fontFamily: "Outfit-SemiBold", fontSize: 18, lineHeight: 24 },
    heading: { fontFamily: "Outfit-Bold", fontSize: 20, lineHeight: 26 },
    // UI Library Heading/S and Heading/L, used by the official standings composition.
    headingSm: { fontFamily: "Outfit-Bold", fontSize: 16, lineHeight: 22 },
    headingLg: {
      fontFamily: "Outfit-Bold",
      fontSize: 24,
      lineHeight: 30,
      letterSpacing: -0.12,
    },
    // UI Library Heading/XL supports larger headings across discovery and sporting content.
    headingXl: {
      fontFamily: "Outfit-Bold",
      fontSize: 32,
      lineHeight: 38,
      letterSpacing: -0.32,
    },
    navigation: { fontFamily: "Outfit-Bold", fontSize: 16, lineHeight: 22 },
    // Native text scaling supplies enlarged navigation labels.
    navigationLabel: {
      fontFamily: "Outfit-Medium",
      fontSize: 11,
      lineHeight: 15,
    },
    // Convert relative letter spacing to React Native logical points (13 × 1%, 12 × 2%).
    label: {
      fontFamily: "Outfit-SemiBold",
      fontSize: 13,
      lineHeight: 18,
      letterSpacing: 0.13,
    },
    metadata: {
      fontFamily: "Outfit-Medium",
      fontSize: 12,
      lineHeight: 16,
      letterSpacing: 0.24,
    },
    sportingRowName: {
      fontFamily: "Outfit-Bold",
      fontSize: 18,
      lineHeight: 21,
      letterSpacing: -0.52,
    },
    sportingRowDetail: {
      fontFamily: "Outfit-Medium",
      fontSize: 12.5,
      lineHeight: 16,
    },
    // Pattern / Set Scores uses dedicated set-number and point typography.
    setNumber: {
      fontFamily: "Outfit-Medium",
      fontSize: 10,
      lineHeight: 13,
      letterSpacing: 0.2,
    },
    setScore: { fontFamily: "Outfit-Bold", fontSize: 24, lineHeight: 28.8 },
  } satisfies Record<string, TextStyle>,
};
