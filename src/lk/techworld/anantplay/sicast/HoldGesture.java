package lk.techworld.anantplay.sicast;

/*
 * v3.5.0.a — THE MORPHE-STYLE HOLD-AND-DRAG GESTURE STATE MACHINE.
 *
 * Adapted (with full attribution) from MorpheApp/morphe-patches
 * extensions/youtube/.../holdgesture/HoldGesture.java (GPL-3.0, PR #5099) —
 * the repository root is GPL-3.0-only, so the faithful port is legal and the
 * attribution lives in THIRD_PARTY.md. The AnantPlay deltas:
 *   · speeds snap to the 10-STOP RULER the brief pins (0.25x … 3.00x) instead
 *     of a uniform step grid — the ruler UI and the detents share this table;
 *   · haptic detents fire through the listener (the host ticks CLOCK_TICK per
 *     stepped change and LONG_PRESS when the lock arms);
 *   · the LAUNCHER lane reports finger movement for CinemaRadialMenu.
 *
 * WHAT ONE FINGER DOES (all distances in dp, y grows downward):
 *   long press        → HOLD_SPEED  (plays at the hold speed from AppPrefs)
 *   drag sideways     → SPEED_ADJUST (PRECISE near the neutral point — one
 *                      ruler stop per stepDistance; THROTTLE further out at
 *                      210/88/42 ms paces; COASTING back with a 180 ms rest
 *                      that re-anchors the neutral point)
 *   drag down         → LOCK_TARGET (pull 0→1 over the travel; ARMED at the
 *                      full pull; release then LOCKS the chosen speed)
 *   drag up           → LAUNCHER (the radial quick-action wheel; release runs
 *                      the hovered action)
 *   release           → RESTORE (back to the pre-press speed) unless LOCKED /
 *                      UNLOCKED / LAUNCHER applies.
 */
final class HoldGesture {

    enum State { IDLE, HOLD_SPEED, SPEED_ADJUST, LOCK_TARGET, LAUNCHER }

    /** How a sideways drag changes the speed. */
    enum Adjust { PRECISE, THROTTLE, COASTING }

    enum Outcome {
        /** Play again at the speed from before the press. */
        RESTORE,
        /** Keep the chosen speed after the release (the locked-speed badge shows). */
        LOCK,
        /** The speed was locked when the press began; a plain hold+release ends the lock. */
        UNLOCK,
        /** Restore the speed and run the radial action the finger picked. */
        LAUNCHER
    }

    interface Listener {
        void onStateChanged(State previous, State current);
        /** @param stepped false for the speed the hold starts with. */
        void onSpeedChanged(float speed, boolean stepped);
        /** @param direction -1 or 1 while the speed keeps changing by itself, else 0. */
        void onAdjustChanged(Adjust adjust, int direction);
        /** The speed is the one where the finger is now; changes continue from there. */
        void onNeutralMoved();
        /** How far the finger is pulled toward the lock, 0..1, and whether it armed. */
        void onLockProgress(float progress, boolean armed);
        /** Where the finger is while the launcher is open. */
        void onLauncherMoved(float x, float y);
        void onFinished(Outcome outcome, float speed);
    }

    // ── THE RULER: the 10 stops the speed capsule renders ────────────────────
    static final float[] SPEED_STOPS = {
        0.25f, 0.50f, 0.75f, 1.00f, 1.25f, 1.50f, 1.75f, 2.00f, 2.50f, 3.00f
    };

    static int stopIndex(float speed) {
        int best = 0;
        float bestD = Float.MAX_VALUE;
        for (int i = 0; i < SPEED_STOPS.length; i++) {
            float d = Math.abs(SPEED_STOPS[i] - speed);
            if (d < bestD) { bestD = d; best = i; }
        }
        return best;
    }

    static float clampToStops(float speed) {
        return SPEED_STOPS[stopIndex(speed)];
    }

    /** How far the finger can move from the press before a screen edge. */
    static final class Room {
        final float left, right, below;
        Room(float left, float right, float below) {
            this.left = left; this.right = right; this.below = below;
        }
    }

