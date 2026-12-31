package app.pai.holoos.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Random;

/**
 * 60 FPS holographic chrome view for PAI Compact OS:
 *   • Central 3D gyroscopic P.A.I. reactor orb = HOLD & DRAG 4-button radial control
 *     (NOT tap!). UP=VOICE, RIGHT=PC, DOWN=HOME/APPS, LEFT=IMAGES.
 *   • 10-app circular 3D rotating carousel with inertia swipe & snap.
 *   • Top direct Desktop Connect status pill.
 *   • Emerging semi-transparent glass frame reporting real-pixel bounds to MainActivity
 *     so scrollable native Android controls render live inside the glass window.
 */
public final class HoloCanvasView extends View {
    public interface Listener {
        void onAppOpened(String appId);
        void onAppClosed();
        void onOrbAction(String actionId);
        void onConnectDesktopClicked();
        void onWindowFrameChanged(int left, int top, int right, int bottom, float alpha, boolean orbMenuActive, int accent);
    }

    public static final class AppDef {
        public final String id, code, label, subtitle, tag;
        public final int accent;
        AppDef(String id, String code, String label, String subtitle, int accent, String tag) {
            this.id = id;
            this.code = code;
            this.label = label;
            this.subtitle = subtitle;
            this.accent = accent;
            this.tag = tag;
        }
    }

    private static final class OrbAct {
        final String id, lblOpen, lblHome, glyph;
        final float angleDeg;
        final int accent;
        OrbAct(String id, String lblOpen, String lblHome, float angleDeg, int accent, String glyph) {
            this.id = id;
            this.lblOpen = lblOpen;
            this.lblHome = lblHome;
            this.angleDeg = angleDeg;
            this.accent = accent;
            this.glyph = glyph;
        }
    }

    private static final class IconHit {
        final int idx;
        final float x, y, r;
        IconHit(int idx, float x, float y, float r) {
            this.idx = idx;
            this.x = x;
            this.y = y;
            this.r = r;
        }
    }

    public static final float SW_PORT = 390f;
    public static final float SH_PORT = 844f;
    public static final float SW_LAND = 844f;
    public static final float SH_LAND = 390f;
    private float curSW = SW_PORT;
    private float curSH = SH_PORT;
    private boolean isLandscape = false;
    private static final float ORB_HOLD_SEC = 0.14f;
    private static final float ORB_OPEN_DRAG_PX = 10f;
    private static final float ORB_SELECT_MIN_PX = 22f;

    public static final int[] THEME_COLORS = {0xFF00D4FF, 0xFF38F5B2, 0xFFFFBD61, 0xFF9E82FF};
    public static final String[] THEME_NAMES = {"CYAN", "EMERALD", "AMBER", "VIOLET"};

    public final AppDef[] APPS = {
            new AppDef("pai", "01", "PAI", "Main AI Engine", 0xFF00D4FF, "CORE AI"),
            new AppDef("brief", "02", "BRIEF", "Intel & Morning Brief", 0xFF5AE8FF, "DASHBOARD"),
            new AppDef("weather", "03", "WEATHER", "GPS & Disaster Alerts", 0xFF3AF5B2, "OPEN-METEO"),
            new AppDef("search", "04", "SEARCH", "General · News · Deep", 0xFF47C9FF, "WEB ENGINE"),
            new AppDef("msg", "05", "MSG", "WhatsApp & Telegram", 0xFF38F5B2, "MESSAGING"),
            new AppDef("images", "06", "IMAGES", "PAI HoloStudio & Gallery", 0xFF9E82FF, "ARTIFACTS"),
            new AppDef("apps", "07", "APPS", "All Android Apps", 0xFFFFBD61, "LAUNCHER"),
            new AppDef("calls", "08", "CALLS", "Pickup · Call · Vapi AI", 0xFFFFA45A, "TELECOM"),
            new AppDef("tasks", "09", "TASKS", "Timed Reminders", 0xFFFFD166, "ALARMS"),
            new AppDef("pc", "10", "PC", "Desktop · Update · Power", 0xFFFF6E9C, "BRIDGE"),
            new AppDef("tools", "11", "TOOLS", "Flights & LeetCode", 0xFF72B5FF, "UTILITIES"),
    };

    private final OrbAct[] ORB_ACTS = {
            new OrbAct("brief", "BRIEF", "BRIEF", -90f, 0xFF5AE8FF, "brief"),
            new OrbAct("pc", "PC LINK", "PC LINK", 0f, 0xFF3AF5B2, "pc"),
            new OrbAct("home", "HOME", "APPS", 90f, 0xFFFFBD61, "home"),
            new OrbAct("images", "IMAGES", "IMAGES", 180f, 0xFF9E82FF, "images"),
    };

    private final Listener listener;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final PorterDuffXfermode addMode = new PorterDuffXfermode(PorterDuff.Mode.ADD);
    private final Typeface dispFont = Typeface.create("sans-serif-medium", Typeface.BOLD);
    private final Typeface sansFont = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface monoFont = Typeface.MONOSPACE;
    private final Path tmpPath = new Path();
    private final RectF tmpRect = new RectF();

    private final float[] partAz = new float[36];
    private final float[] partEl = new float[36];
    private final float[] partR = new float[36];
    private final float[] partSpd = new float[36];
    private final float[] partSz = new float[36];
    private final float[] partBr = new float[36];

    private final float[] moteX = new float[28];
    private final float[] moteY = new float[28];
    private final float[] moteSpd = new float[28];
    private final float[] moteA = new float[28];

    private final ArrayList<IconHit> iconHits = new ArrayList<>();
    private final RectF closeHit = new RectF();
    private final RectF connectPillHit = new RectF();
    private final RectF windowRect = new RectF();
    private final RectF homeBarHit = new RectF();
    private float orbHitX = SW_PORT * 0.5f, orbHitY = 398f, orbHitR = 96f;

    private boolean running = false;
    private long lastFrameNs = 0L;
    private float t = 0f;
    private float carouselAngle = 0f;
    private float carouselVel = 0f;
    private Float carouselTarget = null;
    private boolean draggingCarousel = false;
    private float lastDragX = 0f;
    private float dragDist = 0f;
    private long lastDragMs = 0L;

    private int selectedIdx = -1;
    private int lastAppIdx = 0;
    private int focusIdx = 0;
    private float openProgress = 0f;
    private float openTarget = 0f;
    private float orbPulse = 0f;

    private boolean orbPressing = false;
    private float orbPressStartT = 0f;
    private float orbDragX = 0f, orbDragY = 0f, orbDragDist = 0f;
    private float orbMenuOpen = 0f, orbMenuTarget = 0f;
    private int orbMenuHover = -1;
    private boolean orbShowBead = false;
    private float orbHintTimer = 0f;

    private boolean desktopLinked = false;
    private String desktopLabel = "CONNECT PC";
    private String orbState = "SLEEPING";
    private int themeIdx = 0;
    private boolean autoOrbit = true;
    private float glowLevel = 1.0f;
    private int orbColor = 0xFF00D4FF;

    private float vScale = 1f, vOffX = 0f, vOffY = 0f;
    private int lastReportedL = -1, lastReportedT = -1, lastReportedR = -1, lastReportedB = -1;
    private float lastReportedA = -1f;
    private boolean lastReportedMenu = false;

    public HoloCanvasView(Context ctx, Listener listener) {
        super(ctx);
        this.listener = listener;
        Random rng = new Random(42L);
        for (int i = 0; i < partAz.length; i++) {
            partAz[i] = rng.nextFloat() * (float) (Math.PI * 2.0);
            partEl[i] = -0.85f + rng.nextFloat() * 1.7f;
            partR[i] = 0.96f + rng.nextFloat() * 0.48f;
            partSpd[i] = 0.22f + rng.nextFloat() * 0.48f;
            partSz[i] = 0.9f + rng.nextFloat() * 1.3f;
            partBr[i] = 0.35f + rng.nextFloat() * 0.58f;
        }
        for (int i = 0; i < moteX.length; i++) {
            moteX[i] = rng.nextFloat();
            moteY[i] = rng.nextFloat();
            moteSpd[i] = 0.008f + rng.nextFloat() * 0.016f;
            moteA[i] = 0.14f + rng.nextFloat() * 0.38f;
        }
    }

