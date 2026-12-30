import { Platform, type TextStyle, type ViewStyle } from "react-native";
import { cardSurfaces } from "./card-surfaces";
import {
  neutralSelection,
  neutralBorder,
  neutralSurface,
  raisedDark,
} from "./finishes";

/** Shared design roles are stable across appearances. Palette values are implementation details. */
const lightDivisionTop = "#FFFFFFEB";
const darkDivisionTop = "#181819F0";
const reference = { white: "#FFFFFF", neutral900: "#171717" };
const overlayScrim = "#1010127A";
const border = { thin: 1, subtle: 1.5 };

/** Sporting owners supply both approved appearances; the theme never derives division colors. */
export interface ContextColors {
  primary: string;
  onAction: string;
}

/** Context Color/Neutral aliases resolved through the current Semantic Color appearance. */
export const neutralContext: { light: ContextColors; dark: ContextColors } = {
  light: {
    primary: reference.neutral900,
    onAction: reference.white,
  },
  dark: {
    primary: neutralSelection.light,
    onAction: reference.neutral900,
  },
};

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
    command: {
      backgroundColor: reference.white,
      borderColor: neutralBorder.light,
      borderWidth: border.thin,
    },
    scoreShadow: "0px 2px 6px #00000014",
    card: cardSurfaces(false, border.thin),
    canvas: "#FCFCFD",
    page: reference.white,
    sporting: {
      ink: "#39181E",
      club: "linear-gradient(180deg, #F3F5FA 10%, #EAEFF5 58%, #D9DEE8 93%)",
      divisionTop: lightDivisionTop,
      division: `linear-gradient(180deg, ${lightDivisionTop} 10%, #FFFFFFE0 58%, #FFFFFFA3 93%)`,
      attribute: "#FFFFFFC0",
    },
    surface: reference.white,
    subtle: "#2021240F",
    // Soft grouped surface approved through the native moderation review; its designated-library projection is tracked by F08.
    insetSurface: "#20212408",
    mediaPlaceholder: "#EDEDEE",
    neutralSelection: neutralSelection.light,
    // Loaded artwork stays on the same white surface in both appearances.
    logoSurface: reference.white,
    logoInk: reference.neutral900,
    // Shared rank colors for the standings list and selected map team.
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
    raised: "#FFFFFFF7",
    // Neutral primary and inverse actions share this contrast pair.
    inverse: reference.neutral900,
    onInverse: "#F7F7F8",
    sportingSurfaceAlpha: "0C",
    border: neutralBorder.light,
    fieldBorder: "#83868D",
    capsuleShadow: "0px 3px 12px #1424412B",
    text: "#1C1C1E",
    accentPrimary: neutralContext.light.primary,
    onAccent: neutralContext.light.onAction,
    secondaryText: "#414958",
    icon: "#1C1C1E",
    error: "#B42340",
    ...actionColors,
    focus: "#555555",
    overlayScrim,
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
    command: {
      backgroundColor: "#000000",
      borderColor: neutralBorder.dark,
      borderWidth: border.thin,
    },
    scoreShadow: "0px 2px 6px #00000038",
    card: cardSurfaces(true, border.thin),
    canvas: "#0D0D0E",
    page: "#0D0D0E",
    sporting: {
      ink: "#F7F7F8",
      club: "linear-gradient(180deg, #16171C 10%, #1D2028 58%, #2C303B 93%)",
      divisionTop: darkDivisionTop,
      division: `linear-gradient(180deg, ${darkDivisionTop} 10%, #181819CC 58%, #18181980 93%)`,
      attribute: "#FFFFFF20",
    },
    surface: neutralSurface.dark,
    subtle: "#FFFFFF14",
    insetSurface: "#FFFFFF08",
    mediaPlaceholder: "#2B2B2D",
    neutralSelection: neutralSelection.dark,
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
    raised: raisedDark,
    inverse: "#F7F7F8",
    onInverse: reference.neutral900,
    sportingSurfaceAlpha: "1C",
    border: neutralBorder.dark,
    fieldBorder: "#74777F",
    capsuleShadow: "0px 3px 12px #00000073",
    text: "#F7F7F8",
    accentPrimary: neutralContext.dark.primary,
    onAccent: neutralContext.dark.onAction,
    secondaryText: "#E1E4EB",
    icon: "#F7F7F8",
    error: "#FFB3C3",
    ...actionColors,
    focus: "#F7F7F8",
    overlayScrim,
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
  badge: 6,
  invitation: 26,
  scoreCompact: 10,
  panelInset: 18,
  panel: 22,
  full: 999,
};

const slantAngle = 6;
const slant = [{ skewX: `-${slantAngle}deg` }];
const scoreSize = 40;
const tabIndicatorHeight = 40;
const touch = { minimum: Platform.OS === "android" ? 48 : 44 };

