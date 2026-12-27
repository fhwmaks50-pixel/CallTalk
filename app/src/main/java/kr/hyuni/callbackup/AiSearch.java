package kr.hyuni.callbackup;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.*;
import okhttp3.*;
import org.json.*;

// Natural-language call search on top of the local cache: the device sends only the question and
// short candidate snippets to the user's own Gemini or OpenAI key, never audio or other calls.
final class AiSearch {
  static final String OPENAI_CHAT_URL = "https://api.openai.com/v1/chat/completions";
  static final String OPENAI_MODEL = "gpt-4o-mini";
  static final OkHttpClient HTTP =
      new OkHttpClient.Builder()
          .connectTimeout(8, TimeUnit.SECONDS)
          .readTimeout(30, TimeUnit.SECONDS)
          .callTimeout(45, TimeUnit.SECONDS)
          .build();

  static final class Candidate {
    final String ref, id, title, date, summary, snippet;

    Candidate(String ref, String id, String title, String date, String summary, String snippet) {
      this.ref = ref == null ? "" : ref;
      this.id = id == null ? "" : id;
      this.title = title == null ? "" : title;
      this.date = date == null ? "" : date;
      this.summary = summary == null ? "" : summary;
      this.snippet = snippet == null ? "" : snippet;
    }

    JSONObject json() throws JSONException {
      return new JSONObject()
          .put("id", ref)
          .put("title", title)
          .put("date", date)
          .put("summary", summary)
          .put("snippet", snippet);
    }
  }

  static final class Picked {
    final String ref, reason;
    final long ms;

    Picked(String ref, long ms, String reason) {
      this.ref = ref;
      this.ms = ms;
      this.reason = reason == null ? "" : reason;
    }
  }

  // Internal identifier for one AI-search request (keyword + partner filter).
  static String queryKey(String keyword, String partner) {
    return (keyword == null ? "" : keyword) + "\n@" + (partner == null ? "" : partner);
  }

  // True when the search box still holds the same keyword/partner as this AI search request.
  static boolean sameQuery(String queryText, String keyword, String partner) {
    if (keyword == null) return false;
    PartnerQuery pq = PartnerQuery.parse(queryText == null ? "" : queryText.trim());
    String term = pq.term == null ? "" : pq.term;
    String who = pq.partner == null ? "" : pq.partner;
    return keyword.equals(term) && (partner == null ? "" : partner).equals(who);
  }

  static JSONArray toJson(List<Candidate> candidates) {
    JSONArray out = new JSONArray();
    if (candidates == null) return out;
    for (Candidate c : candidates) {
      try {
        out.put(c.json());
      } catch (JSONException ignored) {
      }
    }
    return out;
  }

  static long parseTime(String time) {
    if (time == null) return -1;
    String s = time.trim().replace("[", "").replace("]", "").trim();
    if (s.isEmpty()) return -1;
    Matcher m = Pattern.compile("^(\\d{1,3}):([0-5]\\d)(?::([0-5]\\d))?$").matcher(s);
    if (!m.matches()) return -1;
    long total;
    if (m.group(3) != null)
      total =
          Long.parseLong(m.group(1)) * 3600
              + Long.parseLong(m.group(2)) * 60
              + Long.parseLong(m.group(3));
    else total = Long.parseLong(m.group(1)) * 60 + Long.parseLong(m.group(2));
    return total * 1000;
  }

  // Parses the model reply: strips code fences, reads the JSON array and keeps known candidates.
  static List<Picked> parseReply(String reply, List<Candidate> candidates) {
    List<Picked> out = new ArrayList<>();
    if (reply == null) return out;
    String s = reply.replace("```json", "").replace("```", "").trim();
    int start = s.indexOf('['), end = s.lastIndexOf(']');
    if (start < 0 || end <= start) return out;
    Set<String> refs = new HashSet<>();
    if (candidates != null) for (Candidate c : candidates) refs.add(c.ref);
    Set<String> seen = new HashSet<>();
    try {
      JSONArray arr = new JSONArray(s.substring(start, end + 1));
      for (int i = 0; i < arr.length(); i++) {
        JSONObject o = arr.optJSONObject(i);
        if (o == null) continue;
        String ref = o.optString("id", o.optString("ref", "")).trim();
        if (!refs.isEmpty() && !refs.contains(ref)) continue;
        if (!seen.add(ref)) continue;
        out.add(new Picked(ref, parseTime(o.optString("time", "")), o.optString("reason", "").trim()));
        if (out.size() >= 8) break;
      }
    } catch (Exception ignored) {
    }
    return out;
  }

