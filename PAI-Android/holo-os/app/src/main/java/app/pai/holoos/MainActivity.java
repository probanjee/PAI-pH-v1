package app.pai.holoos;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.URLEncoder;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.pai.holoos.actions.NetServices;
import app.pai.holoos.core.AlertReceiver;
import app.pai.holoos.core.AppUpdater;
import app.pai.holoos.core.DesktopBridge;
import app.pai.holoos.core.LocalStore;
import app.pai.holoos.core.PaiEngine;
import app.pai.holoos.ui.HoloCanvasView;

/**
 * PAI Compact OS (Android) — Real-feature holographic mobile launcher & desktop bridge.
 */
public class MainActivity extends Activity implements HoloCanvasView.Listener {
    private static final int REQ_PICK_IMAGE = 78;
    private static final int REQ_PERM_LOC = 81;
    private static final int REQ_PERM_CALL = 82;
    private static final int REQ_PERM_ANSWER = 83;
    private static final int REQ_PERM_NOTIF = 84;
    private static final int REQ_PERM_AUDIO = 85;
    private static final long AWAKE_IDLE_MS = 15_000L;
    private static final long HOLD_THRESHOLD_MS = 350L;
    private static final String[] WAKE_PHRASES = {
            "hey pai", "hey pi", "hey pie", "hey pay", "hey p a i", "hi pai", "ok pai", "pai wake up",
            "hey prosenjit", "hey prosonjit", "hey prasenjit", "hey prosanjit", "hi prosenjit"
    };

    private LocalStore store;
    private DesktopBridge bridge;
    private HoloCanvasView canvasView;
    private FrameLayout panelHost;
    private ScrollView panelScroll;
    private LinearLayout panelBody;

    private TextToSpeech tts;
    private boolean ttsReady = false;
    private final ExecutorService bg = Executors.newCachedThreadPool();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private String currentApp = "";
    private int currentAccent = 0xFF00D4FF;
    private String searchMode = "general";
    private String msgPlatform = "whatsapp";
    private String toolsTab = "flights";
    private int reminderDelayMin = 15;

    // Live cached UI state
    private JSONObject lastBrief = null;
    private JSONObject lastWeather = null;
    private JSONObject lastSearch = null;
    private JSONObject lastFlights = null;
    private JSONObject lastLeet = null;
    private JSONArray desktopImages = new JSONArray();
    private int activeImageIdx = 0;
    private Bitmap activeBitmap = null;
    private String activeImageCaption = "Select PAI image or phone photo";
    private List<AppEntry> installedApps = new ArrayList<>();
    private String appFilter = "";
    private String lastDesktopInfo = "";
    private AppUpdater.UpdateInfo pendingUpdate = null;
    private String updateStatus = "Check PC (Wi-Fi) or GitHub for latest APK";
    private boolean updateBusy = false;
    private boolean paiThinking = false;
    private boolean speakReplies = true;
    private SpeechRecognizer recognizer;
    private Intent recIntent;
    private boolean inForeground = false;
    private boolean micListening = false;
    private String voiceState = "SLEEPING";
    private long awakeUntilMs = 0L;
    private Button talkBtn;
    private boolean talkHolding = false;
    private boolean talkWasListening = false;
    private boolean sleepAfterPtt = false;
    private final Runnable talkHoldCheck = new Runnable() {
        @Override
        public void run() {
            talkHolding = true;
            ui.removeCallbacks(sleepTimeout);
            updateTalkBtn();
        }
    };
    private final Runnable restartListen = new Runnable() {
        @Override
        public void run() {
            ensureListening();
        }
    };
    private final Runnable sleepTimeout = new Runnable() {
        @Override
        public void run() {
            if ("LISTENING".equals(voiceState) && System.currentTimeMillis() >= awakeUntilMs) {
                setVoiceState("SLEEPING");
            }
        }
    };

    private static final class AppEntry {
        final String label;
        final String pkg;
        AppEntry(String label, String pkg) {
            this.label = label;
            this.pkg = pkg;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window w = getWindow();
        w.setStatusBarColor(0xFF02060E);
        w.setNavigationBarColor(0xFF02040A);
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        store = new LocalStore(this);
        bridge = new DesktopBridge(store);
        AlertReceiver.ensureChannel(this);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF02060E);

        canvasView = new HoloCanvasView(this, this);
        canvasView.setVisualPrefs(store.getThemeIdx(), store.getAutoOrbit(), store.getGlowLevel());
        updateDesktopPill();
        root.addView(canvasView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        panelHost = new FrameLayout(this);
        panelHost.setVisibility(View.GONE);
        panelScroll = new ScrollView(this);
        panelScroll.setVerticalScrollBarEnabled(false);
        panelBody = col();
        panelBody.setPadding(dp(4), dp(2), dp(4), dp(12));
        panelScroll.addView(panelBody, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        panelHost.addView(panelScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(panelHost, new FrameLayout.LayoutParams(0, 0));

        talkBtn = createTalkButton();
        root.addView(talkBtn);
        positionTalkBtn(getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE);
        updateTalkBtn();

        setContentView(root);

        tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
            @Override
            public void onInit(int status) {
                ttsReady = (status == TextToSpeech.SUCCESS);
                if (ttsReady) {
                    pickMaleVoice(tts);
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override public void onStart(String id) {
                            ui.post(() -> {
                                stopListening();
                                setVoiceState("SPEAKING");
                            });
                        }
                        @Override public void onDone(String id) {
                            ui.post(() -> onSpeechFinished());
                        }
                        @Override public void onError(String id) {
                            ui.post(() -> onSpeechFinished());
                        }
                    });
                }
            }
        });

        initHandsFreeVoice();
        requestNotifPermIfNeeded();
        loadInstalledAppsAsync();
        if (!handlePairingIntent(getIntent()) && store.isDesktopLinked()) {
            pingSavedDesktop();
            checkForUpdatesAsync(true);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handlePairingIntent(intent);
    }

