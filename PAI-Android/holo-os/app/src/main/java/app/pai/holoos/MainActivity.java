package app.pai.holoos;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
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
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.text.InputFilter;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.Random;

/**
 * PAI Holo OS (Android) — Native 60 FPS Canvas implementation of the holographic
 * launcher concept:
 *   • Central 3D gyroscopic P.A.I. reactor orb acting as a HOLD & DRAG 4-button
 *     radial button (NOT tap): Voice (Up), Pulse (Right), Home/Orbit (Down),
 *     Comms (Left). Plain tap displays a hold-and-drag hint; dragging back to
 *     center cancels cleanly.
 *   • Circular 3D rotating carousel of 7 apps with touch swipe inertia & snap.
 *   • Sleek semi-transparent glassmorphic windows emerging with real Android
 *     battery/RAM telemetry, network radar, persistent local notes, STT/TTS
 *     voice core, Vapi call-request sharing, procedural holographic gallery,
 *     and theme/orbit/glow controls.
 */
public class MainActivity extends Activity {
    private static final int REQ_SPEECH = 77;
    private HoloOSView holoView;
    private SharedPreferences prefs;
    private TextToSpeech tts;
    private boolean ttsReady = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window w = getWindow();
        w.setStatusBarColor(0xFF02060E);
        w.setNavigationBarColor(0xFF02040A);
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        prefs = getSharedPreferences("pai_holo_os", MODE_PRIVATE);
        holoView = new HoloOSView(this);
        setContentView(holoView);

        tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
            @Override
            public void onInit(int status) {
                ttsReady = (status == TextToSpeech.SUCCESS);
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (holoView != null) {
            holoView.resumeLoop();
        }
    }