/** Core, Typography, Motion and Platform roles share a typed token structure. */
export const tokens = {
  spacing: { ...spacing, screen: spacing.lg },
  // Safe-area and keyboard measurements remain native; these are content roles only.
  layout: {
    header: 48,
    accessHeaderClearance: 69,
    width: { compact: 320, personalControl: 88 },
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
    capsule: { width: 274, guestWidth: 156, indicatorWidth: 42 },
    selection: {
      tabRadius: radius.scoreCompact,
      tabInset: spacing.md,
      tabIndicatorHeight,
      tabVerticalInset: (touch.minimum - tabIndicatorHeight) / 2,
      checkedStroke: 2.75,
    },
    list: { gap: spacing.md },
    section: { gap: spacing["2xl"], titleGap: spacing.tight },
    surface: { inset: spacing.lg, gap: spacing.md },
    collection: { toolbarMinHeight: touch.minimum },
    search: { headingMinHeight: 28 },
  },
  radius,
  slant,
  counterSlant: [{ skewX: `${slantAngle}deg` }],
  media: {
    radius: {
      list: radius.sm,
      preview: radius.lg,
      profile: radius.panelInset,
    },
  },
  size: {
    control: { default: 48, compact: 36, season: 34 },
    icon: { sm: 16, entry: 18, md: 20, lg: 24 },
    media: {
      inline: 24,
      row: 40,
      entity: 48,
      match: 32,
      profile: 64,
      portrait: 80,
      mapMarker: 52,
    },
  },
  touch,
  border,
  opacity: { disabled: 0.45, pressed: 0.9 },
  motion: {
    compact: { duration: 220, easing: [0.2, 0.7, 0.2, 1] as const },
    // Stagger the first visible content units.
    contentReveal: {
      initialTranslateY: 8,
      duration: 220,
      stagger: 60,
    },
    slow: 480,
    navigation: { duration: 280 },
  },
  pro: {
    ink: "#25232D",
    badgeHeight: 28,
    badge: {
      backgroundColor: "#EAE6FF",
      backgroundImage: [
        "radial-gradient(ellipse 66% 110% at 86% 0%, #B4CEFF, #C6DAFF9E 50%, #C6DAFF00)",
        "radial-gradient(ellipse 75% 100% at 12% 100%, #F6B6D8, #FAC7E1A6 56%, #FAC7E100)",
        "linear-gradient(128deg, #F9F5FF 1%, #EAE6FF 55%, #FFDCD8)",
      ].join(", "),
    },
    rim: {
      backgroundImage:
        "linear-gradient(98deg, #92B9F4, #BAA9EF 28%, #EDACCE 63%, #EDACCE 76%, #92B9F4)",
    },
  },
  sporting: {
    stream: {
      youtubeSize: 22,
      youtube: "#DF0025",
      twitch: "#6522C0",
      facebook: "#0866D5",
      foreground: reference.white,
    },
    match: {
      teamLogo: 62,
      actionHeight: 46,
      badgeWidth: 92,
      badgeHeight: 46,
      digitWidth: 22,
      statusHeight: 32,
      setWidth: 67,
    },
    scoreCell: {
      minWidth: scoreSize,
      minHeight: scoreSize,
      padding: spacing.xs,
      borderRadius: radius.scoreCompact,
      transform: slant,
      justifyContent: "center",
      alignItems: "center",
    } satisfies ViewStyle,
    calendar: {
      dateHeight: 34,
      poolLogo: 58,
      poolInset: 13,
      poolRadius: 21,
      poolGap: 22,
      teamLogo: 44,
      badgeWidth: 69,
      badgeHeight: 35,
      badgeVerticalInset: 5,
      statusWidth: 84,
      scoreDigit: 15,
      statusHeight: 28,
    },
    // The basemap remains native and dynamic.
    clubMapPreview: { width: 96, height: 88 },
    identity: {
      headerHeight: 60,
      logo: 96,
      compactLogo: 32,
      pendingBadgeHeight: 22,
      inset: 14,
      divisionInset: 3,
      linkInset: 5,
      followGap: 18,
      actionRim: spacing.sm,
      joinRadius: spacing["2xl"],
      followLabelWidth: 42,
      countWidth: 62,
    },
    row: {
      minHeight: 81,
      logoSize: 52,
      ringWidth: 4,
      ringAlpha: "B5",
      gap: spacing.xs,
      badgeInset: 5,
      primaryBadgeInset: 7,
      badgeVerticalInset: 2.5,
    },
    standingsRowMinHeight: 68,
    standingsRankWidth: 26,
    standingsRankHeight: 30,
    standingsLogoSize: 35,
    standingsGap: 9,
    standingsCopyGap: 5,
    standingsMarkerWidth: 3,
    standingsMarkerHeight: 40,
    standingsPointsWidth: 40,
    standingsPointsHeight: 48,
    mapSelectionLogoSize: 54,
    mapRankWidth: 22,
    mapRankHeight: 20,
    performanceHeight: 3,
  } as const,
  // Select the bundled static face explicitly so approved weights stay consistent across platforms.
  typography: {
    body: { fontFamily: "Outfit-Regular", fontSize: 14, lineHeight: 20 },
    input: { fontFamily: "Outfit-Regular", fontSize: 16, lineHeight: 22 },
    strong: { fontFamily: "Outfit-SemiBold", fontSize: 14, lineHeight: 20 },
    title: { fontFamily: "Outfit-SemiBold", fontSize: 18, lineHeight: 24 },
    heading: { fontFamily: "Outfit-Bold", fontSize: 20, lineHeight: 26 },
    // UI Library Heading/S, used by the official standings composition.
    headingSm: { fontFamily: "Outfit-Bold", fontSize: 16, lineHeight: 22 },
    // UI Library Heading/XL supports larger headings across discovery and sporting content.
    headingXl: {
      fontFamily: "Outfit-Bold",
      fontSize: 32,
      lineHeight: 38,
      letterSpacing: -0.32,
    },
    season: {
      fontFamily: "Outfit-Medium",
      fontSize: 16,
      lineHeight: 20,
      letterSpacing: 0.16,
    },
    notificationTeam: {
      fontFamily: "Outfit-Medium",
      fontSize: 16,
      lineHeight: 19.5,
      letterSpacing: -0.288,
    },
    notificationAge: {
      fontFamily: "Outfit-Regular",
      fontSize: 12,
      lineHeight: 14,
    },
    profileName: {
      fontFamily: "Outfit-Bold",
      fontSize: 25,
      lineHeight: 26,
      letterSpacing: -1.075,
    },
    profileInvitation: {
      fontFamily: "Outfit-Bold",
      fontSize: 23,
      lineHeight: 27,
      letterSpacing: -0.92,
    },
    profileEmail: {
      fontFamily: "Outfit-Regular",
      fontSize: 14,
      lineHeight: 19,
    },
    profileLink: {
      fontFamily: "Outfit-Medium",
      fontSize: 14,
      lineHeight: 20,
      letterSpacing: -0.14,
    },
    profileVersion: { fontFamily: "Outfit-Bold", fontSize: 19, lineHeight: 23 },
    pro: {
      fontFamily: "Outfit-Bold",
      fontSize: 14.56,
      lineHeight: 19,
      letterSpacing: -0.364,
    },
    calendarDay: { fontFamily: "Outfit-Bold", fontSize: 18, lineHeight: 22 },
    calendarStatus: { fontFamily: "Outfit-Bold", fontSize: 12, lineHeight: 15 },
    calendarTeam: {
      fontFamily: "Outfit-SemiBold",
      fontSize: 14,
      lineHeight: 17,
      letterSpacing: -0.224,
    },
    score: {
      fontFamily: "Outfit-Bold",
      fontSize: 22,
      lineHeight: 25,
      letterSpacing: -0.22,
      textAlign: "center",
    },
    navigation: { fontFamily: "Outfit-Bold", fontSize: 16, lineHeight: 22 },
    sportingTitle: {
      fontFamily: "Outfit-Bold",
      fontSize: 31,
      lineHeight: 35,
      letterSpacing: -0.775,
    },
    sportingDetail: {
      fontFamily: "Outfit-SemiBold",
      fontSize: 12.5,
      lineHeight: 16,
      letterSpacing: -0.056,
    },
    sportingName: {
      fontFamily: "Outfit-Bold",
      fontSize: 18,
      lineHeight: 21,
      letterSpacing: -0.52,
    },
    sportingBadge: {
      fontFamily: "Outfit-Bold",
      fontSize: 12.5,
      lineHeight: 16,
      letterSpacing: -0.19,
    },
    sportingAttribute: {
      fontFamily: "Outfit-SemiBold",
      fontSize: 12,
      lineHeight: 16,
      letterSpacing: -0.1,
    },
    tab: {
      fontFamily: "Outfit-Bold",
      fontSize: 13,
      lineHeight: 18,
      letterSpacing: 0.13,
    },
    section: {
      fontFamily: "Outfit-Bold",
      fontSize: 17,
      lineHeight: 21,
      letterSpacing: -0.34,
    },
    row: {
      fontFamily: "Outfit-Medium",
      fontSize: 15,
      lineHeight: 20,
      letterSpacing: -0.15,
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
    matchTime: {
      fontFamily: "Outfit-Bold",
      fontSize: 24,
      lineHeight: 30,
      letterSpacing: -0.12,
    },
    setScore: { fontFamily: "Outfit-Bold", fontSize: 18, lineHeight: 24 },
  } satisfies Record<string, TextStyle>,
};
