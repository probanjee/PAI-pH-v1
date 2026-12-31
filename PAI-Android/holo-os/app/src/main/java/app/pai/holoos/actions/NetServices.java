package app.pai.holoos.actions;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Real standalone network services (zero mock data). Works directly on Android
 * even when Desktop PAI is offline; seamlessly upgraded when DesktopBridge is linked.
 */
public final class NetServices {
    private static final String UA = "PAI-CompactOS-Android/1.0";

    private NetServices() {
    }

    public static String describeWmo(int code) {
        if (code == 0) return "Clear sky";
        if (code == 1) return "Mainly clear";
        if (code == 2) return "Partly cloudy";
        if (code == 3) return "Overcast";
        if (code == 45 || code == 48) return "Fog";
        if (code >= 51 && code <= 57) return "Drizzle";
        if (code == 61 || code == 63) return "Rain";
        if (code == 65 || code == 67) return "Heavy rain";
        if (code >= 71 && code <= 77) return "Snow";
        if (code == 80 || code == 81) return "Rain showers";
        if (code == 82) return "Violent showers";
        if (code == 85 || code == 86) return "Snow showers";
        if (code == 95) return "Thunderstorm";
        if (code == 96 || code == 99) return "Thunderstorm + hail";
        return "Code " + code;
    }

    public static JSONObject fetchWeather(Double lat, Double lon, String cityQuery) throws Exception {
        String place = (cityQuery == null || cityQuery.trim().isEmpty()) ? "GPS Location" : cityQuery.trim();
        double fLat;
        double fLon;
        if (lat != null && lon != null) {
            fLat = lat;
            fLon = lon;
        } else {
            String q = URLEncoder.encode(place, "UTF-8");
            String geoJson = httpGet("https://geocoding-api.open-meteo.com/v1/search?count=1&name=" + q);
            JSONObject geo = new JSONObject(geoJson);
            JSONArray results = geo.optJSONArray("results");
            if (results == null || results.length() == 0) {
                throw new IllegalArgumentException("City not found: " + place);
            }
            JSONObject first = results.getJSONObject(0);
            fLat = first.getDouble("latitude");
            fLon = first.getDouble("longitude");
            String admin = first.optString("admin1", "");
            String country = first.optString("country", "");
            place = first.optString("name", place)
                    + (admin.isEmpty() ? "" : ", " + admin)
                    + (country.isEmpty() ? "" : " · " + country);
        }

        String url = "https://api.open-meteo.com/v1/forecast?latitude=" + fLat
                + "&longitude=" + fLon
                + "&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,weather_code,wind_speed_10m"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"
                + "&timezone=auto&forecast_days=5";
        JSONObject data = new JSONObject(httpGet(url));
        JSONObject cur = data.optJSONObject("current");
        JSONObject daily = data.optJSONObject("daily");

        JSONArray alerts = new JSONArray();
        if (cur != null) {
            int code = cur.optInt("weather_code", -1);
            double wind = cur.optDouble("wind_speed_10m", 0);
            double temp = cur.optDouble("temperature_2m", 20);
            if (code == 95 || code == 96 || code == 99) alerts.put("Thunderstorm / Hail Alert — stay indoors.");
            else if (code == 65 || code == 67 || code == 82) alerts.put("Heavy Rain / Flash Flood Advisory.");
            else if (code == 75 || code == 86) alerts.put("Heavy Snow Warning.");
            if (wind >= 50) alerts.put("High Wind Warning (" + Math.round(wind) + " km/h).");
            if (temp >= 40) alerts.put("Extreme Heat Alert (" + temp + "°C).");
            else if (temp <= 0) alerts.put("Freeze Advisory (" + temp + "°C).");
        }
        if (daily != null) {
            JSONArray dCodes = daily.optJSONArray("weather_code");
            if (dCodes != null) {
                for (int i = 0; i < Math.min(2, dCodes.length()); i++) {
                    int dc = dCodes.optInt(i, -1);
                    if (dc == 95 || dc == 96 || dc == 99) {
                        alerts.put("Storm forecast within 48 hours.");
                        break;
                    }
                }
            }
        }

        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("place", place);
        out.put("lat", fLat);
        out.put("lon", fLon);
        out.put("current", cur == null ? new JSONObject() : cur);
        out.put("daily", daily == null ? new JSONObject() : daily);
        out.put("alerts", alerts);
        return out;
    }

