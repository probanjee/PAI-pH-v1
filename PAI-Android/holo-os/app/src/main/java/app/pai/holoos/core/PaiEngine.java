package app.pai.holoos.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.pai.holoos.actions.NetServices;

/**
 * Compact PAI Engine for Android — matches laptop PAI's persona, memory, and
 * real multi-turn tool calling:
 *   1. Desktop PAI Gemini engine (/api/mobile/chat) when paired (no phone key needed!)
 *   2. Direct on-device Gemini REST API with real functionDeclarations & fallback ladder
 *      when the user provides their own Gemini API key (stored locally in SharedPreferences).
 */
public final class PaiEngine {
    public interface ToolExecutor {
        String execute(String toolName, JSONObject args);
    }

    public static final class EngineReply {
        public final String text;
        public final String engineTag;
        public final String toolsUsed;

        EngineReply(String text, String engineTag, String toolsUsed) {
            this.text = text;
            this.engineTag = engineTag;
            this.toolsUsed = toolsUsed;
        }
    }

    private static final String[] GEMINI_MODELS = {
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.0-flash"
    };

    private static final Pattern ACTION_TAG = Pattern.compile("\\[\\[ACTION:([^\\]]+)\\]\\]");

    private PaiEngine() {
    }

    public static String systemInstruction(LocalStore store, String deviceContext) {
        JSONObject mem = store.getObject("pai_memory");
        StringBuilder sb = new StringBuilder();
        sb.append("You are PAI (Practical Assistant Inside, also known as Prosenjit), created by Prosun Banerjee (probanjee), ");
        sb.append("running directly on the user's Android phone in compact OS mode. ");
        sb.append("Tone: calm, direct, experienced operator. Concrete facts over adjectives. Concise for mobile screens. ");
        sb.append("Match the user's language. When a tool can actually perform the request, CALL IT instead of only describing it. ");
        sb.append("Never claim you sent a message, placed a call, or shut down a PC unless the user explicitly confirms.\n");
        if (mem.length() > 0) {
            sb.append("[SAVED USER MEMORY] ").append(mem.toString()).append('\n');
        }
        if (deviceContext != null && !deviceContext.isEmpty()) {
            sb.append("[LIVE PHONE CONTEXT] ").append(deviceContext).append('\n');
        }
        return sb.toString();
    }

    public static EngineReply ask(LocalStore store, DesktopBridge bridge, String userText,
                                  JSONArray history, String deviceContext, ToolExecutor executor) throws Exception {
        // 1. Prefer Desktop PAI Engine when paired (reuses PC's Gemini key + PC memory)
        if (store.isDesktopLinked()) {
            try {
                JSONObject req = new JSONObject();
                req.put("message", userText);
                req.put("history", trimHistory(history, 10));
                req.put("device_context", deviceContext == null ? "" : deviceContext);
                JSONObject res = bridge.post("/api/mobile/chat", req);
                if (res.optBoolean("ok", false)) {
                    String raw = res.optString("reply", "").trim();
                    return handleInlineActionTag(raw, "DESKTOP PAI", executor);
                }
            } catch (Exception ignored) {
                // Fall through to on-device Gemini key if configured.
            }
        }

        // 2. Direct on-device Gemini with real function calling
        String apiKey = store.getString("gemini_api_key", "").trim();
        if (apiKey.isEmpty()) {
            throw new IllegalStateException("NO_KEY");
        }
        return runOnDeviceGemini(apiKey, store, userText, history, deviceContext, executor);
    }

