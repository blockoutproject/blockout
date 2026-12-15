/** The same neutral base supports surface-specific translucency. */
export const neutralSurface = { light: "#FFFFFF", dark: "#181819" };

export const raisedDark = neutralSurface.dark + "F5";

/** The announcement rim replaces the ordinary edge. The face and its shadow stay identical. */
function commandSurface(dark: boolean, kind: "header" | "announcement") {
  const gradient = dark
    ? "#454855, #373A44 40%, #282B34 86%, #30343D"
    : "#FFFFFF 16%, #FCFDFF 57%, #F2F6FB 92%, #F8FAFE";
  const gloss = dark ? "#FFFFFF1C" : "#FFFFFFB5";
  const edge = dark ? "#D1DEFF31" : "#2538592C";
  const bevel = dark
    ? "inset 0px 1.1px 1px #FFFFFF34, inset 0px -0.8px 0.9px #07091423"
    : "inset 0px 1.2px 1.1px #FFFFFFF9, inset 0px -1.1px 1.1px #AFC1DD40";
  const shadow = dark
    ? undefined
    : "0px 1.5px 2.5px #14264129, 0px 4px 9px #29456A17";
  const frame =
    kind === "announcement"
      ? undefined
      : `inset 0px 0px 0px 0.64px ${edge}, ${bevel}`;
  return {
    backgroundImage: `radial-gradient(ellipse 75% 56% at 19% 0%, ${gloss}, #FFFFFF00), linear-gradient(146deg, ${gradient})`,
    boxShadow: [frame, shadow].filter(Boolean).join(", ") || undefined,
  };
}

export const headerSurface = {
  light: {
    header: commandSurface(false, "header"),
    announcement: commandSurface(false, "announcement"),
  },
  dark: {
    header: commandSurface(true, "header"),
    announcement: commandSurface(true, "announcement"),
  },
  pressedShadow: "inset 0px 1px 3px #11152224",
};

export const announcementRimWidth = 2.5;

export const announcementRim = {
  light: [
    [0.04, "#86D6CF"],
    [0.18, "#E8FFFF"],
    [0.31, "#A7C3EE"],
    [0.49, "#BCA2ED"],
    [0.64, "#FDE7F3"],
    [0.81, "#E6A692"],
    [0.93, "#FFDEC6"],
  ],
  dark: [
    [0.04, "#4A9297"],
    [0.17, "#B4E7E7"],
    [0.33, "#637EAF"],
    [0.53, "#AC92D7"],
    [0.67, "#FAE0EF"],
    [0.81, "#B96C83"],
    [0.94, "#F2A786"],
  ],
} as const;

// Fade each color to its transparent shade to keep the center clear.
function pearlSurface(dark: boolean) {
  const blue = dark ? "#455888" : "#AFCCFC";
  const lilac = dark ? "#705892" : "#CEBAF3";
  const mint = dark ? "#25545C" : "#98E3DD";
  const peach = dark ? "#975E4E" : "#FFCDAF";
  const rose = dark ? "#77395A" : "#FFD1D8";
  const shine = dark ? "#EEE5FF20" : "#FFFFFF";
  return {
    backgroundColor: dark ? "#1D1E26" : "#FAF9F7",
    boxShadow: dark
      ? "inset 0px 1.5px 1.5px #FFFFFF42, inset 0px -2px 3px #0304146B, inset 1px 0px 2px #E6F3FF19, 0px 3px 6px #00000033, 0px 12px 30px #00000040"
      : "inset 0px 1.5px 1.5px #FFFFFFEE, inset 0px -2px 3px #332B521F, inset 1px 0px 2px #FFFFFF70, 0px 3px 6px #151E341C, 0px 12px 30px #151E342E",
    backgroundImage: [
      `radial-gradient(ellipse 42% 16% at 20% 0%, ${shine}, #FFFFFF00)`,
      `radial-gradient(ellipse 54% 17% at 100% -1%, ${blue}, ${blue}00)`,
      `radial-gradient(ellipse 41% 15% at 65% -4%, ${lilac}, ${lilac}00)`,
      `radial-gradient(ellipse 30% 20% at -5% 7%, ${mint}, ${mint}00)`,
      `radial-gradient(ellipse 18% 52% at -3% 60%, ${lilac}, ${lilac}00)`,
      `radial-gradient(ellipse 19% 34% at 104% 39%, ${mint}, ${mint}00)`,
      `radial-gradient(ellipse 33% 24% at 99% 101%, ${peach}, ${peach}00)`,
      `radial-gradient(ellipse 59% 21% at 78% 105%, ${rose}, ${rose}00)`,
      `radial-gradient(ellipse 35% 20% at 6% 104%, ${blue}, ${blue}00)`,
    ].join(", "),
  };
}

export const announcementSurface = {
  light: {
    card: pearlSurface(false),
    arrow: { backgroundColor: "#FFFFFFA6", borderColor: "#18112E16" },
    byline: "#484752",
  },
  dark: {
    card: pearlSurface(true),
    arrow: { backgroundColor: "#FFFFFF16", borderColor: "#FFFFFF22" },
    byline: "#ECEBF4",
  },
};

/** A soft edge on neutral actions, with no elevation. Pressing changes the edge only. */
export const actionFinish = {
  light: {
    primary: {
      backgroundImage: "linear-gradient(167deg, #393A3F, #202125 48%, #141416)",
      boxShadow: "inset 0px 1px 1px #FFFFFF38, inset 0px -1px 2px #00000038",
    },
    secondary: {
      backgroundImage:
        "linear-gradient(167deg, #FFFFFF 14%, #F9FAFC 55%, #EEF0F4)",
      boxShadow: "inset 0px 1px 1px #FFFFFF, inset 0px -1px 1px #2631460C",
    },
  },
  dark: {
    primary: {
      backgroundImage:
        "linear-gradient(167deg, #FFFFFF 8%, #F2F3F6 52%, #E0E2E8)",
      boxShadow: "inset 0px 1px 1px #FFFFFF, inset 0px -1px 2px #171A2426",
    },
    secondary: {
      backgroundImage: "linear-gradient(167deg, #303136, #232428 58%, #1D1E21)",
      boxShadow: "inset 0px 1px 1px #FFFFFF12, inset 0px -1px 1px #00000040",
    },
  },
  pressed: {
    boxShadow: "inset 0px 2px 4px #090E1B55, inset 0px -1px 1px #FFFFFF26",
  },
};

/** Two fine strokes keep the pressed edge visible even on a mid-grey division. */
export const selectionPress = {
  boxShadow: "inset 0px 0px 0px 1px #FFFFFF99, inset 0px 0px 0px 2px #00000066",
};