    public static List<JSONObject> fetchGoogleNewsRss(String query, int maxItems) throws Exception {
        String url;
        if (query == null || query.trim().isEmpty()) {
            url = "https://news.google.com/rss?hl=en-IN&gl=IN&ceid=IN:en";
        } else {
            url = "https://news.google.com/rss/search?q=" + URLEncoder.encode(query.trim(), "UTF-8")
                    + "&hl=en-IN&gl=IN&ceid=IN:en";
        }
        String xml = httpGet(url);
        List<JSONObject> out = new ArrayList<>();
        XmlPullParserFactory f = XmlPullParserFactory.newInstance();
        XmlPullParser p = f.newPullParser();
        p.setInput(new StringReader(xml));
        boolean inItem = false;
        String title = "", link = "", source = "", pubDate = "";
        int ev = p.getEventType();
        while (ev != XmlPullParser.END_DOCUMENT && out.size() < maxItems) {
            if (ev == XmlPullParser.START_TAG) {
                String tag = p.getName();
                if ("item".equals(tag)) {
                    inItem = true;
                    title = "";
                    link = "";
                    source = "";
                    pubDate = "";
                } else if (inItem && "title".equals(tag)) {
                    title = p.nextText();
                } else if (inItem && "link".equals(tag)) {
                    link = p.nextText();
                } else if (inItem && "source".equals(tag)) {
                    source = p.nextText();
                } else if (inItem && "pubDate".equals(tag)) {
                    pubDate = p.nextText();
                }
            } else if (ev == XmlPullParser.END_TAG && "item".equals(p.getName())) {
                inItem = false;
                if (!title.isEmpty()) {
                    JSONObject o = new JSONObject();
                    o.put("title", title.trim());
                    o.put("url", link.trim());
                    o.put("source", source.trim());
                    o.put("snippet", pubDate.trim());
                    out.add(o);
                }
            }
            ev = p.next();
        }
        return out;
    }

