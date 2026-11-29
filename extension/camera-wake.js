// Camera wake's frame-difference detector. Pure: no camera code. The caller shrinks each
// camera frame to FRAME_WIDTH x FRAME_HEIGHT brightness values (0-255) and hands it over with
// the time it arrived. The APK build's CameraWakeDetector.kt is the same algorithm; both run
// test-vectors/camera-wake.json, so a score means the same thing in both builds.

export const FRAME_WIDTH = 64;
export const FRAME_HEIGHT = 48;
export const DEFAULT_WAKE_SENSITIVITY = 12;

const FRAME_PIXELS = FRAME_WIDTH * FRAME_HEIGHT;
const IGNORE_AFTER_CAMERA_START_MS = 3000;
const MIN_MS_BETWEEN_WAKES = 5000;

function requireFrameSize(frame) {
  if (frame.length !== FRAME_PIXELS) {
    throw new RangeError(
      `a frame must hold ${FRAME_PIXELS} brightness values (${FRAME_WIDTH}x${FRAME_HEIGHT}), got ${frame.length}`,
    );
  }
}

/** The average per-pixel brightness change between two frames, 0-255. */
export function frameScore(previous, current) {
  requireFrameSize(previous);
  requireFrameSize(current);
  let total = 0;
  for (let i = 0; i < FRAME_PIXELS; i++) {
    total += Math.abs(current[i] - previous[i]);
  }
  return total / FRAME_PIXELS;
}

/**
 * Scores each frame against the one before and says when to Camera wake: a score at or above
 * the Wake sensitivity, at most once every 5 s, never in the first 3 s after the camera starts.
 * Times are in milliseconds on one clock.
 */
export class CameraWakeDetector {
  #cameraStartedAt;
  #previousFrame = null;
  #lastWakeAt = null;

  constructor({ cameraStartedAt, wakeSensitivity = DEFAULT_WAKE_SENSITIVITY }) {
    this.#cameraStartedAt = cameraStartedAt;
    this.wakeSensitivity = wakeSensitivity;
  }

  /** Takes the next frame; returns its score (null for the first frame) and whether to wake. */
  onFrame(frame, at) {
    requireFrameSize(frame);
    const previous = this.#previousFrame;
    this.#previousFrame = Uint8Array.from(frame);
    if (previous === null) return { score: null, wake: false };

    const score = frameScore(previous, frame);
    const wake =
      score >= this.wakeSensitivity &&
      at - this.#cameraStartedAt >= IGNORE_AFTER_CAMERA_START_MS &&
      (this.#lastWakeAt === null || at - this.#lastWakeAt >= MIN_MS_BETWEEN_WAKES);
    if (wake) this.#lastWakeAt = at;
    return { score, wake };
  }
}
