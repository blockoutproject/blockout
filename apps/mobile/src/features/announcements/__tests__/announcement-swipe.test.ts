import { renderHook } from "@testing-library/react-native";
import {
  GestureStateManager,
  PointerType,
  State,
  type GestureTouchEvent,
} from "react-native-gesture-handler";
import * as Reanimated from "react-native-reanimated";
import { useAnnouncementSwipe } from "../components/use-announcement-swipe";

jest.mock("react-native-reanimated", () => ({
  ...jest.requireMock("react-native-reanimated/mock"),
  __esModule: true,
  measure: jest.fn(),
}));

function touch(x: number, y: number, eventType: 1 | 2): GestureTouchEvent {
  const point = { id: 1, x, y, absoluteX: x, absoluteY: y };
  return {
    allTouches: [point],
    changedTouches: [point],
    numberOfTouches: 1,
    handlerTag: 1,
    pointerType: PointerType.TOUCH,
    state: State.BEGAN,
    eventType,
  };
}

afterEach(() => jest.restoreAllMocks());

function observeDecision() {
  const activate = jest
    .spyOn(GestureStateManager, "activate")
    .mockImplementation(() => {});
  const fail = jest
    .spyOn(GestureStateManager, "fail")
    .mockImplementation(() => {});
  return { activate, fail };
}

it("reserves horizontal drags only on a multi-image photo and keeps the initial direction", async () => {
  // Given
  const { activate, fail } = observeDecision();
  const padding = { paddingHorizontal: 16, paddingVertical: 4 };
  const { result, rerender } = await renderHook(
    (gallery: boolean) =>
      useAnnouncementSwipe(gallery ? padding : undefined, false, jest.fn()),
    { initialProps: true },
  );
  jest.mocked(Reanimated.measure).mockImplementation((ref) => ({
    x: 0,
    y: 0,
    pageX: 10,
    pageY: Object.is(ref, result.current.pager.ref) ? 20 : 100,
    width: 300,
    height: 200,
  }));
  const pan = result.current.gesture.config;

  // When
  pan.onTouchesDown?.(touch(150, 200, 1));
  pan.onTouchesMove?.(touch(152, 203, 2));
  expect(activate).not.toHaveBeenCalled();
  expect(fail).not.toHaveBeenCalled();
  pan.onTouchesMove?.(touch(120, 209, 2));
  pan.onTouchesMove?.(touch(120, 290, 2));

  // Then
  expect(fail).toHaveBeenCalledTimes(1);
  expect(activate).not.toHaveBeenCalled();

  // The gutter and the part scrolled behind the header are outside the visible photo.
  pan.onTouchesDown?.(touch(15, 200, 1));
  pan.onTouchesMove?.(touch(55, 202, 2));
  expect(activate).toHaveBeenCalledTimes(1);
  pan.onTouchesDown?.(touch(150, 60, 1));
  pan.onTouchesMove?.(touch(185, 64, 2));
  expect(activate).toHaveBeenCalledTimes(2);
  await rerender(false);
  const single = result.current.gesture.config;
  single.onTouchesDown?.(touch(150, 200, 1));
  single.onTouchesMove?.(touch(120, 209, 2));
  expect(activate).toHaveBeenCalledTimes(3);
});

it.each(["story", "byline", "footer"] as const)(
  "gives a vertical drag to the %s only while its content overflows",
  async (region) => {
    const { activate, fail } = observeDecision();
    const { result } = await renderHook(() =>
      useAnnouncementSwipe(undefined, false, jest.fn()),
    );
    const scroll = result.current[region];
    jest
      .mocked(Reanimated.measure)
      .mockImplementation((ref) =>
        Object.is(ref, scroll.ref)
          ? { x: 0, y: 0, pageX: 10, pageY: 100, width: 300, height: 80 }
          : null,
      );
    const pan = result.current.gesture.config;
    scroll.onContentSizeChange(300, 240);
    pan.onTouchesDown?.(touch(150, 140, 1));
    pan.onTouchesMove?.(touch(153, 170, 2));
    expect(fail).toHaveBeenCalledTimes(1);
    expect(activate).not.toHaveBeenCalled();

    pan.onTouchesDown?.(touch(150, 50, 1));
    pan.onTouchesMove?.(touch(150, 100, 2));
    expect(activate).toHaveBeenCalledTimes(1);
    scroll.onContentSizeChange(300, 80);
    pan.onTouchesDown?.(touch(150, 140, 1));
    pan.onTouchesMove?.(touch(150, 100, 2));
    expect(activate).toHaveBeenCalledTimes(2);
  },
);