    private boolean handlePairingIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return false;
        Uri data = intent.getData();
        if (!"pai".equalsIgnoreCase(data.getScheme()) || !"connect".equalsIgnoreCase(data.getHost())) {
            return false;
        }
        final String u = data.getQueryParameter("url");
        final String k = data.getQueryParameter("key");
        if (u == null || u.trim().isEmpty() || k == null || k.trim().isEmpty()) {
            toast("Pairing link missing url or key.");
            return false;
        }
        toast("Pairing with Desktop PAI…");
        bg.execute(() -> {
            try {
                JSONObject res = bridge.login(u.trim(), k.trim());
                if (res.optBoolean("ok", false)) {
                    ui.post(() -> {
                        updateDesktopPill();
                        toast("Connected directly to Desktop PAI!");
                        pingSavedDesktop();
                        checkForUpdatesAsync(true);
                        canvasView.openAppById("pc");
                    });
                } else {
                    toast(res.optString("error", "Invalid or expired pairing key."));
                }
            } catch (Exception e) {
                toast("Connect failed: " + e.getMessage());
            }
        });
        return true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        inForeground = true;
        if (canvasView != null) canvasView.resumeLoop();
        scheduleListen(400L);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        positionTalkBtn(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE);
    }

    @Override
    protected void onPause() {
        inForeground = false;
        ui.removeCallbacks(restartListen);
        ui.removeCallbacks(sleepTimeout);
        ui.removeCallbacks(talkHoldCheck);
        talkHolding = false;
        sleepAfterPtt = false;
        stopListening();
        if (canvasView != null) canvasView.pauseLoop();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacks(restartListen);
        ui.removeCallbacks(sleepTimeout);
        if (recognizer != null) {
            recognizer.destroy();
            recognizer = null;
        }
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        bg.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (canvasView != null && canvasView.handleBack()) return;
        super.onBackPressed();
    }

    // ── HoloCanvasView callbacks ─────────────────────────────────────────────
    @Override
    public void onAppOpened(String appId) {
        currentApp = appId;
        currentAccent = canvasView.getActiveAccent();
        rebuildPanel();
        if ("brief".equals(appId) && lastBrief == null) fetchBriefAsync();
        if ("weather".equals(appId) && lastWeather == null) fetchWeatherWithGps();
        if ("images".equals(appId) && desktopImages.length() == 0 && store.isDesktopLinked()) fetchDesktopImagesAsync();
        if ("apps".equals(appId) && installedApps.isEmpty()) loadInstalledAppsAsync();
        if ("tools".equals(appId) && "leetcode".equals(toolsTab) && lastLeet == null) fetchLeetCodeAsync("daily");
    }

    @Override
    public void onAppClosed() {
        currentApp = "";
        panelHost.setVisibility(View.GONE);
    }

    @Override
    public void onOrbAction(String actionId) {
        if ("brief".equals(actionId)) {
            canvasView.openAppById("brief");
        } else if ("pc".equals(actionId)) {
            showConnectDesktopDialog();
        } else if ("images".equals(actionId)) {
            canvasView.openAppById("images");
        } else if ("home".equals(actionId)) {
            if (canvasView.isAppOpen()) canvasView.closeApp();
            else canvasView.openAppById("apps");
        }
    }

    @Override
    public void onConnectDesktopClicked() {
        showConnectDesktopDialog();
    }

    @Override
    public void onWindowFrameChanged(final int left, final int top, final int right, final int bottom,
                                     final float alpha, final boolean orbMenuActive, final int accent) {
        ui.post(new Runnable() {
            @Override
            public void run() {
                if (alpha <= 0.02f || right <= left || bottom <= top || currentApp.isEmpty()) {
                    panelHost.setVisibility(View.GONE);
                    return;
                }
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) panelHost.getLayoutParams();
                lp.leftMargin = left;
                lp.topMargin = top;
                lp.width = right - left;
                lp.height = bottom - top;
                panelHost.setLayoutParams(lp);
                panelHost.setAlpha(orbMenuActive ? alpha * 0.25f : alpha);
                panelHost.setVisibility(View.VISIBLE);
                if (accent != currentAccent) {
                    currentAccent = accent;
                }
            }
        });
    }

    // ── Small UI helpers ─────────────────────────────────────────────────────
    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private GradientDrawable box(int fill, int stroke, float radDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radDp));
        if (stroke != 0) g.setStroke(Math.max(1, dp(1)), stroke);
        return g;
    }

    private int alphaCol(int rgb, int a) {
        return Color.argb(a, Color.red(rgb), Color.green(rgb), Color.blue(rgb));
    }

    private LinearLayout col() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private LinearLayout card(int accent) {
        LinearLayout c = col();
        c.setBackground(box(0x880B182C, alphaCol(accent, 90), 12));
        c.setPadding(dp(11), dp(9), dp(11), dp(9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        c.setLayoutParams(lp);
        return c;
    }

    private TextView txt(String s, float sp, int color, boolean bold, boolean mono) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(mono ? Typeface.MONOSPACE : (bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT));
        return t;
    }

    private EditText input(String hint, int accent) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(0xFF7CA0BE);
        e.setTextColor(0xFFEAF7FF);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        e.setBackground(box(0x99061224, alphaCol(accent, 110), 10));
        e.setPadding(dp(10), dp(7), dp(10), dp(7));
        e.setSingleLine(true);
        return e;
    }

    private Button btn(String label, int accent, boolean active) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        b.setTypeface(Typeface.MONOSPACE, active ? Typeface.BOLD : Typeface.NORMAL);
        b.setTextColor(active ? 0xFFF2FCFF : 0xFFD0ECFF);
        b.setBackground(box(alphaCol(accent, active ? 95 : 36), alphaCol(accent, active ? 225 : 130), 10));
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        b.setMinHeight(dp(34));
        b.setMinimumHeight(dp(34));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private LinearLayout.LayoutParams lpWeight(float w, int marginEndDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
        lp.setMarginEnd(dp(marginEndDp));
        return lp;
    }

    private void toast(final String msg) {
        ui.post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private void pickMaleVoice(TextToSpeech engine) {
        engine.setPitch(0.82f);
        engine.setSpeechRate(0.98f);
        if (Build.VERSION.SDK_INT < 21 || engine.getVoices() == null) return;
        String[] hints = {"male", "rjd", "rjs", "fis", "tpd", "iom", "iol", "iob", "gba", "ene", "end", "aub", "aud"};
        Voice best = null;
        int bestScore = -1;
        for (Voice v : engine.getVoices()) {
            if (v.getLocale() == null || !"en".equalsIgnoreCase(v.getLocale().getLanguage())) continue;
            String n = v.getName().toLowerCase(Locale.ROOT);
            String feats = v.getFeatures() == null ? "" : v.getFeatures().toString().toLowerCase(Locale.ROOT);
            if (n.contains("female") || feats.contains("gender=female")) continue;
            int score = feats.contains("gender=male") ? 5 : 0;
            for (String h : hints) {
                if (n.contains(h)) {
                    score += 3;
                    break;
                }
            }
            if ("IN".equalsIgnoreCase(v.getLocale().getCountry()) || "GB".equalsIgnoreCase(v.getLocale().getCountry())) score += 1;
            if (!v.isNetworkConnectionRequired()) score += 1;
            if (score > bestScore) {
                bestScore = score;
                best = v;
            }
        }
        if (best != null) engine.setVoice(best);
    }

    private Button createTalkButton() {
        Button b = btn("TALK · TAP / HOLD", 0xFF00D4FF, false);
        b.setContentDescription("Talk to PAI. Tap to toggle listening or hold to talk.");
        b.setPadding(dp(18), dp(4), dp(18), dp(4));
        b.setOnTouchListener((v, ev) -> {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                talkHolding = false;
                talkWasListening = "LISTENING".equals(voiceState);
                sleepAfterPtt = false;
                if ("SPEAKING".equals(voiceState) && tts != null) tts.stop();
                if (!talkWasListening) {
                    setVoiceState("LISTENING");
                    ensureListening();
                }
                ui.removeCallbacks(talkHoldCheck);
                ui.postDelayed(talkHoldCheck, HOLD_THRESHOLD_MS);
                return true;
            }
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                ui.removeCallbacks(talkHoldCheck);
                boolean held = talkHolding;
                talkHolding = false;
                if (held) {
                    if (act == MotionEvent.ACTION_UP && recognizer != null && micListening) {
                        sleepAfterPtt = true;
                        try {
                            recognizer.stopListening();
                        } catch (Exception e) {
                            sleepAfterPtt = false;
                            setVoiceState("SLEEPING");
                            scheduleListen(450L);
                        }
                    } else {
                        stopListening();
                        setVoiceState("SLEEPING");
                        scheduleListen(450L);
                    }
                    updateTalkBtn();
                } else if (act == MotionEvent.ACTION_UP && talkWasListening) {
                    stopListening();
                    setVoiceState("SLEEPING");
                    scheduleListen(500L);
                } else {
                    updateTalkBtn();
                }
                return true;
            }
            return false;
        });
        return b;
    }

    private void positionTalkBtn(boolean land) {
        if (talkBtn == null) return;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(land ? 30 : 36));
        if (land) {
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.topMargin = dp(6);
        } else {
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.bottomMargin = dp(24);
        }
        talkBtn.setLayoutParams(lp);
    }

    private void updateTalkBtn() {
        if (talkBtn == null) return;
        int col = 0xFF00D4FF;
        String lbl = "TALK · TAP / HOLD";
        boolean active = false;
        if (talkHolding) {
            col = 0xFF3AF5B2;
            lbl = "RELEASE TO SEND";
            active = true;
        } else if ("LISTENING".equals(voiceState)) {
            col = 0xFF3AF5B2;
            lbl = "LISTENING · TAP STOP";
            active = true;
        } else if ("THINKING".equals(voiceState)) {
            col = 0xFFFFBD61;
            lbl = "THINKING…";
            active = true;
        } else if ("SPEAKING".equals(voiceState)) {
            col = 0xFFFFA45A;
            lbl = "SPEAKING · TAP STOP";
            active = true;
        }
        talkBtn.setText(lbl);
        talkBtn.setTextColor(active ? 0xFFF2FCFF : 0xFFD0ECFF);
        talkBtn.setBackground(box(alphaCol(col, active ? 110 : 48), alphaCol(col, active ? 235 : 165), 18));
    }

    private void setVoiceState(String state) {
        voiceState = state;
        if (canvasView != null) canvasView.setOrbState(state);
        if ("LISTENING".equals(state)) {
            awakeUntilMs = System.currentTimeMillis() + AWAKE_IDLE_MS;
            ui.removeCallbacks(sleepTimeout);
            ui.postDelayed(sleepTimeout, AWAKE_IDLE_MS + 200L);
        } else {
            ui.removeCallbacks(sleepTimeout);
        }
        updateTalkBtn();
        if ("pai".equals(currentApp)) rebuildPanel();
    }

    private void onSpeechFinished() {
        if ("SPEAKING".equals(voiceState)) {
            setVoiceState("LISTENING");
        }
        scheduleListen(350L);
    }

    private void initHandsFreeVoice() {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM_AUDIO);
            return;
        }
        if (recognizer != null || !SpeechRecognizer.isRecognitionAvailable(this)) return;
        // ponytail: stock SpeechRecognizer may beep on restart on some OEMs; swap in Vosk/Porcupine if silent always-on is required.
        recognizer = SpeechRecognizer.createSpeechRecognizer(this);
        recIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        recIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        recIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
        recIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault());
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) {}
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}
            @Override public void onEndOfSpeech() {}
            @Override public void onPartialResults(Bundle partialResults) {}
            @Override public void onEvent(int eventType, Bundle params) {}
            @Override public void onError(int error) {
                micListening = false;
                if (sleepAfterPtt) {
                    sleepAfterPtt = false;
                    setVoiceState("SLEEPING");
                }
                long delay = (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) ? 2200L : 700L;
                scheduleListen(delay);
            }
            @Override public void onResults(Bundle results) {
                micListening = false;
                boolean ptt = sleepAfterPtt;
                sleepAfterPtt = false;
                ArrayList<String> list = results == null ? null : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (list != null && !list.isEmpty()) handleHeardSpeech(list.get(0));
                else if (ptt) setVoiceState("SLEEPING");
                scheduleListen(450L);
            }
        });
        setVoiceState("SLEEPING");
    }

    private void scheduleListen(long delayMs) {
        ui.removeCallbacks(restartListen);
        if (!inForeground || "SPEAKING".equals(voiceState) || "THINKING".equals(voiceState)) return;
        ui.postDelayed(restartListen, delayMs);
    }

    private void ensureListening() {
        if (!inForeground || micListening || "SPEAKING".equals(voiceState) || "THINKING".equals(voiceState)) return;
        if (recognizer == null) {
            if (Build.VERSION.SDK_INT < 23 || checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                initHandsFreeVoice();
            }
            return;
        }
        try {
            micListening = true;
            recognizer.startListening(recIntent);
        } catch (Exception e) {
            micListening = false;
            scheduleListen(1500L);
        }
    }

    private void stopListening() {
        if (recognizer != null && micListening) {
            try {
                recognizer.cancel();
            } catch (Exception ignored) {
            }
        }
        micListening = false;
    }

    private void handleHeardSpeech(String raw) {
        if (raw == null || raw.trim().isEmpty()) return;
        String clean = raw.trim();
        String low = clean.toLowerCase(Locale.ROOT);
        if ("SLEEPING".equals(voiceState)) {
            for (String w : WAKE_PHRASES) {
                if (low.contains(w)) {
                    int idx = low.indexOf(w) + w.length();
                    String tail = clean.substring(idx).replaceAll("^[,\\.\\s]+", "").trim();
                    setVoiceState("LISTENING");
                    if (!tail.isEmpty()) askPaiEngine(tail);
                    else speak("Yes, sir.");
                    return;
                }
            }
            return;
        }
        if (low.equals("sleep") || low.contains("go to sleep") || low.contains("stop listening") || low.contains("goodnight")) {
            setVoiceState("SLEEPING");
            return;
        }
        askPaiEngine(clean);
    }

    private void speak(String text) {
        if (ttsReady && tts != null && text != null && !text.isEmpty()) {
            stopListening();
            setVoiceState("SPEAKING");
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "pai_compact");
        }
    }

    private void openUrl(String url) {
        if (url == null || url.isEmpty()) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            toast("No browser available for link.");
        }
    }

    private void updateDesktopPill() {
        boolean linked = store.isDesktopLinked();
        String host = store.getDesktopHost();
        if (linked && !host.isEmpty()) {
            canvasView.setDesktopStatus(true, "PC: " + (host.length() > 9 ? host.substring(0, 9) : host));
        } else {
            canvasView.setDesktopStatus(false, "CONNECT PC");
        }
    }

    // ── Rebuild active glass window content ──────────────────────────────────
    private void rebuildPanel() {
        panelBody.removeAllViews();
        int acc = currentAccent;
        if ("pai".equals(currentApp)) buildPaiView(acc);
        else if ("brief".equals(currentApp)) buildBriefView(acc);
        else if ("weather".equals(currentApp)) buildWeatherView(acc);
        else if ("search".equals(currentApp)) buildSearchView(acc);
        else if ("msg".equals(currentApp)) buildMsgView(acc);
        else if ("images".equals(currentApp)) buildImagesView(acc);
        else if ("apps".equals(currentApp)) buildAppsView(acc);
        else if ("calls".equals(currentApp)) buildCallsView(acc);
        else if ("tasks".equals(currentApp)) buildTasksView(acc);
        else if ("pc".equals(currentApp)) buildPcView(acc);
        else if ("tools".equals(currentApp)) buildToolsView(acc);
        panelScroll.scrollTo(0, 0);
    }

    // ── 0. PAI (Main AI Engine: Desktop Gemini / On-Device Gemini / Local) ───
    private void buildPaiView(final int acc) {
        String engineLabel = store.isDesktopLinked() ? "DESKTOP PAI"
                : (!store.getString("gemini_api_key", "").isEmpty() ? "GEMINI ON-DEVICE" : "LOCAL TOOLS");
        int badgeCol = store.isDesktopLinked() ? 0xFF3AF5B2
                : (!store.getString("gemini_api_key", "").isEmpty() ? acc : 0xFFFFBD61);

        LinearLayout hdr = card(badgeCol);
        hdr.addView(txt("ENGINE: " + engineLabel + "  ·  " + voiceState,
                9.2f, badgeCol, true, true));
        LinearLayout topBtns = row();
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(5);
        Button keyBtn = btn("API KEY", acc, !store.getString("gemini_api_key", "").isEmpty());
        keyBtn.setOnClickListener(v -> showGeminiKeyDialog());
        Button spkBtn = btn(speakReplies ? "SPEAK: ON" : "SPEAK: OFF", 0xFF3AF5B2, speakReplies);
        spkBtn.setOnClickListener(v -> {
            speakReplies = !speakReplies;
            if (!speakReplies && tts != null) tts.stop();
            rebuildPanel();
        });
        Button clrBtn = btn("CLEAR", 0xFFFF6E9C, false);
        clrBtn.setOnClickListener(v -> {
            store.putArray("pai_chat", new JSONArray());
            rebuildPanel();
        });
        topBtns.addView(keyBtn, lpWeight(1f, 4));
        topBtns.addView(spkBtn, lpWeight(1.1f, 4));
        topBtns.addView(clrBtn, lpWeight(0.8f, 0));
        hdr.addView(topBtns, tlp);
        panelBody.addView(hdr);

        // Text input (voice works via wake word or the pinned TALK tap/hold pill)
        LinearLayout comp = card(acc);
        final EditText askIn = input("Type or say 'Hey PAI'…", acc);
        comp.addView(askIn);
        Button sendBtn = btn(paiThinking ? "THINKING…" : "SEND", acc, true);
        sendBtn.setEnabled(!paiThinking);
        sendBtn.setOnClickListener(v -> {
            String q = askIn.getText().toString().trim();
            if (!q.isEmpty()) {
                askIn.setText("");
                askPaiEngine(q);
            }
        });
        comp.addView(sendBtn, tlp);
        panelBody.addView(comp);

        JSONArray chat = store.getArray("pai_chat");
        if (chat.length() == 0) {
            LinearLayout welcome = card(acc);
            welcome.addView(txt("PAI Compact Engine Online", 12.5f, 0xFFF2FBFF, true, false));
            welcome.addView(txt("Connect Desktop PAI (zero key needed) or tap API KEY to run Gemini directly on this phone with 12 live tools:\n"
                    + "• Open any Android app  • Live GPS weather\n"
                    + "• Web search & news     • Timed reminders\n"
                    + "• Flights & LeetCode    • WhatsApp / Telegram drafts\n"
                    + "• Media & PC HoloImages • Persistent memory",
                    10.2f, 0xFFB0CBE3, false, false));
            panelBody.addView(welcome);
        } else {
            // Show newest turns first below input bar for instant mobile reading
            for (int i = chat.length() - 1; i >= Math.max(0, chat.length() - 20); i--) {
                JSONObject m = chat.optJSONObject(i);
                if (m == null) continue;
                boolean isUser = "user".equalsIgnoreCase(m.optString("role"));
                LinearLayout b = card(isUser ? 0xFF5AE8FF : badgeCol);
                String meta = isUser ? "YOU" : ("PAI · " + m.optString("engine", "ENGINE"));
                b.addView(txt(meta, 8.2f, isUser ? 0xFF5AE8FF : badgeCol, true, true));
                b.addView(txt(m.optString("text", ""), 11.4f, 0xFFEEF8FF, false, false));
                String tools = m.optString("tools", "");
                if (!tools.isEmpty()) {
                    b.addView(txt("TOOLS: " + tools, 8.2f, 0xFFFFBD61, false, true));
                }
                panelBody.addView(b);
            }
        }
    }

    private void showGeminiKeyDialog() {
        LinearLayout box = col();
        box.setPadding(dp(20), dp(10), dp(20), dp(4));
        final EditText keyIn = new EditText(this);
        keyIn.setHint("Paste Gemini API key (stored only on this phone)");
        keyIn.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        keyIn.setText(store.getString("gemini_api_key", ""));
        box.addView(keyIn);
        new AlertDialog.Builder(this)
                .setTitle("On-Device Gemini API Key")
                .setMessage("Optional when connected to Desktop PAI (Desktop uses its own key). When standalone, this enables PAI's full Gemini tool-calling engine directly on Android.")
                .setView(box)
                .setNeutralButton("Clear Key", (d, w) -> {
                    store.putString("gemini_api_key", "");
                    toast("API key cleared.");
                    if ("pai".equals(currentApp)) rebuildPanel();
                })
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    store.putString("gemini_api_key", keyIn.getText().toString().trim());
                    toast("Gemini key saved privately on device.");
                    if ("pai".equals(currentApp)) rebuildPanel();
                }).show();
    }

    private void appendChat(String role, String text, String engine, String tools) {
        JSONArray chat = store.getArray("pai_chat");
        try {
            JSONObject o = new JSONObject();
            o.put("role", role);
            o.put("text", text);
            o.put("engine", engine == null ? "" : engine);
            o.put("tools", tools == null ? "" : tools);
            chat.put(o);
            while (chat.length() > 40) {
                JSONArray trimmed = new JSONArray();
                for (int i = 1; i < chat.length(); i++) trimmed.put(chat.opt(i));
                chat = trimmed;
            }
            store.putArray("pai_chat", chat);
        } catch (Exception ignored) {
        }
    }

    private String buildDeviceContext() {
        return "Battery=" + readBatteryPct() + "%, RAM_used=" + readRamPct()
                + "%, Device=" + Build.MANUFACTURER + " " + Build.MODEL
                + ", Android=" + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"
                + ", CallState=" + readCallState()
                + ", AppsLinked=" + installedApps.size()
                + ", DesktopLinked=" + store.isDesktopLinked();
    }

    private void askPaiEngine(final String raw) {
        if (raw == null || raw.trim().isEmpty()) return;
        appendChat("user", raw, "", "");
        paiThinking = true;
        stopListening();
        setVoiceState("THINKING");
        if (!"pai".equals(currentApp)) canvasView.openAppById("pai");
        else rebuildPanel();

        final JSONArray histSnapshot = store.getArray("pai_chat");
        final String ctx = buildDeviceContext();
        bg.execute(() -> {
            try {
                final PaiEngine.EngineReply rep = PaiEngine.ask(
                        store, bridge, raw, histSnapshot, ctx, new PaiEngine.ToolExecutor() {
                            @Override
                            public String execute(String toolName, JSONObject args) {
                                return executeEngineTool(toolName, args);
                            }
                        });
                ui.post(() -> {
                    paiThinking = false;
                    appendChat("pai", rep.text, rep.engineTag, rep.toolsUsed);
                    if (speakReplies) speak(rep.text);
                    else {
                        setVoiceState("LISTENING");
                        scheduleListen(400L);
                    }
                    if ("pai".equals(currentApp)) rebuildPanel();
                });
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? "" : e.getMessage();
                ui.post(() -> {
                    paiThinking = false;
                    if ("NO_KEY".equals(msg)) {
                        String fallback = runLocalFallbackTool(raw);
                        appendChat("pai", fallback, "LOCAL", "");
                        if (speakReplies) speak(fallback);
                        else {
                            setVoiceState("LISTENING");
                            scheduleListen(400L);
                        }
                    } else {
                        appendChat("pai", "Engine error: " + msg, "ERROR", "");
                        setVoiceState("LISTENING");
                        scheduleListen(600L);
                    }
                    if ("pai".equals(currentApp)) rebuildPanel();
                });
            }
        });
    }

    private String executeEngineTool(String toolName, JSONObject args) {
        try {
            if ("open_android_app".equals(toolName)) {
                final String target = args.optString("app_name", "").toLowerCase(Locale.ROOT).trim();
                for (final AppEntry ae : installedApps) {
                    if (ae.label.toLowerCase(Locale.ROOT).contains(target)) {
                        ui.post(() -> launchPackage(ae.pkg, ae.label));
                        return "Opened " + ae.label;
                    }
                }
                return "App not found: " + target;
            }
            if ("get_weather".equals(toolName)) {
                String city = args.optString("city", "").trim();
                JSONObject w = city.isEmpty()
                        ? NetServices.fetchWeather(null, null, "New Delhi")
                        : NetServices.fetchWeather(null, null, city);
                lastWeather = w;
                JSONObject cur = w.optJSONObject("current");
                JSONArray al = w.optJSONArray("alerts");
                String aTxt = (al != null && al.length() > 0) ? (" | Alerts: " + al.optString(0)) : "";
                return w.optString("place") + ": " + (cur == null ? "" :
                        (cur.optDouble("temperature_2m") + "°C, " + NetServices.describeWmo(cur.optInt("weather_code"))
                                + ", wind " + cur.optDouble("wind_speed_10m") + " km/h")) + aTxt;
            }
            if ("web_search".equals(toolName)) {
                String q = args.optString("query", "");
                String mode = args.optString("mode", "general");
                JSONObject res = store.isDesktopLinked()
                        ? bridge.post("/api/mobile/search", new JSONObject().put("query", q).put("mode", mode))
                        : NetServices.searchWebStandalone(q, mode);
                lastSearch = res;
                JSONArray arr = res.optJSONArray("results");
                StringBuilder sb = new StringBuilder(res.optString("summary", ""));
                if (arr != null) {
                    for (int i = 0; i < Math.min(3, arr.length()); i++) {
                        JSONObject it = arr.optJSONObject(i);
                        if (it != null) sb.append("\n- ").append(it.optString("title"));
                    }
                }
                return sb.toString().trim();
            }
            if ("set_reminder".equals(toolName)) {
                final String t = args.optString("text", "Reminder");
                final int m = Math.max(1, args.optInt("minutes", 15));
                ui.post(() -> addReminder(t, m));
                return "Scheduled reminder '" + t + "' in " + m + " min.";
            }
            if ("draft_message".equals(toolName)) {
                final String plat = args.optString("platform", "whatsapp");
                final String rec = args.optString("receiver", "");
                final String msg = args.optString("message", "");
                ui.post(() -> openMessagingApp(plat, rec, msg));
                return "Opened " + plat + " draft for review.";
            }
            if ("search_flights".equals(toolName)) {
                JSONObject res = NetServices.buildFlightSearch(
                        args.optString("origin", "DEL"), args.optString("destination", "BOM"),
                        args.optString("date", ""), "");
                lastFlights = res;
                return "Google Flights ready: " + res.optString("google_flights_url");
            }
            if ("fetch_leetcode".equals(toolName)) {
                JSONObject res = NetServices.fetchLeetCode(args.optString("query", "daily"));
                lastLeet = res;
                JSONArray ps = res.optJSONArray("problems");
                if (ps != null && ps.length() > 0) {
                    JSONObject p = ps.getJSONObject(0);
                    return p.optString("id") + ". " + p.optString("title") + " (" + p.optString("difficulty")
                            + ", AC " + p.optDouble("ac_rate") + "%) Tags: " + p.optString("tags");
                }
                return "No LeetCode problem found.";
            }
            if ("save_memory".equals(toolName)) {
                JSONObject mem = store.getObject("pai_memory");
                mem.put(args.optString("key", "note"), args.optString("value", ""));
                store.putObject("pai_memory", mem);
                return "Saved to memory.";
            }
            if ("get_device_status".equals(toolName)) {
                return buildDeviceContext();
            }
            if ("media_control".equals(toolName)) {
                final String act = args.optString("action", "play_pause");
                ui.post(() -> sendMediaCommand(act));
                return "Sent media command: " + act;
            }
            if ("generate_image".equals(toolName)) {
                final String pr = args.optString("prompt", "");
                ui.post(() -> generatePaiImageAsync(pr));
                return "Triggered Desktop HoloStudio generation for: " + pr;
            }
            if ("check_monitors".equals(toolName)) {
                checkMonitorsNowAsync();
                return "Checking monitored topics now.";
            }
            if ("open_brief".equals(toolName)) {
                ui.post(() -> {
                    canvasView.openAppById("brief");
                    fetchBriefAsync();
                });
                return "Opened Morning Brief.";
            }
        } catch (Exception e) {
            return "Tool error: " + e.getMessage();
        }
        return "Done";
    }

    private String runLocalFallbackTool(String raw) {
        String q = raw.toLowerCase(Locale.ROOT).trim();
        if (q.startsWith("open ")) {
            String target = q.substring(5).trim();
            for (AppEntry ae : installedApps) {
                if (ae.label.toLowerCase(Locale.ROOT).contains(target)) {
                    launchPackage(ae.pkg, ae.label);
                    return "Opened " + ae.label + ".";
                }
            }
            return "Couldn't find an installed app matching '" + target + "'.";
        }
        if (q.startsWith("weather")) {
            canvasView.openAppById("weather");
            String city = q.replaceFirst("weather( in| for)?", "").trim();
            if (city.isEmpty()) fetchWeatherWithGps();
            else fetchWeatherAsync(null, null, city);
            return "Opened Weather module.";
        }
        if (q.startsWith("search ") || q.startsWith("find ")) {
            String term = raw.substring(raw.indexOf(' ') + 1).trim();
            canvasView.openAppById("search");
            runSearchAsync(term, "general");
            return "Searching for: " + term;
        }
        if (q.contains("remind")) {
            addReminder(raw, 15);
            return "Set timed reminder for 15 minutes from now.";
        }
        if (q.contains("pause") || q.contains("play") || q.contains("music")) {
            sendMediaCommand("play_pause");
            return "Toggled playback.";
        }
        return "For full AI reasoning like laptop PAI, either connect Desktop PC (CONNECT PC) or add a Gemini key via PAI → API KEY.";
    }

    // ── 1. BRIEF (Morning Brief, Intel Dashboard, Monitors & Alerts) ─────────
    private void buildBriefView(final int acc) {
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        String greet = hour < 12 ? "Good morning" : hour < 18 ? "Good afternoon" : "Good evening";

        LinearLayout hero = card(acc);
        hero.addView(txt(greet + " · " + DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date()), 14f, 0xFFF2FBFF, true, false));
        int bat = readBatteryPct();
        int ram = readRamPct();
        int cores = Runtime.getRuntime().availableProcessors();
        hero.addView(txt("PHONE: BAT " + bat + "% · RAM " + ram + "% · " + cores + " CORES", 9.5f, 0xFF7FD9F5, false, true));
        if (lastBrief != null && lastBrief.has("system")) {
            JSONObject sys = lastBrief.optJSONObject("system");
            if (sys != null) {
                hero.addView(txt("PC: CPU " + sys.optDouble("cpu_percent", 0) + "% · RAM "
                        + sys.optDouble("ram_percent", 0) + "% · UP " + sys.optString("uptime", "-"),
                        9.5f, 0xFF3AF5B2, false, true));
            }
        }
        Button refresh = btn("REFRESH MORNING BRIEF", acc, true);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(6);
        hero.addView(refresh, rlp);
        refresh.setOnClickListener(v -> fetchBriefAsync());
        panelBody.addView(hero);

        // Monitored topics card
        LinearLayout monCard = card(0xFFFFBD61);
        monCard.addView(txt("MONITORED TOPICS & ALERTS", 9.5f, 0xFFFFBD61, true, true));
        LinearLayout mRow = row();
        final EditText topicIn = input("Topic to watch (e.g. ISRO, AI)", 0xFFFFBD61);
        mRow.addView(topicIn, lpWeight(1f, 6));
        Button addMon = btn("WATCH", 0xFFFFBD61, true);
        addMon.setOnClickListener(v -> {
            String t = topicIn.getText().toString().trim();
            if (t.isEmpty()) return;
            addMonitorTopic(t);
            topicIn.setText("");
        });
        mRow.addView(addMon);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(5);
        monCard.addView(mRow, mlp);

        JSONArray mons = store.getArray("monitors");
        for (int i = 0; i < mons.length(); i++) {
            final int idx = i;
            JSONObject mo = mons.optJSONObject(i);
            if (mo == null) continue;
            LinearLayout mr = row();
            mr.setPadding(0, dp(4), 0, 0);
            mr.addView(txt("• " + mo.optString("topic", ""), 11f, 0xFFEAF7FF, false, false), lpWeight(1f, 6));
            Button rm = btn("×", 0xFFFF6E9C, false);
            rm.setOnClickListener(v -> {
                JSONArray a = store.getArray("monitors");
                JSONArray na = new JSONArray();
                for (int k = 0; k < a.length(); k++) if (k != idx) na.put(a.opt(k));
                store.putArray("monitors", na);
                rebuildPanel();
            });
            mr.addView(rm);
            monCard.addView(mr);
        }
        Button chk = btn("CHECK TOPICS FOR ALERTS NOW", 0xFFFFBD61, false);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(6);
        chk.setOnClickListener(v -> checkMonitorsNowAsync());
        monCard.addView(chk, clp);
        panelBody.addView(monCard);

        // Live news headlines
        LinearLayout newsCard = card(acc);
        newsCard.addView(txt("INTELLIGENCE HEADLINES", 9.5f, acc, true, true));
        JSONArray hl = lastBrief == null ? null : lastBrief.optJSONArray("headlines");
        if (hl == null || hl.length() == 0) {
            newsCard.addView(txt("Tap REFRESH MORNING BRIEF to pull live headlines.", 11f, 0xFF9FBCD6, false, false));
        } else {
            for (int i = 0; i < hl.length(); i++) {
                final JSONObject item = hl.optJSONObject(i);
                if (item == null) continue;
                TextView tv = txt("▸ " + item.optString("title", ""), 11.5f, 0xFFEAF7FF, false, false);
                tv.setPadding(0, dp(5), 0, dp(3));
                tv.setOnClickListener(v -> openUrl(item.optString("url", "")));
                newsCard.addView(tv);
                String src = item.optString("source", "");
                if (!src.isEmpty()) newsCard.addView(txt(src, 8.8f, 0xFF7CA0BE, false, true));
            }
        }
        panelBody.addView(newsCard);
    }

    // ── 2. WEATHER (GPS Open-Meteo + Disaster Alerts) ────────────────────────
    private void buildWeatherView(final int acc) {
        LinearLayout ctl = card(acc);
        final EditText cityIn = input("City name (blank = GPS)", acc);
        ctl.addView(cityIn);
        LinearLayout br = row();
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(6);
        Button gpsBtn = btn("USE GPS", acc, true);
        gpsBtn.setOnClickListener(v -> fetchWeatherWithGps());
        Button goBtn = btn("SEARCH CITY", acc, false);
        goBtn.setOnClickListener(v -> fetchWeatherAsync(null, null, cityIn.getText().toString().trim()));
        br.addView(gpsBtn, lpWeight(1f, 6));
        br.addView(goBtn, lpWeight(1f, 0));
        ctl.addView(br, blp);
        panelBody.addView(ctl);

        if (lastWeather == null) {
            LinearLayout wait = card(acc);
            wait.addView(txt("Fetching live Open-Meteo forecast… Tap USE GPS or enter a city.", 11.5f, 0xFFB0CBE3, false, false));
            panelBody.addView(wait);
            return;
        }

        JSONArray alerts = lastWeather.optJSONArray("alerts");
        if (alerts != null && alerts.length() > 0) {
            LinearLayout ac = card(0xFFFF4D6D);
            ac.addView(txt("⚠ WEATHER / DISASTER ALERTS", 10f, 0xFFFF6E8A, true, true));
            for (int i = 0; i < alerts.length(); i++) {
                ac.addView(txt("• " + alerts.optString(i, ""), 11.5f, 0xFFFFE5EA, true, false));
            }
            panelBody.addView(ac);
        }

        JSONObject cur = lastWeather.optJSONObject("current");
        LinearLayout nowCard = card(acc);
        nowCard.addView(txt(lastWeather.optString("place", "Location"), 10f, acc, true, true));
        if (cur != null) {
            String cond = NetServices.describeWmo(cur.optInt("weather_code", -1));
            nowCard.addView(txt(cur.optDouble("temperature_2m", 0) + "°C  ·  " + cond, 19f, 0xFFF2FBFF, true, false));
            nowCard.addView(txt("Feels " + cur.optDouble("apparent_temperature", 0) + "°C  ·  Humidity "
                    + cur.optInt("relative_humidity_2m", 0) + "%  ·  Wind "
                    + cur.optDouble("wind_speed_10m", 0) + " km/h", 10f, 0xFF9EC3DF, false, true));
        }
        panelBody.addView(nowCard);

        JSONObject daily = lastWeather.optJSONObject("daily");
        if (daily != null) {
            LinearLayout fc = card(acc);
            fc.addView(txt("5-DAY FORECAST", 9.5f, acc, true, true));
            JSONArray dates = daily.optJSONArray("time");
            JSONArray codes = daily.optJSONArray("weather_code");
            JSONArray mx = daily.optJSONArray("temperature_2m_max");
            JSONArray mn = daily.optJSONArray("temperature_2m_min");
            JSONArray rp = daily.optJSONArray("precipitation_probability_max");
            if (dates != null) {
                for (int i = 0; i < Math.min(5, dates.length()); i++) {
                    String line = dates.optString(i) + "  "
                            + (codes != null ? NetServices.describeWmo(codes.optInt(i)) : "")
                            + "  " + (mn != null ? Math.round(mn.optDouble(i)) : 0) + "° / "
                            + (mx != null ? Math.round(mx.optDouble(i)) : 0) + "°"
                            + (rp != null ? "  (" + rp.optInt(i) + "% rain)" : "");
                    TextView fv = txt(line, 10.2f, 0xFFEAF7FF, false, true);
                    fv.setPadding(0, dp(3), 0, dp(2));
                    fc.addView(fv);
                }
            }
            panelBody.addView(fc);
        }
    }

    // ── 3. SEARCH (General / News / Deep) ────────────────────────────────────
    private void buildSearchView(final int acc) {
        LinearLayout ctl = card(acc);
        LinearLayout modes = row();
        final String[] ms = {"general", "news", "deep"};
        final String[] ml = {"GENERAL", "NEWS", "DEEP"};
        for (int i = 0; i < 3; i++) {
            final String m = ms[i];
            Button mb = btn(ml[i], acc, searchMode.equals(m));
            mb.setOnClickListener(v -> {
                searchMode = m;
                rebuildPanel();
            });
            modes.addView(mb, lpWeight(1f, i < 2 ? 4 : 0));
        }
        ctl.addView(modes);

        final EditText qIn = input("Search query…", acc);
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qlp.topMargin = dp(6);
        ctl.addView(qIn, qlp);

        LinearLayout acts = row();
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(6);
        Button runBtn = btn("RUN SEARCH", acc, true);
        runBtn.setOnClickListener(v -> runSearchAsync(qIn.getText().toString().trim(), searchMode));
        Button gBtn = btn("GOOGLE", 0xFF72B5FF, false);
        gBtn.setOnClickListener(v -> {
            String q = qIn.getText().toString().trim();
            if (!q.isEmpty()) openUrl("https://www.google.com/search?q=" + Uri.encode(q));
        });
        Button bBtn = btn("BING", 0xFF3AF5B2, false);
        bBtn.setOnClickListener(v -> {
            String q = qIn.getText().toString().trim();
            if (!q.isEmpty()) openUrl("https://www.bing.com/search?q=" + Uri.encode(q));
        });
        acts.addView(runBtn, lpWeight(1.4f, 4));
        acts.addView(gBtn, lpWeight(1f, 4));
        acts.addView(bBtn, lpWeight(0.8f, 0));
        ctl.addView(acts, alp);
        panelBody.addView(ctl);

        if (lastSearch != null) {
            String sum = lastSearch.optString("summary", "").trim();
            if (!sum.isEmpty()) {
                LinearLayout sc = card(0xFF3AF5B2);
                sc.addView(txt("SUMMARY (" + lastSearch.optString("mode", "general").toUpperCase(Locale.ROOT) + ")", 9f, 0xFF3AF5B2, true, true));
                sc.addView(txt(sum, 11.2f, 0xFFEAF7FF, false, false));
                panelBody.addView(sc);
            }
            JSONArray res = lastSearch.optJSONArray("results");
            if (res != null) {
                for (int i = 0; i < res.length(); i++) {
                    final JSONObject item = res.optJSONObject(i);
                    if (item == null) continue;
                    LinearLayout rc = card(acc);
                    rc.addView(txt(item.optString("title", "Result"), 11.8f, 0xFFF2FBFF, true, false));
                    String snip = item.optString("snippet", "");
                    if (!snip.isEmpty()) rc.addView(txt(snip, 10.2f, 0xFF9EC3DF, false, false));
                    String src = item.optString("source", "");
                    if (!src.isEmpty()) rc.addView(txt(src, 8.5f, acc, false, true));
                    rc.setOnClickListener(v -> openUrl(item.optString("url", "")));
                    panelBody.addView(rc);
                }
            }
        }
    }

    // ── 4. MSG (WhatsApp, Telegram & NLU Command Hub) ────────────────────────
    private void buildMsgView(final int acc) {
        LinearLayout ctl = card(acc);
        LinearLayout plats = row();
        final String[] ps = {"whatsapp", "telegram", "nlu"};
        final String[] pl = {"WHATSAPP", "TELEGRAM", "PAI NLU"};
        for (int i = 0; i < 3; i++) {
            final String p = ps[i];
            Button pb = btn(pl[i], acc, msgPlatform.equals(p));
            pb.setOnClickListener(v -> {
                msgPlatform = p;
                rebuildPanel();
            });
            plats.addView(pb, lpWeight(1f, i < 2 ? 4 : 0));
        }
        ctl.addView(plats);

        final EditText toIn = input("nlu".equals(msgPlatform) ? "Optional (desktop command)" : "Phone (+91...) or contact", acc);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(6);
        if (!"nlu".equals(msgPlatform)) ctl.addView(toIn, tlp);

        final EditText bodyIn = input("nlu".equals(msgPlatform) ? "Command (e.g. open spotify, weather delhi)" : "Message draft…", acc);
        bodyIn.setSingleLine(false);
        bodyIn.setMinLines(2);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(6);
        ctl.addView(bodyIn, blp);

        LinearLayout acts = row();
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(8);
        if ("nlu".equals(msgPlatform)) {
            Button run = btn("EXECUTE COMMAND", acc, true);
            run.setOnClickListener(v -> handleNaturalCommand(bodyIn.getText().toString().trim()));
            acts.addView(run, lpWeight(1f, 0));
        } else {
            Button appBtn = btn("OPEN IN " + msgPlatform.toUpperCase(Locale.ROOT), acc, true);
            appBtn.setOnClickListener(v -> openMessagingApp(msgPlatform, toIn.getText().toString().trim(), bodyIn.getText().toString().trim()));
            Button pcBtn = btn("SEND VIA PC", 0xFF00D4FF, false);
            pcBtn.setOnClickListener(v -> sendViaDesktopMessage(msgPlatform, toIn.getText().toString().trim(), bodyIn.getText().toString().trim()));
            acts.addView(appBtn, lpWeight(1.3f, 6));
            acts.addView(pcBtn, lpWeight(1f, 0));
        }
        ctl.addView(acts, alp);
        panelBody.addView(ctl);

        LinearLayout tip = card(0xFF38F5B2);
        tip.addView(txt("NATURAL LANGUAGE SHORTCUTS", 9f, 0xFF38F5B2, true, true));
        tip.addView(txt("Try: \"open camera\" · \"weather mumbai\" · \"search ISRO\" · \"remind me water in 10 min\" · \"flights DEL to BOM\" · \"leetcode daily\" · \"pause music\"", 10.2f, 0xFFB0CBE3, false, false));
        panelBody.addView(tip);
    }

    // ── 5. IMAGES (Actual PAI HoloStudio + Phone Gallery) ────────────────────
    private void buildImagesView(final int acc) {
        LinearLayout bar = card(acc);
        LinearLayout r1 = row();
        Button refBtn = btn("PAI IMAGES", acc, true);
        refBtn.setOnClickListener(v -> fetchDesktopImagesAsync());
        Button galBtn = btn("PHONE PHOTOS", 0xFF3AF5B2, false);
        galBtn.setOnClickListener(v -> {
            Intent pick = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            try {
                startActivityForResult(pick, REQ_PICK_IMAGE);
            } catch (Exception e) {
                toast("Gallery picker unavailable.");
            }
        });
        r1.addView(refBtn, lpWeight(1f, 6));
        r1.addView(galBtn, lpWeight(1f, 0));
        bar.addView(r1);

        final EditText promptIn = input("Generate via PAI HoloStudio…", acc);
        LinearLayout r2 = row();
        LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r2lp.topMargin = dp(6);
        r2.addView(promptIn, lpWeight(1.5f, 6));
        Button genBtn = btn("GENERATE", acc, true);
        genBtn.setOnClickListener(v -> generatePaiImageAsync(promptIn.getText().toString().trim()));
        r2.addView(genBtn);
        bar.addView(r2, r2lp);
        panelBody.addView(bar);

        LinearLayout viewer = card(acc);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setAdjustViewBounds(true);
        iv.setBackground(box(0xFF040A14, alphaCol(acc, 80), 10));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(200));
        if (activeBitmap != null) iv.setImageBitmap(activeBitmap);
        viewer.addView(iv, ilp);
        TextView cap = txt(activeImageCaption, 9.8f, 0xFFD9EEFF, false, true);
        cap.setPadding(0, dp(6), 0, dp(4));
        viewer.addView(cap);

        if (desktopImages.length() > 0) {
            LinearLayout nav = row();
            Button prev = btn("◀ PREV", acc, false);
            prev.setOnClickListener(v -> {
                activeImageIdx = (activeImageIdx - 1 + desktopImages.length()) % desktopImages.length();
                loadDesktopImageAt(activeImageIdx);
            });
            Button next = btn("NEXT ▶", acc, false);
            next.setOnClickListener(v -> {
                activeImageIdx = (activeImageIdx + 1) % desktopImages.length();
                loadDesktopImageAt(activeImageIdx);
            });
            nav.addView(prev, lpWeight(1f, 6));
            nav.addView(txt((activeImageIdx + 1) + "/" + desktopImages.length(), 10f, acc, true, true), lpWeight(0.6f, 6));
            nav.addView(next, lpWeight(1f, 0));
            viewer.addView(nav);
        }
        panelBody.addView(viewer);
    }

    // ── 6. APPS (All Installed Android Apps Control) ─────────────────────────
    private void buildAppsView(final int acc) {
        LinearLayout top = card(acc);
        final EditText filter = input("Filter " + installedApps.size() + " installed apps…", acc);
        filter.setText(appFilter);
        filter.setSelection(appFilter.length());
        filter.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            public void afterTextChanged(Editable s) {
                appFilter = s.toString().trim().toLowerCase(Locale.ROOT);
                rebuildPanel();
            }
        });
        top.addView(filter);

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout qs = row();
        String[] qNames = {"WIFI", "BT", "DISPLAY", "SOUND", "APPS"};
        String[] qActs = {Settings.ACTION_WIFI_SETTINGS, Settings.ACTION_BLUETOOTH_SETTINGS,
                Settings.ACTION_DISPLAY_SETTINGS, Settings.ACTION_SOUND_SETTINGS, Settings.ACTION_APPLICATION_SETTINGS};
        for (int i = 0; i < qNames.length; i++) {
            final String act = qActs[i];
            Button qb = btn(qNames[i], acc, false);
            qb.setOnClickListener(v -> {
                try {
                    startActivity(new Intent(act));
                } catch (Exception e) {
                    toast("Unavailable on this device.");
                }
            });
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            qlp.setMarginEnd(dp(5));
            qs.addView(qb, qlp);
        }
        hsv.addView(qs);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(6);
        top.addView(hsv, hlp);
        panelBody.addView(top);

        LinearLayout listCard = card(acc);
        int shown = 0;
        for (final AppEntry ae : installedApps) {
            if (!appFilter.isEmpty() && !ae.label.toLowerCase(Locale.ROOT).contains(appFilter)
                    && !ae.pkg.toLowerCase(Locale.ROOT).contains(appFilter)) {
                continue;
            }
            LinearLayout ar = row();
            ar.setPadding(0, dp(5), 0, dp(5));
            ar.addView(txt(ae.label, 12f, 0xFFEAF7FF, false, false), lpWeight(1f, 6));
            Button launch = btn("OPEN", acc, false);
            launch.setOnClickListener(v -> launchPackage(ae.pkg, ae.label));
            ar.addView(launch);
            listCard.addView(ar);
            shown++;
            if (shown >= 80) break;
        }
        if (shown == 0) {
            listCard.addView(txt("No matching installed apps.", 11f, 0xFF9FBCD6, false, false));
        }
        panelBody.addView(listCard);
    }

    // ── 7. CALLS (Pickup, Hangup w/ Confirm, Make Call w/ Confirm, Vapi AI) ──
    private void buildCallsView(final int acc) {
        LinearLayout st = card(acc);
        st.addView(txt("CALL STATE: " + readCallState(), 10f, acc, true, true));
        final EditText numIn = input("Number, e.g. +919876543210", acc);
        numIn.setInputType(InputType.TYPE_CLASS_PHONE);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(6);
        st.addView(numIn, nlp);

        final EditText goalIn = input("Purpose (for PAI AI Call via Vapi)", acc);
        st.addView(goalIn, nlp);

        LinearLayout r1 = row();
        Button callBtn = btn("MAKE CALL", 0xFF3AF5B2, true);
        callBtn.setOnClickListener(v -> confirmMakeCall(numIn.getText().toString().trim()));
        Button aiBtn = btn("AI CALL (VAPI)", acc, true);
        aiBtn.setOnClickListener(v -> confirmVapiCall(numIn.getText().toString().trim(), goalIn.getText().toString().trim()));
        r1.addView(callBtn, lpWeight(1f, 6));
        r1.addView(aiBtn, lpWeight(1f, 0));
        st.addView(r1, nlp);

        LinearLayout r2 = row();
        Button pickBtn = btn("PICKUP CALL", 0xFF5AE8FF, false);
        pickBtn.setOnClickListener(v -> pickupRingingCall());
        Button hangBtn = btn("HANGUP (PERM)", 0xFFFF6E9C, false);
        hangBtn.setOnClickListener(v -> confirmHangupCall());
        r2.addView(pickBtn, lpWeight(1f, 6));
        r2.addView(hangBtn, lpWeight(1f, 0));
        st.addView(r2, nlp);
        panelBody.addView(st);

        LinearLayout note = card(0xFFFFBD61);
        note.addView(txt("ANDROID TELECOM NOTE", 9f, 0xFFFFBD61, true, true));
        note.addView(txt("• Pickup & Hangup use real TelecomManager APIs (require ANSWER_PHONE_CALLS + explicit confirmation).\n"
                + "• Android 10+ blocks third-party apps from injecting AI audio into cellular uplink. "
                + "Use AI CALL (VAPI) via Desktop PAI so PAI talks on your behalf over VoIP.", 10f, 0xFFB9CEE2, false, false));
        panelBody.addView(note);
    }

    // ── 8. TASKS (Real Timed Reminders w/ AlarmManager) ──────────────────────
    private void buildTasksView(final int acc) {
        LinearLayout add = card(acc);
        final EditText tIn = input("Reminder or task…", acc);
        add.addView(tIn);
        LinearLayout delays = row();
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(6);
        final int[] mins = {5, 15, 60, 1440};
        final String[] ml = {"5m", "15m", "1h", "1d"};
        for (int i = 0; i < 4; i++) {
            final int m = mins[i];
            Button mb = btn("+" + ml[i], acc, reminderDelayMin == m);
            mb.setOnClickListener(v -> {
                reminderDelayMin = m;
                rebuildPanel();
            });
            delays.addView(mb, lpWeight(1f, i < 3 ? 4 : 0));
        }
        add.addView(delays, dlp);

        Button saveBtn = btn("SET TIMED REMINDER (+" + reminderDelayMin + " MIN)", acc, true);
        saveBtn.setOnClickListener(v -> {
            String text = tIn.getText().toString().trim();
            if (text.isEmpty()) return;
            addReminder(text, reminderDelayMin);
            tIn.setText("");
        });
        add.addView(saveBtn, dlp);
        panelBody.addView(add);

        LinearLayout list = card(acc);
        JSONArray items = store.getArray("reminders");
        if (items.length() == 0) {
            list.addView(txt("No reminders set yet.", 11f, 0xFF9FBCD6, false, false));
        } else {
            for (int i = 0; i < items.length(); i++) {
                final int idx = i;
                JSONObject r = items.optJSONObject(i);
                if (r == null) continue;
                boolean done = r.optBoolean("done", false);
                LinearLayout rr = row();
                rr.setPadding(0, dp(4), 0, dp(4));
                Button chk = btn(done ? "✓" : "○", done ? 0xFF3AF5B2 : acc, done);
                chk.setOnClickListener(v -> toggleReminder(idx));
                rr.addView(chk);
                LinearLayout mid = col();
                mid.setPadding(dp(8), 0, dp(6), 0);
                mid.addView(txt(r.optString("text", ""), 11.5f, done ? 0x88A0C0DC : 0xFFEAF7FF, false, false));
                mid.addView(txt(r.optString("when", ""), 8.8f, acc, false, true));
                rr.addView(mid, lpWeight(1f, 4));
                Button del = btn("×", 0xFFFF6E9C, false);
                del.setOnClickListener(v -> deleteReminder(idx));
                rr.addView(del);
                list.addView(rr);
            }
        }
        panelBody.addView(list);
    }

    // ── 9. PC (Desktop Connect + Auto-Update + Power + Media + Settings) ─────
    private void buildPcView(final int acc) {
        LinearLayout upd = card(pendingUpdate != null && pendingUpdate.isNewer ? 0xFF3AF5B2 : acc);
        String myVer = AppUpdater.installedVersionName(this);
        int myCode = AppUpdater.installedVersionCode(this);
        upd.addView(txt("IN-APP UPDATE  ·  v" + myVer + " (code " + myCode + ")",
                9.5f, pendingUpdate != null && pendingUpdate.isNewer ? 0xFF3AF5B2 : acc, true, true));
        upd.addView(txt(updateStatus, 10f, 0xFFB0CBE3, false, false));
        LinearLayout ur = row();
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ulp.topMargin = dp(6);
        Button chkBtn = btn(updateBusy ? "WORKING…" : "CHECK UPDATE", acc, false);
        chkBtn.setEnabled(!updateBusy);
        chkBtn.setOnClickListener(v -> checkForUpdatesAsync(false));
        boolean canInstall = pendingUpdate != null && pendingUpdate.hasDirectApk && !updateBusy;
        Button instBtn = btn(pendingUpdate != null && pendingUpdate.isNewer ? "INSTALL UPDATE" : "REINSTALL PC",
                0xFF3AF5B2, pendingUpdate != null && pendingUpdate.isNewer);
        instBtn.setEnabled(canInstall);
        instBtn.setOnClickListener(v -> {
            if (pendingUpdate != null) downloadAndInstallUpdate(pendingUpdate);
        });
        ur.addView(chkBtn, lpWeight(1f, 6));
        ur.addView(instBtn, lpWeight(1f, 0));
        upd.addView(ur, ulp);
        panelBody.addView(upd);

        LinearLayout link = card(store.isDesktopLinked() ? 0xFF3AF5B2 : acc);
        link.addView(txt(store.isDesktopLinked() ? "DESKTOP LINKED: " + store.getDesktopUrl() : "DESKTOP DISCONNECTED",
                9.5f, store.isDesktopLinked() ? 0xFF3AF5B2 : acc, true, true));
        if (!lastDesktopInfo.isEmpty()) link.addView(txt(lastDesktopInfo, 9.8f, 0xFFB0CBE3, false, true));
        LinearLayout lr = row();
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(6);
        Button pair = btn(store.isDesktopLinked() ? "RE-PAIR PC" : "CONNECT PC", 0xFF3AF5B2, true);
        pair.setOnClickListener(v -> showConnectDesktopDialog());
        Button ping = btn("STATUS", acc, false);
        ping.setOnClickListener(v -> pingSavedDesktop());
        lr.addView(pair, lpWeight(1.2f, 6));
        lr.addView(ping, lpWeight(0.8f, 0));
        link.addView(lr, llp);
        panelBody.addView(link);

        // Media controls (Desktop if linked, else Android AudioManager media keys!)
        LinearLayout med = card(0xFF00D4FF);
        med.addView(txt(store.isDesktopLinked() ? "DESKTOP MEDIA CONTROL" : "PHONE MEDIA CONTROL", 9.5f, 0xFF00D4FF, true, true));
        LinearLayout m1 = row();
        String[] ma = {"prev", "play_pause", "next"};
        String[] ml = {"⏮ PREV", "⏯ PLAY", "NEXT ⏭"};
        for (int i = 0; i < 3; i++) {
            final String a = ma[i];
            Button mb = btn(ml[i], 0xFF00D4FF, i == 1);
            mb.setOnClickListener(v -> sendMediaCommand(a));
            m1.addView(mb, lpWeight(1f, i < 2 ? 4 : 0));
        }
        med.addView(m1, llp);
        LinearLayout m2 = row();
        String[] va = {"vol_down", "mute", "vol_up"};
        String[] vl = {"VOL −", "MUTE", "VOL +"};
        for (int i = 0; i < 3; i++) {
            final String a = va[i];
            Button vb = btn(vl[i], 0xFF00D4FF, false);
            vb.setOnClickListener(v -> sendMediaCommand(a));
            m2.addView(vb, lpWeight(1f, i < 2 ? 4 : 0));
        }
        med.addView(m2, llp);
        panelBody.addView(med);

        // Desktop Power Controls (all gated with explicit confirmation!)
        LinearLayout pwr = card(0xFFFF6E9C);
        pwr.addView(txt("SYSTEM POWER (CONFIRMATION REQUIRED)", 9.2f, 0xFFFF6E9C, true, true));
        LinearLayout p1 = row();
        String[] pa = {"lock", "sleep_display", "standby"};
        String[] pl = {"LOCK", "SLEEP SCR", "STANDBY"};
        for (int i = 0; i < 3; i++) {
            final String a = pa[i];
            Button pb = btn(pl[i], 0xFFFFBD61, false);
            pb.setOnClickListener(v -> confirmPowerAction(a));
            p1.addView(pb, lpWeight(1f, i < 2 ? 4 : 0));
        }
        pwr.addView(p1, llp);
        LinearLayout p2 = row();
        Button rest = btn("RESTART PC", 0xFFFFA45A, false);
        rest.setOnClickListener(v -> confirmPowerAction("restart"));
        Button shut = btn("SHUTDOWN PC", 0xFFFF4D6D, true);
        shut.setOnClickListener(v -> confirmPowerAction("shutdown"));
        p2.addView(rest, lpWeight(1f, 6));
        p2.addView(shut, lpWeight(1f, 0));
        pwr.addView(p2, llp);
        panelBody.addView(pwr);

        // Compact OS visual settings
        LinearLayout cfg = card(acc);
        cfg.addView(txt("ORB THEME & ORBIT", 9f, acc, true, true));
        LinearLayout th = row();
        for (int i = 0; i < HoloCanvasView.THEME_COLORS.length; i++) {
            final int ti = i;
            Button tb = btn(HoloCanvasView.THEME_NAMES[i], HoloCanvasView.THEME_COLORS[i], store.getThemeIdx() == i);
            tb.setOnClickListener(v -> {
                store.setThemeIdx(ti);
                canvasView.setVisualPrefs(ti, store.getAutoOrbit(), store.getGlowLevel());
                rebuildPanel();
            });
            th.addView(tb, lpWeight(1f, i < 3 ? 3 : 0));
        }
        cfg.addView(th, llp);
        Button orbTog = btn("AUTO-ORBIT: " + (store.getAutoOrbit() ? "ON" : "OFF"), acc, store.getAutoOrbit());
        orbTog.setOnClickListener(v -> {
            boolean nxt = !store.getAutoOrbit();
            store.setAutoOrbit(nxt);
            canvasView.setVisualPrefs(store.getThemeIdx(), nxt, store.getGlowLevel());
            rebuildPanel();
        });
        cfg.addView(orbTog, llp);
        panelBody.addView(cfg);
    }

    // ── 10. TOOLS (Flight Finder + Mobile LeetCode Companion) ────────────────
    private void buildToolsView(final int acc) {
        LinearLayout tabs = row();
        Button ft = btn("FLIGHT FINDER", acc, "flights".equals(toolsTab));
        ft.setOnClickListener(v -> {
            toolsTab = "flights";
            rebuildPanel();
        });
        Button lt = btn("LEETCODE / DP", 0xFF3AF5B2, "leetcode".equals(toolsTab));
        lt.setOnClickListener(v -> {
            toolsTab = "leetcode";
            rebuildPanel();
            if (lastLeet == null) fetchLeetCodeAsync("daily");
        });
        tabs.addView(ft, lpWeight(1f, 6));
        tabs.addView(lt, lpWeight(1f, 0));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = dp(8);
        panelBody.addView(tabs, tlp);

        if ("flights".equals(toolsTab)) {
            buildFlightsTab(acc);
        } else {
            buildLeetCodeTab(0xFF3AF5B2);
        }
    }

    private void buildFlightsTab(final int acc) {
        LinearLayout c = card(acc);
        LinearLayout r1 = row();
        final EditText orig = input("From (e.g. DEL)", acc);
        final EditText dest = input("To (e.g. BOM)", acc);
        r1.addView(orig, lpWeight(1f, 6));
        r1.addView(dest, lpWeight(1f, 0));
        c.addView(r1);
        LinearLayout r2 = row();
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(6);
        final EditText dep = input("Depart YYYY-MM-DD", acc);
        final EditText ret = input("Return (optional)", acc);
        r2.addView(dep, lpWeight(1f, 6));
        r2.addView(ret, lpWeight(1f, 0));
        c.addView(r2, rlp);
        Button go = btn("COMPARE FLIGHTS", acc, true);
        go.setOnClickListener(v -> searchFlightsAsync(orig.getText().toString(), dest.getText().toString(),
                dep.getText().toString(), ret.getText().toString()));
        c.addView(go, rlp);
        panelBody.addView(c);

        if (lastFlights != null) {
            LinearLayout res = card(0xFF3AF5B2);
            final String route = lastFlights.optString("origin") + " → " + lastFlights.optString("destination")
                    + "  " + lastFlights.optString("date");
            res.addView(txt(route, 12.5f, 0xFFF2FBFF, true, true));
            final String gf = lastFlights.optString("google_flights_url", "");
            final String sk = lastFlights.optString("skyscanner_url", "");
            LinearLayout br = row();
            Button g = btn("GOOGLE FLIGHTS", acc, true);
            g.setOnClickListener(v -> openUrl(gf));
            Button s = btn("SKYSCANNER", 0xFF3AF5B2, false);
            s.setOnClickListener(v -> openUrl(sk.isEmpty() ? gf : sk));
            br.addView(g, lpWeight(1f, 4));
            br.addView(s, lpWeight(1f, 0));
            res.addView(br, rlp);
            Button save = btn("SAVE ITINERARY", 0xFFFFBD61, false);
            save.setOnClickListener(v -> {
                JSONArray saved = store.getArray("flights");
                try {
                    JSONObject o = new JSONObject();
                    o.put("route", route);
                    o.put("url", gf);
                    JSONArray na = new JSONArray();
                    na.put(o);
                    for (int i = 0; i < saved.length() && i < 9; i++) na.put(saved.opt(i));
                    store.putArray("flights", na);
                    toast("Itinerary saved.");
                    rebuildPanel();
                } catch (Exception ignored) {
                }
            });
            res.addView(save, rlp);
            panelBody.addView(res);
        }

        JSONArray saved = store.getArray("flights");
        if (saved.length() > 0) {
            LinearLayout sc = card(acc);
            sc.addView(txt("SAVED ITINERARIES", 9f, acc, true, true));
            for (int i = 0; i < Math.min(5, saved.length()); i++) {
                final JSONObject it = saved.optJSONObject(i);
                if (it == null) continue;
                TextView tv = txt("▸ " + it.optString("route", ""), 11f, 0xFFEAF7FF, false, false);
                tv.setPadding(0, dp(4), 0, dp(2));
                tv.setOnClickListener(v -> openUrl(it.optString("url", "")));
                sc.addView(tv);
            }
            panelBody.addView(sc);
        }
    }

    private void buildLeetCodeTab(final int acc) {
        LinearLayout top = card(acc);
        final EditText q = input("daily or search problem (e.g. knapsack)", acc);
        top.addView(q);
        LinearLayout br = row();
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(6);
        Button fetch = btn("FETCH", acc, true);
        fetch.setOnClickListener(v -> fetchLeetCodeAsync(q.getText().toString().trim()));
        Button daily = btn("DAILY", 0xFFFFBD61, false);
        daily.setOnClickListener(v -> fetchLeetCodeAsync("daily"));
        br.addView(fetch, lpWeight(1.2f, 6));
        br.addView(daily, lpWeight(0.8f, 0));
        top.addView(br, blp);

        JSONObject solved = store.getObject("lc_solved");
        top.addView(txt("SOLVED TRACKER: " + solved.length() + " PROBLEMS", 9f, 0xFF3AF5B2, true, true));
        panelBody.addView(top);

        if (lastLeet != null) {
            String hint = lastLeet.optString("hint", "").trim();
            if (!hint.isEmpty()) {
                LinearLayout hc = card(0xFFFFBD61);
                hc.addView(txt("PAI DP / APPROACH HINT", 9f, 0xFFFFBD61, true, true));
                hc.addView(txt(hint, 10.5f, 0xFFEAF7FF, false, false));
                panelBody.addView(hc);
            }
            JSONArray probs = lastLeet.optJSONArray("problems");
            if (probs != null) {
                for (int i = 0; i < probs.length(); i++) {
                    final JSONObject p = probs.optJSONObject(i);
                    if (p == null) continue;
                    final String slug = p.optString("slug", "");
                    final boolean isSolved = solved.optBoolean(slug, false);
                    LinearLayout pc = card(isSolved ? 0xFF3AF5B2 : acc);
                    pc.addView(txt(p.optString("id") + ". " + p.optString("title"), 12f, 0xFFF2FBFF, true, false));
                    pc.addView(txt(p.optString("difficulty") + " · AC " + p.optDouble("ac_rate", 0) + "% · " + p.optString("tags"),
                            9.2f, 0xFF9EC3DF, false, true));
                    LinearLayout ar = row();
                    Button op = btn("OPEN LC", acc, false);
                    op.setOnClickListener(v -> openUrl(p.optString("url")));
                    Button mk = btn(isSolved ? "SOLVED ✓" : "MARK SOLVED", 0xFF3AF5B2, isSolved);
                    mk.setOnClickListener(v -> {
                        JSONObject s = store.getObject("lc_solved");
                        try {
                            if (isSolved) s.remove(slug);
                            else s.put(slug, true);
                            store.putObject("lc_solved", s);
                            rebuildPanel();
                        } catch (Exception ignored) {
                        }
                    });
                    ar.addView(op, lpWeight(1f, 6));
                    ar.addView(mk, lpWeight(1f, 0));
                    pc.addView(ar, blp);
                    panelBody.addView(pc);
                }
            }
        }
    }

    // ── Async Real Backend Actions ───────────────────────────────────────────
    private void fetchBriefAsync() {
        bg.execute(() -> {
            try {
                final JSONObject res;
                if (store.isDesktopLinked()) {
                    res = bridge.get("/api/mobile/brief");
                } else {
                    res = new JSONObject();
                    JSONArray hls = new JSONArray();
                    for (JSONObject item : NetServices.fetchGoogleNewsRss("", 6)) hls.put(item);
                    res.put("ok", true);
                    res.put("headlines", hls);
                }
                ui.post(() -> {
                    lastBrief = res;
                    if ("brief".equals(currentApp)) rebuildPanel();
                });
            } catch (Exception e) {
                toast("Brief error: " + e.getMessage());
            }
        });
    }

    private void addMonitorTopic(String topic) {
        JSONArray arr = store.getArray("monitors");
        try {
            JSONObject o = new JSONObject();
            o.put("topic", topic);
            o.put("last_title", "");
            arr.put(o);
            store.putArray("monitors", arr);
        } catch (Exception ignored) {
        }
        if (store.isDesktopLinked()) {
            bg.execute(() -> {
                try {
                    JSONObject b = new JSONObject();
                    b.put("topic", topic);
                    bridge.post("/api/mobile/monitors", b);
                } catch (Exception ignored) {
                }
            });
        }
        rebuildPanel();
    }

    private void checkMonitorsNowAsync() {
        bg.execute(() -> {
            int alerts = 0;
            JSONArray arr = store.getArray("monitors");
            for (int i = 0; i < arr.length(); i++) {
                JSONObject mo = arr.optJSONObject(i);
                if (mo == null) continue;
                String topic = mo.optString("topic", "");
                try {
                    List<JSONObject> items = NetServices.fetchGoogleNewsRss(topic, 1);
                    if (!items.isEmpty()) {
                        String title = items.get(0).optString("title", "");
                        if (!title.isEmpty() && !title.equals(mo.optString("last_title", ""))) {
                            mo.put("last_title", title);
                            AlertReceiver.showNotification(MainActivity.this, 5000 + i, "PAI Alert: " + topic, title);
                            alerts++;
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            store.putArray("monitors", arr);
            toast(alerts > 0 ? alerts + " new topic alert(s)!" : "No new headlines yet.");
        });
    }

    private void fetchWeatherWithGps() {
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_PERM_LOC);
            return;
        }
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            Location loc = null;
            if (lm != null) {
                loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
                if (loc == null) loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
            }
            if (loc != null) {
                fetchWeatherAsync(loc.getLatitude(), loc.getLongitude(), null);
            } else {
                fetchWeatherAsync(null, null, "New Delhi");
            }
        } catch (SecurityException e) {
            fetchWeatherAsync(null, null, "New Delhi");
        }
    }

    private void fetchWeatherAsync(final Double lat, final Double lon, final String city) {
        bg.execute(() -> {
            try {
                final JSONObject res;
                if (store.isDesktopLinked()) {
                    JSONObject body = new JSONObject();
                    if (lat != null && lon != null) {
                        body.put("lat", lat);
                        body.put("lon", lon);
                    } else if (city != null && !city.isEmpty()) {
                        body.put("city", city);
                    }
                    res = bridge.post("/api/mobile/weather", body);
                } else {
                    res = NetServices.fetchWeather(lat, lon, city);
                }
                if (res.optBoolean("ok", false)) {
                    JSONArray al = res.optJSONArray("alerts");
                    if (al != null && al.length() > 0) {
                        AlertReceiver.showNotification(MainActivity.this, 9001, "PAI Weather Alert", al.optString(0));
                    }
                    ui.post(() -> {
                        lastWeather = res;
                        if ("weather".equals(currentApp)) rebuildPanel();
                    });
                } else {
                    toast(res.optString("error", "Weather lookup failed."));
                }
            } catch (Exception e) {
                toast("Weather error: " + e.getMessage());
            }
        });
    }

    private void runSearchAsync(final String query, final String mode) {
        if (query.isEmpty()) return;
        bg.execute(() -> {
            try {
                final JSONObject res;
                if (store.isDesktopLinked()) {
                    JSONObject body = new JSONObject();
                    body.put("query", query);
                    body.put("mode", mode);
                    res = bridge.post("/api/mobile/search", body);
                } else {
                    res = NetServices.searchWebStandalone(query, mode);
                }
                ui.post(() -> {
                    lastSearch = res;
                    if ("search".equals(currentApp)) rebuildPanel();
                });
            } catch (Exception e) {
                toast("Search failed: " + e.getMessage());
            }
        });
    }

    private void searchFlightsAsync(final String o, final String d, final String dep, final String ret) {
        if (o.trim().isEmpty() || d.trim().isEmpty()) {
            toast("Enter origin and destination codes (e.g. DEL, BOM).");
            return;
        }
        bg.execute(() -> {
            try {
                final JSONObject res;
                if (store.isDesktopLinked()) {
                    JSONObject body = new JSONObject();
                    body.put("origin", o.trim());
                    body.put("destination", d.trim());
                    body.put("date", dep.trim());
                    body.put("return_date", ret.trim());
                    res = bridge.post("/api/mobile/flights", body);
                } else {
                    res = NetServices.buildFlightSearch(o, d, dep.trim(), ret.trim());
                }
                ui.post(() -> {
                    lastFlights = res;
                    if ("tools".equals(currentApp)) rebuildPanel();
                });
            } catch (Exception e) {
                toast("Flight search failed: " + e.getMessage());
            }
        });
    }

    private void fetchLeetCodeAsync(final String query) {
        bg.execute(() -> {
            try {
                final JSONObject res;
                if (store.isDesktopLinked()) {
                    JSONObject b = new JSONObject();
                    b.put("query", query.isEmpty() ? "daily" : query);
                    res = bridge.post("/api/mobile/leetcode", b);
                } else {
                    res = NetServices.fetchLeetCode(query);
                }
                ui.post(() -> {
                    lastLeet = res;
                    if ("tools".equals(currentApp)) rebuildPanel();
                });
            } catch (Exception e) {
                toast("LeetCode error: " + e.getMessage());
            }
        });
    }

    private void fetchDesktopImagesAsync() {
        if (!store.isDesktopLinked()) {
            toast("Connect Desktop PAI first to load HoloImages.");
            showConnectDesktopDialog();
            return;
        }
        bg.execute(() -> {
            try {
                JSONObject res = bridge.get("/api/mobile/images");
                desktopImages = res.optJSONArray("images") == null ? new JSONArray() : res.optJSONArray("images");
                activeImageIdx = 0;
                if (desktopImages.length() > 0) loadDesktopImageAt(0);
                else toast("No PAI images found yet.");
            } catch (Exception e) {
                toast("Images error: " + e.getMessage());
            }
        });
    }

    private void loadDesktopImageAt(final int idx) {
        if (idx < 0 || idx >= desktopImages.length()) return;
        final JSONObject item = desktopImages.optJSONObject(idx);
        if (item == null) return;
        bg.execute(() -> {
            try {
                final Bitmap bmp = bridge.fetchImage(item.optString("url", ""));
                ui.post(() -> {
                    activeBitmap = bmp;
                    activeImageCaption = item.optString("label", item.optString("name", "PAI Image"));
                    if ("images".equals(currentApp)) rebuildPanel();
                });
            } catch (Exception e) {
                toast("Image load failed: " + e.getMessage());
            }
        });
    }

    private void generatePaiImageAsync(final String prompt) {
        if (prompt.isEmpty()) return;
        if (!store.isDesktopLinked()) {
            toast("Connect Desktop PAI to generate via HoloStudio.");
            showConnectDesktopDialog();
            return;
        }
        toast("Generating image on Desktop PAI…");
        bg.execute(() -> {
            try {
                JSONObject b = new JSONObject();
                b.put("prompt", prompt);
                final JSONObject res = bridge.post("/api/mobile/images/generate", b);
                if (res.optBoolean("ok", false)) {
                    final Bitmap bmp = bridge.fetchImage(res.optString("url", ""));
                    ui.post(() -> {
                        activeBitmap = bmp;
                        activeImageCaption = prompt + " (" + res.optString("mode", "holo") + ")";
                        if ("images".equals(currentApp)) rebuildPanel();
                    });
                    fetchDesktopImagesAsync();
                }
            } catch (Exception e) {
                toast("Generate failed: " + e.getMessage());
            }
        });
    }

    // ── Messaging, Power, Media, Calls & Desktop Pairing ─────────────────────
    private void openMessagingApp(String platform, String receiver, String message) {
        try {
            if ("whatsapp".equals(platform)) {
                String digits = receiver.replaceAll("[^0-9]", "");
                if (!digits.isEmpty()) {
                    startActivity(new Intent(Intent.ACTION_VIEW,
                            Uri.parse("https://wa.me/" + digits + "?text=" + URLEncoder.encode(message, "UTF-8"))));
                    return;
                }
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.setPackage("com.whatsapp");
                send.putExtra(Intent.EXTRA_TEXT, message);
                startActivity(send);
            } else {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.setPackage("org.telegram.messenger");
                send.putExtra(Intent.EXTRA_TEXT, message);
                startActivity(send);
            }
        } catch (Exception e) {
            Intent fallback = new Intent(Intent.ACTION_SEND);
            fallback.setType("text/plain");
            fallback.putExtra(Intent.EXTRA_TEXT, message);
            startActivity(Intent.createChooser(fallback, "Send via"));
        }
    }

    private void sendViaDesktopMessage(final String platform, final String receiver, final String msg) {
        if (!store.isDesktopLinked()) {
            toast("Connect Desktop PAI first.");
            return;
        }
        if (receiver.isEmpty() || msg.isEmpty()) {
            toast("Enter receiver and message.");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Send via Desktop PAI?")
                .setMessage("Platform: " + platform + "\nTo: " + receiver + "\n\n" + msg)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Send", (d, w) -> bg.execute(() -> {
                    try {
                        JSONObject b = new JSONObject();
                        b.put("platform", platform);
                        b.put("receiver", receiver);
                        b.put("message", msg);
                        b.put("confirmed", true);
                        JSONObject res = bridge.post("/api/mobile/message", b);
                        toast(res.optString("result", "Sent."));
                    } catch (Exception e) {
                        toast("Send failed: " + e.getMessage());
                    }
                })).show();
    }

    private void showConnectDesktopDialog() {
        LinearLayout box = col();
        box.setPadding(dp(20), dp(10), dp(20), dp(4));
        final EditText urlIn = new EditText(this);
        urlIn.setHint("http://192.168.x.x:8000 (NOT localhost)");
        urlIn.setText(store.getDesktopUrl());
        urlIn.setSingleLine(true);
        box.addView(urlIn);
        final EditText keyIn = new EditText(this);
        keyIn.setHint("6-char key OR paste pai://connect link");
        keyIn.setSingleLine(true);
        box.addView(keyIn);
        Button testBtn = btn("TEST CONNECTION (PING)", 0xFF00D4FF, false);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(8);
        testBtn.setOnClickListener(v -> {
            final String u = urlIn.getText().toString().trim();
            if (u.toLowerCase(Locale.ROOT).contains("localhost") || u.contains("127.0.0.1")) {
                toast("On Android, localhost means your phone. Use your PC's Wi-Fi IP.");
                return;
            }
            if (u.isEmpty()) {
                toast("Enter your PC's Wi-Fi URL first.");
                return;
            }
            bg.execute(() -> {
                try {
                    JSONObject p = bridge.ping(u);
                    toast("PC reachable: " + p.optString("host", "PAI") + " (ok=" + p.optBoolean("ok", false) + ")");
                } catch (Exception e) {
                    toast("Unreachable (" + e.getMessage() + "). Check same Wi-Fi & Firewall.");
                }
            });
        });
        box.addView(testBtn, tlp);

        new AlertDialog.Builder(this)
                .setTitle("Connect to Desktop PAI (In-App)")
                .setMessage("Use your PC's Wi-Fi IP (not localhost) + the 6-char key printed by `python -m dashboard.mobile_api`.\nBoth devices must be on the same Wi-Fi.")
                .setView(box)
                .setNeutralButton("Disconnect", (d, w) -> {
                    store.setDesktopSession("", "", "");
                    updateDesktopPill();
                    toast("Disconnected.");
                })
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Connect", (d, w) -> {
                    String u = urlIn.getText().toString().trim();
                    String k = keyIn.getText().toString().trim();
                    if (k.toLowerCase(Locale.ROOT).startsWith("pai://connect")) {
                        Uri parsed = Uri.parse(k);
                        if (parsed.getQueryParameter("url") != null) u = parsed.getQueryParameter("url");
                        if (parsed.getQueryParameter("key") != null) k = parsed.getQueryParameter("key");
                    }
                    if (u.toLowerCase(Locale.ROOT).contains("localhost") || u.contains("127.0.0.1")) {
                        toast("On Android, localhost means your phone. Use your PC's Wi-Fi IP.");
                        return;
                    }
                    if (u.isEmpty() || k.isEmpty()) {
                        toast("Enter URL and key.");
                        return;
                    }
                    final String finalU = u;
                    final String finalK = k;
                    bg.execute(() -> {
                        try {
                            JSONObject res = bridge.login(finalU, finalK);
                            if (res.optBoolean("ok", false)) {
                                ui.post(() -> {
                                    updateDesktopPill();
                                    toast("Connected to Desktop PAI!");
                                    pingSavedDesktop();
                                    checkForUpdatesAsync(true);
                                    if (!currentApp.isEmpty()) rebuildPanel();
                                });
                            } else {
                                toast(res.optString("error", "Invalid or expired key (check matching server window)."));
                            }
                        } catch (Exception e) {
                            toast("Connect failed: " + e.getMessage());
                        }
                    });
                }).show();
    }

    private void checkForUpdatesAsync(final boolean silent) {
        if (updateBusy) return;
        updateBusy = true;
        updateStatus = store.isDesktopLinked() ? "Checking Desktop PAI for newer APK…" : "Checking GitHub Releases…";
        if ("pc".equals(currentApp)) rebuildPanel();
        final int myCode = AppUpdater.installedVersionCode(this);
        final String myName = AppUpdater.installedVersionName(this);

        bg.execute(() -> {
            AppUpdater.UpdateInfo info = null;
            String err = "";
            if (store.isDesktopLinked()) {
                try {
                    info = AppUpdater.checkDesktop(store, bridge, myCode, myName);
                } catch (Exception e) {
                    err = e.getMessage() == null ? "Desktop check failed" : e.getMessage();
                }
            }
            if (info == null) {
                try {
                    info = AppUpdater.checkGitHub(myName);
                } catch (Exception e) {
                    if (err.isEmpty()) err = e.getMessage() == null ? "GitHub check failed" : e.getMessage();
                }
            }
            final AppUpdater.UpdateInfo found = info;
            final String failMsg = err;
            ui.post(() -> {
                updateBusy = false;
                if (found == null) {
                    updateStatus = "Update check failed: " + failMsg;
                    if (!silent) toast(updateStatus);
                } else {
                    pendingUpdate = found;
                    String srcLbl = "desktop".equals(found.source) ? "Desktop PC (Wi-Fi)" : "GitHub Releases";
                    if (found.isNewer && found.hasDirectApk) {
                        updateStatus = "Update ready: v" + found.versionName + " from " + srcLbl + " · " + found.notes;
                        AlertReceiver.showNotification(MainActivity.this, 7701,
                                "PAI Update Ready: v" + found.versionName, "Tap to update directly from " + srcLbl);
                        showUpdatePromptDialog(found);
                    } else if (found.isNewer) {
                        updateStatus = "v" + found.versionName + " on GitHub has no raw .apk asset (zip only). Use Desktop Wi-Fi sync or attach .apk to release.";
                        if (!silent) toast(updateStatus);
                    } else {
                        updateStatus = "Up to date (latest v" + found.versionName + " on " + srcLbl + ").";
                        if (!silent) toast(updateStatus);
                    }
                }
                if ("pc".equals(currentApp)) rebuildPanel();
            });
        });
    }

    private void showUpdatePromptDialog(final AppUpdater.UpdateInfo info) {
        String src = "desktop".equals(info.source) ? "Desktop PAI over Wi-Fi" : "GitHub Releases";
        new AlertDialog.Builder(this)
                .setTitle("Update Available: v" + info.versionName)
                .setMessage("Ready to download & install directly from " + src + ".\n" + info.notes
                        + "\n\nNo browser or GitHub download needed.")
                .setNegativeButton("Later", null)
                .setPositiveButton("Update Now", (d, w) -> downloadAndInstallUpdate(info))
                .show();
    }

    private void downloadAndInstallUpdate(final AppUpdater.UpdateInfo info) {
        if (updateBusy) return;
        updateBusy = true;
        updateStatus = "Downloading v" + info.versionName + "… 0%";
        if ("pc".equals(currentApp)) rebuildPanel();
        bg.execute(() -> {
            try {
                AppUpdater.downloadAndVerify(MainActivity.this, info, new AppUpdater.ProgressCallback() {
                    private int lastPct = -1;
                    @Override
                    public void onProgress(final int pct, long doneBytes, long totalBytes) {
                        if (pct >= 0 && pct != lastPct && (pct % 10 == 0 || pct == 100)) {
                            lastPct = pct;
                            ui.post(() -> {
                                updateStatus = "Downloading v" + info.versionName + "… " + pct + "%";
                                if ("pc".equals(currentApp)) rebuildPanel();
                            });
                        }
                    }
                });
                ui.post(() -> {
                    updateBusy = false;
                    updateStatus = "Verified! Launching Android installer…";
                    boolean started = AppUpdater.launchInstall(MainActivity.this);
                    if (!started) {
                        updateStatus = "Enable 'Allow from this source', then tap INSTALL UPDATE again.";
                        toast(updateStatus);
                    }
                    if ("pc".equals(currentApp)) rebuildPanel();
                });
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? "Download failed" : e.getMessage();
                ui.post(() -> {
                    updateBusy = false;
                    updateStatus = "Update failed: " + msg;
                    toast(updateStatus);
                    if ("pc".equals(currentApp)) rebuildPanel();
                });
            }
        });
    }

    private void pingSavedDesktop() {
        bg.execute(() -> {
            try {
                JSONObject st = bridge.get("/api/mobile/status");
                JSONObject sys = st.optJSONObject("system");
                lastDesktopInfo = sys == null ? "Connected" :
                        ("CPU " + sys.optDouble("cpu_percent", 0) + "% · RAM " + sys.optDouble("ram_percent", 0)
                                + "% · Vapi " + (st.optBoolean("vapi_ready", false) ? "READY" : "OFF"));
                ui.post(() -> {
                    updateDesktopPill();
                    if ("pc".equals(currentApp)) rebuildPanel();
                });
            } catch (Exception e) {
                lastDesktopInfo = "Offline: " + e.getMessage();
                ui.post(() -> {
                    updateDesktopPill();
                    if ("pc".equals(currentApp)) rebuildPanel();
                });
            }
        });
    }

    private void confirmPowerAction(final String action) {
        if (!store.isDesktopLinked()) {
            toast("Connect Desktop PAI first.");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Confirm Desktop Action")
                .setMessage("Execute '" + action.toUpperCase(Locale.ROOT) + "' on your connected desktop PC?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Confirm", (d, w) -> bg.execute(() -> {
                    try {
                        JSONObject b = new JSONObject();
                        b.put("action", action);
                        b.put("confirmed", true);
                        JSONObject res = bridge.post("/api/mobile/power", b);
                        toast(res.optString("message", "Command sent."));
                    } catch (Exception e) {
                        toast("Power failed: " + e.getMessage());
                    }
                })).show();
    }

    private void sendMediaCommand(final String action) {
        if (store.isDesktopLinked()) {
            bg.execute(() -> {
                try {
                    JSONObject b = new JSONObject();
                    b.put("action", action);
                    bridge.post("/api/mobile/media", b);
                } catch (Exception e) {
                    toast("Media failed: " + e.getMessage());
                }
            });
            return;
        }
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        if ("vol_up".equals(action)) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI);
        else if ("vol_down".equals(action)) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
        else if ("mute".equals(action)) am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI);
        else {
            int kc = "next".equals(action) ? KeyEvent.KEYCODE_MEDIA_NEXT
                    : "prev".equals(action) ? KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    : KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, kc));
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, kc));
        }
    }

    private void confirmMakeCall(final String number) {
        if (number.isEmpty()) {
            toast("Enter phone number first.");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Place Call?")
                .setMessage("Call " + number + " from this phone?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Call", (d, w) -> {
                    if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE}, REQ_PERM_CALL);
                        startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + number)));
                        return;
                    }
                    startActivity(new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + number)));
                }).show();
    }

    private void confirmVapiCall(final String number, final String goal) {
        if (!store.isDesktopLinked()) {
            toast("Connect Desktop PAI to trigger Vapi AI calls.");
            return;
        }
        if (number.isEmpty() || goal.isEmpty()) {
            toast("Enter international number and call purpose.");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Confirm AI Call (Vapi)")
                .setMessage("PAI will request an AI call to " + number + ":\n\n" + goal + "\n\nRecipient consent required.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Request Call", (d, w) -> bg.execute(() -> {
                    try {
                        JSONObject b = new JSONObject();
                        b.put("number", number);
                        b.put("goal", goal);
                        b.put("confirmed", true);
                        JSONObject res = bridge.post("/api/mobile/call", b);
                        toast(res.optBoolean("ok", false) ? "AI Call ID: " + res.optString("call_id") : res.optString("error", "Call failed"));
                    } catch (Exception e) {
                        toast("AI call error: " + e.getMessage());
                    }
                })).show();
    }

    private void pickupRingingCall() {
        if (Build.VERSION.SDK_INT < 26) {
            toast("Pickup requires Android 8.0+.");
            return;
        }
        if (checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.READ_PHONE_STATE}, REQ_PERM_ANSWER);
            return;
        }
        TelecomManager tm = (TelecomManager) getSystemService(Context.TELECOM_SERVICE);
        if (tm != null) {
            tm.acceptRingingCall();
            toast("Accepting ringing call…");
        }
    }

    private void confirmHangupCall() {
        new AlertDialog.Builder(this)
                .setTitle("Hang Up Call?")
                .setMessage("End the active phone call now?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("End Call", (d, w) -> {
                    if (Build.VERSION.SDK_INT < 28) {
                        toast("Programmatic hangup requires Android 9+.");
                        return;
                    }
                    if (checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.ANSWER_PHONE_CALLS}, REQ_PERM_ANSWER);
                        return;
                    }
                    TelecomManager tm = (TelecomManager) getSystemService(Context.TELECOM_SERVICE);
                    if (tm != null) {
                        boolean ok = tm.endCall();
                        toast(ok ? "Call ended." : "No active call or restricted.");
                    }
                }).show();
    }

    private String readCallState() {
        try {
            TelephonyManager tm = (TelephonyManager) getSystemService(Context.TELEPHONY_SERVICE);
            if (tm == null) return "UNKNOWN";
            int st = tm.getCallState();
            if (st == TelephonyManager.CALL_STATE_RINGING) return "RINGING";
            if (st == TelephonyManager.CALL_STATE_OFFHOOK) return "IN CALL";
            return "IDLE";
        } catch (SecurityException e) {
            return "GRANT READ_PHONE_STATE";
        }
    }

    // ── Reminders (AlarmManager) ─────────────────────────────────────────────
    private void addReminder(String text, int delayMin) {
        long at = System.currentTimeMillis() + delayMin * 60_000L;
        String when = new SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(new Date(at));
        int id = (int) (System.currentTimeMillis() & 0x7FFFFFF);
        JSONArray arr = store.getArray("reminders");
        try {
            JSONObject r = new JSONObject();
            r.put("id", id);
            r.put("text", text);
            r.put("when", when);
            r.put("at", at);
            r.put("done", false);
            JSONArray na = new JSONArray();
            na.put(r);
            for (int i = 0; i < arr.length(); i++) na.put(arr.opt(i));
            store.putArray("reminders", na);
        } catch (Exception ignored) {
        }
        Intent intent = new Intent(this, AlertReceiver.class);
        intent.putExtra(AlertReceiver.EXTRA_TITLE, "PAI Reminder");
        intent.putExtra(AlertReceiver.EXTRA_BODY, text);
        intent.putExtra(AlertReceiver.EXTRA_ID, id);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent pi = PendingIntent.getBroadcast(this, id, intent, flags);
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            am.set(AlarmManager.RTC_WAKEUP, at, pi);
        }
        toast("Reminder set for " + when);
        rebuildPanel();
    }

    private void toggleReminder(int idx) {
        JSONArray arr = store.getArray("reminders");
        JSONObject o = arr.optJSONObject(idx);
        if (o != null) {
            try {
                o.put("done", !o.optBoolean("done", false));
                store.putArray("reminders", arr);
            } catch (Exception ignored) {
            }
        }
        rebuildPanel();
    }

    private void deleteReminder(int idx) {
        JSONArray arr = store.getArray("reminders");
        JSONArray na = new JSONArray();
        for (int i = 0; i < arr.length(); i++) if (i != idx) na.put(arr.opt(i));
        store.putArray("reminders", na);
        rebuildPanel();
    }

    // ── Installed apps + Voice NLU router ────────────────────────────────────
    private void loadInstalledAppsAsync() {
        bg.execute(() -> {
            PackageManager pm = getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN, null);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
            final List<AppEntry> out = new ArrayList<>();
            for (ResolveInfo ri : ris) {
                String lbl = ri.loadLabel(pm).toString();
                String pkg = ri.activityInfo.packageName;
                if (!pkg.equals(getPackageName())) out.add(new AppEntry(lbl, pkg));
            }
            Collections.sort(out, new Comparator<AppEntry>() {
                @Override
                public int compare(AppEntry a, AppEntry b) {
                    return a.label.compareToIgnoreCase(b.label);
                }
            });
            ui.post(() -> {
                installedApps = out;
                if ("apps".equals(currentApp)) rebuildPanel();
            });
        });
    }

    private void launchPackage(String pkg, String label) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) {
            startActivity(i);
            toast("Opening " + label);
        } else {
            toast("Cannot launch " + label);
        }
    }

    private void handleNaturalCommand(String raw) {
        askPaiEngine(raw);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK_IMAGE && res == RESULT_OK && data != null && data.getData() != null) {
            try {
                InputStream is = getContentResolver().openInputStream(data.getData());
                if (is != null) {
                    Bitmap bmp = BitmapFactory.decodeStream(is);
                    is.close();
                    activeBitmap = bmp;
                    activeImageCaption = "Phone photo loaded";
                    canvasView.openAppById("images");
                    rebuildPanel();
                }
            } catch (Exception e) {
                toast("Could not load photo.");
            }
        }
    }

    private void requestNotifPermIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_PERM_NOTIF);
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            if (req == REQ_PERM_LOC) fetchWeatherWithGps();
            else if (req == REQ_PERM_ANSWER) rebuildPanel();
            else if (req == REQ_PERM_AUDIO) {
                initHandsFreeVoice();
                scheduleListen(300L);
            }
        }
    }

    private int readBatteryPct() {
        Intent status = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (status == null) return 0;
        int lv = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int sc = status.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        return (lv < 0 || sc <= 0) ? 0 : Math.round(lv * 100f / sc);
    }

    private int readRamPct() {
        android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return 0;
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.totalMem <= 0 ? 0 : (int) Math.round((1.0 - (double) mi.availMem / (double) mi.totalMem) * 100.0);
    }
}
