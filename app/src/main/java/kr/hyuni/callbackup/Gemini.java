package kr.hyuni.callbackup;

import java.io.*;
import java.util.*;
import java.util.regex.*;
import okhttp3.*;
import org.json.*;

final class Gemini {
  static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
  // 임시 파일 삭제 전용 클라이언트: 백업 중단/인증 인터셉터와 분리돼 있어 자동 백업을 꺼도 정리가 된다.
  static final OkHttpClient CLEANUP =
      new OkHttpClient.Builder()
          .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
          .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
          .callTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
          .build();
  // 삭제에 실패한 Gemini 임시 파일 이름(호출부가 대기열에 남겨 다음에 다시 지운다).
  final java.util.List<String> failedDeletes = new java.util.ArrayList<>();
  static final String ORIGIN = "https://generativelanguage.googleapis.com";
  static final String PROMPT = PromptConfig.TRANSCRIBE_BASE;
  static final Pattern SUMMARY = Pattern.compile("^요약\\s*[:：]\\s*(.*)$");
  static final Pattern DIALOG = Pattern.compile("^\\[(\\d{1,5}):([0-5]\\d)\\]\\s*(.*)$");
  static final Pattern SPEAKER = Pattern.compile("^([^:：]{1,24})[:：]\\s*(.*)$");
  final OkHttpClient client;
  final String key;
  final PromptConfig config;
  final String hint;

  Gemini(OkHttpClient http, String key) {
    this(http, key, PromptConfig.defaults(), "");
  }

  // Legacy signature: a bare transcribe extra string with no other sections or hint.
  Gemini(OkHttpClient http, String key, String extra) {
    this(http, key, withExtra(extra), "");
  }

  Gemini(OkHttpClient http, String key, PromptConfig cfg, String hint) {
    client = http;
    this.key = key;
    this.config = cfg == null ? PromptConfig.defaults() : cfg;
    this.hint = hint == null ? "" : hint.trim();
  }

  static PromptConfig withExtra(String extra) {
    return new PromptConfig(
        PromptConfig.VERSION, PromptConfig.DEFAULT_CANDIDATES, extra, "", "", "", "");
  }

  // transcribe 지침 + 원격 summary/speaker 추가 지침 + (상대 이름·자주 쓰는 단어) 참고 힌트.
  static String transcribePrompt(PromptConfig cfg, String hint) {
    PromptConfig c = cfg == null ? PromptConfig.defaults() : cfg;
    String p = c.prompt("transcribe");
    String sum = c.extra("summary");
    if (!sum.isEmpty()) p += "\n\n[요약 추가 지침]\n" + sum;
    String spk = c.extra("speaker");
    if (!spk.isEmpty()) p += "\n\n[화자 추가 지침]\n" + spk;
    String h = hint == null ? "" : hint.trim();
    if (!h.isEmpty()) p += "\n\n[참고]\n" + h;
    return p;
  }

  Request.Builder api(String path) {
    return new Request.Builder().url(ORIGIN + path).header("x-goog-api-key", key);
  }

  JSONObject send(Request.Builder b) throws Exception {
    try (Response r = client.newCall(b.build()).execute()) {
      if (!r.isSuccessful()) throw new IOException("Gemini " + r.code());
      return new JSONObject(r.body().string());
    }
  }