    private static EngineReply handleInlineActionTag(String raw, String engineTag, ToolExecutor executor) {
        String toolsUsed = "";
        Matcher m = ACTION_TAG.matcher(raw);
        StringBuffer clean = new StringBuffer();
        while (m.find()) {
            String spec = m.group(1);
            m.appendReplacement(clean, "");
            if (spec != null && !spec.trim().isEmpty()) {
                String[] parts = spec.split("\\|");
                String cmd = parts[0].trim().toLowerCase();
                try {
                    JSONObject args = new JSONObject();
                    String mapped = "";
                    if ("weather".equals(cmd)) {
                        mapped = "get_weather";
                        if (parts.length > 1) args.put("city", parts[1].trim());
                    } else if ("search".equals(cmd)) {
                        mapped = "web_search";
                        if (parts.length > 1) args.put("query", parts[1].trim());
                        args.put("mode", parts.length > 2 ? parts[2].trim() : "general");
                    } else if ("open_app".equals(cmd)) {
                        mapped = "open_android_app";
                        if (parts.length > 1) args.put("app_name", parts[1].trim());
                    } else if ("reminder".equals(cmd)) {
                        mapped = "set_reminder";
                        if (parts.length > 1) args.put("text", parts[1].trim());
                        if (parts.length > 2) args.put("minutes", parseSafeInt(parts[2].trim(), 15));
                    } else if ("flights".equals(cmd)) {
                        mapped = "search_flights";
                        if (parts.length > 1) args.put("origin", parts[1].trim());
                        if (parts.length > 2) args.put("destination", parts[2].trim());
                        if (parts.length > 3) args.put("date", parts[3].trim());
                    } else if ("leetcode".equals(cmd)) {
                        mapped = "fetch_leetcode";
                        args.put("query", parts.length > 1 ? parts[1].trim() : "daily");
                    } else if ("media".equals(cmd)) {
                        mapped = "media_control";
                        args.put("action", parts.length > 1 ? parts[1].trim() : "play_pause");
                    } else if ("image".equals(cmd)) {
                        mapped = "generate_image";
                        if (parts.length > 1) args.put("prompt", parts[1].trim());
                    } else if ("memory".equals(cmd) && parts.length > 2) {
                        mapped = "save_memory";
                        args.put("key", parts[1].trim());
                        args.put("value", parts[2].trim());
                    } else if ("message".equals(cmd) && parts.length > 3) {
                        mapped = "draft_message";
                        args.put("platform", parts[1].trim());
                        args.put("receiver", parts[2].trim());
                        args.put("message", parts[3].trim());
                    } else if ("brief".equals(cmd)) {
                        mapped = "open_brief";
                    }
                    if (!mapped.isEmpty() && executor != null) {
                        String toolOut = executor.execute(mapped, args);
                        toolsUsed = toolsUsed.isEmpty() ? mapped : toolsUsed + ", " + mapped;
                        if (toolOut != null && !toolOut.isEmpty()) {
                            clean.append("\n[").append(toolOut).append("]");
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        }
        m.appendTail(clean);
        return new EngineReply(clean.toString().trim(), engineTag, toolsUsed);
    }

    private static EngineReply runOnDeviceGemini(String apiKey, LocalStore store, String userText,
                                                 JSONArray history, String deviceContext,
                                                 ToolExecutor executor) throws Exception {
        JSONArray contents = new JSONArray();
        JSONArray trimmed = trimHistory(history, 10);
        for (int i = 0; i < trimmed.length(); i++) {
            JSONObject h = trimmed.optJSONObject(i);
            if (h == null) continue;
            String role = "pai".equalsIgnoreCase(h.optString("role")) ? "model" : "user";
            String txt = h.optString("text", "").trim();
            if (txt.isEmpty()) continue;
            JSONObject part = new JSONObject().put("text", txt);
            contents.put(new JSONObject().put("role", role).put("parts", new JSONArray().put(part)));
        }
        contents.put(new JSONObject()
                .put("role", "user")
                .put("parts", new JSONArray().put(new JSONObject().put("text", userText))));

        JSONObject sysInst = new JSONObject()
                .put("parts", new JSONArray().put(new JSONObject().put("text", systemInstruction(store, deviceContext))));
        JSONArray tools = buildToolsDeclaration();

        StringBuilder toolsLog = new StringBuilder();
        Exception lastErr = null;
        String activeModel = GEMINI_MODELS[0];

        // Up to 3 tool-calling rounds (matching laptop PAI agent loop)
        for (int round = 0; round < 3; round++) {
            JSONObject payload = new JSONObject()
                    .put("systemInstruction", sysInst)
                    .put("contents", contents)
                    .put("tools", tools);

            JSONObject resp = null;
            for (String model : GEMINI_MODELS) {
                try {
                    String url = "https://generativelanguage.googleapis.com/v1beta/models/"
                            + model + ":generateContent?key=" + java.net.URLEncoder.encode(apiKey, "UTF-8");
                    String raw = NetServices.httpPostJson(url, payload.toString());
                    resp = new JSONObject(raw);
                    activeModel = model;
                    break;
                } catch (Exception e) {
                    lastErr = e;
                }
            }
            if (resp == null) {
                throw lastErr != null ? lastErr : new RuntimeException("Gemini request failed.");
            }

            JSONArray cands = resp.optJSONArray("candidates");
            if (cands == null || cands.length() == 0) {
                return new EngineReply("No response returned by Gemini.", activeModel, toolsLog.toString());
            }
            JSONObject content = cands.getJSONObject(0).optJSONObject("content");
            if (content == null) break;
            JSONArray parts = content.optJSONArray("parts");
            if (parts == null || parts.length() == 0) break;

            JSONArray fnCalls = new JSONArray();
            StringBuilder textOut = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                JSONObject p = parts.getJSONObject(i);
                if (p.has("functionCall")) fnCalls.put(p.getJSONObject("functionCall"));
                else if (p.has("text")) textOut.append(p.optString("text", ""));
            }

            if (fnCalls.length() == 0) {
                return new EngineReply(textOut.toString().trim(), activeModel, toolsLog.toString());
            }

            // Append model's tool request and execute each real tool on Android
            contents.put(new JSONObject().put("role", "model").put("parts", parts));
            JSONArray fnResponses = new JSONArray();
            for (int i = 0; i < fnCalls.length(); i++) {
                JSONObject fc = fnCalls.getJSONObject(i);
                String name = fc.optString("name", "");
                JSONObject args = fc.optJSONObject("args");
                if (args == null) args = new JSONObject();
                if (toolsLog.length() > 0) toolsLog.append(", ");
                toolsLog.append(name);
                String result = executor != null ? executor.execute(name, args) : "Tool unavailable";
                fnResponses.put(new JSONObject().put("functionResponse", new JSONObject()
                        .put("name", name)
                        .put("response", new JSONObject().put("result", result == null ? "done" : result))));
            }
            contents.put(new JSONObject().put("role", "user").put("parts", fnResponses));
        }

        return new EngineReply("Completed requested action.", activeModel, toolsLog.toString());
    }

    private static JSONArray buildToolsDeclaration() throws Exception {
        JSONArray decls = new JSONArray();
        decls.put(tool("open_android_app", "Launch any installed app on the Android phone.",
                props("app_name", "STRING", "Name of app such as YouTube, Spotify, Camera, WhatsApp"), req("app_name")));
        decls.put(tool("get_weather", "Get live GPS or city weather and severe alerts.",
                props("city", "STRING", "City name or blank for phone GPS"), new JSONArray()));
        decls.put(tool("web_search", "Search the web (general, news, or deep).",
                new JSONObject()
                        .put("query", new JSONObject().put("type", "STRING").put("description", "Search query"))
                        .put("mode", new JSONObject().put("type", "STRING").put("description", "general, news, or deep")),
                req("query")));
        decls.put(tool("set_reminder", "Set a real timed Android notification reminder.",
                new JSONObject()
                        .put("text", new JSONObject().put("type", "STRING").put("description", "Reminder text"))
                        .put("minutes", new JSONObject().put("type", "INTEGER").put("description", "Minutes from now")),
                req("text")));
        decls.put(tool("draft_message", "Draft a WhatsApp or Telegram message (opens app for user review).",
                new JSONObject()
                        .put("platform", new JSONObject().put("type", "STRING").put("description", "whatsapp or telegram"))
                        .put("receiver", new JSONObject().put("type", "STRING").put("description", "Phone number or contact"))
                        .put("message", new JSONObject().put("type", "STRING").put("description", "Message text")),
                new JSONArray().put("platform").put("message")));
        decls.put(tool("search_flights", "Build real flight comparison links (Google Flights / Skyscanner).",
                new JSONObject()
                        .put("origin", new JSONObject().put("type", "STRING").put("description", "Origin IATA code e.g. DEL"))
                        .put("destination", new JSONObject().put("type", "STRING").put("description", "Dest IATA code e.g. BOM"))
                        .put("date", new JSONObject().put("type", "STRING").put("description", "YYYY-MM-DD")),
                new JSONArray().put("origin").put("destination")));
        decls.put(tool("fetch_leetcode", "Fetch real LeetCode daily or search problems.",
                props("query", "STRING", "daily or keyword"), new JSONArray()));
        decls.put(tool("save_memory", "Remember a personal fact about the user across sessions.",
                new JSONObject()
                        .put("key", new JSONObject().put("type", "STRING").put("description", "Short key"))
                        .put("value", new JSONObject().put("type", "STRING").put("description", "Fact value")),
                new JSONArray().put("key").put("value")));
        decls.put(tool("get_device_status", "Read real phone battery, RAM, call state, and desktop link status.",
                new JSONObject(), new JSONArray()));
        decls.put(tool("media_control", "Control playback: play_pause, next, prev, vol_up, vol_down, mute.",
                props("action", "STRING", "Playback action"), req("action")));
        decls.put(tool("generate_image", "Generate an image on Desktop PAI HoloStudio.",
                props("prompt", "STRING", "Image prompt"), req("prompt")));
        decls.put(tool("check_monitors", "Check monitored news topics for new headline alerts.",
                new JSONObject(), new JSONArray()));
        return new JSONArray().put(new JSONObject().put("functionDeclarations", decls));
    }

    private static JSONObject tool(String name, String desc, JSONObject properties, JSONArray required) throws Exception {
        JSONObject params = new JSONObject().put("type", "OBJECT").put("properties", properties);
        if (required.length() > 0) params.put("required", required);
        return new JSONObject().put("name", name).put("description", desc).put("parameters", params);
    }

    private static JSONObject props(String k, String type, String desc) throws Exception {
        return new JSONObject().put(k, new JSONObject().put("type", type).put("description", desc));
    }

    private static JSONArray req(String k) {
        return new JSONArray().put(k);
    }

    private static JSONArray trimHistory(JSONArray src, int max) {
        JSONArray out = new JSONArray();
        if (src == null) return out;
        int start = Math.max(0, src.length() - max);
        for (int i = start; i < src.length(); i++) out.put(src.opt(i));
        return out;
    }

    private static int parseSafeInt(String s, int def) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
