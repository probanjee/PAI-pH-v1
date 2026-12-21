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
import android.text.InputType;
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
        avatar = new Avatar(); root.addView(avatar, -1, dp(210));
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
        Button aiCall = button("Prepare AI call"); root.addView(aiCall, -1, dp(48));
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
        aiCall.setOnClickListener(v -> prepareCall());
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
    private void prepareCall() {
        LinearLayout fields = column();
        fields.setPadding(dp(20), dp(8), dp(20), 0);
        EditText number = new EditText(this);
        number.setHint("Number, e.g. +15555550100");
        number.setInputType(InputType.TYPE_CLASS_PHONE);
        fields.addView(number);
        EditText goal = new EditText(this);
        goal.setHint("Call purpose");
        goal.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        goal.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(500)});
        fields.addView(goal);
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle("Prepare AI call")
            .setMessage("Share a request with the desktop launcher. This does not place a call.")
            .setView(fields).setNegativeButton("Cancel", null)
            .setPositiveButton("Share request", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String n = number.getText().toString().trim();
            String g = goal.getText().toString().trim();
            if (!n.matches("\\+[1-9]\\d{7,14}")) { number.setError("Enter an international number"); return; }
            if (g.isEmpty()) { goal.setError("Enter a purpose"); return; }
            org.json.JSONObject request = new org.json.JSONObject();
            try { request.put("number", n); request.put("goal", g); }
            catch (JSONException e) { return; }
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_TEXT, request.toString());
            startActivity(Intent.createChooser(share, "Share call request"));
            dialog.dismiss();
        }));
        dialog.show();
    }
    @Override protected void onDestroy() {
        if (speech != null) { speech.stop(); speech.shutdown(); }
        super.onDestroy();
    }
    private class Avatar extends View {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        String state = "Ready";
        Avatar() { super(MainActivity.this); }
        void ink(int color, float width) {
            p.setStyle(Paint.Style.STROKE); p.setColor(color); p.setStrokeWidth(width);
        }
        void ring(Canvas c, float r) { c.drawCircle(0,0,r,p); }
        void arc(Canvas c, float r, float start, float sweep) {
            c.drawArc(-r,-r,r,r,start,sweep,false,p);
        }
        void tick(Canvas c, float angle, float a, float b) {
            double t = Math.toRadians(angle);
            c.drawLine((float)Math.cos(t)*a,(float)Math.sin(t)*a,
                (float)Math.cos(t)*b,(float)Math.sin(t)*b,p);
        }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            c.drawColor(0xff020205);
            float phase = (android.os.SystemClock.uptimeMillis()%16000L)/16000f;
            float tilt = (float)Math.pow(Math.max(0, Math.sin((phase-.20)*Math.PI*2)), 2);
            float radius = Math.min(getHeight()*.40f, getWidth()*.32f);
            int save = c.save();
            c.translate(getWidth()/2f,getHeight()/2f);
            c.rotate(-26*tilt);
            c.scale(radius*(1-.35f*tilt),radius);
            int blue = state.equals("Thinking") ? 0xffffbd61 : state.equals("Speaking") ? 0xffffa45a : 0xff00d4ff;
            // Dotted halo and the separated rear dial.
            int rear = c.save();
            c.translate(.28f*tilt,-.10f*tilt);
            ink(0xff42677d,.008f); ring(c,1.08f);
            for (int i=0;i<180;i++) tick(c,i*2,1.09f,1.105f);
            ink(0xff80a8bc,.012f); ring(c,.99f);
            for (int i=0;i<120;i++) {
                ink(i%10==0 ? blue : 0xffa6c7d8,i%10==0 ? .023f : .009f);
                tick(c,i*3,.92f,i%10==0 ? .98f : .95f);
            }
            ink(blue,.026f); arc(c,1.015f,phase*360,42); arc(c,1.015f,phase*360+180,22);
            c.restoreToCount(rear);
            ink(0xff6c92aa,.009f); ring(c,.88f); ring(c,.83f);
            int dial = c.save(); c.rotate(phase*180);
            for (int i=0;i<144;i++) {
                ink(i%12==0 ? blue : 0xffc5e5f4,i%12==0 ? .014f : .006f);
                tick(c,i*2.5f,.84f,.875f);
            }
            c.restoreToCount(dial);
            ink(0xffd6ecf8,.022f);
            arc(c,.75f,8,64); arc(c,.75f,116,43); arc(c,.75f,192,71); arc(c,.75f,290,42);
            for (int i=0;i<4;i++) {
                int bracket = c.save(); c.rotate(45+i*90);
                ink(0xffd6ecf8,.025f);
                c.drawLine(.77f,-.06f,.88f,-.06f,p);
                c.drawLine(.77f,.02f,.88f,.02f,p);
                c.restoreToCount(bracket);
            }
            int core = c.save(); c.rotate(-phase*360);
            ink(blue,.065f); p.setAlpha(65); ring(c,.52f); ring(c,.45f);
            ink(blue,.018f); ring(c,.52f); ring(c,.45f);
            ink(0xffb9f4ff,.008f);
            for (int i=0;i<96;i++) tick(c,i*3.75f,.55f,i%4==0 ? .63f : .59f);
            ink(blue,.014f); arc(c,.67f,0,110); arc(c,.67f,145,95); arc(c,.67f,265,65);
            c.restoreToCount(core);
            ink(0xff6cb5cc,.006f); ring(c,.34f);
            c.drawLine(-.4f,0,-.29f,0,p); c.drawLine(.29f,0,.4f,0,p);
            c.drawLine(0,-.4f,0,-.29f,p); c.drawLine(0,.29f,0,.4f,p);
            p.setStyle(Paint.Style.FILL); p.setColor(0xffe8faff);
            p.setTypeface(Typeface.MONOSPACE); p.setTextAlign(Paint.Align.CENTER); p.setTextSize(.15f);
            c.drawText("P.A.I.",0,.05f,p);
            p.setTextSize(.052f); p.setColor(blue); c.drawText("CORE 01",0,.23f,p);
            c.restoreToCount(save);
            if (isShown()) postInvalidateDelayed(33);
        }
    }
}