  String transcribe(File f) throws Exception {
    if (f.length() > SpeechAudio.LIMIT)
      return SpeechAudio.parts(f, f.getParentFile(), this::transcribe);
    String mime =
        "audio/"
            + f.getName()
                .substring(f.getName().lastIndexOf(".") + 1)
                .toLowerCase(java.util.Locale.ROOT);
    HttpUrl target;
    try (Response r =
        client
            .newCall(
                api("/upload/v1beta/files")
                    .header("X-Goog-Upload-Protocol", "resumable")
                    .header("X-Goog-Upload-Command", "start")
                    .header("X-Goog-Upload-Header-Content-Length", Long.toString(f.length()))
                    .header("X-Goog-Upload-Header-Content-Type", mime)
                    .post(RequestBody.create(JSON, "{\"file\":{\"display_name\":\"call\"}}"))
                    .build())
            .execute()) {
      if (!r.isSuccessful()) throw new IOException("Gemini " + r.code());
      target = HttpUrl.get(r.header("X-Goog-Upload-URL"));
      if (!target.isHttps() || !target.host().endsWith(".googleapis.com"))
        throw new IOException("upload");
    }
    JSONObject file =
        send(new Request.Builder()
                .url(target)
                .header("X-Goog-Upload-Offset", "0")
                .header("X-Goog-Upload-Command", "upload, finalize")
                .post(RequestBody.create(MediaType.get(mime), f)))
            .getJSONObject("file");
    String name = file.getString("name");
    if (!name.matches("files/[a-zA-Z0-9_-]+")) throw new IOException();
    try {
      for (int i = 0; i < 60 && file.optString("state").equals("PROCESSING"); i++) {
        Thread.sleep(2000);
        file = send(api("/v1beta/" + name));
      }
      if (!file.optString("state").equals("ACTIVE")) throw new IOException("Gemini 503");
      JSONArray parts =
          new JSONArray()
              .put(new JSONObject().put("text", transcribePrompt(config, hint)))
              .put(
                  new JSONObject()
                      .put(
                          "fileData",
                          new JSONObject()
                              .put("mimeType", mime)
                              .put("fileUri", file.getString("uri"))));
      String payload =
          new JSONObject()
              .put("contents", new JSONArray().put(new JSONObject().put("parts", parts)))
              .toString();
      String model = Continuous.PRIMARY;
      JSONObject result;
      try {
        result = generate(model, payload);
      } catch (IOException e) {
        if (!Continuous.fallback(e.getMessage())) throw e;
        result = generate(Continuous.SECONDARY, payload);
      }
      JSONObject candidate = result.getJSONArray("candidates").getJSONObject(0);
      String finishReason = candidate.optString("finishReason", "");
      // v1.2.0: MAX_TOKENS로 잘린 응답도 본문이 충분하면 전부 버리지 않고 부분 결과를 살린다.
      if (!Continuous.finishAccepted(finishReason)) throw new IOException("incomplete");
      JSONArray output = candidate.getJSONObject("content").getJSONArray("parts");
      StringBuilder out = new StringBuilder();
      for (int i = 0; i < output.length(); i++) {
        JSONObject part = output.getJSONObject(i);
        if (!part.optBoolean("thought")) out.append(part.optString("text", ""));
      }
      String s = out.toString().trim();
      String normalized = Continuous.normalizeSpeakers(normalize(s));
      boolean partial = !"STOP".equals(finishReason);
      if (partial && !Continuous.partialAllowed(normalized)) throw new IOException("incomplete");
      if (!Continuous.formatted(normalized)) throw new IOException("incomplete");
      if (partial) normalized = markPartial(normalized);
      return normalized;
    } finally {
      // 백업 중단과 분리된 정리 요청도 키·엔진·개인정보 검사는 유지한다.
      boolean deleted = false;
      try (Response ignored = client.newCall(api("/v1beta/" + name).delete().build()).execute()) {
        deleted = deletionConfirmed(ignored.code());
      } catch (IOException ignored) {
      }
      if (!deleted) {
        OkHttpClient.Builder cleanup = client.newBuilder();
        cleanup.interceptors().removeIf(i -> i instanceof DriveAuth);
        try (Response r =
            cleanup.build().newCall(api("/v1beta/" + name).delete().build()).execute()) {
          deleted = deletionConfirmed(r.code());
        } catch (IOException ignored) {
        }
      }
      if (!deleted) failedDeletes.add(name);
    }
  }

  // 대기열에 남은 임시 파일 정리를 다시 시도한다.
  static boolean retryDelete(Vault v, String name, String key) {
    if (name == null || !name.matches("files/[a-zA-Z0-9_-]+") || key == null || key.isEmpty())
      return false;
    try (Response r =
        AiGuard.client(CLEANUP, v, EngineSettings.GEMINI, key)
            .newCall(
                new Request.Builder()
                    .url(ORIGIN + "/v1beta/" + name)
                    .header("x-goog-api-key", key)
                    .delete()
                    .build())
            .execute()) {
      return r.isSuccessful() || r.code() == 404;
    } catch (IOException e) {
      return false;
    }
  }