    // ── the dp constants (Morphe's, kept verbatim where the physics is shared)
    static final float ADJUST_ENTER = 22;
    static final float THROTTLE_ENTER = 48;
    static final float THROTTLE_SECOND = 22;
    static final float THROTTLE_THIRD = 46;
    static final float THROTTLE_THIRD_MIN = 8;
    static final long[] THROTTLE_INTERVAL_MS = {210, 88, 42};
    static final float THROTTLE_SHORT_ROOM = 60;
    static final float THROTTLE_SHORT_ROOM_SHARE = 0.55f;
    static final float THROTTLE_ENTER_MIN = 22;
    static final float SIDE_EDGE_MARGIN = 8;
    static final float CLUTCH_PULL_BACK = 10;
    static final long NEUTRAL_REST_MS = 180;
    static final float REST_SLOP = 2;
    static final float LOCK_ENTER = 26;
    static final float LOCK_ENTER_FROM_ADJUST = 46;
    static final float LOCK_TRAVEL = 42;
    static final float LOCK_TRAVEL_MIN = 16;
    static final float LOCK_EDGE_MARGIN = 8;
    static final float LOCK_LEAVE = 12;
    static final float LOCK_DISARM = 6;
    static final float LAUNCHER_ENTER = 30;
    /** One ruler stop per this much horizontal travel (dp). */
    static final float STEP_DISTANCE = 30;

    private static final int MAX_STEPS = 200;
    private static final int THROTTLE_CATCH_UP = 4;

    private final Listener listener;

    private State state = State.IDLE;
    private float startX, startY;
    private Room room;

    private float startSpeed;
    private boolean startedLocked;
    private float speed;
    /** Step count relative to the press-time stop index. */
    private int steps;
    private int minSteps, maxSteps;
    private int baseIndex;

    private Adjust adjust = Adjust.PRECISE;
    private float neutralX;
    private int neutralSteps;
    private float lastX;
    private int throttleDirection;
    private int throttlePace;
    private long throttleStepAt;
    private boolean throttleStepped;
    private float throttlePeak;
    private float coastTurnX;
    private float restX;
    private long restSince;

    private State lockCameFrom;
    private float lockEnter, lockTravel;
    private boolean lockArmed;

    HoldGesture(Listener listener) {
        this.listener = listener;
    }

    State state() { return state; }
    float speed() { return speed; }
    Adjust adjust() { return adjust; }

    /** The long press is reached. @param holdSpeed plays while the finger stays down. */
    void begin(float x, float y, Room room, float holdSpeed, boolean locked) {
        if (state != State.IDLE) return;
        startX = x; startY = y;
        this.room = room;
        startSpeed = holdSpeed;
        startedLocked = locked;
        baseIndex = stopIndex(holdSpeed);
        steps = 0;
        minSteps = -baseIndex;
        maxSteps = SPEED_STOPS.length - 1 - baseIndex;
        speed = clampToStops(holdSpeed);
        setState(State.HOLD_SPEED);
        listener.onSpeedChanged(speed, false);
    }

    void move(float x, float y, long now) {
        final float dx = x - startX;
        final float dy = y - startY;
        switch (state) {
            case HOLD_SPEED:
                if (Math.abs(dx) > ADJUST_ENTER && Math.abs(dx) > Math.abs(dy)) {
                    setNeutral(x);
                    setState(State.SPEED_ADJUST);
                } else if (dy > LOCK_ENTER && dy > Math.abs(dx)) {
                    enterLock(LOCK_ENTER, dy);
                } else if (-dy > LAUNCHER_ENTER && -dy > Math.abs(dx)) {
                    setState(State.LAUNCHER);
                    listener.onLauncherMoved(x, y);
                }
                break;
            case SPEED_ADJUST:
                if (dy > LOCK_ENTER_FROM_ADJUST) {
                    enterLock(LOCK_ENTER_FROM_ADJUST, dy);
                } else {
                    lastX = x;
                    adjustSpeed(x, now);
                }
                break;
            case LOCK_TARGET:
                if (dy < lockEnter - LOCK_LEAVE) leaveLock(x);
                else updateLock(dy);
                break;
            case LAUNCHER:
                listener.onLauncherMoved(x, y);
                break;
            case IDLE:
                break;
        }
    }