    public void setDesktopStatus(boolean linked, String label) {
        this.desktopLinked = linked;
        this.desktopLabel = (label == null || label.isEmpty()) ? (linked ? "PC LINKED" : "CONNECT PC") : label;
        invalidate();
    }

    public void setOrbState(String state) {
        this.orbState = (state == null || state.isEmpty()) ? "SLEEPING" : state.toUpperCase(Locale.ROOT);
        invalidate();
    }

    private int stateColor() {
        if ("LISTENING".equals(orbState)) return 0xFF3AF5B2;
        if ("THINKING".equals(orbState)) return 0xFFFFBD61;
        if ("SPEAKING".equals(orbState)) return 0xFFFFA45A;
        return 0xFF00D4FF; // SLEEPING
    }

    public void setVisualPrefs(int themeIdx, boolean autoOrbit, float glowLevel) {
        this.themeIdx = Math.max(0, Math.min(THEME_COLORS.length - 1, themeIdx));
        this.autoOrbit = autoOrbit;
        this.glowLevel = glowLevel;
        invalidate();
    }

    public void pulseOrb() {
        this.orbPulse = 0.9f;
    }

    public void openAppById(String appId) {
        for (int i = 0; i < APPS.length; i++) {
            if (APPS[i].id.equals(appId)) {
                openApp(i);
                return;
            }
        }
    }

    public void closeApp() {
        openTarget = 0f;
        orbPulse = 0.45f;
        listener.onAppClosed();
    }

    public boolean isAppOpen() {
        return openTarget > 0.5f || openProgress > 0.15f;
    }

    public String currentAppId() {
        return (selectedIdx >= 0 && selectedIdx < APPS.length) ? APPS[selectedIdx].id : "";
    }

    public int getActiveAccent() {
        if (!"SLEEPING".equals(orbState)) return stateColor();
        if (openTarget > 0.5f && selectedIdx >= 0 && selectedIdx < APPS.length) {
            return APPS[selectedIdx].accent;
        }
        return THEME_COLORS[themeIdx];
    }

    public boolean handleBack() {
        if (orbMenuTarget > 0.5f) {
            orbMenuTarget = 0f;
            orbPressing = false;
            orbShowBead = false;
            orbMenuHover = -1;
            return true;
        }
        if (isAppOpen()) {
            closeApp();
            return true;
        }
        return false;
    }

    public void resumeLoop() {
        running = true;
        lastFrameNs = System.nanoTime();
        postInvalidateOnAnimation();
    }

    public void pauseLoop() {
        running = false;
    }

    private void openApp(int idx) {
        idx = ((idx % APPS.length) + APPS.length) % APPS.length;
        selectedIdx = idx;
        lastAppIdx = idx;
        focusIdx = idx;
        carouselTarget = snapAngleFor(idx);
        carouselVel = 0f;
        openTarget = 1f;
        orbPulse = 0.85f;
        listener.onAppOpened(APPS[idx].id);
    }

    private float snapAngleFor(int idx) {
        float step = (float) (Math.PI * 2.0 / APPS.length);
        float desired = -idx * step;
        float diff = (float) ((desired - carouselAngle + Math.PI) % (Math.PI * 2.0));
        if (diff < 0) diff += (float) (Math.PI * 2.0);
        diff -= (float) Math.PI;
        return carouselAngle + diff;
    }

    private int focusNearest() {
        float step = (float) (Math.PI * 2.0 / APPS.length);
        int best = 0;
        float bestSin = -2f;
        for (int i = 0; i < APPS.length; i++) {
            double ang = Math.PI * 0.5 + i * step + carouselAngle;
            float s = (float) Math.sin(ang);
            if (s > bestSin) {
                bestSin = s;
                best = i;
            }
        }
        return best;
    }

    private float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private float lerp(float a, float b, float f) {
        return a + (b - a) * f;
    }

    private float easeOutCubic(float u) {
        float c = clamp(u, 0f, 1f);
        float inv = 1f - c;
        return 1f - inv * inv * inv;
    }

    private float easeInOutCubic(float u) {
        float c = clamp(u, 0f, 1f);
        return c < 0.5f ? 4f * c * c * c : 1f - (float) Math.pow(-2f * c + 2f, 3) / 2f;
    }

    private float easeOutBack(float u, float s) {
        float c = clamp(u, 0f, 1f) - 1f;
        return 1f + c * c * ((s + 1f) * c + s);
    }

    private int withAlpha(int rgb, float a) {
        return (Math.round(clamp(a, 0f, 1f) * 255f) << 24) | (rgb & 0x00FFFFFF);
    }

    private int mixColor(int c1, int c2, float f) {
        float k = clamp(f, 0f, 1f);
        return Color.rgb(
                (int) (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * k),
                (int) (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * k),
                (int) (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * k));
    }

    private void step(float dt) {
        dt = clamp(dt, 0f, 0.05f);
        t += dt;
        orbPulse = Math.max(0f, orbPulse - dt * 1.9f);
        orbHintTimer = Math.max(0f, orbHintTimer - dt);

        if (orbPressing && orbMenuTarget < 0.5f && (t - orbPressStartT) >= ORB_HOLD_SEC) {
            orbMenuTarget = 1f;
            orbPulse = Math.max(orbPulse, 0.55f);
        }

        float mRate = orbMenuTarget > orbMenuOpen ? 12f : 11f;
        float dm = orbMenuTarget - orbMenuOpen;
        orbMenuOpen += dm * (1f - (float) Math.exp(-mRate * dt));
        if (Math.abs(dm) < 0.002f) orbMenuOpen = orbMenuTarget;

        float oRate = openTarget > openProgress ? 5.2f : 6.4f;
        float do_ = openTarget - openProgress;
        openProgress += do_ * (1f - (float) Math.exp(-oRate * dt));
        if (Math.abs(do_) < 0.002f) {
            openProgress = openTarget;
            if (openProgress == 0f && openTarget == 0f) selectedIdx = -1;
        }

        if (!draggingCarousel) {
            if (carouselTarget != null) {
                float d = carouselTarget - carouselAngle;
                carouselAngle += d * (1f - (float) Math.exp(-9.5f * dt));
                if (Math.abs(d) < 0.003f) {
                    carouselAngle = carouselTarget;
                    carouselTarget = null;
                }
            } else if (Math.abs(carouselVel) > 0.005f) {
                carouselAngle += carouselVel * dt;
                carouselVel *= (float) Math.exp(-4.2f * dt);
                if (Math.abs(carouselVel) < 0.06f) {
                    carouselVel = 0f;
                    carouselTarget = snapAngleFor(focusNearest());
                }
            } else if (autoOrbit && openTarget < 0.5f) {
                carouselAngle += 0.22f * dt;
            }
        }
        focusIdx = focusNearest();

        int targetCol = (orbMenuOpen > 0.25f && orbMenuHover >= 0)
                ? ORB_ACTS[orbMenuHover].accent
                : getActiveAccent();
        orbColor = mixColor(orbColor, targetCol, 1f - (float) Math.exp(-6.5f * dt));
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        long nowNs = System.nanoTime();
        float dt = lastFrameNs == 0L ? 0.016f : (nowNs - lastFrameNs) / 1e9f;
        lastFrameNs = nowNs;
        step(dt);

        float vw = getWidth(), vh = getHeight();
        isLandscape = vw > vh;
        curSW = isLandscape ? SW_LAND : SW_PORT;
        curSH = isLandscape ? SH_LAND : SH_PORT;

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, 0, isLandscape ? vw : 0, isLandscape ? 0 : vh,
                new int[]{0xFF02060E, 0xFF040C18, 0xFF02040A}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, vw, vh, paint);
        paint.setShader(null);