  static JSONObject generate(OkHttpClient http, String key, String model, JSONObject payload)
      throws Exception {
    Request request =
        new Request.Builder()
            .url(Gemini.ORIGIN + "/v1beta/models/" + model + ":generateContent")
            .header("x-goog-api-key", key)
            .post(RequestBody.create(Gemini.JSON, payload.toString()))
            .build();
    try (Response r = http.newCall(request).execute()) {
      String body = r.body() == null ? "" : r.body().string();
      if (!r.isSuccessful()) throw new IOException("Gemini " + r.code());
      return new JSONObject(body);
    }
  }

  static String extractGemini(JSONObject result) {
    try {
      JSONObject candidate = result.getJSONArray("candidates").getJSONObject(0);
      JSONArray parts = candidate.getJSONObject("content").getJSONArray("parts");
      StringBuilder out = new StringBuilder();
      for (int i = 0; i < parts.length(); i++) {
        JSONObject part = parts.getJSONObject(i);
        if (!part.optBoolean("thought")) out.append(part.optString("text", ""));
      }
      return out.toString();
    } catch (Exception e) {
      return "";
    }
  }

  static String askGemini(
      OkHttpClient http, String key, PromptConfig cfg, String query, List<Candidate> candidates)
      throws Exception {
    JSONObject payload =
        new JSONObject()
            .put(
                "system_instruction",
                new JSONObject()
                    .put("parts", new JSONArray().put(new JSONObject().put("text", cfg.prompt("search")))))
            .put(
                "contents",
                new JSONArray()
                    .put(
                        new JSONObject()
                            .put(
                                "parts",
                                new JSONArray()
                                    .put(
                                        new JSONObject()
                                            .put(
                                                "text",
                                                cfg.buildSearchPrompt(query, toJson(candidates)))))))
            .put(
                "generationConfig",
                new JSONObject().put("temperature", 0).put("responseMimeType", "application/json"));
    JSONObject result;
    try {
      result = generate(http, key, Continuous.PRIMARY, payload);
    } catch (IOException e) {
      if (!Continuous.fallback(e.getMessage())) throw e;
      result = generate(http, key, Continuous.SECONDARY, payload);
    }
    return extractGemini(result);
  }

  static String askOpenai(
      OkHttpClient http, String key, PromptConfig cfg, String query, List<Candidate> candidates)
      throws Exception {
    JSONObject payload =
        new JSONObject()
            .put("model", OPENAI_MODEL)
            .put("temperature", 0)
            .put(
                "messages",
                new JSONArray()
                    .put(new JSONObject().put("role", "system").put("content", cfg.prompt("search")))
                    .put(
                        new JSONObject()
                            .put("role", "user")
                            .put("content", cfg.buildSearchPrompt(query, toJson(candidates)))));
    Request request =
        new Request.Builder()
            .url(OPENAI_CHAT_URL)
            .header("Authorization", "Bearer " + key)
            .post(RequestBody.create(Gemini.JSON, payload.toString()))
            .build();
    try (Response r = http.newCall(request).execute()) {
      String body = r.body() == null ? "" : r.body().string();
      if (!r.isSuccessful()) throw new IOException("HTTP " + r.code());
      return new JSONObject(body)
          .getJSONArray("choices")
          .getJSONObject(0)
          .getJSONObject("message")
          .optString("content", "");
    }
  }

  static List<Picked> search(
      OkHttpClient http,
      String engine,
      String key,
      PromptConfig cfg,
      String query,
      List<Candidate> candidates)
      throws Exception {
    if (candidates == null || candidates.isEmpty() || key == null || key.isEmpty()) return new ArrayList<>();
    String reply =
        EngineSettings.GEMINI.equals(engine)
            ? askGemini(http, key, cfg, query, candidates)
            : askOpenai(http, key, cfg, query, candidates);
    return parseReply(reply, candidates);
  }

  static String matchingText(String text, String[] words) {
    if (text == null) return "";
    String lower = text.toLowerCase(java.util.Locale.ROOT);
    for (String word : words) {
      if (word.length() < 2) continue;
      int at = lower.indexOf(word);
      if (at >= 0) {
        int start = Math.max(0, at - 80);
        return ContactAliases.maskNumbers(text.substring(start, Math.min(start + 220, text.length())));
      }
    }
    return "";
  }
}