  JSONObject generate(String model, String payload) throws Exception {
    return send(
        api("/v1beta/models/" + model + ":generateContent")
            .post(RequestBody.create(JSON, payload)));
  }

  // Always returns the unified shape: 요약 line, 40-dash separator, then [MM:SS] 나/상대 lines.
  static String normalize(String raw) {
    if (raw == null) return "";
    String summary = "";
    List<String> dialog = new ArrayList<>();
    for (String piece : raw.split("\\R")) {
      String line = piece.replace("\ufeff", "").trim();
      if (line.isEmpty() || line.startsWith("```")) continue;
      String plain = line.replace("**", "").trim();
      if (!Transcript.isSeparator(plain)) plain = plain.replaceFirst("^[-*•]\\s+", "").trim();
      Matcher head = SUMMARY.matcher(plain);
      if (head.matches()) {
        if (summary.isEmpty()) summary = Transcript.cleanSummary(head.group(1));
        continue;
      }
      if (Transcript.isSeparator(plain)) continue;
      Matcher d = DIALOG.matcher(plain);
      if (!d.matches()) continue;
      String rest = d.group(3).trim();
      Matcher w = SPEAKER.matcher(rest);
      if (w.matches()) {
        String who = w.group(1).trim(), body = w.group(2).trim();
        if (who.startsWith("나")) rest = "나: " + body;
        else if (who.startsWith("상대")) rest = "상대: " + body;
      }
      dialog.add(
          String.format(
              Locale.ROOT, "[%02d:%s] %s", Integer.parseInt(d.group(1)), d.group(2), rest));
    }
    // v1.2.0: '~와의 통화 녹음 파일입니다.' 같은 껍데기 요약은 버리고 실제 첫 대사로 대신한다.
    if (!summary.isEmpty() && SummaryBackfillPolicy.isShellSummary(summary)) summary = "";
    if (summary.isEmpty() && !dialog.isEmpty()) {
      String first = dialog.get(0).replaceFirst("^\\[[0-9:]+\\]\\s*", "");
      Matcher w = SPEAKER.matcher(first);
      if (w.matches()) first = w.group(2);
      summary = shorten(first, 30);
    }
    StringBuilder out = new StringBuilder();
    if (!summary.isEmpty()) out.append("요약: ").append(summary).append("\n");
    out.append(Transcript.SEPARATOR_LINE).append("\n");
    for (String line : dialog) out.append(line).append("\n");
    return out.toString().trim();
  }

  // MAX_TOKENS로 잘린 전사문 머리말에 안내 한 줄을 붙인다(대사·구분선은 그대로).
  static final String PARTIAL_NOTE = "참고: 응답 길이 제한으로 통화 뒷부분이 빠졌어요";

  static String markPartial(String normalized) {
    if (normalized == null || normalized.isEmpty()) return "";
    int nl = normalized.indexOf('\n');
    if (nl < 0) return PARTIAL_NOTE + "\n" + normalized;
    return normalized.substring(0, nl) + "\n" + PARTIAL_NOTE + normalized.substring(nl);
  }

  static String shorten(String text, int max) {
    String s = Transcript.cleanSummary(text);
    if (s.length() <= max) return s;
    String cut = s.substring(0, max).trim();
    return cut.isEmpty() ? "" : cut + "…";
  }

  static boolean deletionConfirmed(int code) { return code == 404 || code >= 200 && code < 300; }

  static boolean partial(String text) { return text != null && text.contains(PARTIAL_NOTE); }

  String transcribe(Vault vault, File f) throws Exception {
    try { return transcribe(f); }
    finally {
      if (!failedDeletes.isEmpty()) synchronized (Backup.GEMINI_DELETE_LOCK) {
        java.util.Set<String> queue = new java.util.HashSet<>(vault.p.getStringSet(
            "geminiDeleteQueue", java.util.Collections.emptySet()));
        queue.addAll(failedDeletes);
        vault.p.edit().putStringSet("geminiDeleteQueue", queue).commit();
      }
    }
  }
}