        vScale = Math.min(vw / curSW, vh / curSH);
        vOffX = (vw - curSW * vScale) * 0.5f;
        vOffY = (vh - curSH * vScale) * 0.5f;

        c.save();
        c.translate(vOffX, vOffY);
        c.scale(vScale, vScale);
        renderLogical(c);
        c.restore();

        reportWindowFrame();
        if (running) postInvalidateOnAnimation();
    }

    private void reportWindowFrame() {
        float alpha = openProgress < 0.18f ? 0f : easeOutCubic((openProgress - 0.18f) / 0.82f);
        int l = Math.round(vOffX + (windowRect.left + 12f) * vScale);
        int tp = Math.round(vOffY + (windowRect.top + 56f) * vScale);
        int r = Math.round(vOffX + (windowRect.right - 12f) * vScale);
        int b = Math.round(vOffY + (windowRect.bottom - 12f) * vScale);
        boolean menuActive = orbMenuOpen > 0.12f;
        if (l != lastReportedL || tp != lastReportedT || r != lastReportedR || b != lastReportedB
                || Math.abs(alpha - lastReportedA) > 0.015f || menuActive != lastReportedMenu) {
            lastReportedL = l;
            lastReportedT = tp;
            lastReportedR = r;
            lastReportedB = b;
            lastReportedA = alpha;
            lastReportedMenu = menuActive;
            listener.onWindowFrameChanged(l, tp, r, b, alpha, menuActive, getActiveAccent());
        }
    }

    private void renderLogical(Canvas c) {
        iconHits.clear();
        closeHit.setEmpty();
        if (isLandscape) {
            windowRect.set(342f, 44f, curSW - 18f, curSH - 24f);
        } else {
            windowRect.set(14f, 250f, curSW - 14f, 796f);
        }

        float openP = easeInOutCubic(openProgress);
        float menuP = easeOutCubic(orbMenuOpen);

        float orbCx, orbCy, baseOrbR, orbR;
        float carCx, carCy, carRx, carRy, iconBaseR;
        if (isLandscape) {
            orbCx = lerp(curSW * 0.5f, 168f, openP);
            orbCy = lerp(202f, 206f, openP);
            baseOrbR = lerp(74f, 52f, openP);
            orbR = lerp(baseOrbR, lerp(96f, 88f, openP), menuP);
            carCx = orbCx;
            carCy = orbCy + lerp(8f, 6f, openP);
            carRx = lerp(262f, 124f, openP);
            carRy = lerp(104f, 108f, openP);
            iconBaseR = lerp(20f, 14f, openP);
        } else {
            orbCx = curSW * 0.5f;
            orbCy = lerp(398f, 128f, openP);
            baseOrbR = lerp(84f, 40f, openP);
            orbR = lerp(baseOrbR, lerp(106f, 86f, openP), menuP);
            carCx = curSW * 0.5f;
            carCy = lerp(412f, 204f, openP);
            carRx = lerp(148f, 152f, openP);
            carRy = lerp(136f, 20f, openP);
            iconBaseR = lerp(20f, 12.5f, openP);
        }
        orbHitX = orbCx;
        orbHitY = orbCy;
        orbHitR = baseOrbR + 12f;

        drawBackdrop(c, orbCx, orbCy, openP);

        int n = APPS.length;
        float step = (float) (Math.PI * 2.0 / n);
        int[] order = new int[n];
        float[] depths = new float[n];
        float[] xs = new float[n];
        float[] ys = new float[n];
        for (int i = 0; i < n; i++) {
            double ang = Math.PI * 0.5 + i * step + carouselAngle;
            order[i] = i;
            depths[i] = (float) Math.sin(ang);
            xs[i] = carCx + (float) Math.cos(ang) * carRx;
            ys[i] = carCy + depths[i] * carRy;
        }
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                if (depths[order[j]] < depths[order[i]]) {
                    int tmp = order[i];
                    order[i] = order[j];
                    order[j] = tmp;
                }
            }
        }

        drawCarouselTrack(c, carCx, carCy, carRx, carRy, openP);
        for (int k = 0; k < n; k++) {
            int i = order[k];
            if (depths[i] < 0f) drawIcon(c, i, xs[i], ys[i], depths[i], iconBaseR, openP);
        }

        if (openProgress > 0.01f) {
            drawTether(c, orbCx, orbCy, baseOrbR, xs[lastAppIdx], ys[lastAppIdx]);
        }

        if (orbMenuOpen <= 0.04f) {
            drawOrb(c, orbCx, orbCy, orbR, openP, menuP);
        }

        for (int k = 0; k < n; k++) {
            int i = order[k];
            if (depths[i] >= 0f) drawIcon(c, i, xs[i], ys[i], depths[i], iconBaseR, openP);
        }

        float homeA = clamp(1f - openP * 1.6f, 0f, 1f);
        if (homeA > 0.01f) drawHomeOverlays(c, homeA);

        if (openProgress > 0.01f) {
            drawGlassWindowFrame(c, xs[lastAppIdx], ys[lastAppIdx]);
        }

        // Top direct Desktop Connect button pill (always accessible!)
        drawConnectPill(c, openP);

        if (orbMenuOpen > 0.04f) {
            drawOrb(c, orbCx, orbCy, orbR, openP, menuP);
        }

        if (orbHintTimer > 0.01f && orbMenuOpen < 0.2f) {
            drawHoldHint(c, orbCx, orbCy + baseOrbR + 22f);
        }

        drawGestureNav(c, openP);
    }

    private void drawBackdrop(Canvas c, float cx, float cy, float openP) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(cx, cy, lerp(isLandscape ? 320f : 255f, 210f, openP),
                new int[]{withAlpha(orbColor, 0.22f * glowLevel), withAlpha(orbColor, 0.07f * glowLevel), 0},
                new float[]{0f, 0.36f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, curSW, curSH, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(withAlpha(orbColor, 0.07f));
        paint.setStrokeWidth(0.7f);
        c.drawCircle(cx, cy, 122f, paint);
        c.drawCircle(cx, cy, 178f, paint);
        c.drawCircle(cx, cy, 240f, paint);

        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < moteX.length; i++) {
            float xx = moteX[i] * curSW;
            float yy = ((moteY[i] - t * moteSpd[i]) % 1.0f);
            if (yy < 0) yy += 1.0f;
            float tw = 0.55f + 0.45f * (float) Math.sin(t * 1.8f + xx);
            paint.setColor(withAlpha(mixColor(orbColor, 0xFFE8F8FF, 0.5f), moteA[i] * tw * 0.5f));
            c.drawCircle(xx, yy * curSH, 1.05f, paint);
        }
    }

    private void drawConnectPill(Canvas c, float openP) {
        float y = isLandscape ? 12f : lerp(42f, 26f, openP);
        connectPillHit.set(curSW - 140f, y, curSW - 14f, y + 26f);
        int col = desktopLinked ? 0xFF3AF5B2 : orbColor;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xFF071628, 0.84f));
        c.drawRoundRect(connectPillHit, 13f, 13f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        paint.setColor(withAlpha(col, desktopLinked ? 0.85f : 0.48f));
        c.drawRoundRect(connectPillHit, 13f, 13f, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(col);
        c.drawCircle(connectPillHit.left + 12f, connectPillHit.centerY(), 3f, paint);
        drawText(c, connectPillHit.centerX() + 6f, connectPillHit.centerY() + 3f,
                desktopLabel, 7.8f, monoFont, withAlpha(0xFFEAF8FF, 0.94f), Paint.Align.CENTER, 0.06f);
        drawText(c, 18f, connectPillHit.centerY() + 3.5f, "PAI COMPACT", 10.5f, dispFont,
                withAlpha(0xFFDFF4FF, 0.9f), Paint.Align.LEFT, 0.14f);
    }

    private void drawCarouselTrack(Canvas c, float cx, float cy, float rx, float ry, float openP) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(withAlpha(orbColor, lerp(0.28f, 0.30f, openP)));
        paint.setStrokeWidth(0.9f);
        paint.setPathEffect(new DashPathEffect(new float[]{4f, 6f}, -t * 10f));
        tmpRect.set(cx - rx, cy - ry, cx + rx, cy + ry);
        c.drawOval(tmpRect, paint);
        paint.setPathEffect(null);
    }

    private void drawIcon(Canvas c, int idx, float x, float y, float depth, float baseR, float openP) {
        AppDef app = APPS[idx];
        float dNorm = (depth + 1f) * 0.5f;
        boolean isSel = openTarget > 0.5f && idx == selectedIdx;
        boolean isFoc = (idx == focusIdx && openP < 0.5f) || isSel;
        float r = baseR * lerp(0.70f, 1.12f, dNorm) * (isFoc ? 1.08f : 1.0f);
        float alpha = lerp(0.40f, 0.98f, dNorm) * (openP > 0.5f && !isSel ? 0.65f : 1f);
        if (isSel) alpha = 1f;

        iconHits.add(new IconHit(idx, x, y, Math.max(r + 10f, 24f)));

        c.save();
        c.translate(x, y);
        if (isFoc || dNorm > 0.78f) {
            paint.setStyle(Paint.Style.FILL);
            paint.setXfermode(addMode);
            float aa = (isFoc ? 0.36f : 0.11f) * glowLevel;
            paint.setShader(new RadialGradient(0, 0, r * 1.9f,
                    new int[]{withAlpha(app.accent, aa), 0}, null, Shader.TileMode.CLAMP));
            c.drawCircle(0, 0, r * 1.9f, paint);
            paint.setShader(null);
            paint.setXfermode(null);
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(-r * 0.25f, -r * 0.3f, r * 1.4f,
                withAlpha(mixColor(app.accent, 0xFF142840, 0.74f), 0.92f * alpha),
                withAlpha(0xFF050B16, 0.88f * alpha), Shader.TileMode.CLAMP));
        c.drawCircle(0, 0, r, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(isFoc ? 1.5f : 1f);
        paint.setColor(withAlpha(mixColor(app.accent, 0xFFFFFFFF, isFoc ? 0.38f : 0.1f), alpha));
        c.drawCircle(0, 0, r, paint);

        if (isFoc) {
            c.save();
            c.rotate(t * 48f);
            paint.setColor(withAlpha(app.accent, 0.92f));
            paint.setStrokeWidth(1.2f);
            float rr = r + 4f;
            tmpRect.set(-rr, -rr, rr, rr);
            c.drawArc(tmpRect, 0, 62, false, paint);
            c.drawArc(tmpRect, 120, 62, false, paint);
            c.drawArc(tmpRect, 240, 62, false, paint);
            c.restore();
        }

        drawGlyph(c, app.id, r * 0.48f, withAlpha(mixColor(app.accent, 0xFFF2FCFF, isFoc ? 0.5f : 0.28f), alpha));

        if (openP < 0.45f && dNorm > 0.36f) {
            float la = clamp((dNorm - 0.36f) / 0.55f, 0f, 1f) * (1f - openP * 2.2f);
            drawText(c, 0f, r + 12f, app.label, isFoc ? 7.8f : 6.9f, monoFont,
                    withAlpha(mixColor(app.accent, 0xFFEEFAFF, 0.45f), la), Paint.Align.CENTER, 0.06f);
        }
        c.restore();
    }

    private void drawGlyph(Canvas c, String id, float s, int col) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(col);
        paint.setStrokeWidth(Math.max(1.2f, s * 0.15f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        tmpPath.reset();
        if ("pai".equals(id)) {
            tmpPath.moveTo(0f, -s * 0.92f);
            tmpPath.lineTo(s * 0.28f, -s * 0.28f);
            tmpPath.lineTo(s * 0.92f, 0f);
            tmpPath.lineTo(s * 0.28f, s * 0.28f);
            tmpPath.lineTo(0f, s * 0.92f);
            tmpPath.lineTo(-s * 0.28f, s * 0.28f);
            tmpPath.lineTo(-s * 0.92f, 0f);
            tmpPath.lineTo(-s * 0.28f, -s * 0.28f);
            tmpPath.close();
            c.drawPath(tmpPath, paint);
            paint.setStyle(Paint.Style.FILL);
            c.drawCircle(0, 0, s * 0.22f, paint);
        } else if ("brief".equals(id)) {
            tmpRect.set(-s * 0.88f, -s * 0.72f, s * 0.88f, s * 0.72f);
            c.drawRoundRect(tmpRect, s * 0.18f, s * 0.18f, paint);
            c.drawLine(-s * 0.52f, -s * 0.25f, s * 0.52f, -s * 0.25f, paint);
            c.drawLine(-s * 0.52f, s * 0.15f, s * 0.15f, s * 0.15f, paint);
            c.drawCircle(s * 0.42f, s * 0.22f, s * 0.16f, paint);
        } else if ("weather".equals(id)) {
            c.drawCircle(-s * 0.22f, -s * 0.22f, s * 0.34f, paint);
            tmpPath.moveTo(-s * 0.75f, s * 0.45f);
            tmpPath.lineTo(s * 0.75f, s * 0.45f);
            tmpPath.cubicTo(s * 0.9f, s * 0.0f, s * 0.35f, -s * 0.1f, s * 0.2f, s * 0.08f);
            tmpPath.cubicTo(0f, -s * 0.28f, -s * 0.55f, -s * 0.08f, -s * 0.75f, s * 0.45f);
            c.drawPath(tmpPath, paint);
        } else if ("search".equals(id)) {
            c.drawCircle(-s * 0.15f, -s * 0.15f, s * 0.58f, paint);
            c.drawLine(s * 0.28f, s * 0.28f, s * 0.88f, s * 0.88f, paint);
        } else if ("msg".equals(id)) {
            tmpRect.set(-s * 0.85f, -s * 0.65f, s * 0.85f, s * 0.45f);
            c.drawRoundRect(tmpRect, s * 0.25f, s * 0.25f, paint);
            tmpPath.moveTo(-s * 0.35f, s * 0.45f);
            tmpPath.lineTo(-s * 0.55f, s * 0.88f);
            tmpPath.lineTo(s * 0.05f, s * 0.45f);
            c.drawPath(tmpPath, paint);
        } else if ("images".equals(id)) {
            tmpRect.set(-s * 0.9f, -s * 0.7f, s * 0.9f, s * 0.7f);
            c.drawRoundRect(tmpRect, s * 0.2f, s * 0.2f, paint);
            c.drawCircle(-s * 0.35f, -s * 0.22f, s * 0.18f, paint);
            tmpPath.moveTo(-s * 0.75f, s * 0.48f);
            tmpPath.lineTo(-s * 0.18f, -s * 0.02f);
            tmpPath.lineTo(s * 0.2f, s * 0.3f);
            tmpPath.lineTo(s * 0.5f, -s * 0.1f);
            tmpPath.lineTo(s * 0.78f, s * 0.48f);
            c.drawPath(tmpPath, paint);
        } else if ("apps".equals(id)) {
            for (int r = -1; r <= 1; r += 2) {
                for (int k = -1; k <= 1; k += 2) {
                    tmpRect.set(k * s * 0.42f - s * 0.26f, r * s * 0.42f - s * 0.26f,
                            k * s * 0.42f + s * 0.26f, r * s * 0.42f + s * 0.26f);
                    c.drawRoundRect(tmpRect, s * 0.12f, s * 0.12f, paint);
                }
            }
        } else if ("calls".equals(id)) {
            tmpPath.moveTo(-s * 0.65f, -s * 0.55f);
            tmpPath.cubicTo(-s * 0.85f, s * 0.25f, -s * 0.25f, s * 0.85f, s * 0.55f, s * 0.65f);
            tmpPath.lineTo(s * 0.75f, s * 0.35f);
            tmpPath.lineTo(s * 0.35f, s * 0.1f);
            tmpPath.lineTo(s * 0.12f, s * 0.3f);
            tmpPath.lineTo(-s * 0.3f, -s * 0.12f);
            tmpPath.lineTo(-s * 0.1f, -s * 0.35f);
            tmpPath.lineTo(-s * 0.35f, -s * 0.75f);
            tmpPath.close();
            c.drawPath(tmpPath, paint);
        } else if ("tasks".equals(id)) {
            tmpRect.set(-s * 0.72f, -s * 0.85f, s * 0.72f, s * 0.85f);
            c.drawRoundRect(tmpRect, s * 0.2f, s * 0.2f, paint);
            tmpPath.moveTo(-s * 0.38f, 0f);
            tmpPath.lineTo(-s * 0.1f, s * 0.3f);
            tmpPath.lineTo(s * 0.42f, -s * 0.32f);
            c.drawPath(tmpPath, paint);
        } else if ("pc".equals(id)) {
            tmpRect.set(-s * 0.9f, -s * 0.68f, s * 0.9f, s * 0.38f);
            c.drawRoundRect(tmpRect, s * 0.16f, s * 0.16f, paint);
            c.drawLine(0f, s * 0.38f, 0f, s * 0.72f, paint);
            c.drawLine(-s * 0.45f, s * 0.72f, s * 0.45f, s * 0.72f, paint);
        } else if ("tools".equals(id)) {
            tmpPath.moveTo(-s * 0.82f, -s * 0.25f);
            tmpPath.lineTo(0f, -s * 0.78f);
            tmpPath.lineTo(s * 0.82f, -s * 0.25f);
            tmpPath.lineTo(s * 0.82f, s * 0.25f);
            tmpPath.lineTo(0f, s * 0.78f);
            tmpPath.lineTo(-s * 0.82f, s * 0.25f);
            tmpPath.close();
            c.drawPath(tmpPath, paint);
            c.drawCircle(0, 0, s * 0.28f, paint);
        } else if ("voice".equals(id)) {
            float[] hs = {0.35f, 0.72f, 1.0f, 0.65f, 0.4f};
            for (int k = 0; k < hs.length; k++) {
                float xx = (k - 2) * s * 0.42f;
                c.drawLine(xx, -s * hs[k] * 0.85f, xx, s * hs[k] * 0.85f, paint);
            }
        } else if ("home".equals(id)) {
            tmpPath.moveTo(-s * 0.88f, s * 0.05f);
            tmpPath.lineTo(0f, -s * 0.82f);
            tmpPath.lineTo(s * 0.88f, s * 0.05f);
            c.drawPath(tmpPath, paint);
            c.drawLine(-s * 0.6f, 0f, -s * 0.6f, s * 0.78f, paint);
            c.drawLine(s * 0.6f, 0f, s * 0.6f, s * 0.78f, paint);
            c.drawLine(-s * 0.6f, s * 0.78f, s * 0.6f, s * 0.78f, paint);
        }
    }

    private void drawOrb(Canvas c, float cx, float cy, float r, float openP, float menuP) {
        int acc = orbColor;
        int hot = mixColor(acc, 0xFFFFFFFF, 0.5f);
        int core = mixColor(acc, 0xFFFFFFFF, 0.88f);
        int ice = mixColor(0xFFD6ECF8, acc, 0.18f);
        float pulseBoost = "SLEEPING".equals(orbState) ? 0.018f : "SPEAKING".equals(orbState) ? 0.055f : 0.036f;
        float pulseSpd = "SLEEPING".equals(orbState) ? 2.0f : "SPEAKING".equals(orbState) ? 9.5f : 5.2f;
        float R = r * (1f + pulseBoost * (float) Math.sin(t * pulseSpd) + 0.065f * orbPulse);
        float phase = (t % 16f) / 16f;
        float tilt = (float) Math.pow(Math.max(0.0, Math.sin((phase - 0.16) * Math.PI * 2.0)), 2.2)
                * (openP > 0.5f ? 0.5f : 0.9f) * (1f - menuP);

        c.save();
        c.translate(cx, cy);

        paint.setXfermode(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(0, 0, R * 0.45f,
                new int[]{0xD802060E, 0x9802060E, 0}, new float[]{0f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(0, 0, R * 0.45f, paint);
        paint.setShader(null);

        paint.setXfermode(addMode);
        float peak = Math.min(0.26f, (0.15f + 0.09f * orbPulse) * glowLevel);
        paint.setShader(new RadialGradient(0, 0, R * 1.52f,
                new int[]{withAlpha(acc, peak * 0.45f), withAlpha(acc, peak), 0},
                new float[]{0f, 0.34f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(0, 0, R * 1.52f, paint);
        paint.setShader(null);
        drawParticles(c, R, false);

        c.save();
        c.rotate(-18f * tilt);
        c.scale(R * (1f - 0.25f * tilt), R);
        paint.setStyle(Paint.Style.STROKE);

        c.save();
        c.translate(0.22f * tilt, -0.08f * tilt);
        paint.setColor(withAlpha(0xFF56869E, 0.52f));
        paint.setStrokeWidth(0.01f);
        c.drawCircle(0, 0, 1.09f, paint);
        paint.setColor(withAlpha(acc, 0.84f));
        paint.setStrokeWidth(0.024f);
        tmpRect.set(-1.03f, -1.03f, 1.03f, 1.03f);
        c.drawArc(tmpRect, -t * 36f, 44f, false, paint);
        c.drawArc(tmpRect, -t * 36f + 180f, 24f, false, paint);
        c.restore();

        paint.setColor(withAlpha(ice, 0.45f));
        paint.setStrokeWidth(0.01f);
        c.drawCircle(0, 0, 0.88f, paint);
        c.drawCircle(0, 0, 0.82f, paint);
        c.save();
        c.rotate(t * 14f);
        for (int i = 0; i < 60; i++) {
            double a = Math.toRadians(i * 6.0);
            float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
            boolean maj = (i % 5 == 0);
            paint.setColor(withAlpha(maj ? acc : ice, maj ? 0.85f : 0.30f));
            paint.setStrokeWidth(maj ? 0.016f : 0.007f);
            c.drawLine(ca * 0.835f, sa * 0.835f, ca * (maj ? 0.875f : 0.86f), sa * (maj ? 0.875f : 0.86f), paint);
        }
        c.restore();

        c.save();
        c.rotate(-t * 9f);
        paint.setColor(withAlpha(ice, 0.88f));
        paint.setStrokeWidth(0.022f);
        tmpRect.set(-0.74f, -0.74f, 0.74f, 0.74f);
        c.drawArc(tmpRect, -72, 62, false, paint);
        c.drawArc(tmpRect, -160, 42, false, paint);
        c.drawArc(tmpRect, 96, 68, false, paint);
        c.drawArc(tmpRect, 26, 40, false, paint);
        c.restore();

        c.save();
        c.rotate(-t * 28f);
        float[] ws = {0.068f, 0.032f, 0.015f};
        float[] als = {0.16f, 0.35f, 0.92f};
        int[] cols = {acc, hot, core};
        for (int k = 0; k < 3; k++) {
            paint.setColor(withAlpha(cols[k], als[k] * Math.min(1.15f, glowLevel)));
            paint.setStrokeWidth(ws[k]);
            c.drawCircle(0, 0, 0.54f, paint);
            c.drawCircle(0, 0, 0.46f, paint);
        }
        c.restore();

        paint.setColor(withAlpha(ice, 0.5f));
        paint.setStrokeWidth(0.008f);
        c.drawCircle(0, 0, 0.35f, paint);
        c.restore();

        paint.setXfermode(null);
        float idleA = clamp(1f - menuP * 2.2f, 0f, 1f);
        if (idleA > 0.02f) {
            drawText(c, 0f, R * 0.07f, "P.A.I.", Math.max(10f, R * 0.23f), dispFont,
                    withAlpha(0xFFF0FCFF, 0.96f * idleA), Paint.Align.CENTER, 0.1f);
            if (R > 46f) {
                drawText(c, 0f, R * 0.26f, orbState, Math.max(6.2f, R * 0.085f), monoFont,
                        withAlpha(hot, 0.92f * idleA), Paint.Align.CENTER, 0.12f);
            }
        }
        if (menuP > 0.02f) {
            drawOrbMenu(c, R, menuP, openP);
        }

        paint.setXfermode(addMode);
        drawParticles(c, R, true);
        paint.setXfermode(null);
        c.restore();
    }

    private void drawParticles(Canvas c, float R, boolean front) {
        int acc = orbColor;
        int hot = mixColor(acc, 0xFFFFFFFF, 0.55f);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < partAz.length; i++) {
            double ang = partAz[i] + t * partSpd[i];
            double el = partEl[i];
            float z = (float) (Math.sin(ang) * Math.cos(el));
            if ((z >= 0f) != front) continue;
            float x = (float) (Math.cos(ang) * Math.cos(el)) * partR[i] * R;
            float y = (float) Math.sin(el) * partR[i] * R * 0.72f;
            float persp = 0.7f + 0.3f * ((z + 1f) * 0.5f);
            paint.setColor(withAlpha(partBr[i] > 0.72f ? hot : acc, partBr[i] * persp * 0.62f * glowLevel));
            c.drawCircle(x, y, partSz[i] * persp * (R / 84f), paint);
        }
    }

    private void drawOrbMenu(Canvas c, float R, float menuP, float openP) {
        float a = clamp(menuP, 0f, 1f);
        boolean winOpen = openP > 0.5f || openTarget > 0.5f;
        float chR = R * 0.94f * lerp(0.55f, 1f, menuP);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(0, 0, chR,
                new int[]{withAlpha(0xFF030912, 0.93f * a), withAlpha(0xFF050E1C, 0.86f * a)},
                null, Shader.TileMode.CLAMP));
        c.drawCircle(0, 0, chR, paint);
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.2f);
        paint.setColor(withAlpha(mixColor(orbColor, 0xFFFFFFFF, 0.25f), 0.7f * a));
        c.drawCircle(0, 0, chR, paint);

        float rIn = R * 0.34f * lerp(0.45f, 1f, menuP);
        float rOutBase = R * 0.89f * lerp(0.45f, 1f, menuP);
        float span = 78f * lerp(0.6f, 1f, menuP);
        float half = span * 0.5f;

        for (int i = 0; i < ORB_ACTS.length; i++) {
            OrbAct act = ORB_ACTS[i];
            boolean hov = (i == orbMenuHover);
            float rOut = rOutBase + (hov ? R * 0.045f : 0f);
            float start = act.angleDeg - half;
            tmpPath.reset();
            tmpRect.set(-rOut, -rOut, rOut, rOut);
            tmpPath.arcTo(tmpRect, start, span, true);
            tmpRect.set(-rIn, -rIn, rIn, rIn);
            tmpPath.arcTo(tmpRect, start + span, -span, false);
            tmpPath.close();

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(hov ? withAlpha(act.accent, 0.44f * a)
                    : withAlpha(mixColor(act.accent, 0xFF0E1C2E, 0.72f), 0.58f * a));
            c.drawPath(tmpPath, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(hov ? 1.9f : 0.95f);
            paint.setColor(hov ? withAlpha(mixColor(act.accent, 0xFFFFFFFF, 0.55f), a) : withAlpha(act.accent, 0.48f * a));
            c.drawPath(tmpPath, paint);

            if (hov) {
                paint.setStrokeWidth(2.8f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                float gr = rOut + 4f;
                tmpRect.set(-gr, -gr, gr, gr);
                c.drawArc(tmpRect, start + 5f, span - 10f, false, paint);
            }

            float mr = (rIn + rOut) * 0.52f;
            double rad = Math.toRadians(act.angleDeg);
            float bx = (float) Math.cos(rad) * mr;
            float by = (float) Math.sin(rad) * mr;
            String gId = ("home".equals(act.id) && !winOpen) ? "apps" : act.glyph;
            String lbl = winOpen ? act.lblOpen : act.lblHome;
            c.save();
            c.translate(bx, by - R * 0.052f);
            drawGlyph(c, gId, Math.max(6.2f, R * 0.088f),
                    withAlpha(mixColor(act.accent, 0xFFFAFDFF, hov ? 0.78f : 0.36f), a));
            c.restore();
            drawText(c, bx, by + R * 0.115f, lbl, Math.max(6.4f, R * 0.072f), monoFont,
                    withAlpha(hov ? 0xFFF6FCFF : mixColor(act.accent, 0xFFE8F6FF, 0.55f), a),
                    Paint.Align.CENTER, 0.06f);
        }

        if (orbShowBead && menuP > 0.3f) {
            float dx = orbDragX - orbHitX, dy = orbDragY - orbHitY;
            float dist = (float) Math.hypot(dx, dy);
            if (dist > 2f) {
                float ux = dx / dist, uy = dy / dist;
                float br = orbMenuHover < 0 ? Math.min(dist, rOutBase * 0.99f) : (rOutBase + R * 0.045f);
                float px = ux * br, py = uy * br;
                int bc = orbMenuHover >= 0 ? ORB_ACTS[orbMenuHover].accent : orbColor;
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.2f);
                paint.setColor(withAlpha(bc, 0.45f * a));
                paint.setPathEffect(new DashPathEffect(new float[]{2f, 4f}, 0));
                c.drawLine(ux * Math.min(br, rIn * 0.94f), uy * Math.min(br, rIn * 0.94f), px, py, paint);
                paint.setPathEffect(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(withAlpha(bc, 0.35f * a));
                c.drawCircle(px, py, 5.5f, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.5f);
                paint.setColor(withAlpha(mixColor(bc, 0xFFFFFFFF, 0.65f), a));
                c.drawCircle(px, py, 5.5f, paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(withAlpha(0xFFF8FDFF, a));
                c.drawCircle(px, py, 2.2f, paint);
            }
        }

        float hr = rIn * 0.88f;
        int hc = orbMenuHover >= 0 ? ORB_ACTS[orbMenuHover].accent : orbColor;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xFF040C18, 0.95f * a));
        c.drawCircle(0, 0, hr, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.3f);
        paint.setColor(withAlpha(hc, 0.85f * a));
        c.drawCircle(0, 0, hr, paint);
        String main = orbMenuHover >= 0 ? (winOpen ? ORB_ACTS[orbMenuHover].lblOpen : ORB_ACTS[orbMenuHover].lblHome) : "DRAG";
        String sub = orbMenuHover >= 0 ? "RELEASE" : "4-WAY";
        drawText(c, 0f, R * 0.02f, main, Math.max(8f, R * 0.10f), dispFont, withAlpha(0xFFF4FCFF, a), Paint.Align.CENTER, 0.06f);
        drawText(c, 0f, R * 0.135f, sub, Math.max(5.8f, R * 0.06f), monoFont, withAlpha(hc, 0.9f * a), Paint.Align.CENTER, 0.08f);
    }

    private void drawHoldHint(Canvas c, float cx, float cy) {
        float a = clamp(orbHintTimer / 0.55f, 0f, 1f);
        tmpRect.set(cx - 108f, cy - 13f, cx + 108f, cy + 13f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xFF06101E, 0.92f * a));
        c.drawRoundRect(tmpRect, 13f, 13f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        paint.setColor(withAlpha(orbColor, 0.72f * a));
        c.drawRoundRect(tmpRect, 13f, 13f, paint);
        drawText(c, cx, cy + 3.2f, "HOLD & DRAG ORB · 4 BUTTONS", 8.2f, monoFont,
                withAlpha(0xFFEBF9FF, 0.96f * a), Paint.Align.CENTER, 0.08f);
    }

    private void drawHomeOverlays(Canvas c, float alpha) {
        if (isLandscape) {
            drawText(c, curSW * 0.5f, 38f, "P.A.I. OS", 17f, dispFont,
                    withAlpha(0xFFEBF8FF, 0.95f * alpha), Paint.Align.CENTER, 0.22f);
            drawText(c, curSW * 0.5f, 54f, desktopLinked ? "DESKTOP PAI LINKED" : "STANDALONE ANDROID ENGINE",
                    8f, monoFont, withAlpha(desktopLinked ? 0xFF3AF5B2 : orbColor, 0.84f * alpha),
                    Paint.Align.CENTER, 0.14f);
            AppDef foc = APPS[focusIdx];
            drawText(c, curSW * 0.5f, curSH - 34f, "SLOT " + foc.code + " · " + foc.label + " — " + foc.subtitle,
                    9.5f, monoFont, withAlpha(foc.accent, 0.92f * alpha), Paint.Align.CENTER, 0.1f);
            return;
        }
        drawText(c, curSW * 0.5f, 108f, "P.A.I. OS", 20f, dispFont,
                withAlpha(0xFFEBF8FF, 0.95f * alpha), Paint.Align.CENTER, 0.22f);
        drawText(c, curSW * 0.5f, 128f, desktopLinked ? "DESKTOP PAI LINKED" : "STANDALONE ANDROID MODE",
                8.8f, monoFont, withAlpha(desktopLinked ? 0xFF3AF5B2 : orbColor, 0.84f * alpha),
                Paint.Align.CENTER, 0.14f);

        AppDef foc = APPS[focusIdx];
        tmpRect.set(28f, 624f, curSW - 28f, 712f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(0xFF07101E, 0.72f * alpha));
        c.drawRoundRect(tmpRect, 18f, 18f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        paint.setColor(withAlpha(foc.accent, 0.5f * alpha));
        c.drawRoundRect(tmpRect, 18f, 18f, paint);
        drawText(c, curSW * 0.5f, tmpRect.top + 24f, "SLOT " + foc.code + " // " + foc.tag,
                8.6f, monoFont, withAlpha(foc.accent, 0.92f * alpha), Paint.Align.CENTER, 0.16f);
        drawText(c, curSW * 0.5f, tmpRect.top + 50f, foc.label,
                19f, dispFont, withAlpha(0xFFF2FBFF, 0.96f * alpha), Paint.Align.CENTER, 0.16f);
        drawText(c, curSW * 0.5f, tmpRect.top + 70f, foc.subtitle + " · Tap icon to open",
                11f, sansFont, withAlpha(0xFFA6C4DE, 0.85f * alpha), Paint.Align.CENTER, 0.02f);

        drawText(c, curSW * 0.5f, 746f, "HOLD & DRAG ORB · SWIPE CAROUSEL",
                8f, monoFont, withAlpha(0xFF8EB4D2, 0.65f * alpha), Paint.Align.CENTER, 0.1f);
    }

    private void drawTether(Canvas c, float orbCx, float orbCy, float orbR, float ix, float iy) {
        int acc = APPS[lastAppIdx].accent;
        float tp = easeOutCubic(openProgress);
        paint.setXfermode(addMode);
        tmpPath.reset();
        if (isLandscape) {
            float rx = lerp(orbCx + orbR + 12f, windowRect.left, tp);
            tmpPath.moveTo(orbCx + orbR * 0.65f, orbCy - 24f);
            tmpPath.lineTo(orbCx + orbR * 0.65f, orbCy + 24f);
            tmpPath.lineTo(rx + 18f, windowRect.bottom - 22f);
            tmpPath.lineTo(rx + 18f, windowRect.top + 22f);
            tmpPath.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(orbCx + orbR * 0.6f, 0, rx + 18f, 0,
                    withAlpha(acc, 0.22f * tp * glowLevel), withAlpha(acc, 0.015f * tp), Shader.TileMode.CLAMP));
            c.drawPath(tmpPath, paint);
            paint.setShader(null);
        } else {
            float topY = lerp(orbCy + orbR + 14f, windowRect.top, tp);
            tmpPath.moveTo(orbCx - 22f, orbCy + orbR * 0.65f);
            tmpPath.lineTo(orbCx + 22f, orbCy + orbR * 0.65f);
            tmpPath.lineTo(curSW - 24f, topY + 18f);
            tmpPath.lineTo(24f, topY + 18f);
            tmpPath.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, orbCy + orbR * 0.6f, 0, topY + 18f,
                    withAlpha(acc, 0.22f * tp * glowLevel), withAlpha(acc, 0.015f * tp), Shader.TileMode.CLAMP));
            c.drawPath(tmpPath, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.9f);
            paint.setColor(withAlpha(acc, 0.42f * tp));
            paint.setPathEffect(new DashPathEffect(new float[]{2f, 4f}, 0));
            c.drawLine(ix, iy + 12f, 38f, topY, paint);
            c.drawLine(ix, iy + 12f, curSW - 38f, topY, paint);
            paint.setPathEffect(null);
        }
        paint.setXfermode(null);
    }

    private void drawGlassWindowFrame(Canvas c, float ix, float iy) {
        AppDef app = APPS[lastAppIdx];
        int acc = app.accent;
        float alpha = easeOutCubic(Math.min(1f, openProgress * 1.25f));
        float scale = lerp(0.32f, 1f, easeOutBack(openProgress, 0.85f));
        float ax = lerp(ix, windowRect.centerX(), easeOutCubic(openProgress));
        float ay = lerp(iy + 24f, windowRect.centerY(), easeOutCubic(openProgress));

        c.save();
        c.translate(ax, ay);
        c.scale(scale, scale);
        c.translate(-windowRect.centerX(), -windowRect.centerY());
        c.saveLayerAlpha(windowRect.left - 14f, windowRect.top - 14f,
                windowRect.right + 14f, windowRect.bottom + 14f, Math.round(alpha * 255f));

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(windowRect.left, windowRect.top, windowRect.right, windowRect.bottom,
                new int[]{0xDF0B182C, 0xD2060F1E, 0xE2081222}, null, Shader.TileMode.CLAMP));
        c.drawRoundRect(windowRect, 24f, 24f, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.3f);
        paint.setShader(new LinearGradient(windowRect.left, windowRect.top, windowRect.right, windowRect.bottom,
                new int[]{withAlpha(mixColor(acc, 0xFFFFFFFF, 0.45f), 0.88f),
                        withAlpha(acc, 0.30f), withAlpha(acc, 0.72f)}, null, Shader.TileMode.CLAMP));
        c.drawRoundRect(windowRect, 24f, 24f, paint);
        paint.setShader(null);

        float hdrY = windowRect.top + 28f;
        c.save();
        c.translate(windowRect.left + 28f, hdrY);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(acc, 0.16f));
        c.drawCircle(0, 0, 14f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        paint.setColor(withAlpha(acc, 0.72f));
        c.drawCircle(0, 0, 14f, paint);
        drawGlyph(c, app.id, 7.2f, mixColor(acc, 0xFFFFFFFF, 0.55f));
        c.restore();

        drawText(c, windowRect.left + 52f, hdrY - 1f, app.label, 14.5f, dispFont, 0xFFF0FAFF, Paint.Align.LEFT, 0.14f);
        drawText(c, windowRect.left + 52f, hdrY + 12f, app.subtitle.toUpperCase(Locale.ROOT),
                7.6f, monoFont, withAlpha(acc, 0.88f), Paint.Align.LEFT, 0.08f);

        closeHit.set(windowRect.right - 44f, hdrY - 15f, windowRect.right - 14f, hdrY + 15f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xC0122238);
        c.drawOval(closeHit, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        paint.setColor(withAlpha(acc, 0.48f));
        c.drawOval(closeHit, paint);
        paint.setStrokeWidth(1.5f);
        paint.setColor(0xE6E6F6FF);
        c.drawLine(closeHit.centerX() - 4.5f, closeHit.centerY() - 4.5f,
                closeHit.centerX() + 4.5f, closeHit.centerY() + 4.5f, paint);
        c.drawLine(closeHit.centerX() + 4.5f, closeHit.centerY() - 4.5f,
                closeHit.centerX() - 4.5f, closeHit.centerY() + 4.5f, paint);

        paint.setStrokeWidth(1f);
        paint.setColor(withAlpha(acc, 0.42f));
        c.drawLine(windowRect.left + 16f, windowRect.top + 52f, windowRect.right - 16f, windowRect.top + 52f, paint);

        // Glowing corner arcs
        paint.setStrokeWidth(1.8f);
        paint.setColor(withAlpha(mixColor(acc, 0xFFFFFFFF, 0.42f), 0.94f));
        float d = 48f;
        tmpRect.set(windowRect.left, windowRect.top, windowRect.left + d, windowRect.top + d);
        c.drawArc(tmpRect, 180, 90, false, paint);
        tmpRect.set(windowRect.right - d, windowRect.top, windowRect.right, windowRect.top + d);
        c.drawArc(tmpRect, 270, 90, false, paint);
        tmpRect.set(windowRect.left, windowRect.bottom - d, windowRect.left + d, windowRect.bottom);
        c.drawArc(tmpRect, 90, 90, false, paint);
        tmpRect.set(windowRect.right - d, windowRect.bottom - d, windowRect.right, windowRect.bottom);
        c.drawArc(tmpRect, 0, 90, false, paint);

        c.restore();
        c.restore();
    }

    private void drawGestureNav(Canvas c, float openP) {
        float barCx = isLandscape ? 168f : curSW * 0.5f;
        float barY = isLandscape ? (curSH - 16f) : 822f;
        homeBarHit.set(barCx - 85f, barY - 18f, barCx + 85f, barY + 20f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(mixColor(orbColor, 0xFFEBF8FF, 0.72f), 0.78f));
        tmpRect.set(barCx - 58f, barY, barCx + 58f, barY + 4.5f);
        c.drawRoundRect(tmpRect, 2.2f, 2.2f, paint);
        if (openP > 0.35f) {
            drawText(c, barCx, barY - 8f, "HOME", 7f, monoFont,
                    withAlpha(0xFFA0C2DC, 0.65f * openP), Paint.Align.CENTER, 0.14f);
        }
    }

    private void drawText(Canvas c, float x, float y, String txt, float size, Typeface tf,
                          int col, Paint.Align align, float spacing) {
        textPaint.setTypeface(tf);
        textPaint.setTextSize(size);
        textPaint.setColor(col);
        textPaint.setTextAlign(align);
        if (Build.VERSION.SDK_INT >= 21) textPaint.setLetterSpacing(spacing);
        c.drawText(txt, x, y, textPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        float sx = (ev.getX() - vOffX) / Math.max(0.001f, vScale);
        float sy = (ev.getY() - vOffY) / Math.max(0.001f, vScale);
        int action = ev.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            lastDragX = sx;
            dragDist = 0f;
            lastDragMs = SystemClock.uptimeMillis();
            if (Math.hypot(sx - orbHitX, sy - orbHitY) <= orbHitR) {
                orbPressing = true;
                orbPressStartT = t;
                orbDragX = sx;
                orbDragY = sy;
                orbDragDist = 0f;
                orbMenuHover = -1;
                orbShowBead = false;
                orbHintTimer = 0f;
                draggingCarousel = false;
                return true;
            }
            if (connectPillHit.contains(sx, sy)) {
                draggingCarousel = false;
                return true;
            }
            draggingCarousel = true;
            carouselTarget = null;
            carouselVel = 0f;
            return true;
        }

        if (action == MotionEvent.ACTION_MOVE) {
            if (orbPressing) {
                float dx = sx - orbHitX, dy = sy - orbHitY;
                float dist = (float) Math.hypot(dx, dy);
                orbDragX = sx;
                orbDragY = sy;
                orbDragDist = Math.max(orbDragDist, dist);
                orbShowBead = true;
                if (dist >= ORB_OPEN_DRAG_PX) orbMenuTarget = 1f;
                if (dist < ORB_SELECT_MIN_PX) orbMenuHover = -1;
                else if (Math.abs(dx) >= Math.abs(dy)) orbMenuHover = dx > 0f ? 1 : 3;
                else orbMenuHover = dy > 0f ? 2 : 0;
                return true;
            }
            if (draggingCarousel) {
                float dx = sx - lastDragX;
                lastDragX = sx;
                dragDist += Math.abs(dx);
                long now = SystemClock.uptimeMillis();
                float dt = Math.max(0.008f, (now - lastDragMs) / 1000f);
                lastDragMs = now;
                float dAng = dx * 0.0115f;
                carouselAngle += dAng;
                carouselVel = dAng / dt;
                return true;
            }
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (orbPressing) {
                int sel = orbMenuHover;
                boolean active = orbMenuOpen > 0.25f || orbMenuTarget > 0.5f;
                boolean dragged = orbDragDist >= ORB_SELECT_MIN_PX;
                orbPressing = false;
                orbShowBead = false;
                orbMenuTarget = 0f;
                orbMenuHover = -1;
                if (action == MotionEvent.ACTION_UP && active && dragged && sel >= 0) {
                    orbPulse = 1f;
                    listener.onOrbAction(ORB_ACTS[sel].id);
                } else if (action == MotionEvent.ACTION_UP && !dragged) {
                    orbPulse = 0.4f;
                    orbHintTimer = 2.2f;
                }
                return true;
            }
            boolean wasDrag = dragDist > 12f;
            draggingCarousel = false;
            if (wasDrag) {
                if (Math.abs(carouselVel) < 0.25f) carouselTarget = snapAngleFor(focusNearest());
                return true;
            }
            if (action == MotionEvent.ACTION_UP) {
                if (connectPillHit.contains(sx, sy)) {
                    listener.onConnectDesktopClicked();
                    return true;
                }
                if (openProgress > 0.5f && (closeHit.contains(sx, sy) || homeBarHit.contains(sx, sy))) {
                    closeApp();
                    return true;
                }
                for (int i = iconHits.size() - 1; i >= 0; i--) {
                    IconHit ih = iconHits.get(i);
                    if (Math.hypot(sx - ih.x, sy - ih.y) <= ih.r) {
                        if (openTarget > 0.5f && selectedIdx == ih.idx) closeApp();
                        else openApp(ih.idx);
                        return true;
                    }
                }
                if (Math.hypot(sx - orbHitX, sy - orbHitY) <= orbHitR) {
                    orbHintTimer = 2.2f;
                    return true;
                }
                if (openProgress > 0.5f && !windowRect.contains(sx, sy)) {
                    closeApp();
                }
            }
            return true;
        }
        return true;
    }
}
