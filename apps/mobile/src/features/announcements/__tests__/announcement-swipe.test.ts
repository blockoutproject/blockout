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
  const { activate, fail } = observeDecision();
  jest.mocked(Reanimated.measure).mockReturnValue({
    x: 0,
    y: 0,
    pageX: 10,
    pageY: 100,
    width: 300,
    height: 200,
  });
  const { result, rerender } = await renderHook(
    (gallery: boolean) => useAnnouncementSwipe(gallery, false, jest.fn()),
    { initialProps: true },
  );
  const pan = result.current.gesture.config;
  pan.onTouchesDown?.(touch(150, 200, 1));
  pan.onTouchesMove?.(touch(152, 203, 2));
  expect(activate).not.toHaveBeenCalled();
  expect(fail).not.toHaveBeenCalled();
  pan.onTouchesMove?.(touch(120, 209, 2));
  pan.onTouchesMove?.(touch(120, 290, 2));
  expect(fail).toHaveBeenCalledTimes(1);
  expect(activate).not.toHaveBeenCalled();

  pan.onTouchesDown?.(touch(150, 340, 1));
  pan.onTouchesMove?.(touch(185, 344, 2));
  expect(activate).toHaveBeenCalledTimes(1);
  await rerender(false);
  const single = result.current.gesture.config;
  single.onTouchesDown?.(touch(150, 200, 1));
  single.onTouchesMove?.(touch(120, 209, 2));
  expect(activate).toHaveBeenCalledTimes(2);
});

it.each(["story", "byline", "footer"] as const)(
  "gives a vertical drag to the %s only while its content overflows",
  async (region) => {
    const { activate, fail } = observeDecision();
    const { result } = await renderHook(() =>
      useAnnouncementSwipe(true, false, jest.fn()),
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