    /** Call ~per frame during SPEED_ADJUST (the host's ticker). */
    void tick(long now) {
        if (state != State.SPEED_ADJUST) return;
        if (adjust == Adjust.THROTTLE) runThrottle(now);
        else if (adjust == Adjust.COASTING && now - restSince >= NEUTRAL_REST_MS) moveNeutral(lastX);
    }

    void release() {
        switch (state) {
            case HOLD_SPEED:   finish(startedLocked ? Outcome.UNLOCK : Outcome.RESTORE); break;
            case SPEED_ADJUST: finish(Outcome.RESTORE); break;
            case LOCK_TARGET:  finish(lockArmed ? Outcome.LOCK : Outcome.RESTORE); break;
            case LAUNCHER:     finish(Outcome.LAUNCHER); break;
            case IDLE: break;
        }
    }

    /** The touch was taken away; never locks, unlocks or runs an action. */
    void cancel() {
        if (state != State.IDLE) finish(Outcome.RESTORE);
    }

    // ── the sideways speed lane ───────────────────────────────────────────────

    private void adjustSpeed(float x, long now) {
        final float offset = x - neutralX;
        final float distance = Math.abs(offset);
        final int direction = offset < 0 ? -1 : 1;
        final float enter = throttleEnter(direction);
        switch (adjust) {
            case PRECISE:
                if (distance <= enter) { stepTo(x); break; }
                stepTo(neutralX + direction * enter);
                if (canStep(direction)) {
                    throttleDirection = direction;
                    startThrottle(distance, now);
                }
                break;
            case THROTTLE:
                runThrottle(now);
                if (direction == throttleDirection && distance > enter
                        && !(throttleStepped && throttlePeak - distance >= CLUTCH_PULL_BACK)) {
                    throttlePeak = Math.max(throttlePeak, distance);
                    throttlePace = paceAt(distance, direction);
                } else if (throttleStepped) {
                    coastTurnX = x; restX = x; restSince = now;
                    setAdjust(Adjust.COASTING, 0);
                    adjustSpeed(x, now);
                } else {
                    setAdjust(Adjust.PRECISE, 0);
                    stepTo(x);
                }
                break;
            case COASTING:
                if (Math.abs(x - restX) > REST_SLOP) { restX = x; restSince = now; }
                if (now - restSince >= NEUTRAL_REST_MS) {
                    moveNeutral(x);
                } else if ((x - coastEnd()) * throttleDirection <= 0) {
                    moveNeutral(coastEnd());
                    stepTo(x);
                } else if ((x - coastTurnX) * throttleDirection < CLUTCH_PULL_BACK) {
                    coastTurnX = throttleDirection > 0 ? Math.min(coastTurnX, x) : Math.max(coastTurnX, x);
                } else if (offset * throttleDirection > throttleEnter(throttleDirection)) {
                    startThrottle(distance, now);
                } else {
                    moveNeutral(coastTurnX);
                    stepTo(x);
                }
                break;
        }
    }

    private void stepTo(float x) {
        int target = neutralSteps + Math.round((x - neutralX) / STEP_DISTANCE);
        if (target < minSteps || target > maxSteps) {
            target = Math.max(minSteps, Math.min(maxSteps, target));
            neutralX = x;
            neutralSteps = target;
        }
        setSteps(target);
    }

    private void setSteps(int target) {
        if (target != steps) {
            steps = target;
            speed = SPEED_STOPS[Math.max(0, Math.min(SPEED_STOPS.length - 1, baseIndex + steps))];
            listener.onSpeedChanged(speed, true);   // the host fires the haptic detent here
        }
    }