    @Override
    protected void onPause() {
        if (holoView != null) {
            holoView.pauseLoop();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (holoView != null && holoView.handleBack()) {
            return;
        }
        super.onBackPressed();
    }

    private void startVoiceRecognition() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to P.A.I.");
        try {
            holoView.setVoiceActive(true);
            startActivityForResult(i, REQ_SPEECH);
        } catch (android.content.ActivityNotFoundException e) {
            holoView.setVoiceActive(false);
            Toast.makeText(this, "No speech recognition service available.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SPEECH) {
            holoView.setVoiceActive(false);
            if (resultCode == RESULT_OK && data != null) {
                ArrayList<String> matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (matches != null && !matches.isEmpty()) {
                    String heard = matches.get(0);
                    String reply = replyLocal(heard);
                    holoView.setLastTranscript(heard, reply);
                    if (ttsReady && tts != null) {
                        tts.speak(reply, TextToSpeech.QUEUE_FLUSH, null, "pai_holo");
                    }
                }
            }
        }
    }

    private String replyLocal(String raw) {
        String q = raw.toLowerCase(Locale.ROOT).trim();
        if (q.contains("time")) {
            return "It is " + DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date());
        }
        if (q.contains("date") || q.contains("today")) {
            return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date());
        }
        if (q.contains("battery")) {
            return "Battery is at " + readBatteryPct() + " percent.";
        }
        if (q.startsWith("note ")) {
            String note = raw.substring(5).trim();
            if (!note.isEmpty()) {
                holoView.addNote(note);
                return "Saved note: " + note;
            }
        }
        return "Heard: " + raw;
    }

    private void showAddNoteDialog() {
        final EditText input = new EditText(this);
        input.setHint("Write a note or task...");
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        input.setSingleLine(true);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(48, 24, 48, 8);
        box.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle("New Vault Note")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, which) -> {
                    String txt = input.getText().toString().trim();
                    if (!txt.isEmpty()) {
                        holoView.addNote(txt);
                    }
                })
                .show();
    }

    private void showPrepareCallDialog() {
        LinearLayout fields = new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(48, 20, 48, 8);
        final EditText number = new EditText(this);
        number.setHint("International number, e.g. +15555550100");
        number.setInputType(InputType.TYPE_CLASS_PHONE);
        fields.addView(number);
        final EditText goal = new EditText(this);
        goal.setHint("Call purpose");
        goal.setFilters(new InputFilter[]{new InputFilter.LengthFilter(400)});
        fields.addView(goal);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Prepare AI Call")
                .setMessage("Creates a JSON request to share with the desktop PAI caller. No call is placed directly.")
                .setView(fields)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Share", null)
                .create();
        dialog.setOnShowListener(ignored ->
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                    String n = number.getText().toString().trim();
                    String g = goal.getText().toString().trim();
                    if (!n.matches("\\+[1-9]\\d{7,14}")) {
                        number.setError("Enter an international number");
                        return;
                    }
                    if (g.isEmpty()) {
                        goal.setError("Enter a purpose");
                        return;
                    }
                    try {
                        JSONObject obj = new JSONObject();
                        obj.put("number", n);
                        obj.put("goal", g);
                        Intent share = new Intent(Intent.ACTION_SEND);
                        share.setType("text/plain");
                        share.putExtra(Intent.EXTRA_TEXT, obj.toString());
                        holoView.setCallArmed(true);
                        startActivity(Intent.createChooser(share, "Share call request"));
                        dialog.dismiss();
                    } catch (JSONException ignoredEx) {
                    }
                }));
        dialog.show();
    }

    private int readBatteryPct() {
        IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        Intent status = registerReceiver(null, filter);
        if (status == null) return 85;
        int level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level < 0 || scale <= 0) return 85;
        return Math.max(0, Math.min(100, Math.round(level * 100f / scale)));
    }

    private int readRamPct() {
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return 54;
        ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(info);
        if (info.totalMem <= 0) return 54;
        return Math.max(1, Math.min(99, (int) Math.round((1.0 - (double) info.availMem / (double) info.totalMem) * 100.0)));
    }

    private String readLinkBand() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return "LOCAL";
            Network net = cm.getActiveNetwork();
            if (net == null) return "OFFLINE";
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            if (caps == null) return "OFFLINE";
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "WI-FI";
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "5G/CELL";
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "ETH";
            return "LINKED";
        } catch (SecurityException e) {
            return "LOCAL";
        }
    }

    // ── Model structs ────────────────────────────────────────────────────────
    private static final class AppDef {
        final String id, code, label, subtitle, orbState, tag;
        final int accent;
        AppDef(String id, String code, String label, String subtitle, int accent, String orbState, String tag) {
            this.id = id;
            this.code = code;
            this.label = label;
            this.subtitle = subtitle;
            this.accent = accent;
            this.orbState = orbState;
            this.tag = tag;
        }
    }

    private static final class OrbAction {
        final String id, labelOpen, labelHome, glyphId;
        final float angleDeg;
        final int accent;
        OrbAction(String id, String labelOpen, String labelHome, float angleDeg, int accent, String glyphId) {
            this.id = id;
            this.labelOpen = labelOpen;
            this.labelHome = labelHome;
            this.angleDeg = angleDeg;
            this.accent = accent;
            this.glyphId = glyphId;
        }
    }

    private static final class ControlHit {
        final String id;
        final RectF rect;
        ControlHit(String id, RectF rect) {
            this.id = id;
            this.rect = new RectF(rect);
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

    private static final class NoteItem {
        String text, meta;
        boolean done;
        NoteItem(String text, String meta, boolean done) {
            this.text = text;
            this.meta = meta;
            this.done = done;
        }
    }

    // ── Full native holographic OS view ──────────────────────────────────────
    private final class HoloOSView extends View {
        private static final float SW = 390f;
        private static final float SH = 844f;
        private static final float ORB_HOLD_SEC = 0.14f;
        private static final float ORB_OPEN_DRAG_PX = 10f;
        private static final float ORB_SELECT_MIN_PX = 22f;

        private final int[] THEME_COLORS = {0xFF00D4FF, 0xFF38F5B2, 0xFFFFBD61, 0xFF9E82FF};
        private final String[] THEME_NAMES = {"CYAN", "EMERALD", "AMBER", "VIOLET"};

        private final AppDef[] APPS = {
                new AppDef("pulse", "01", "PULSE", "System Telemetry", 0xFF3AF5B2, "MONITOR", "ANDROID SOC"),
                new AppDef("optics", "02", "OPTICS", "Holo Gallery", 0xFF9E82FF, "RENDER", "MEDIA CORE"),
                new AppDef("comms", "03", "COMMS", "Calls & Relay", 0xFFFFA45A, "LINKED", "VOICE BRIDGE"),
                new AppDef("radar", "04", "RADAR", "Spatial & Net", 0xFF00D4FF, "SCANNING", "NETWORK"),
                new AppDef("vault", "05", "VAULT", "Notes & Tasks", 0xFFFFBD61, "SYNCED", "LOCAL STORE"),
                new AppDef("voice", "06", "VOICE", "Audio Core", 0xFF5AE8FF, "LISTENING", "STT / TTS"),
                new AppDef("os", "07", "SHELL", "Android OS", 0xFFFF6E9C, "ACTIVE", "PAI-OS 1.0"),
        };

        private final OrbAction[] ORB_ACTIONS = {
                new OrbAction("voice", "VOICE", "VOICE", -90f, 0xFF5AE8FF, "voice"),
                new OrbAction("pulse", "PULSE", "PULSE", 0f, 0xFF3AF5B2, "pulse"),
                new OrbAction("home", "HOME", "ORBIT", 90f, 0xFFFFBD61, "home"),
                new OrbAction("comms", "COMMS", "COMMS", 180f, 0xFFFFA45A, "comms"),
        };

        private final String[] SLIDE_TITLES = {
                "BLUEPRINT // GYRO", "TERRAIN // LIDAR", "REACTOR // MATRIX", "ORBIT // VECTORS"
        };
        private final String[] SLIDE_META = {
                "MESH · 3-AXIS RING", "SCAN · TOPOLOGY", "CORE · 6-PHASE", "SYNC · 7 NODES"
        };
        private final int[] SLIDE_ACC = {0xFF00D4FF, 0xFF9E82FF, 0xFF3AF5B2, 0xFFFFBD61};

        private final float[] orbPartAz = new float[40];
        private final float[] orbPartEl = new float[40];
        private final float[] orbPartR = new float[40];
        private final float[] orbPartSpd = new float[40];
        private final float[] orbPartSz = new float[40];
        private final float[] orbPartBr = new float[40];

        private final float[] moteX = new float[32];
        private final float[] moteY = new float[32];
        private final float[] moteSpd = new float[32];
        private final float[] moteA = new float[32];

        private final ArrayList<NoteItem> notes = new ArrayList<>();
        private final ArrayList<IconHit> iconHits = new ArrayList<>();
        private final ArrayList<ControlHit> controlHits = new ArrayList<>();
        private final RectF closeHit = new RectF();
        private final RectF windowRect = new RectF();
        private final RectF homeBarHit = new RectF();
        private float orbHitX = SW * 0.5f, orbHitY = 398f, orbHitR = 98f;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final PorterDuffXfermode addMode = new PorterDuffXfermode(PorterDuff.Mode.ADD);
        private final Typeface dispFont = Typeface.create("sans-serif-medium", Typeface.BOLD);
        private final Typeface sansFont = Typeface.create("sans-serif", Typeface.NORMAL);
        private final Typeface monoFont = Typeface.MONOSPACE;
        private final Path tmpPath = new Path();
        private final RectF tmpRect = new RectF();

        private boolean running = false;
        private long lastFrameNs = 0L;
        private long lastTelemetryMs = 0L;
        private int cachedBat = 86;
        private int cachedRam = 57;
        private String cachedLink = "WI-FI";

        private float t = 0f;
        private float carouselAngle = 0f;
        private float carouselVel = 0f;
        private Float carouselTarget = null;
        private boolean autoOrbit = true;
        private boolean draggingCarousel = false;
        private float lastDragX = 0f;
        private float dragDist = 0f;
        private long lastDragMs = 0L;

        private int selectedIdx = -1;
        private int lastAppIdx = 0;
        private int focusIdx = 0;
        private float openProgress = 0f;
        private float openTarget = 0f;
        private float switchAnim = 1f;
        private float orbPulse = 0f;

        private boolean orbPressing = false;
        private float orbPressStartT = 0f;
        private float orbDragX = 0f, orbDragY = 0f, orbDragDist = 0f;
        private float orbMenuOpen = 0f, orbMenuTarget = 0f;
        private int orbMenuHover = -1;
        private boolean orbShowBead = false;
        private float orbHintTimer = 0f;

        private int themeIdx = 0;
        private float glowLevel = 1.0f;
        private int orbColor = 0xFF00D4FF;

        private int galleryIdx = 0;
        private boolean voiceBoost = false;
        private boolean callArmed = false;
        private String lastHeard = "";
        private String lastReply = "Tap SPEAK for local voice commands";
        private float radarPingT = -10f;

        private float vScale = 1f, vOffX = 0f, vOffY = 0f;

        private final Handler handler = new Handler(Looper.getMainLooper());

        HoloOSView(Context ctx) {
            super(ctx);
            Random rng = new Random(42L);
            for (int i = 0; i < orbPartAz.length; i++) {
                orbPartAz[i] = rng.nextFloat() * (float) (Math.PI * 2.0);
                orbPartEl[i] = -0.85f + rng.nextFloat() * 1.7f;
                orbPartR[i] = 0.96f + rng.nextFloat() * 0.50f;
                orbPartSpd[i] = 0.22f + rng.nextFloat() * 0.50f;
                orbPartSz[i] = 0.9f + rng.nextFloat() * 1.4f;
                orbPartBr[i] = 0.35f + rng.nextFloat() * 0.60f;
            }
            for (int i = 0; i < moteX.length; i++) {
                moteX[i] = rng.nextFloat() * SW;
                moteY[i] = rng.nextFloat() * SH;
                moteSpd[i] = 4f + rng.nextFloat() * 10f;
                moteA[i] = 0.16f + rng.nextFloat() * 0.42f;
            }
            themeIdx = prefs.getInt("themeIdx", 0) % THEME_COLORS.length;
            autoOrbit = prefs.getBoolean("autoOrbit", true);
            glowLevel = prefs.getFloat("glowLevel", 1.0f);
            orbColor = THEME_COLORS[themeIdx];
            loadNotes();
            refreshTelemetry();
        }

        private void loadNotes() {
            notes.clear();
            String raw = prefs.getString("vault_notes", "");
            if (!raw.isEmpty()) {
                try {
                    JSONArray arr = new JSONArray(raw);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o != null) {
                            notes.add(new NoteItem(
                                    o.optString("text", ""),
                                    o.optString("meta", "LOCAL"),
                                    o.optBoolean("done", false)));
                        }
                    }
                } catch (JSONException ignored) {
                }
            }
            if (notes.isEmpty()) {
                notes.add(new NoteItem("Explore 4-button orb drag", "HOLD + DRAG", true));
                notes.add(new NoteItem("Test voice STT / TTS core", "VOICE APP", false));
                notes.add(new NoteItem("Check live Android battery", "PULSE APP", false));
                notes.add(new NoteItem("Prepare AI call request", "COMMS APP", false));
                saveNotes();
            }
        }

        private void saveNotes() {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < notes.size(); i++) {
                NoteItem n = notes.get(i);
                try {
                    JSONObject o = new JSONObject();
                    o.put("text", n.text);
                    o.put("meta", n.meta);
                    o.put("done", n.done);
                    arr.put(o);
                } catch (JSONException ignored) {
                }
            }
            prefs.edit().putString("vault_notes", arr.toString()).apply();
        }

        void addNote(String text) {
            String ts = DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date());
            notes.add(0, new NoteItem(text, ts + " · LOCAL", false));
            while (notes.size() > 6) {
                notes.remove(notes.size() - 1);
            }
            saveNotes();
            invalidate();
        }

        void setVoiceActive(boolean active) {
            voiceBoost = active;
            orbPulse = 0.85f;
            invalidate();
        }

        void setCallArmed(boolean armed) {
            callArmed = armed;
            orbPulse = 0.85f;
            invalidate();
        }

        void setLastTranscript(String heard, String reply) {
            lastHeard = heard;
            lastReply = reply;
            orbPulse = 0.9f;
            invalidate();
        }

        boolean handleBack() {
            if (orbMenuTarget > 0.5f) {
                orbMenuTarget = 0f;
                orbPressing = false;
                orbShowBead = false;
                orbMenuHover = -1;
                return true;
            }
            if (openTarget > 0.5f || openProgress > 0.1f) {
                closeApp();
                return true;
            }
            return false;
        }

        void resumeLoop() {
            running = true;
            lastFrameNs = System.nanoTime();
            postInvalidateOnAnimation();
        }

        void pauseLoop() {
            running = false;
        }

        private void refreshTelemetry() {
            cachedBat = readBatteryPct();
            cachedRam = readRamPct();
            cachedLink = readLinkBand();
            lastTelemetryMs = SystemClock.uptimeMillis();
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
            int alpha = Math.round(clamp(a, 0f, 1f) * 255f);
            return (alpha << 24) | (rgb & 0x00FFFFFF);
        }

        private int mixColor(int c1, int c2, float f) {
            float k = clamp(f, 0f, 1f);
            int r = (int) (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * k);
            int g = (int) (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * k);
            int b = (int) (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * k);
            return Color.rgb(r, g, b);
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

        private void openApp(int idx) {
            idx = ((idx % APPS.length) + APPS.length) % APPS.length;
            if (selectedIdx != idx) {
                switchAnim = openProgress > 0.3f ? 0f : 1f;
            }
            selectedIdx = idx;
            lastAppIdx = idx;
            focusIdx = idx;
            carouselTarget = snapAngleFor(idx);
            carouselVel = 0f;
            openTarget = 1f;
            orbPulse = 0.9f;
            refreshTelemetry();
        }

        private void closeApp() {
            openTarget = 0f;
            orbPulse = 0.5f;
        }

        private void stepState(float dt) {
            dt = clamp(dt, 0f, 0.05f);
            t += dt;
            if (SystemClock.uptimeMillis() - lastTelemetryMs > 3000L) {
                refreshTelemetry();
            }

            orbPulse = Math.max(0f, orbPulse - dt * 1.9f);
            orbHintTimer = Math.max(0f, orbHintTimer - dt);

            if (orbPressing && orbMenuTarget < 0.5f && (t - orbPressStartT) >= ORB_HOLD_SEC) {
                orbMenuTarget = 1f;
                orbPulse = Math.max(orbPulse, 0.55f);
            }

            float mRate = orbMenuTarget > orbMenuOpen ? 11.5f : 10.5f;
            float diffM = orbMenuTarget - orbMenuOpen;
            orbMenuOpen += diffM * (1f - (float) Math.exp(-mRate * dt));
            if (Math.abs(diffM) < 0.002f) orbMenuOpen = orbMenuTarget;

            float oRate = openTarget > openProgress ? 4.8f : 6.0f;
            float diffO = openTarget - openProgress;
            openProgress += diffO * (1f - (float) Math.exp(-oRate * dt));
            if (Math.abs(diffO) < 0.002f) {
                openProgress = openTarget;
                if (openProgress == 0f && openTarget == 0f) selectedIdx = -1;
            }

            if (switchAnim < 1f) switchAnim = Math.min(1f, switchAnim + dt * 4.5f);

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
                    carouselAngle += 0.24f * dt;
                }
            }
            focusIdx = focusNearest();

            int targetCol;
            if (orbMenuOpen > 0.25f && orbMenuHover >= 0 && orbMenuHover < ORB_ACTIONS.length) {
                targetCol = ORB_ACTIONS[orbMenuHover].accent;
            } else if (openTarget > 0.5f && selectedIdx >= 0) {
                targetCol = APPS[selectedIdx].accent;
            } else {
                targetCol = THEME_COLORS[themeIdx];
            }
            float ck = 1f - (float) Math.exp(-6.5f * dt);
            orbColor = mixColor(orbColor, targetCol, ck);
        }

        private void updateOrbDrag(float sx, float sy) {
            float dx = sx - orbHitX;
            float dy = sy - orbHitY;
            float dist = (float) Math.hypot(dx, dy);
            orbDragX = sx;
            orbDragY = sy;
            orbDragDist = Math.max(orbDragDist, dist);
            orbShowBead = true;
            if (dist >= ORB_OPEN_DRAG_PX) {
                orbMenuTarget = 1f;
            }
            if (dist < ORB_SELECT_MIN_PX) {
                orbMenuHover = -1;
            } else if (Math.abs(dx) >= Math.abs(dy)) {
                orbMenuHover = dx > 0f ? 1 : 3;
            } else {
                orbMenuHover = dy > 0f ? 2 : 0;
            }
        }

        private void triggerOrbAction(String actionId) {
            orbPulse = 1f;
            if ("voice".equals(actionId)) {
                voiceBoost = true;
                openApp(findApp("voice"));
            } else if ("pulse".equals(actionId)) {
                openApp(findApp("pulse"));
            } else if ("comms".equals(actionId)) {
                openApp(findApp("comms"));
            } else if ("home".equals(actionId)) {
                if (openTarget > 0.5f || openProgress > 0.2f) {
                    closeApp();
                } else {
                    autoOrbit = !autoOrbit;
                    prefs.edit().putBoolean("autoOrbit", autoOrbit).apply();
                }
            }
        }

        private int findApp(String id) {
            for (int i = 0; i < APPS.length; i++) {
                if (APPS[i].id.equals(id)) return i;
            }
            return 0;
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            long nowNs = System.nanoTime();
            float dt = lastFrameNs == 0L ? 0.016f : (nowNs - lastFrameNs) / 1e9f;
            lastFrameNs = nowNs;
            stepState(dt);

            float vw = getWidth(), vh = getHeight();
            // Fill entire real Android screen seamlessly with obsidian gradient
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, 0, 0, vh,
                    new int[]{0xFF02060E, 0xFF040C18, 0xFF02040A}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, vw, vh, paint);
            paint.setShader(null);

            vScale = Math.min(vw / SW, vh / SH);
            vOffX = (vw - SW * vScale) * 0.5f;
            vOffY = (vh - SH * vScale) * 0.5f;

            c.save();
            c.translate(vOffX, vOffY);
            c.scale(vScale, vScale);
            renderLogical(c);
            c.restore();

            if (running) {
                postInvalidateOnAnimation();
            }
        }

        private void renderLogical(Canvas c) {
            iconHits.clear();
            controlHits.clear();
            closeHit.setEmpty();
            windowRect.setEmpty();

            float openP = easeInOutCubic(openProgress);
            float menuP = easeOutCubic(orbMenuOpen);

            drawScreenBackdrop(c, openP);

            float orbCx = SW * 0.5f;
            float orbCy = lerp(398f, 146f, openP);
            float baseOrbR = lerp(88f, 46f, openP);
            float orbR = lerp(baseOrbR, lerp(106f, 88f, openP), menuP);
            orbHitX = orbCx;
            orbHitY = orbCy;
            orbHitR = baseOrbR + 12f;

            float carCx = SW * 0.5f;
            float carCy = lerp(414f, 224f, openP);
            float carRx = lerp(144f, 142f, openP);
            float carRy = lerp(132f, 24f, openP);
            float iconBaseR = lerp(24f, 14.5f, openP);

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
                if (depths[i] < 0f) drawCarouselIcon(c, i, xs[i], ys[i], depths[i], iconBaseR, openP);
            }

            if (openProgress > 0.01f) {
                drawEmergenceTether(c, orbCx, orbCy, baseOrbR, xs[lastAppIdx], ys[lastAppIdx]);
            }

            if (orbMenuOpen <= 0.04f) {
                drawReactorOrb(c, orbCx, orbCy, orbR, openP, menuP);
            }

            for (int k = 0; k < n; k++) {
                int i = order[k];
                if (depths[i] >= 0f) drawCarouselIcon(c, i, xs[i], ys[i], depths[i], iconBaseR, openP);
            }

            float homeA = clamp(1f - openP * 1.45f, 0f, 1f);
            if (homeA > 0.01f) drawHomeOverlays(c, homeA);

            if (openProgress > 0.01f) {
                drawEmergingWindow(c, orbCx, orbCy, xs[lastAppIdx], ys[lastAppIdx]);
            }

            if (orbMenuOpen > 0.04f) {
                drawReactorOrb(c, orbCx, orbCy, orbR, openP, menuP);
            }

            if (orbHintTimer > 0.01f && orbMenuOpen < 0.2f) {
                drawOrbHoldHint(c, orbCx, orbCy + baseOrbR + 22f);
            }

            drawGestureNav(c, openP);
        }

        private void drawScreenBackdrop(Canvas c, float openP) {
            float cx = SW * 0.5f, cy = lerp(398f, 146f, openP);
            float rad = lerp(250f, 195f, openP);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new RadialGradient(cx, cy, rad,
                    new int[]{withAlpha(orbColor, 0.23f * glowLevel), withAlpha(orbColor, 0.08f * glowLevel), 0},
                    new float[]{0f, 0.36f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, SW, SH, paint);
            paint.setShader(null);

            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(withAlpha(orbColor, 0.07f));
            paint.setStrokeWidth(0.75f);
            c.drawCircle(cx, cy, 122f, paint);
            c.drawCircle(cx, cy, 178f, paint);
            c.drawCircle(cx, cy, 242f, paint);
            paint.setColor(withAlpha(orbColor, 0.045f));
            c.drawLine(cx, 28f, cx, SH - 42f, paint);
            c.drawLine(18f, cy, SW - 18f, cy, paint);

            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < moteX.length; i++) {
                float yy = (moteY[i] - t * moteSpd[i]) % SH;
                if (yy < 0) yy += SH;
                float tw = 0.55f + 0.45f * (float) Math.sin(t * 1.8f + moteX[i]);
                paint.setColor(withAlpha(mixColor(orbColor, 0xFFE8F8FF, 0.5f), moteA[i] * tw * 0.55f));
                c.drawCircle(moteX[i], yy, 1.1f, paint);
            }

            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(withAlpha(orbColor, 0.26f));
            paint.setStrokeWidth(1.1f);
            float bx = 18f, by = 32f, bl = 14f, btm = SH - 44f;
            c.drawLine(bx, by, bx + bl, by, paint);
            c.drawLine(bx, by, bx, by + bl, paint);
            c.drawLine(SW - bx, by, SW - bx - bl, by, paint);
            c.drawLine(SW - bx, by, SW - bx, by + bl, paint);
            c.drawLine(bx, btm, bx + bl, btm, paint);
            c.drawLine(bx, btm, bx, btm - bl, paint);
            c.drawLine(SW - bx, btm, SW - bx - bl, btm, paint);
            c.drawLine(SW - bx, btm, SW - bx, btm - bl, paint);
        }

        private void drawCarouselTrack(Canvas c, float cx, float cy, float rx, float ry, float openP) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(withAlpha(orbColor, lerp(0.28f, 0.32f, openP)));
            paint.setStrokeWidth(0.95f);
            paint.setPathEffect(new DashPathEffect(new float[]{4f, 6f}, -t * 10f));
            tmpRect.set(cx - rx, cy - ry, cx + rx, cy + ry);
            c.drawOval(tmpRect, paint);
            paint.setPathEffect(null);

            paint.setColor(withAlpha(orbColor, 0.08f));
            tmpRect.set(cx - rx * 0.94f, cy - ry * 0.94f, cx + rx * 0.94f, cy + ry * 0.94f);
            c.drawOval(tmpRect, paint);

            float byTick = cy + ry + lerp(52f, 20f, openP);
            paint.setColor(withAlpha(mixColor(orbColor, 0xFFFFFFFF, 0.45f), lerp(0.76f, 0.64f, openP)));
            paint.setStrokeWidth(1.3f);
            c.drawLine(cx - 28f, byTick, cx - 10f, byTick, paint);
            c.drawLine(cx + 10f, byTick, cx + 28f, byTick, paint);
        }

        private void drawCarouselIcon(Canvas c, int idx, float x, float y, float depth, float baseR, float openP) {
            AppDef app = APPS[idx];
            float dNorm = (depth + 1f) * 0.5f;
            boolean isSel = openTarget > 0.5f && idx == selectedIdx;
            boolean isFoc = (idx == focusIdx && openP < 0.5f) || isSel;
            float sc = lerp(0.72f, 1.14f, dNorm) * (isFoc ? 1.08f : 1.0f);
            float r = baseR * sc;
            float alpha = lerp(0.42f, 0.98f, dNorm);
            if (openP > 0.5f && !isSel) alpha *= 0.68f;
            if (isSel) alpha = 1f;

            iconHits.add(new IconHit(idx, x, y, Math.max(r + 10f, 26f)));

            c.save();
            c.translate(x, y);
            if (isFoc || dNorm > 0.72f) {
                paint.setStyle(Paint.Style.FILL);
                paint.setXfermode(addMode);
                float aa = (isFoc ? 0.36f : 0.12f) * glowLevel;
                paint.setShader(new RadialGradient(0, 0, r * 2f,
                        new int[]{withAlpha(app.accent, aa), withAlpha(app.accent, aa * 0.25f), 0},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(0, 0, r * 2f, paint);
                paint.setShader(null);
                paint.setXfermode(null);
            }

            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new RadialGradient(-r * 0.25f, -r * 0.3f, r * 1.4f,
                    withAlpha(mixColor(app.accent, 0xFF162A44, 0.74f), 0.92f * alpha),
                    withAlpha(0xFF050B16, 0.88f * alpha), Shader.TileMode.CLAMP));
            c.drawCircle(0, 0, r, paint);
            paint.setShader(null);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(isFoc ? 1.5f : 1.0f);
            paint.setColor(withAlpha(mixColor(app.accent, 0xFFFFFFFF, isFoc ? 0.38f : 0.1f),
                    alpha * (isFoc ? 0.95f : 0.62f)));
            c.drawCircle(0, 0, r, paint);

            if (isFoc) {
                c.save();
                c.rotate(t * 48f);
                paint.setColor(withAlpha(app.accent, 0.9f));
                paint.setStrokeWidth(1.3f);
                float rr = r + 4.5f;
                tmpRect.set(-rr, -rr, rr, rr);
                c.drawArc(tmpRect, 0, 62, false, paint);
                c.drawArc(tmpRect, 120, 62, false, paint);
                c.drawArc(tmpRect, 240, 62, false, paint);
                c.restore();
            }

            drawAppGlyph(c, app.id, r * 0.48f,
                    withAlpha(mixColor(app.accent, 0xFFF0FCFF, isFoc ? 0.48f : 0.28f), alpha));

            if (openP < 0.45f && dNorm > 0.32f) {
                float la = clamp((dNorm - 0.32f) / 0.55f, 0f, 1f) * (1f - openP * 2.2f) * (isFoc ? 1f : 0.78f);
                drawText(c, 0f, r + 13f, app.label, isFoc ? 8.6f : 7.6f, monoFont,
                        withAlpha(mixColor(app.accent, 0xFFEEFAFF, isFoc ? 0.55f : 0.3f), la),
                        Paint.Align.CENTER, 0.08f);
            }
            c.restore();
        }

        private void drawAppGlyph(Canvas c, String id, float s, int col) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(col);
            paint.setStrokeWidth(Math.max(1.2f, s * 0.14f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            tmpPath.reset();
            if ("pulse".equals(id)) {
                tmpPath.moveTo(-s * 1.05f, s * 0.05f);
                tmpPath.lineTo(-s * 0.48f, s * 0.05f);
                tmpPath.lineTo(-s * 0.22f, -s * 0.78f);
                tmpPath.lineTo(s * 0.18f, s * 0.72f);
                tmpPath.lineTo(s * 0.45f, -s * 0.22f);
                tmpPath.lineTo(s * 0.65f, s * 0.05f);
                tmpPath.lineTo(s * 1.05f, s * 0.05f);
                c.drawPath(tmpPath, paint);
            } else if ("optics".equals(id)) {
                tmpRect.set(-s * 0.95f, -s * 0.72f, s * 0.95f, s * 0.72f);
                c.drawRoundRect(tmpRect, s * 0.24f, s * 0.24f, paint);
                c.drawCircle(-s * 0.35f, -s * 0.22f, s * 0.2f, paint);
                tmpPath.moveTo(-s * 0.82f, s * 0.52f);
                tmpPath.lineTo(-s * 0.22f, 0f);
                tmpPath.lineTo(s * 0.14f, s * 0.34f);
                tmpPath.lineTo(s * 0.45f, -s * 0.08f);
                tmpPath.lineTo(s * 0.82f, s * 0.52f);
                c.drawPath(tmpPath, paint);
            } else if ("comms".equals(id)) {
                c.drawCircle(0, 0, s * 0.38f, paint);
                float[] rs = {0.72f, 1.02f};
                for (float rr : rs) {
                    tmpRect.set(-s * rr, -s * rr, s * rr, s * rr);
                    c.drawArc(tmpRect, -42, 84, false, paint);
                    c.drawArc(tmpRect, 138, 84, false, paint);
                }
            } else if ("radar".equals(id)) {
                c.drawCircle(0, 0, s * 0.95f, paint);
                c.drawCircle(0, 0, s * 0.48f, paint);
                c.drawLine(0, 0, s * 0.68f, -s * 0.68f, paint);
                paint.setStyle(Paint.Style.FILL);
                c.drawCircle(s * 0.38f, -s * 0.22f, s * 0.14f, paint);
            } else if ("vault".equals(id)) {
                tmpRect.set(-s * 0.72f, -s * 0.9f, s * 0.72f, s * 0.9f);
                c.drawRoundRect(tmpRect, s * 0.2f, s * 0.2f, paint);
                c.drawLine(-s * 0.42f, -s * 0.36f, s * 0.42f, -s * 0.36f, paint);
                c.drawLine(-s * 0.42f, 0f, s * 0.42f, 0f, paint);
                c.drawLine(-s * 0.42f, s * 0.36f, s * 0.16f, s * 0.36f, paint);
            } else if ("voice".equals(id)) {
                float[] hs = {0.35f, 0.72f, 1.0f, 0.65f, 0.4f};
                for (int k = 0; k < hs.length; k++) {
                    float xx = (k - 2) * s * 0.42f;
                    c.drawLine(xx, -s * hs[k] * 0.85f, xx, s * hs[k] * 0.85f, paint);
                }
            } else if ("os".equals(id)) {
                for (int k = 0; k < 6; k++) {
                    double a = Math.toRadians(k * 60 - 90);
                    float px = (float) Math.cos(a) * s * 0.95f;
                    float py = (float) Math.sin(a) * s * 0.95f;
                    if (k == 0) tmpPath.moveTo(px, py);
                    else tmpPath.lineTo(px, py);
                }
                tmpPath.close();
                c.drawPath(tmpPath, paint);
                c.drawCircle(0, 0, s * 0.34f, paint);
            } else if ("home".equals(id)) {
                tmpPath.moveTo(-s * 0.92f, s * 0.02f);
                tmpPath.lineTo(0f, -s * 0.86f);
                tmpPath.lineTo(s * 0.92f, s * 0.02f);
                c.drawPath(tmpPath, paint);
                c.drawLine(-s * 0.64f, -s * 0.04f, -s * 0.64f, s * 0.82f, paint);
                c.drawLine(s * 0.64f, -s * 0.04f, s * 0.64f, s * 0.82f, paint);
                c.drawLine(-s * 0.64f, s * 0.82f, s * 0.64f, s * 0.82f, paint);
            } else if ("orbit".equals(id)) {
                tmpRect.set(-s * 0.88f, -s * 0.44f, s * 0.88f, s * 0.44f);
                c.drawOval(tmpRect, paint);
                paint.setStyle(Paint.Style.FILL);
                c.drawCircle(0, 0, s * 0.22f, paint);
                c.drawCircle(s * 0.72f, -s * 0.22f, s * 0.16f, paint);
            }
        }

        private void drawReactorOrb(Canvas c, float cx, float cy, float r, float openP, float menuP) {
            int acc = orbColor;
            int hot = mixColor(acc, 0xFFFFFFFF, 0.5f);
            int core = mixColor(acc, 0xFFFFFFFF, 0.88f);
            int ice = mixColor(0xFFD6ECF8, acc, 0.18f);

            float breath = 1f + 0.024f * (float) Math.sin(t * 2.4f) + 0.07f * orbPulse;
            float R = r * breath;
            float phase = (t % 16f) / 16f;
            float tilt = (float) Math.pow(Math.max(0.0, Math.sin((phase - 0.16) * Math.PI * 2.0)), 2.2)
                    * (openP > 0.5f ? 0.55f : 0.95f) * (1f - menuP);

            c.save();
            c.translate(cx, cy);

            // Dark inner core backing so P.A.I. text stays sharp
            paint.setXfermode(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new RadialGradient(0, 0, R * 0.45f,
                    new int[]{0xD802060E, 0x9802060E, 0x0002060E},
                    new float[]{0f, 0.72f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(0, 0, R * 0.45f, paint);
            paint.setShader(null);

            // Controlled additive bloom
            paint.setXfermode(addMode);
            float peak = Math.min(0.28f, (0.16f + 0.10f * orbPulse) * glowLevel);
            paint.setShader(new RadialGradient(0, 0, R * 1.55f,
                    new int[]{withAlpha(acc, peak * 0.45f), withAlpha(acc, peak), withAlpha(acc, peak * 0.35f), 0},
                    new float[]{0f, 0.32f, 0.6f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(0, 0, R * 1.55f, paint);
            paint.setShader(null);

            drawOrbParticles(c, R, false);

            // Main gyroscopic rings (strictly STROKE — never filled!)
            c.save();
            c.rotate(-18f * tilt);
            c.scale(R * (1f - 0.26f * tilt), R);
            paint.setStyle(Paint.Style.STROKE);

            // Rear parallax dial
            c.save();
            c.translate(0.24f * tilt, -0.09f * tilt);
            paint.setColor(withAlpha(0xFF56869E, 0.55f));
            paint.setStrokeWidth(0.010f);
            c.drawCircle(0, 0, 1.09f, paint);
            for (int i = 0; i < 90; i++) {
                double a = Math.toRadians(i * 4.0);
                float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
                boolean maj = (i % 9 == 0);
                paint.setColor(withAlpha(maj ? acc : 0xFF96C6DA, maj ? 0.72f : 0.28f));
                paint.setStrokeWidth(maj ? 0.012f : 0.006f);
                c.drawLine(ca * 0.94f, sa * 0.94f, ca * (maj ? 1.01f : 0.975f), sa * (maj ? 1.01f : 0.975f), paint);
            }
            paint.setColor(withAlpha(acc, 0.85f));
            paint.setStrokeWidth(0.024f);
            tmpRect.set(-1.03f, -1.03f, 1.03f, 1.03f);
            c.drawArc(tmpRect, -t * 36f, 44f, false, paint);
            c.drawArc(tmpRect, -t * 36f + 180f, 24f, false, paint);
            c.restore();

            if (tilt > 0.12f) {
                paint.setColor(withAlpha(acc, 0.35f * tilt));
                paint.setStrokeWidth(0.014f);
                c.drawLine(-1.28f, 0.34f, 1.28f, -0.34f, paint);
            }

            paint.setColor(withAlpha(ice, 0.45f));
            paint.setStrokeWidth(0.010f);
            c.drawCircle(0, 0, 0.88f, paint);
            c.drawCircle(0, 0, 0.82f, paint);
            c.save();
            c.rotate(t * 14f);
            for (int i = 0; i < 72; i++) {
                double a = Math.toRadians(i * 5.0);
                float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
                boolean maj = (i % 6 == 0);
                paint.setColor(withAlpha(maj ? acc : ice, maj ? 0.85f : 0.32f));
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
            paint.setColor(withAlpha(core, 0.78f));
            paint.setStrokeWidth(0.024f);
            for (int k = 0; k < 4; k++) {
                c.save();
                c.rotate(45f + k * 90f);
                c.drawLine(0.77f, -0.055f, 0.87f, -0.055f, paint);
                c.drawLine(0.77f, 0.025f, 0.87f, 0.025f, paint);
                c.restore();
            }
            c.restore();

            c.save();
            c.rotate(-t * 28f);
            float[] ws = {0.068f, 0.032f, 0.015f};
            float[] als = {0.16f, 0.36f, 0.92f};
            int[] cols = {acc, hot, core};
            for (int k = 0; k < 3; k++) {
                paint.setColor(withAlpha(cols[k], als[k] * Math.min(1.15f, glowLevel)));
                paint.setStrokeWidth(ws[k]);
                c.drawCircle(0, 0, 0.54f, paint);
                c.drawCircle(0, 0, 0.46f, paint);
            }

            // Harmonic energy wave
            float amp = 0.03f + 0.025f * (voiceBoost ? 1.5f : 1.0f);
            tmpPath.reset();
            int segs = 72;
            for (int i = 0; i <= segs; i++) {
                double ang = i * Math.PI * 2.0 / segs;
                float mod = (float) (Math.sin(ang * 6.0 + t * 5.2) * 0.5 + Math.cos(ang * 3.0 - t * 3.4) * 0.5);
                float rr = 0.625f + mod * amp;
                float px = (float) Math.cos(ang) * rr;
                float py = (float) Math.sin(ang) * rr;
                if (i == 0) tmpPath.moveTo(px, py);
                else tmpPath.lineTo(px, py);
            }
            paint.setColor(withAlpha(acc, 0.62f));
            paint.setStrokeWidth(0.011f);
            c.drawPath(tmpPath, paint);

            for (int i = 0; i < 48; i++) {
                double a = Math.toRadians(i * 7.5);
                float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
                boolean maj = (i % 4 == 0);
                paint.setColor(withAlpha(maj ? hot : ice, maj ? 0.72f : 0.30f));
                paint.setStrokeWidth(maj ? 0.010f : 0.006f);
                c.drawLine(ca * 0.56f, sa * 0.56f, ca * (maj ? 0.615f : 0.585f), sa * (maj ? 0.615f : 0.585f), paint);
            }
            paint.setColor(withAlpha(acc, 0.85f));
            paint.setStrokeWidth(0.016f);
            tmpRect.set(-0.68f, -0.68f, 0.68f, 0.68f);
            c.drawArc(tmpRect, -95, 95, false, paint);
            c.drawArc(tmpRect, 138, 82, false, paint);
            c.drawArc(tmpRect, 40, 58, false, paint);
            c.restore();

            paint.setColor(withAlpha(ice, 0.52f));
            paint.setStrokeWidth(0.008f);
            c.drawCircle(0, 0, 0.35f, paint);
            c.drawLine(-0.42f, 0, -0.30f, 0, paint);
            c.drawLine(0.30f, 0, 0.42f, 0, paint);
            c.drawLine(0, -0.42f, 0, -0.30f, paint);
            c.drawLine(0, 0.30f, 0, 0.42f, paint);
            c.restore();

            // Source-over crisp text & 4-button radial drag menu
            paint.setXfermode(null);
            float idleTxtA = clamp(1f - menuP * 2.2f, 0f, 1f);
            if (idleTxtA > 0.02f) {
                drawText(c, 0f, R * 0.07f, "P.A.I.", Math.max(11f, R * 0.23f), dispFont,
                        withAlpha(0xFFF0FCFF, 0.96f * idleTxtA), Paint.Align.CENTER, 0.1f);
                if (R > 52f) {
                    String sub = (selectedIdx >= 0 && openTarget > 0.5f) ? APPS[selectedIdx].orbState : "CORE 01";
                    drawText(c, 0f, R * 0.25f, sub, Math.max(7f, R * 0.088f), monoFont,
                            withAlpha(hot, 0.90f * idleTxtA), Paint.Align.CENTER, 0.14f);
                }
            }

            if (menuP > 0.02f) {
                drawOrbRadialMenu(c, R, menuP, openP);
            }

            paint.setXfermode(addMode);
            drawOrbParticles(c, R, true);
            paint.setXfermode(null);
            c.restore();
        }

        private void drawOrbParticles(Canvas c, float R, boolean front) {
            int acc = orbColor;
            int hot = mixColor(acc, 0xFFFFFFFF, 0.55f);
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < orbPartAz.length; i++) {
                double ang = orbPartAz[i] + t * orbPartSpd[i];
                double el = orbPartEl[i];
                float z = (float) (Math.sin(ang) * Math.cos(el));
                if ((z >= 0f) != front) continue;
                float x = (float) (Math.cos(ang) * Math.cos(el)) * orbPartR[i] * R;
                float y = (float) Math.sin(el) * orbPartR[i] * R * 0.72f
                        + (float) Math.sin(ang * 2.0 + t) * R * 0.04f;
                float persp = 0.7f + 0.3f * ((z + 1f) * 0.5f);
                paint.setColor(withAlpha(orbPartBr[i] > 0.72f ? hot : acc, orbPartBr[i] * persp * 0.65f * glowLevel));
                c.drawCircle(x, y, orbPartSz[i] * persp * (R / 86f), paint);
            }
        }

        private void drawOrbRadialMenu(Canvas c, float R, float menuP, float openP) {
            float alpha = clamp(menuP, 0f, 1f);
            boolean winOpen = openP > 0.5f || openTarget > 0.5f;

            // Dark frosted chamber inside the orb
            float chamberR = R * 0.93f * lerp(0.55f, 1f, menuP);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new RadialGradient(0, 0, chamberR,
                    new int[]{withAlpha(0xFF030912, 0.91f * alpha),
                            withAlpha(0xFF050E1C, 0.85f * alpha),
                            withAlpha(0xFF050E1C, 0.69f * alpha)},
                    new float[]{0f, 0.84f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(0, 0, chamberR, paint);
            paint.setShader(null);

            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(withAlpha(mixColor(orbColor, 0xFFFFFFFF, 0.25f), 0.65f * alpha));
            paint.setStrokeWidth(1.2f);
            c.drawCircle(0, 0, chamberR, paint);

            float rIn = R * 0.34f * lerp(0.45f, 1f, menuP);
            float rOutBase = R * 0.89f * lerp(0.45f, 1f, menuP);
            float span = 78f * lerp(0.6f, 1f, menuP);
            float half = span * 0.5f;

            for (int i = 0; i < ORB_ACTIONS.length; i++) {
                OrbAction act = ORB_ACTIONS[i];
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
                paint.setColor(hov ? withAlpha(act.accent, 0.42f * alpha)
                        : withAlpha(mixColor(act.accent, 0xFF0E1C2E, 0.72f), 0.56f * alpha));
                c.drawPath(tmpPath, paint);

                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(hov ? 1.9f : 0.95f);
                paint.setColor(hov ? withAlpha(mixColor(act.accent, 0xFFFFFFFF, 0.55f), 0.98f * alpha)
                        : withAlpha(act.accent, 0.44f * alpha));
                c.drawPath(tmpPath, paint);

                if (hov) {
                    paint.setStrokeWidth(2.8f);
                    paint.setStrokeCap(Paint.Cap.ROUND);
                    paint.setColor(withAlpha(mixColor(act.accent, 0xFFFFFFFF, 0.65f), 0.95f * alpha));
                    float gr = rOut + 4f;
                    tmpRect.set(-gr, -gr, gr, gr);
                    c.drawArc(tmpRect, start + 5f, span - 10f, false, paint);
                }

                float midR = (rIn + rOut) * 0.52f;
                double rad = Math.toRadians(act.angleDeg);
                float bx = (float) Math.cos(rad) * midR;
                float by = (float) Math.sin(rad) * midR;
                String gId = ("home".equals(act.id) && !winOpen) ? "orbit" : act.glyphId;
                String lbl = winOpen ? act.labelOpen : act.labelHome;

                c.save();
                c.translate(bx, by - R * 0.052f);
                drawAppGlyph(c, gId, Math.max(6.2f, R * 0.088f),
                        withAlpha(mixColor(act.accent, 0xFFFAFDFF, hov ? 0.78f : 0.36f), alpha));
                c.restore();

                drawText(c, bx, by + R * 0.115f, lbl, Math.max(6.8f, R * 0.076f), monoFont,
                        withAlpha(hov ? 0xFFF6FCFF : mixColor(act.accent, 0xFFE8F6FF, 0.55f), alpha),
                        Paint.Align.CENTER, 0.08f);
            }

            // Outer-rim laser drag bead (never blocks glyph/text!)
            if (orbShowBead && menuP > 0.3f) {
                float dx = orbDragX - orbHitX;
                float dy = orbDragY - orbHitY;
                float dist = (float) Math.hypot(dx, dy);
                if (dist > 2f) {
                    float ux = dx / dist, uy = dy / dist;
                    float beadR = orbMenuHover < 0 ? Math.min(dist, rOutBase * 0.99f) : (rOutBase + R * 0.045f);
                    float px = ux * beadR, py = uy * beadR;
                    int bCol = orbMenuHover >= 0 ? ORB_ACTIONS[orbMenuHover].accent : orbColor;

                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(1.2f);
                    paint.setColor(withAlpha(bCol, 0.44f * alpha));
                    paint.setPathEffect(new DashPathEffect(new float[]{2f, 4f}, 0));
                    float sr = Math.min(beadR, rIn * 0.94f);
                    c.drawLine(ux * sr, uy * sr, px, py, paint);
                    paint.setPathEffect(null);

                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(withAlpha(bCol, 0.32f * alpha));
                    c.drawCircle(px, py, 5.6f, paint);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(1.5f);
                    paint.setColor(withAlpha(mixColor(bCol, 0xFFFFFFFF, 0.65f), 0.98f * alpha));
                    c.drawCircle(px, py, 5.6f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(withAlpha(0xFFF8FDFF, 0.96f * alpha));
                    c.drawCircle(px, py, 2.3f, paint);
                }
            }

            // Center neutral cancel hub
            float hubR = rIn * 0.88f;
            int hCol = orbMenuHover >= 0 ? ORB_ACTIONS[orbMenuHover].accent : orbColor;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(0xFF040C18, 0.94f * alpha));
            c.drawCircle(0, 0, hubR, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.3f);
            paint.setColor(withAlpha(hCol, 0.82f * alpha));
            c.drawCircle(0, 0, hubR, paint);

            String mainTxt = orbMenuHover >= 0
                    ? (winOpen ? ORB_ACTIONS[orbMenuHover].labelOpen : ORB_ACTIONS[orbMenuHover].labelHome)
                    : "DRAG";
            String subTxt = orbMenuHover >= 0 ? "RELEASE" : "4-WAY";
            drawText(c, 0f, R * 0.02f, mainTxt, Math.max(8.5f, R * 0.112f), dispFont,
                    withAlpha(0xFFF4FCFF, alpha), Paint.Align.CENTER, 0.08f);
            drawText(c, 0f, R * 0.135f, subTxt, Math.max(6f, R * 0.062f), monoFont,
                    withAlpha(hCol, 0.9f * alpha), Paint.Align.CENTER, 0.1f);
        }

        private void drawOrbHoldHint(Canvas c, float cx, float cy) {
            float a = clamp(orbHintTimer / 0.55f, 0f, 1f);
            tmpRect.set(cx - 108f, cy - 13f, cx + 108f, cy + 13f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(0xFF06101E, 0.9f * a));
            c.drawRoundRect(tmpRect, 13f, 13f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1f);
            paint.setColor(withAlpha(orbColor, 0.72f * a));
            c.drawRoundRect(tmpRect, 13f, 13f, paint);
            drawText(c, cx, cy + 3.2f, "HOLD & DRAG ORB · 4 BUTTONS", 8.2f, monoFont,
                    withAlpha(0xFFEBF9FF, 0.95f * a), Paint.Align.CENTER, 0.08f);
        }

        private void drawHomeOverlays(Canvas c, float alpha) {
            int hot = mixColor(orbColor, 0xFFFFFFFF, 0.45f);
            drawText(c, SW * 0.5f, 80f, "P.A.I. OS", 18f, dispFont,
                    withAlpha(0xFFEBF8FF, 0.94f * alpha), Paint.Align.CENTER, 0.22f);
            drawText(c, SW * 0.5f, 99f, "ANDROID EDITION · v1.0", 9.2f, monoFont,
                    withAlpha(hot, 0.78f * alpha), Paint.Align.CENTER, 0.18f);

            tmpRect.set(SW * 0.5f - 66f, 118f, SW * 0.5f + 66f, 140f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(0xFF081424, 0.62f * alpha));
            c.drawRoundRect(tmpRect, 11f, 11f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.8f);
            paint.setColor(withAlpha(orbColor, 0.42f * alpha));
            c.drawRoundRect(tmpRect, 11f, 11f, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(orbColor, (0.65f + 0.35f * (float) Math.sin(t * 4f)) * alpha));
            c.drawCircle(tmpRect.left + 14f, tmpRect.centerY(), 3f, paint);
            drawText(c, tmpRect.centerX() + 6f, tmpRect.centerY() + 3f,
                    autoOrbit ? "ORBIT ACTIVE" : "ORBIT PAUSED", 8.5f, monoFont,
                    withAlpha(0xFFE1F4FF, 0.88f * alpha), Paint.Align.CENTER, 0.12f);

            AppDef foc = APPS[focusIdx];
            tmpRect.set(32f, 622f, SW - 32f, 710f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(0xFF07101E, 0.68f * alpha));
            c.drawRoundRect(tmpRect, 18f, 18f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1f);
            paint.setColor(withAlpha(foc.accent, 0.48f * alpha));
            c.drawRoundRect(tmpRect, 18f, 18f, paint);
            paint.setStrokeWidth(1.5f);
            paint.setColor(withAlpha(foc.accent, 0.92f * alpha));
            c.drawLine(tmpRect.left + 18f, tmpRect.top, tmpRect.left + 48f, tmpRect.top, paint);
            c.drawLine(tmpRect.right - 48f, tmpRect.bottom, tmpRect.right - 18f, tmpRect.bottom, paint);

            drawText(c, SW * 0.5f, tmpRect.top + 24f, "SLOT " + foc.code + " // " + foc.tag,
                    8.8f, monoFont, withAlpha(foc.accent, 0.92f * alpha), Paint.Align.CENTER, 0.16f);
            drawText(c, SW * 0.5f, tmpRect.top + 49f, foc.label,
                    19f, dispFont, withAlpha(0xFFF2FBFF, 0.96f * alpha), Paint.Align.CENTER, 0.16f);
            drawText(c, SW * 0.5f, tmpRect.top + 69f, foc.subtitle + " · Tap icon to launch",
                    11f, sansFont, withAlpha(0xFFA6C4DE, 0.82f * alpha), Paint.Align.CENTER, 0.02f);

            drawText(c, SW * 0.5f, 744f, "HOLD & DRAG ORB · SWIPE CAROUSEL",
                    8.1f, monoFont, withAlpha(0xFF8EB4D2, 0.64f * alpha), Paint.Align.CENTER, 0.1f);

            float dotY = 768f;
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < APPS.length; i++) {
                float dx = SW * 0.5f + (i - (APPS.length - 1) * 0.5f) * 14f;
                boolean act = i == focusIdx;
                paint.setColor(withAlpha(act ? APPS[i].accent : 0xFF8CB2CE, (act ? 0.95f : 0.30f) * alpha));
                if (act) {
                    tmpRect.set(dx - 8f, dotY - 2.2f, dx + 8f, dotY + 2.2f);
                    c.drawRoundRect(tmpRect, 2.2f, 2.2f, paint);
                } else {
                    c.drawCircle(dx, dotY, 2.2f, paint);
                }
            }
        }

        private void drawEmergenceTether(Canvas c, float orbCx, float orbCy, float orbR, float ix, float iy) {
            int acc = APPS[lastAppIdx].accent;
            float tp = easeOutCubic(openProgress);
            float topY = lerp(orbCy + orbR + 18f, 294f, tp);

            paint.setXfermode(addMode);
            tmpPath.reset();
            tmpPath.moveTo(orbCx - 26f, orbCy + orbR * 0.65f);
            tmpPath.lineTo(orbCx + 26f, orbCy + orbR * 0.65f);
            tmpPath.lineTo(SW - 32f, topY + 20f);
            tmpPath.lineTo(32f, topY + 20f);
            tmpPath.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, orbCy + orbR * 0.6f, 0, topY + 20f,
                    withAlpha(acc, 0.22f * tp * glowLevel), withAlpha(acc, 0.015f * tp), Shader.TileMode.CLAMP));
            c.drawPath(tmpPath, paint);
            paint.setShader(null);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.95f);
            paint.setColor(withAlpha(acc, 0.42f * tp));
            paint.setPathEffect(new DashPathEffect(new float[]{2f, 4f}, 0));
            c.drawLine(ix, iy + 14f, 44f, topY, paint);
            c.drawLine(ix, iy + 14f, SW - 44f, topY, paint);
            paint.setPathEffect(null);
            paint.setXfermode(null);
        }

        private void drawEmergingWindow(Canvas c, float orbCx, float orbCy, float ix, float iy) {
            AppDef app = APPS[lastAppIdx];
            int acc = app.accent;
            float alpha = easeOutCubic(Math.min(1f, openProgress * 1.25f));
            float scale = lerp(0.28f, 1f, easeOutBack(openProgress, 0.95f));
            RectF tgt = new RectF(20f, 294f, SW - 20f, 770f);
            windowRect.set(tgt);

            float ax = lerp(ix, tgt.centerX(), easeOutCubic(openProgress));
            float ay = lerp(iy + 24f, tgt.centerY(), easeOutCubic(openProgress));

            c.save();
            c.translate(ax, ay);
            c.scale(scale, scale);
            c.translate(-tgt.centerX(), -tgt.centerY());
            c.saveLayerAlpha(tgt.left - 16f, tgt.top - 16f, tgt.right + 16f, tgt.bottom + 16f,
                    Math.round(alpha * 255f));

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(9f);
            paint.setColor(withAlpha(acc, 0.08f * glowLevel));
            c.drawRoundRect(tgt, 26f, 26f, paint);
            paint.setStrokeWidth(4f);
            paint.setColor(withAlpha(acc, 0.16f * glowLevel));
            c.drawRoundRect(tgt, 26f, 26f, paint);

            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(tgt.left, tgt.top, tgt.right, tgt.bottom,
                    new int[]{0xD40B182C, 0xC6060F1E, 0xDA081222}, null, Shader.TileMode.CLAMP));
            c.drawRoundRect(tgt, 26f, 26f, paint);
            paint.setShader(null);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.3f);
            paint.setShader(new LinearGradient(tgt.left, tgt.top, tgt.right, tgt.bottom,
                    new int[]{withAlpha(mixColor(acc, 0xFFFFFFFF, 0.45f), 0.85f),
                            withAlpha(acc, 0.28f), withAlpha(acc, 0.72f)}, null, Shader.TileMode.CLAMP));
            c.drawRoundRect(tgt, 26f, 26f, paint);
            paint.setShader(null);

            // Clipped interior
            c.save();
            tmpPath.reset();
            tmpPath.addRoundRect(tgt, 26f, 26f, Path.Direction.CW);
            c.clipPath(tmpPath);

            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(tgt.left, tgt.top, tgt.centerX(), tgt.top + 140f,
                    0x14FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawRect(tgt.left, tgt.top, tgt.right, tgt.top + 150f, paint);
            paint.setShader(null);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.6f);
            paint.setColor(withAlpha(acc, 0.045f));
            for (float gx = tgt.left + 28f; gx < tgt.right; gx += 28f) {
                c.drawLine(gx, tgt.top + 62f, gx, tgt.bottom, paint);
            }
            for (float gy = tgt.top + 90f; gy < tgt.bottom; gy += 28f) {
                c.drawLine(tgt.left, gy, tgt.right, gy, paint);
            }

            float hdrY = tgt.top + 34f;
            c.save();
            c.translate(tgt.left + 32f, hdrY);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(acc, 0.16f));
            c.drawCircle(0, 0, 15f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1f);
            paint.setColor(withAlpha(acc, 0.68f));
            c.drawCircle(0, 0, 15f, paint);
            drawAppGlyph(c, app.id, 7.6f, mixColor(acc, 0xFFFFFFFF, 0.55f));
            c.restore();

            drawText(c, tgt.left + 58f, hdrY - 1f, app.label, 15.5f, dispFont, 0xFFF0FAFF, Paint.Align.LEFT, 0.14f);
            drawText(c, tgt.left + 58f, hdrY + 13f, app.subtitle.toUpperCase(Locale.ROOT) + " · " + app.orbState,
                    8.4f, monoFont, withAlpha(acc, 0.85f), Paint.Align.LEFT, 0.1f);

            closeHit.set(tgt.right - 46f, hdrY - 15f, tgt.right - 16f, hdrY + 15f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xB8122238);
            c.drawOval(closeHit, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1f);
            paint.setColor(withAlpha(acc, 0.45f));
            c.drawOval(closeHit, paint);
            paint.setStrokeWidth(1.5f);
            paint.setColor(0xE6E6F6FF);
            c.drawLine(closeHit.centerX() - 4.8f, closeHit.centerY() - 4.8f,
                    closeHit.centerX() + 4.8f, closeHit.centerY() + 4.8f, paint);
            c.drawLine(closeHit.centerX() + 4.8f, closeHit.centerY() - 4.8f,
                    closeHit.centerX() - 4.8f, closeHit.centerY() + 4.8f, paint);

            paint.setShader(new LinearGradient(tgt.left + 18f, 0, tgt.right - 18f, 0,
                    new int[]{withAlpha(acc, 0.05f), withAlpha(acc, 0.58f), withAlpha(acc, 0.05f)},
                    null, Shader.TileMode.CLAMP));
            paint.setStrokeWidth(1f);
            c.drawLine(tgt.left + 18f, tgt.top + 62f, tgt.right - 18f, tgt.top + 62f, paint);
            paint.setShader(null);

            RectF body = new RectF(tgt.left + 20f, tgt.top + 74f, tgt.right - 20f, tgt.bottom - 20f);
            c.saveLayerAlpha(body, Math.round(easeOutCubic(switchAnim) * 255f));
            drawAppContent(c, app, body);
            c.restore();
            c.restore();

            // Glowing flush corner arcs
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.9f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(withAlpha(mixColor(acc, 0xFFFFFFFF, 0.42f), 0.94f));
            float d = 52f;
            tmpRect.set(tgt.left, tgt.top, tgt.left + d, tgt.top + d);
            c.drawArc(tmpRect, 180, 90, false, paint);
            tmpRect.set(tgt.right - d, tgt.top, tgt.right, tgt.top + d);
            c.drawArc(tmpRect, 270, 90, false, paint);
            tmpRect.set(tgt.left, tgt.bottom - d, tgt.left + d, tgt.bottom);
            c.drawArc(tmpRect, 90, 90, false, paint);
            tmpRect.set(tgt.right - d, tgt.bottom - d, tgt.right, tgt.bottom);
            c.drawArc(tmpRect, 0, 90, false, paint);

            c.restore();
            c.restore();
        }

        private void drawAppContent(Canvas c, AppDef app, RectF b) {
            if ("pulse".equals(app.id)) viewPulse(c, app.accent, b);
            else if ("optics".equals(app.id)) viewOptics(c, app.accent, b);
            else if ("comms".equals(app.id)) viewComms(c, app.accent, b);
            else if ("radar".equals(app.id)) viewRadar(c, app.accent, b);
            else if ("vault".equals(app.id)) viewVault(c, app.accent, b);
            else if ("voice".equals(app.id)) viewVoice(c, app.accent, b);
            else if ("os".equals(app.id)) viewOs(c, app.accent, b);
        }

        private void miniCard(Canvas c, RectF r, int acc, float fillA) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(0xFF0A182A, fillA));
            c.drawRoundRect(r, 14f, 14f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.9f);
            paint.setColor(withAlpha(acc, 0.26f));
            c.drawRoundRect(r, 14f, 14f, paint);
        }

        private void pillButton(Canvas c, RectF r, String text, int acc, boolean active) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(acc, active ? 0.26f : 0.10f));
            c.drawRoundRect(r, r.height() * 0.5f, r.height() * 0.5f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(active ? 1.2f : 0.9f);
            paint.setColor(withAlpha(acc, active ? 0.88f : 0.44f));
            c.drawRoundRect(r, r.height() * 0.5f, r.height() * 0.5f, paint);
            drawText(c, r.centerX(), r.centerY() + 3.2f, text, 9.2f, monoFont,
                    active ? 0xFFF2FCFF : mixColor(acc, 0xFFE6F8FF, 0.6f), Paint.Align.CENTER, 0.1f);
        }

        private void ringGauge(Canvas c, float cx, float cy, float r, float pct, String lbl, String val, int acc) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(5f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(withAlpha(acc, 0.16f));
            c.drawCircle(cx, cy, r, paint);
            paint.setColor(withAlpha(mixColor(acc, 0xFFFFFFFF, 0.22f), 0.94f));
            tmpRect.set(cx - r, cy - r, cx + r, cy + r);
            c.drawArc(tmpRect, -90f, pct * 360f, false, paint);
            drawText(c, cx, cy + 3f, val, 15f, dispFont, 0xFFF0FBFF, Paint.Align.CENTER, 0f);
            drawText(c, cx, cy + 16f, lbl, 7.8f, monoFont, withAlpha(acc, 0.85f), Paint.Align.CENTER, 0.12f);
        }

        private void viewPulse(Canvas c, int acc, RectF b) {
            float cpu = 0.34f + 0.18f * (float) Math.sin(t * 1.3f) + 0.08f * (float) Math.sin(t * 3.7f);
            float gw = b.width() / 3f, gy = b.top + 50f;
            ringGauge(c, b.left + gw * 0.5f, gy, 36f, cpu, "CPU", Math.round(cpu * 100f) + "%", acc);
            ringGauge(c, b.left + gw * 1.5f, gy, 36f, cachedRam / 100f, "RAM", cachedRam + "%", 0xFF00D4FF);
            ringGauge(c, b.left + gw * 2.5f, gy, 36f, cachedBat / 100f, "CELL", cachedBat + "%", 0xFFFFBD61);

            RectF chart = new RectF(b.left, b.top + 108f, b.right, b.top + 250f);
            miniCard(c, chart, acc, 0.42f);
            drawText(c, chart.left + 14f, chart.top + 20f, "NEURAL LOAD // 60 HZ", 8.6f, monoFont,
                    withAlpha(acc, 0.9f), Paint.Align.LEFT, 0.1f);
            drawText(c, chart.right - 14f, chart.top + 20f, cachedLink, 8.6f, monoFont,
                    0xFFE8F8FF, Paint.Align.RIGHT, 0.1f);

            RectF plot = new RectF(chart.left + 14f, chart.top + 34f, chart.right - 14f, chart.bottom - 16f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.7f);
            paint.setColor(withAlpha(acc, 0.14f));
            for (int k = 0; k < 3; k++) {
                float yy = plot.top + plot.height() * k / 2f;
                c.drawLine(plot.left, yy, plot.right, yy, paint);
            }

            Path line = new Path();
            Path fill = new Path();
            int n = 48;
            float lastX = plot.left, lastY = plot.centerY();
            for (int i = 0; i < n; i++) {
                float u = i / (float) (n - 1);
                float val = clamp(0.50f + 0.22f * (float) Math.sin(u * 8.5f - t * 2.6f)
                        + 0.11f * (float) Math.cos(u * 17f - t * 4.1f), 0.08f, 0.94f);
                float px = plot.left + u * plot.width();
                float py = plot.bottom - val * plot.height();
                if (i == 0) {
                    line.moveTo(px, py);
                    fill.moveTo(px, plot.bottom);
                    fill.lineTo(px, py);
                } else {
                    line.lineTo(px, py);
                    fill.lineTo(px, py);
                }
                lastX = px;
                lastY = py;
            }
            fill.lineTo(lastX, plot.bottom);
            fill.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, plot.top, 0, plot.bottom,
                    withAlpha(acc, 0.34f), withAlpha(acc, 0f), Shader.TileMode.CLAMP));
            c.drawPath(fill, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.8f);
            paint.setColor(mixColor(acc, 0xFFFFFFFF, 0.28f));
            c.drawPath(line, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFF0FFFA);
            c.drawCircle(lastX, lastY, 3.6f, paint);

            String[] ks = {"DEVICE", "CORES", "ANDROID"};
            String[] vs = {Build.MODEL, Runtime.getRuntime().availableProcessors() + " CPU · LIVE", "API " + Build.VERSION.SDK_INT};
            int[] cs = {acc, 0xFF00D4FF, 0xFF9E82FF};
            float y = chart.bottom + 14f;
            for (int i = 0; i < 3; i++) {
                RectF row = new RectF(b.left, y, b.right, y + 34f);
                miniCard(c, row, cs[i], 0.34f);
                drawText(c, row.left + 14f, row.centerY() + 3.2f, ks[i], 8.6f, monoFont,
                        withAlpha(cs[i], 0.92f), Paint.Align.LEFT, 0.1f);
                drawText(c, row.right - 14f, row.centerY() + 3.2f, vs[i], 10.6f, sansFont,
                        0xFFE8F6FF, Paint.Align.RIGHT, 0f);
                y += 42f;
            }
        }

        private void viewOptics(Canvas c, int acc, RectF b) {
            int idx = ((galleryIdx % SLIDE_TITLES.length) + SLIDE_TITLES.length) % SLIDE_TITLES.length;
            int sAcc = SLIDE_ACC[idx];
            RectF frame = new RectF(b.left, b.top + 2f, b.right, b.top + 244f);
            miniCard(c, frame, sAcc, 0.5f);
            RectF inner = new RectF(frame.left + 8f, frame.top + 8f, frame.right - 8f, frame.bottom - 8f);
            c.save();
            tmpPath.reset();
            tmpPath.addRoundRect(inner, 10f, 10f, Path.Direction.CW);
            c.clipPath(tmpPath);
            drawProceduralSlide(c, inner, idx, t, sAcc);
            float scanY = inner.top + ((t * 44f) % inner.height());
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(0, scanY - 16f, 0, scanY + 2f, 0, withAlpha(sAcc, 0.24f), Shader.TileMode.CLAMP));
            c.drawRect(inner.left, scanY - 16f, inner.right, scanY + 2f, paint);
            paint.setShader(null);
            drawText(c, inner.left + 12f, inner.bottom - 24f, SLIDE_TITLES[idx], 12.2f, dispFont,
                    0xFFF2FAFF, Paint.Align.LEFT, 0.1f);
            drawText(c, inner.left + 12f, inner.bottom - 10f, SLIDE_META[idx], 8.2f, monoFont,
                    withAlpha(sAcc, 0.92f), Paint.Align.LEFT, 0.1f);
            c.restore();

            float stripY = frame.bottom + 16f, gap = 8f;
            float tw = (b.width() - gap * (SLIDE_TITLES.length - 1)) / SLIDE_TITLES.length;
            for (int i = 0; i < SLIDE_TITLES.length; i++) {
                RectF tr = new RectF(b.left + i * (tw + gap), stripY, b.left + i * (tw + gap) + tw, stripY + 44f);
                c.save();
                tmpPath.reset();
                tmpPath.addRoundRect(tr, 8f, 8f, Path.Direction.CW);
                c.clipPath(tmpPath);
                drawProceduralSlide(c, tr, i, t * 0.5f, SLIDE_ACC[i]);
                if (i != idx) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(0x84030810);
                    c.drawRect(tr, paint);
                }
                c.restore();
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(i == idx ? 1.5f : 0.8f);
                paint.setColor(withAlpha(i == idx ? SLIDE_ACC[i] : 0xFF8CAFC8, i == idx ? 0.96f : 0.35f));
                c.drawRoundRect(tr, 8f, 8f, paint);
                controlHits.add(new ControlHit("gallery:" + i, tr));
            }

            float ctrlY = stripY + 58f;
            RectF prev = new RectF(b.left, ctrlY, b.left + 88f, ctrlY + 34f);
            RectF next = new RectF(b.right - 88f, ctrlY, b.right, ctrlY + 34f);
            pillButton(c, prev, "◀ PREV", acc, false);
            pillButton(c, next, "NEXT ▶", acc, false);
            controlHits.add(new ControlHit("gallery_prev", prev));
            controlHits.add(new ControlHit("gallery_next", next));
            drawText(c, b.centerX(), ctrlY + 21f, "0" + (idx + 1) + " / 0" + SLIDE_TITLES.length,
                    11f, monoFont, 0xFFE8F6FF, Paint.Align.CENTER, 0.14f);
        }

        private void drawProceduralSlide(Canvas c, RectF r, int kind, float tt, int acc) {
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new LinearGradient(r.left, r.top, r.right, r.bottom,
                    0xFF050C1A, 0xFF0C1226, Shader.TileMode.CLAMP));
            c.drawRect(r, paint);
            paint.setShader(null);
            float cx = r.centerX(), cy = r.centerY();
            paint.setStyle(Paint.Style.STROKE);
            if (kind == 0) {
                float rad = Math.min(r.width(), r.height()) * 0.36f;
                for (int k = 0; k < 3; k++) {
                    c.save();
                    c.translate(cx, cy);
                    c.rotate(k * 58f + tt * (22f + k * 9f));
                    paint.setColor(withAlpha(mixColor(acc, 0xFFFFFFFF, k * 0.15f), 0.78f));
                    paint.setStrokeWidth(1.4f);
                    float ry = rad * (0.36f + 0.18f * (float) Math.sin(tt + k));
                    tmpRect.set(-rad, -ry, rad, ry);
                    c.drawOval(tmpRect, paint);
                    c.restore();
                }
            } else if (kind == 1) {
                int rows = 8, cols = 14;
                for (int rr = 0; rr < rows; rr++) {
                    tmpPath.reset();
                    for (int cc = 0; cc < cols; cc++) {
                        float u = cc / (float) (cols - 1), v = rr / (float) (rows - 1);
                        float elev = (float) (Math.sin(u * 6f + tt * 1.4f) * Math.cos(v * 5f - tt * 0.8f)) * 12f;
                        float px = r.left + 14f + u * (r.width() - 28f);
                        float py = r.top + r.height() * 0.32f + v * r.height() * 0.50f - elev;
                        if (cc == 0) tmpPath.moveTo(px, py);
                        else tmpPath.lineTo(px, py);
                    }
                    paint.setColor(withAlpha(acc, 0.25f + 0.55f * (rr / (float) rows)));
                    paint.setStrokeWidth(1f);
                    c.drawPath(tmpPath, paint);
                }
            } else if (kind == 2) {
                float rad = Math.min(r.width(), r.height()) * 0.32f;
                for (int ring = 1; ring <= 4; ring++) {
                    c.save();
                    c.translate(cx, cy);
                    c.rotate(tt * (ring % 2 == 0 ? 18f : -24f));
                    paint.setColor(withAlpha(acc, 0.25f + 0.18f * ring));
                    paint.setStrokeWidth(1.3f);
                    float rr = rad * ring * 0.28f;
                    tmpRect.set(-rr, -rr, rr, rr);
                    c.drawArc(tmpRect, 0, 230, false, paint);
                    c.restore();
                }
            } else {
                float rad = Math.min(r.width(), r.height()) * 0.34f;
                for (int i = 0; i < 7; i++) {
                    double a = tt * 0.5f + i * Math.PI * 2.0 / 7.0;
                    float px = cx + (float) Math.cos(a) * rad;
                    float py = cy + (float) Math.sin(a) * rad * 0.55f;
                    paint.setColor(withAlpha(acc, 0.3f));
                    paint.setStrokeWidth(0.9f);
                    c.drawLine(cx, cy, px, py, paint);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(withAlpha(mixColor(acc, 0xFFFFFFFF, 0.4f), 0.9f));
                    c.drawCircle(px, py, 3.2f, paint);
                    paint.setStyle(Paint.Style.STROKE);
                }
            }
        }

        private void viewComms(Canvas c, int acc, RectF b) {
            RectF hero = new RectF(b.left, b.top + 2f, b.right, b.top + 128f);
            miniCard(c, hero, acc, 0.42f);
            drawText(c, hero.left + 16f, hero.top + 22f, "AI CALL BRIDGE // VAPI READY",
                    8.6f, monoFont, withAlpha(acc, 0.92f), Paint.Align.LEFT, 0.1f);
            int bars = 26;
            float bw = (hero.width() - 36f) / bars, cy = hero.top + 68f;
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < bars; i++) {
                float env = (float) Math.sin(i / (float) (bars - 1) * Math.PI);
                float amp = (0.35f + 0.65f * Math.abs((float) Math.sin(t * 4.2f + i * 0.52f))) * env;
                if (callArmed) amp = Math.min(1f, amp * 1.35f);
                float h = 6f + amp * 34f;
                float xx = hero.left + 18f + i * bw + bw * 0.25f;
                paint.setColor(withAlpha(mixColor(acc, 0xFFFFF0D2, amp * 0.35f), 0.88f));
                tmpRect.set(xx, cy - h * 0.5f, xx + bw * 0.5f, cy + h * 0.5f);
                c.drawRoundRect(tmpRect, 2f, 2f, paint);
            }
            drawText(c, hero.centerX(), hero.bottom - 12f,
                    callArmed ? "REQUEST SHARED · READY FOR DESKTOP" : "STANDBY · NO ACTIVE CALL",
                    8.2f, monoFont, 0xCCE6F2FF, Paint.Align.CENTER, 0.08f);

            String[] names = {"PAI RELAY", "VOICE BRIDGE", "ANDROID OS"};
            String[] subs = {"Share JSON request · Vapi", "Device STT / TTS linked", "Isolated mobile shell"};
            int[] cols = {0xFFFFA45A, 0xFF3AF5B2, 0xFF00D4FF};
            float y = hero.bottom + 16f;
            for (int i = 0; i < 3; i++) {
                RectF row = new RectF(b.left, y, b.right, y + 52f);
                miniCard(c, row, cols[i], 0.34f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(withAlpha(cols[i], 0.22f));
                c.drawCircle(row.left + 26f, row.centerY(), 13f, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1f);
                paint.setColor(withAlpha(cols[i], 0.72f));
                c.drawCircle(row.left + 26f, row.centerY(), 13f, paint);
                drawText(c, row.left + 26f, row.centerY() + 4f, names[i].substring(0, 1),
                        11f, dispFont, 0xFFF2FAFF, Paint.Align.CENTER, 0f);
                drawText(c, row.left + 48f, row.centerY() - 3f, names[i],
                        11.5f, sansFont, 0xFFEEF8FF, Paint.Align.LEFT, 0f);
                drawText(c, row.left + 48f, row.centerY() + 12f, subs[i],
                        8.2f, monoFont, 0xCCA5C6DE, Paint.Align.LEFT, 0.04f);
                y += 62f;
            }
            RectF btn = new RectF(b.left, b.bottom - 40f, b.right, b.bottom - 4f);
            pillButton(c, btn, "PREPARE AI CALL REQUEST", acc, callArmed);
            controlHits.add(new ControlHit("prepare_call", btn));
        }

        private void viewRadar(Canvas c, int acc, RectF b) {
            float sr = 104f, cx = b.centerX(), cy = b.top + 116f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(0xFF04101E, 0.6f));
            c.drawCircle(cx, cy, sr, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f);
            paint.setColor(withAlpha(acc, 0.50f));
            c.drawCircle(cx, cy, sr, paint);
            paint.setStrokeWidth(0.8f);
            paint.setColor(withAlpha(acc, 0.2f));
            c.drawCircle(cx, cy, sr * 0.33f, paint);
            c.drawCircle(cx, cy, sr * 0.66f, paint);
            c.drawLine(cx - sr, cy, cx + sr, cy, paint);
            c.drawLine(cx, cy - sr, cx, cy + sr, paint);

            float sweep = (t * 1.45f) % (float) (Math.PI * 2.0);
            float sweepDeg = (float) Math.toDegrees(sweep);
            paint.setStyle(Paint.Style.FILL);
            tmpRect.set(cx - sr, cy - sr, cx + sr, cy + sr);
            for (int k = 0; k < 16; k++) {
                paint.setColor(withAlpha(acc, 0.045f * (16 - k) / 16f));
                c.drawArc(tmpRect, sweepDeg - k * 2.6f, 3f, true, paint);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.6f);
            paint.setColor(mixColor(acc, 0xFFFFFFFF, 0.4f));
            c.drawLine(cx, cy, cx + (float) Math.cos(sweep) * sr, cy + (float) Math.sin(sweep) * sr, paint);

            float age = t - radarPingT;
            if (age >= 0f && age < 1.6f) {
                paint.setStrokeWidth(2f);
                paint.setColor(withAlpha(acc, 0.85f * (1f - age / 1.6f)));
                c.drawCircle(cx, cy, sr * (age / 1.6f), paint);
            }

            float[] angs = {0.42f, 1.95f, 3.75f, 5.12f};
            float[] dists = {0.62f, 0.44f, 0.72f, 0.52f};
            String[] lbls = {cachedLink, "BT-AUDIO", "LOCAL", "PC-SYNC"};
            int[] cols = {0xFF00D4FF, 0xFF3AF5B2, 0xFF9E82FF, 0xFFFFBD61};
            for (int i = 0; i < 4; i++) {
                float bx = cx + (float) Math.cos(angs[i]) * sr * dists[i];
                float by = cy + (float) Math.sin(angs[i]) * sr * dists[i];
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(withAlpha(cols[i], 0.9f));
                c.drawCircle(bx, by, 3.8f, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1f);
                paint.setColor(withAlpha(cols[i], 0.55f));
                c.drawCircle(bx, by, 8f, paint);
                drawText(c, i == 1 ? bx : bx + 9f, i == 1 ? by + 16f : by - 6f, lbls[i],
                        7.8f, monoFont, cols[i], i == 1 ? Paint.Align.CENTER : Paint.Align.LEFT, 0.06f);
            }

            float ry = cy + sr + 22f, cw = (b.width() - 10f) * 0.5f;
            RectF r1 = new RectF(b.left, ry, b.left + cw, ry + 58f);
            RectF r2 = new RectF(b.left + cw + 10f, ry, b.right, ry + 58f);
            miniCard(c, r1, acc, 0.36f);
            miniCard(c, r2, 0xFF3AF5B2, 0.36f);
            drawText(c, r1.centerX(), r1.top + 20f, "BATTERY", 8f, monoFont, withAlpha(acc, 0.9f), Paint.Align.CENTER, 0.1f);
            drawText(c, r1.centerX(), r1.top + 43f, cachedBat + "%", 17f, dispFont, 0xFFF0FAFF, Paint.Align.CENTER, 0f);
            drawText(c, r2.centerX(), r2.top + 20f, "LINK", 8f, monoFont, 0xE63AF5B2, Paint.Align.CENTER, 0.1f);
            drawText(c, r2.centerX(), r2.top + 43f, cachedLink, 17f, dispFont, 0xFFF0FAFF, Paint.Align.CENTER, 0f);

            RectF btn = new RectF(b.left, b.bottom - 40f, b.right, b.bottom - 4f);
            pillButton(c, btn, "SEND RADAR PING", acc, age < 0.8f);
            controlHits.add(new ControlHit("radar_ping", btn));
        }

        private void viewVault(Canvas c, int acc, RectF b) {
            int done = 0;
            for (NoteItem n : notes) if (n.done) done++;
            float pct = notes.isEmpty() ? 0f : done / (float) notes.size();

            RectF hdr = new RectF(b.left, b.top + 2f, b.right, b.top + 68f);
            miniCard(c, hdr, acc, 0.42f);
            drawText(c, hdr.left + 16f, hdr.top + 26f, "LOCAL PERSISTENT NOTES", 8.6f, monoFont,
                    withAlpha(acc, 0.92f), Paint.Align.LEFT, 0.1f);
            drawText(c, hdr.left + 16f, hdr.top + 49f, done + " of " + notes.size() + " completed",
                    13f, sansFont, 0xFFF0FAFF, Paint.Align.LEFT, 0f);
            tmpRect.set(hdr.right - 108f, hdr.centerY() - 4f, hdr.right - 16f, hdr.centerY() + 4f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(acc, 0.16f));
            c.drawRoundRect(tmpRect, 4f, 4f, paint);
            paint.setColor(withAlpha(acc, 0.92f));
            tmpRect.right = tmpRect.left + Math.max(6f, tmpRect.width() * pct);
            c.drawRoundRect(tmpRect, 4f, 4f, paint);

            float y = hdr.bottom + 12f;
            int maxShow = Math.min(4, notes.size());
            for (int i = 0; i < maxShow; i++) {
                NoteItem n = notes.get(i);
                RectF row = new RectF(b.left, y, b.right, y + 56f);
                miniCard(c, row, n.done ? 0xFF3AF5B2 : acc, 0.36f);
                tmpRect.set(row.left + 14f, row.centerY() - 11f, row.left + 36f, row.centerY() + 11f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(n.done ? 0x403AF5B2 : 0x00000000);
                c.drawRoundRect(tmpRect, 6f, 6f, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.3f);
                paint.setColor(withAlpha(n.done ? 0xFF3AF5B2 : acc, 0.85f));
                c.drawRoundRect(tmpRect, 6f, 6f, paint);
                if (n.done) {
                    tmpPath.reset();
                    tmpPath.moveTo(tmpRect.left + 5f, tmpRect.centerY() + 1f);
                    tmpPath.lineTo(tmpRect.left + 9f, tmpRect.bottom - 6f);
                    tmpPath.lineTo(tmpRect.right - 5f, tmpRect.top + 6f);
                    paint.setColor(0xFFE8FFF5);
                    paint.setStrokeWidth(1.8f);
                    c.drawPath(tmpPath, paint);
                }
                String title = n.text.length() > 26 ? n.text.substring(0, 25) + "…" : n.text;
                drawText(c, row.left + 48f, row.centerY() - 3f, title, 12f, sansFont,
                        n.done ? 0x90ACC8DC : 0xFFEEF8FF, Paint.Align.LEFT, 0f);
                drawText(c, row.left + 48f, row.centerY() + 13f, n.meta, 8f, monoFont,
                        withAlpha(acc, 0.72f), Paint.Align.LEFT, 0.06f);
                controlHits.add(new ControlHit("note:" + i, row));
                y += 64f;
            }

            RectF btn = new RectF(b.left, b.bottom - 40f, b.right, b.bottom - 4f);
            pillButton(c, btn, "+ ADD LOCAL NOTE", acc, false);
            controlHits.add(new ControlHit("add_note", btn));
        }

        private void viewVoice(Canvas c, int acc, RectF b) {
            float cx = b.centerX(), cy = b.top + 128f, baseR = 64f;
            int bars = 56;
            float boost = voiceBoost ? 1.45f : 1f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1f);
            paint.setColor(withAlpha(acc, 0.25f));
            c.drawCircle(cx, cy, baseR - 8f, paint);

            paint.setXfermode(addMode);
            paint.setStrokeWidth(2.1f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < bars; i++) {
                double ang = i * Math.PI * 2.0 / bars;
                float wave = clamp((float) (0.42 + 0.28 * Math.sin(ang * 5.0 + t * 4.4)
                        + 0.18 * Math.cos(ang * 9.0 - t * 5.8) + 0.12 * Math.sin(ang * 14.0 + t * 3.1)), 0.08f, 1f);
                float ln = (6f + wave * 30f) * boost;
                float ca = (float) Math.cos(ang), sa = (float) Math.sin(ang);
                paint.setColor(withAlpha(mixColor(acc, 0xFFFFFFFF, wave * 0.4f), 0.78f));
                c.drawLine(cx + ca * baseR, cy + sa * baseR, cx + ca * (baseR + ln), cy + sa * (baseR + ln), paint);
            }
            paint.setXfermode(null);
            drawText(c, cx, cy + 4f, voiceBoost ? "BOOST" : "LIVE", 16f, dispFont, 0xFFF0FCFF, Paint.Align.CENTER, 0.18f);
            drawText(c, cx, cy + 20f, "ANDROID STT", 7.8f, monoFont, withAlpha(acc, 0.88f), Paint.Align.CENTER, 0.1f);

            RectF chip = new RectF(b.left, b.bottom - 134f, b.right, b.bottom - 88f);
            miniCard(c, chip, acc, 0.36f);
            String msg = lastHeard.isEmpty() ? lastReply : ("“" + lastHeard + "” → " + lastReply);
            if (msg.length() > 38) msg = msg.substring(0, 37) + "…";
            drawText(c, chip.centerX(), chip.centerY() + 3f, msg, 9.8f, sansFont, 0xFFECF8FF, Paint.Align.CENTER, 0f);

            RectF spk = new RectF(b.left, b.bottom - 80f, b.right, b.bottom - 44f);
            pillButton(c, spk, "TAP TO SPEAK (STT + TTS)", acc, true);
            controlHits.add(new ControlHit("start_stt", spk));

            RectF btn = new RectF(b.left, b.bottom - 38f, b.right, b.bottom - 2f);
            pillButton(c, btn, voiceBoost ? "DISABLE WAVE BOOST" : "AMPLIFY LISTENING RING", acc, voiceBoost);
            controlHits.add(new ControlHit("toggle_voice", btn));
        }

        private void viewOs(Canvas c, int acc, RectF b) {
            RectF info = new RectF(b.left, b.top + 2f, b.right, b.top + 84f);
            miniCard(c, info, acc, 0.42f);
            drawText(c, info.left + 16f, info.top + 26f, "PAI-OS // ANDROID ONLY", 8.8f, monoFont,
                    withAlpha(acc, 0.94f), Paint.Align.LEFT, 0.12f);
            drawText(c, info.left + 16f, info.top + 48f, Build.MANUFACTURER + " " + Build.MODEL,
                    13.5f, sansFont, 0xFFF2FBFF, Paint.Align.LEFT, 0f);
            drawText(c, info.left + 16f, info.top + 66f, "Android " + Build.VERSION.RELEASE + " · API " + Build.VERSION.SDK_INT + " · Native Canvas",
                    8f, monoFont, 0xCCA5C6DE, Paint.Align.LEFT, 0.04f);

            drawText(c, b.left + 2f, info.bottom + 28f, "ORB ACCENT THEME", 8.6f, monoFont,
                    withAlpha(acc, 0.9f), Paint.Align.LEFT, 0.12f);
            float swY = info.bottom + 40f;
            float swW = (b.width() - 24f) / THEME_COLORS.length;
            for (int i = 0; i < THEME_COLORS.length; i++) {
                RectF sr = new RectF(b.left + i * (swW + 8f), swY, b.left + i * (swW + 8f) + swW, swY + 46f);
                boolean act = i == themeIdx;
                miniCard(c, sr, THEME_COLORS[i], act ? 0.55f : 0.28f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(THEME_COLORS[i]);
                c.drawCircle(sr.centerX(), sr.top + 16f, 7.5f, paint);
                drawText(c, sr.centerX(), sr.bottom - 8f, THEME_NAMES[i], 7.6f, monoFont,
                        act ? 0xFFF0FAFF : 0xB3BED4E8, Paint.Align.CENTER, 0.06f);
                controlHits.add(new ControlHit("theme:" + i, sr));
            }

            RectF t1 = new RectF(b.left, swY + 66f, b.right, swY + 106f);
            pillButton(c, t1, "CAROUSEL AUTO-ORBIT: " + (autoOrbit ? "ON" : "OFF"), acc, autoOrbit);
            controlHits.add(new ControlHit("toggle_orbit", t1));

            RectF t2 = new RectF(b.left, t1.bottom + 12f, b.right, t1.bottom + 52f);
            String gLbl = glowLevel > 1.1f ? "MAX" : glowLevel > 0.8f ? "STD" : "LOW";
            pillButton(c, t2, "HOLO GLOW INTENSITY: " + gLbl, acc, glowLevel > 0.9f);
            controlHits.add(new ControlHit("cycle_glow", t2));

            RectF ft = new RectF(b.left, b.bottom - 54f, b.right, b.bottom - 4f);
            miniCard(c, ft, 0xFF00D4FF, 0.28f);
            drawText(c, ft.centerX(), ft.centerY() - 3f, "HOLD & DRAG ORB FOR 4 BUTTONS", 8.4f, monoFont,
                    0xFFE1F5FF, Paint.Align.CENTER, 0.08f);
            drawText(c, ft.centerX(), ft.centerY() + 12f, "Standalone Android app · Desktop not required",
                    9.8f, sansFont, 0xCCA5C6DE, Paint.Align.CENTER, 0f);
        }

        private void drawGestureNav(Canvas c, float openP) {
            if (openP > 0.35f) {
                drawText(c, SW * 0.5f, 800f, "TAP BAR OR BACK TO RETURN HOME", 7.8f, monoFont,
                        withAlpha(0xFFA0C2DC, 0.65f * openP), Paint.Align.CENTER, 0.1f);
            }
            homeBarHit.set(SW * 0.5f - 90f, 796f, SW * 0.5f + 90f, 838f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(mixColor(orbColor, 0xFFEBF8FF, 0.72f), 0.78f));
            tmpRect.set(SW * 0.5f - 64f, 818f, SW * 0.5f + 64f, 822.8f);
            c.drawRoundRect(tmpRect, 2.4f, 2.4f, paint);
        }

        private void drawText(Canvas c, float x, float y, String text, float size, Typeface tf,
                              int color, Paint.Align align, float spacing) {
            textPaint.setTypeface(tf);
            textPaint.setTextSize(size);
            textPaint.setColor(color);
            textPaint.setTextAlign(align);
            if (Build.VERSION.SDK_INT >= 21) {
                textPaint.setLetterSpacing(spacing);
            }
            c.drawText(text, x, y, textPaint);
        }

        // ── Touch input: Hold & Drag Orb + Swipe Carousel + Window Controls ──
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
                draggingCarousel = true;
                carouselTarget = null;
                carouselVel = 0f;
                return true;
            }

            if (action == MotionEvent.ACTION_MOVE) {
                if (orbPressing) {
                    updateOrbDrag(sx, sy);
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
                    if (action == MotionEvent.ACTION_UP && active && dragged && sel >= 0 && sel < ORB_ACTIONS.length) {
                        triggerOrbAction(ORB_ACTIONS[sel].id);
                    } else if (action == MotionEvent.ACTION_UP && !dragged) {
                        orbPulse = 0.42f;
                        orbHintTimer = 2.2f;
                    }
                    return true;
                }

                boolean wasDrag = dragDist > 12f;
                draggingCarousel = false;
                if (wasDrag) {
                    if (Math.abs(carouselVel) < 0.25f) {
                        carouselTarget = snapAngleFor(focusNearest());
                    }
                    return true;
                }
                if (action == MotionEvent.ACTION_UP) {
                    handleTap(sx, sy);
                }
                return true;
            }
            return true;
        }

        private void handleTap(float sx, float sy) {
            if (openProgress > 0.5f) {
                if (closeHit.contains(sx, sy) || homeBarHit.contains(sx, sy)) {
                    closeApp();
                    return;
                }
                for (int i = controlHits.size() - 1; i >= 0; i--) {
                    ControlHit ch = controlHits.get(i);
                    if (ch.rect.contains(sx, sy)) {
                        triggerControl(ch.id);
                        return;
                    }
                }
            }

            for (int i = iconHits.size() - 1; i >= 0; i--) {
                IconHit ih = iconHits.get(i);
                if (Math.hypot(sx - ih.x, sy - ih.y) <= ih.r) {
                    if (openTarget > 0.5f && selectedIdx == ih.idx) closeApp();
                    else openApp(ih.idx);
                    return;
                }
            }

            if (Math.hypot(sx - orbHitX, sy - orbHitY) <= orbHitR) {
                orbHintTimer = 2.2f;
                return;
            }

            if (openProgress > 0.5f && !windowRect.contains(sx, sy)) {
                closeApp();
            }
        }

        private void triggerControl(String cid) {
            if ("gallery_prev".equals(cid)) {
                galleryIdx = (galleryIdx - 1 + SLIDE_TITLES.length) % SLIDE_TITLES.length;
            } else if ("gallery_next".equals(cid)) {
                galleryIdx = (galleryIdx + 1) % SLIDE_TITLES.length;
            } else if (cid.startsWith("gallery:")) {
                galleryIdx = Integer.parseInt(cid.substring(8));
            } else if (cid.startsWith("note:")) {
                int i = Integer.parseInt(cid.substring(5));
                if (i >= 0 && i < notes.size()) {
                    notes.get(i).done = !notes.get(i).done;
                    saveNotes();
                }
            } else if ("add_note".equals(cid)) {
                showAddNoteDialog();
            } else if ("prepare_call".equals(cid)) {
                showPrepareCallDialog();
            } else if ("radar_ping".equals(cid)) {
                radarPingT = t;
                orbPulse = 0.75f;
            } else if ("start_stt".equals(cid)) {
                startVoiceRecognition();
            } else if ("toggle_voice".equals(cid)) {
                voiceBoost = !voiceBoost;
                orbPulse = 0.9f;
            } else if (cid.startsWith("theme:")) {
                themeIdx = Integer.parseInt(cid.substring(6)) % THEME_COLORS.length;
                prefs.edit().putInt("themeIdx", themeIdx).apply();
                orbPulse = 0.8f;
            } else if ("toggle_orbit".equals(cid)) {
                autoOrbit = !autoOrbit;
                prefs.edit().putBoolean("autoOrbit", autoOrbit).apply();
            } else if ("cycle_glow".equals(cid)) {
                glowLevel = glowLevel > 1.1f ? 0.7f : (glowLevel > 0.9f ? 1.25f : 1.0f);
                prefs.edit().putFloat("glowLevel", glowLevel).apply();
            }
        }
    }
}
