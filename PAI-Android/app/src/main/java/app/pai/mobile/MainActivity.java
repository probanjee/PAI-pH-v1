package app.pai.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONException;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int BG = 0xff09111e, PANEL = 0xff142238, CYAN = 0xff65e8ff;
    private static final int TEXT = 0xffe0f0ff, MUTED = 0xff9fb4cb, SPEECH = 41;
    private LinearLayout messages;
    private ScrollView scroll;
    private EditText input;
    private TextView status;
    private Avatar avatar;
    private SharedPreferences prefs;
    private TextToSpeech speech;
    private boolean speechReady, voiceOutput;
    private JSONArray history;

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    private GradientDrawable rounded(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radius)); return g;
    }
    private TextView label(String value, int size, int color) {
        TextView v = new TextView(this); v.setText(value); v.setTextSize(size);
        v.setTextColor(color); return v;
    }
    private LinearLayout column() {
        LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); return v;
    }
    private Button button(String text) {
        Button b = new Button(this); b.setText(text); b.setTextColor(TEXT);
        b.setBackground(rounded(PANEL, 14)); b.setAllCaps(false); return b;
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        prefs = getSharedPreferences("pai", MODE_PRIVATE);
        voiceOutput = prefs.getBoolean("voiceOutput", false);
        try { history = new JSONArray(prefs.getString("history", "[]")); }
        catch (JSONException e) { history = new JSONArray(); }
        LinearLayout root = column(); root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(10), dp(16), dp(10)); root.setFocusableInTouchMode(true);
        LinearLayout header = new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label("P A I  /  MOBILE", 19, CYAN);
        title.setTypeface(Typeface.DEFAULT_BOLD); header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button settings = button("Settings"); header.addView(settings);
        root.addView(header);
        avatar = new Avatar(); root.addView(avatar, -1, dp(150));
        status = label("●  Ready", 14, CYAN); status.setGravity(Gravity.CENTER);
        root.addView(status, -1, dp(28));
        scroll = new ScrollView(this); messages = column();
        messages.setPadding(0, dp(8), 0, dp(8)); scroll.addView(messages);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout compose = new LinearLayout(this); compose.setGravity(Gravity.CENTER_VERTICAL);
        input = new EditText(this); input.setHint("Message PAI"); input.setHintTextColor(MUTED);
        input.setTextColor(TEXT); input.setSingleLine(true); input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setPadding(dp(12), 0, dp(12), 0); input.setBackground(rounded(PANEL, 14));
        compose.addView(input, new LinearLayout.LayoutParams(0, dp(48), 1));
        Button send = button("Send"); compose.addView(send);
        root.addView(compose);
        Button mic = button("🎙  Speak"); root.addView(mic, -1, dp(48));
        setContentView(root);
        if (history.length() == 0) bubble("PAI", "Welcome. Try ‘help’, ‘time’, ‘date’ or ‘note: your text’.", false);
        for (int i = 0; i < history.length(); i++) {
            org.json.JSONObject item = history.optJSONObject(i);
            if (item != null) bubble(item.optString("role"), item.optString("text"), item.optString("role").equals("You"));
        }
        send.setOnClickListener(v -> submit(input.getText().toString()));
        input.setOnEditorActionListener((v, action, event) -> {
            if (action == EditorInfo.IME_ACTION_SEND) { submit(input.getText().toString()); return true; }
            return false;
        });
        mic.setOnClickListener(v -> listen());
        settings.setOnClickListener(v -> showSettings());
        speech = new TextToSpeech(this, code -> speechReady = code == TextToSpeech.SUCCESS);
    }
    private void bubble(String role, String text, boolean mine) {
        TextView row = label(role + "\n" + text, 16, TEXT);
        row.setPadding(dp(14), dp(10), dp(14), dp(10));
        row.setBackground(rounded(mine ? 0xff20354d : PANEL, 14));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(mine ? dp(28) : 0, dp(4), mine ? 0 : dp(28), dp(4));
        messages.addView(row, p); scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }
    private void remember(String role, String text) {
        org.json.JSONObject item = new org.json.JSONObject();
        try { item.put("role", role); item.put("text", text); history.put(item); }
        catch (JSONException ignored) { }
        while (history.length() > 200) history.remove(0);
        prefs.edit().putString("history", history.toString()).apply();
        bubble(role, text, role.equals("You"));
    }
    private void submit(String raw) {
        String s = raw.trim(); if (s.isEmpty()) return;
        input.setText(""); remember("You", s); setState("Thinking");
        input.postDelayed(() -> {
            String response = answer(s); remember("PAI", response);
            if (voiceOutput && speechReady) {
                setState("Speaking");
                speech.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
                    public void onStart(String id) { }
                    public void onDone(String id) { runOnUiThread(() -> setState("Ready")); }
                    public void onError(String id) { runOnUiThread(() -> setState("Ready")); }
                });
                speech.speak(response, TextToSpeech.QUEUE_FLUSH, null, "pai");
            } else setState("Ready");
        }, 250);
    }
    private String answer(String s) {
        String q = s.toLowerCase(Locale.ROOT);
        if (q.equals("help")) return "Local commands are time, date, note: your text, and notes.";
        if (q.equals("time") || q.equals("what time is it")) return DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date());
        if (q.equals("date") || q.equals("today")) return DateFormat.getDateInstance(DateFormat.FULL).format(new Date());
        if (q.startsWith("note:") && s.length() > 5) {
            String note = s.substring(5).trim(); if (note.isEmpty()) return "Add text after note:.";
            String old = prefs.getString("notes", "");
            prefs.edit().putString("notes", old.isEmpty() ? note : old + "\n" + note).apply();
            return "Note saved.";
        }
        if (q.equals("notes")) {
            String notes = prefs.getString("notes", ""); return notes.isEmpty() ? "No notes saved yet." : notes;
        }
        return "This preview supports local commands. Type help to see them. AI conversation is planned for a later build.";
    }
    private void setState(String state) {
        status.setText("●  " + state); avatar.state = state; avatar.invalidate();
    }
    private void listen() {
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to PAI");
        try { setState("Listening"); startActivityForResult(i, SPEECH); }
        catch (android.content.ActivityNotFoundException e) {
            setState("Ready"); Toast.makeText(this, "No speech recognition app available.", Toast.LENGTH_LONG).show();
        }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == SPEECH) {
            setState("Ready");
            if (result == RESULT_OK && data != null) {
                ArrayList<String> matches = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (matches != null && !matches.isEmpty()) submit(matches.get(0));
            }
        }
    }
    private void showSettings() {
        new AlertDialog.Builder(this).setTitle("PAI settings")
            .setMultiChoiceItems(new String[]{"Speak replies"}, new boolean[]{voiceOutput}, (d, which, checked) -> {
                voiceOutput = checked; prefs.edit().putBoolean("voiceOutput", checked).apply();
                if (!checked && speech != null) speech.stop();
            })
            .setNeutralButton("Clear history", (d, w) -> new AlertDialog.Builder(this)
                .setMessage("Clear conversation history? Saved notes remain.")
                .setNegativeButton("Cancel", null).setPositiveButton("Clear", (a, b) -> {
                    history = new JSONArray(); prefs.edit().remove("history").apply(); messages.removeAllViews();
                }).show())
            .setPositiveButton("Done", null).show();
    }
    @Override protected void onDestroy() {
        if (speech != null) { speech.stop(); speech.shutdown(); }
        super.onDestroy();
    }
    private class Avatar extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        String state = "Ready";
        Avatar() { super(MainActivity.this); }
        void line(Canvas c, float x, float y, float a, float b) { c.drawLine(x,y,a,b,p); }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float cx = getWidth()/2f, cy = getHeight()/2f;
            float r = Math.min(getHeight()*0.43f, getWidth()*0.23f);
            int glow = state.equals("Thinking") ? 0xffffc66d : state.equals("Speaking") ? 0xffffa75f : CYAN;
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1)); p.setColor(0xff24546c);
            c.drawCircle(cx, cy, r*1.12f, p); c.drawCircle(cx, cy, r*1.23f, p);
            p.setColor(glow); p.setAlpha(210);
            Path face = new Path(); face.moveTo(cx, cy-r);
            face.lineTo(cx+r*.72f,cy-r*.57f); face.lineTo(cx+r*.67f,cy+r*.35f);
            face.lineTo(cx+r*.3f,cy+r*.82f); face.lineTo(cx,cy+r);
            face.lineTo(cx-r*.3f,cy+r*.82f); face.lineTo(cx-r*.67f,cy+r*.35f);
            face.lineTo(cx-r*.72f,cy-r*.57f); face.close(); c.drawPath(face,p);
            line(c,cx,cy-r,cx,cy+r*.4f);
            for (int sign : new int[]{-1,1}) {
                float d = sign*r;
                line(c,cx,cy-r*.62f,cx+d*.72f,cy-r*.57f);
                line(c,cx+d*.72f,cy-r*.57f,cx,cy-r*.15f);
                line(c,cx+d*.63f,cy-r*.2f,cx+d*.18f,cy-r*.06f);
                line(c,cx+d*.18f,cy-r*.06f,cx+d*.5f,cy+r*.03f);
                line(c,cx+d*.5f,cy+r*.03f,cx+d*.63f,cy-r*.2f);
                line(c,cx+d*.67f,cy+r*.2f,cx,cy+r*.43f);
                line(c,cx+d*.35f,cy+r*.58f,cx,cy+r*.65f);
                p.setStyle(Paint.Style.FILL); c.drawCircle(cx+d*.43f,cy-r*.10f,dp(2),p);
                p.setStyle(Paint.Style.STROKE);
            }
            float phase = (android.os.SystemClock.uptimeMillis()%6000L)/6000f;
            p.setColor(glow); p.setAlpha(180);
            c.drawArc(cx-r*1.23f,cy-r*1.23f,cx+r*1.23f,cy+r*1.23f,phase*360,32,false,p);
            for (int n=-9;n<=9;n++) {
                float x = cx+n*r*.19f;
                if (Math.abs(n)<7) continue;
                float h = r*(.07f+.12f*(float)Math.abs(Math.sin(phase*12+n)));
                line(c,x,cy-h,x,cy+h);
            }
            if (isShown()) postInvalidateDelayed(33);
        }
    }
}