    private float coastEnd() {
        return throttleDirection > 0 ? Math.min(neutralX, startX) : Math.max(neutralX, startX);
    }

    private boolean canStep(int direction) {
        return direction < 0 ? steps > minSteps : steps < maxSteps;
    }

    private void startThrottle(float distance, long now) {
        throttlePeak = distance;
        throttlePace = paceAt(distance, throttleDirection);
        throttleStepAt = now;
        throttleStepped = false;
        setAdjust(Adjust.THROTTLE, throttleDirection);
    }

    private void runThrottle(long now) {
        final long interval = THROTTLE_INTERVAL_MS[throttlePace];
        final int count = 1;
        for (int i = 0; i < THROTTLE_CATCH_UP && now - throttleStepAt >= interval; i++) {
            throttleStepAt += interval;
            int target = Math.max(minSteps, Math.min(maxSteps, steps + throttleDirection * count));
            if (target != steps) { throttleStepped = true; setSteps(target); }
        }
        if (now - throttleStepAt >= interval) throttleStepAt = now;
    }

    private float roomToward(int direction) {
        final float moved = neutralX - startX;
        return direction < 0 ? room.left + moved : room.right - moved;
    }

    private float throttleEnter(int direction) {
        final float roomAtSide = roomToward(direction);
        return roomAtSide < THROTTLE_SHORT_ROOM
                ? Math.max(THROTTLE_ENTER_MIN, roomAtSide * THROTTLE_SHORT_ROOM_SHARE)
                : THROTTLE_ENTER;
    }

    private int paceAt(float distance, int direction) {
        final float enter = throttleEnter(direction);
        final float reach = roomToward(direction) - SIDE_EDGE_MARGIN - enter;
        final float squeeze = Math.max(THROTTLE_THIRD_MIN, Math.min(THROTTLE_THIRD, reach)) / THROTTLE_THIRD;
        final float beyond = distance - enter;
        return beyond < THROTTLE_SECOND * squeeze ? 0 : beyond < THROTTLE_THIRD * squeeze ? 1 : 2;
    }

    private void setNeutral(float x) {
        neutralX = x;
        neutralSteps = steps;
        lastX = x;
        setAdjust(Adjust.PRECISE, 0);
    }

    private void moveNeutral(float x) {
        setNeutral(x);
        listener.onNeutralMoved();
    }

    private void setAdjust(Adjust next, int direction) {
        if (adjust != next) {
            adjust = next;
            listener.onAdjustChanged(next, direction);
        }
    }

    // ── the pull-to-lock lane ─────────────────────────────────────────────────

    private void enterLock(float enter, float dy) {
        lockCameFrom = state;
        lockEnter = enter;
        final float fitting = room.below - enter - LOCK_EDGE_MARGIN;
        lockTravel = Math.max(LOCK_TRAVEL_MIN, Math.min(LOCK_TRAVEL, fitting));
        lockArmed = false;
        setAdjust(Adjust.PRECISE, 0);
        setState(State.LOCK_TARGET);
        updateLock(dy);
    }

    private void updateLock(float dy) {
        final float pulled = dy - lockEnter;
        final float progress = Math.max(0, Math.min(1, pulled / lockTravel));
        if (lockArmed) lockArmed = pulled > lockTravel - LOCK_DISARM;
        else lockArmed = pulled >= lockTravel;
        listener.onLockProgress(lockArmed ? 1 : progress, lockArmed);
    }

    private void leaveLock(float x) {
        lockArmed = false;
        listener.onLockProgress(0, false);
        if (lockCameFrom == State.SPEED_ADJUST) setNeutral(x);
        setState(lockCameFrom);
    }

    private void finish(Outcome outcome) {
        final float finalSpeed = speed;
        setAdjust(Adjust.PRECISE, 0);
        setState(State.IDLE);
        listener.onFinished(outcome, finalSpeed);
    }

    private void setState(State next) {
        final State previous = state;
        state = next;
        listener.onStateChanged(previous, next);
    }
}