    public static JSONObject searchWebStandalone(String query, String mode) throws Exception {
        JSONArray results = new JSONArray();
        String summary = "";
        if ("news".equals(mode)) {
            for (JSONObject item : fetchGoogleNewsRss(query, 8)) results.put(item);
        } else {
            String enc = URLEncoder.encode(query.trim(), "UTF-8");
            try {
                String ddgRaw = httpGet("https://api.duckduckgo.com/?q=" + enc + "&format=json&no_html=1&skip_disambig=1");
                JSONObject ddg = new JSONObject(ddgRaw);
                summary = ddg.optString("AbstractText", "").trim();
                String absUrl = ddg.optString("AbstractURL", "").trim();
                if (!summary.isEmpty()) {
                    JSONObject top = new JSONObject();
                    top.put("title", ddg.optString("Heading", query));
                    top.put("snippet", summary);
                    top.put("url", absUrl.isEmpty() ? "https://www.google.com/search?q=" + enc : absUrl);
                    top.put("source", ddg.optString("AbstractSource", "DuckDuckGo"));
                    results.put(top);
                }
                JSONArray related = ddg.optJSONArray("RelatedTopics");
                if (related != null) {
                    for (int i = 0; i < related.length() && results.length() < 6; i++) {
                        JSONObject rt = related.optJSONObject(i);
                        if (rt != null && rt.has("Text") && rt.has("FirstURL")) {
                            JSONObject r = new JSONObject();
                            String t = rt.optString("Text", "");
                            r.put("title", t.length() > 72 ? t.substring(0, 72) + "…" : t);
                            r.put("snippet", t);
                            r.put("url", rt.optString("FirstURL", ""));
                            r.put("source", "Instant Answer");
                            results.put(r);
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            // Supplement with live news/web entries for deep & general queries
            try {
                for (JSONObject item : fetchGoogleNewsRss(query, "deep".equals(mode) ? 6 : 4)) {
                    results.put(item);
                }
            } catch (Exception ignored) {
            }
        }
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("mode", mode);
        out.put("summary", summary);
        out.put("results", results);
        return out;
    }

    public static JSONObject buildFlightSearch(String origin, String dest, String depDate, String retDate) throws Exception {
        String o = origin.trim().toUpperCase();
        String d = dest.trim().toUpperCase();
        String q = URLEncoder.encode("Flights from " + o + " to " + d + (depDate.isEmpty() ? "" : " on " + depDate)
                + (retDate.isEmpty() ? "" : " returning " + retDate), "UTF-8");
        String gfUrl = "https://www.google.com/travel/flights?q=" + q;
        String skyUrl = "https://www.skyscanner.co.in/transport/flights/" + o.toLowerCase() + "/" + d.toLowerCase()
                + (depDate.isEmpty() ? "" : "/" + depDate.replace("-", "").substring(2));
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("origin", o);
        out.put("destination", d);
        out.put("date", depDate);
        out.put("return_date", retDate);
        out.put("google_flights_url", gfUrl);
        out.put("skyscanner_url", skyUrl);
        return out;
    }

    public static JSONObject fetchLeetCode(String query) throws Exception {
        String q = query == null ? "" : query.trim();
        JSONObject gql = new JSONObject();
        if (q.isEmpty() || "daily".equalsIgnoreCase(q) || "today".equalsIgnoreCase(q)) {
            gql.put("query", "query { activeDailyCodingChallengeQuestion { date link "
                    + "question { questionFrontendId title titleSlug difficulty acRate topicTags { name } } } }");
        } else {
            gql.put("query", "query($search: String!) { questionList(categorySlug: \"\" limit: 6 skip: 0 "
                    + "filters: { searchKeywords: $search }) { data { questionFrontendId title titleSlug "
                    + "difficulty acRate topicTags { name } } } }");
            JSONObject vars = new JSONObject();
            vars.put("search", q);
            gql.put("variables", vars);
        }
        String raw = httpPostJson("https://leetcode.com/graphql", gql.toString());
        JSONObject data = new JSONObject(raw).optJSONObject("data");
        JSONArray probs = new JSONArray();
        if (data != null && data.has("activeDailyCodingChallengeQuestion")) {
            JSONObject daily = data.getJSONObject("activeDailyCodingChallengeQuestion");
            JSONObject qn = daily.getJSONObject("question");
            probs.put(packLeetQuestion(qn, "https://leetcode.com" + daily.optString("link", "")));
        } else if (data != null && data.has("questionList")) {
            JSONArray arr = data.getJSONObject("questionList").optJSONArray("data");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject qn = arr.getJSONObject(i);
                    probs.put(packLeetQuestion(qn, "https://leetcode.com/problems/" + qn.optString("titleSlug", "") + "/"));
                }
            }
        }
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("problems", probs);
        return out;
    }

    private static JSONObject packLeetQuestion(JSONObject qn, String url) throws Exception {
        JSONObject item = new JSONObject();
        item.put("id", qn.optString("questionFrontendId", ""));
        item.put("title", qn.optString("title", ""));
        item.put("slug", qn.optString("titleSlug", ""));
        item.put("difficulty", qn.optString("difficulty", ""));
        item.put("ac_rate", Math.round(qn.optDouble("acRate", 0) * 10.0) / 10.0);
        item.put("url", url);
        JSONArray tagObjs = qn.optJSONArray("topicTags");
        StringBuilder tags = new StringBuilder();
        if (tagObjs != null) {
            for (int i = 0; i < tagObjs.length(); i++) {
                if (i > 0) tags.append(", ");
                tags.append(tagObjs.getJSONObject(i).optString("name", ""));
            }
        }
        item.put("tags", tags.toString());
        return item;
    }

    public static String httpGet(String urlStr) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(12000);
        c.setRequestProperty("User-Agent", UA);
        int code = c.getResponseCode();
        InputStream in = code >= 200 && code < 400 ? c.getInputStream() : c.getErrorStream();
        String s = readAll(in);
        c.disconnect();
        if (code < 200 || code >= 400) throw new RuntimeException("HTTP " + code);
        return s;
    }

    public static String httpPostJson(String urlStr, String jsonBody) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(12000);
        c.setRequestMethod("POST");
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        c.setDoOutput(true);
        OutputStream os = c.getOutputStream();
        os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
        os.flush();
        os.close();
        int code = c.getResponseCode();
        String s = readAll(code >= 200 && code < 400 ? c.getInputStream() : c.getErrorStream());
        c.disconnect();
        if (code < 200 || code >= 400) throw new RuntimeException("HTTP " + code);
        return s;
    }

    private static String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line).append('\n');
        br.close();
        return sb.toString();
    }
}
