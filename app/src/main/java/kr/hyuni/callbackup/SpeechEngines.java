package kr.hyuni.callbackup;

import java.io.*;
import java.util.*;
import java.util.regex.*;
import okhttp3.*;
import org.json.*;

// Single-call re-transcription engines. Gemini reuses Gemini.transcribe; Groq, Deepgram and
// OpenAI live here. No API key is ever hardcoded: callers pass the user's saved key.
final class SpeechEngines {
  static final String GROQ_URL = "https://api.groq.com/openai/v1/audio/transcriptions";
  static final String GROQ_MODEL = "whisper-large-v3-turbo";
  static final String DEEPGRAM_URL =
      "https://api.deepgram.com/v1/listen?model=nova-2&language=ko&diarize=true&punctuate=true&smart_format=true&utterances=true";
  static final String OPENAI_URL = "https://api.openai.com/v1/audio/transcriptions";

  static final class Segment {
    final long ms;
    final String who, text;

    Segment(long ms, String who, String text) {
      this.ms = Math.max(0, ms);
      String w = who == null ? "" : who.trim();
      if ("나".equals(w)) this.who = "나";
      else if (Transcript.isGroupSpeaker(w)) this.who = w;
      else this.who = "상대";
      this.text = text == null ? "" : text;
    }
  }

  static String ext(File f) {
    String n = f == null ? "" : f.getName();
    int dot = n.lastIndexOf('.');
    return dot < 0 ? "" : n.substring(dot + 1).toLowerCase(Locale.ROOT);
  }

  static String mime(File f) {
    switch (ext(f)) {
      case "m4a":
      case "mp4":
        return "audio/mp4";
      case "mp3":
      case "mpga":
      case "mpeg":
        return "audio/mpeg";
      case "wav":
        return "audio/wav";
      case "ogg":
      case "opus":
        return "audio/ogg";
      case "webm":
        return "audio/webm";
      case "aac":
        return "audio/aac";
      case "flac":
        return "audio/flac";
      case "amr":
        return "audio/amr";
      case "aiff":
        return "audio/aiff";
      default:
        return "application/octet-stream";
    }
  }

  static Request groqRequest(String key, File f) {
    MultipartBody body =
        new MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", GROQ_MODEL)
            .addFormDataPart("language", "ko")
            .addFormDataPart("response_format", "verbose_json")
            .addFormDataPart("file", f.getName(), RequestBody.create(MediaType.get(mime(f)), f))
            .build();
    return new Request.Builder()
        .url(GROQ_URL)
        .header("Authorization", "Bearer " + key)
        .post(body)
        .build();
  }

  static Request deepgramRequest(String key, File f) {
    return new Request.Builder()
        .url(DEEPGRAM_URL)
        .header("Authorization", "Token " + key)
        .post(RequestBody.create(MediaType.get(mime(f)), f))
        .build();
  }

  static String cleanPrompt(String prompt) {
    String p = prompt == null ? "" : prompt.trim();
    return p.length() > 800 ? p.substring(0, 800) : p;
  }

  static Request openaiVerboseRequest(String key, String model, File f) {
    return openaiVerboseRequest(key, model, f, "");
  }

  static Request openaiVerboseRequest(String key, String model, File f, String prompt) {
    MultipartBody.Builder body =
        new MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", model)
            .addFormDataPart("language", "ko")
            .addFormDataPart("response_format", "verbose_json");
    String p = cleanPrompt(prompt);
    if (!p.isEmpty()) body.addFormDataPart("prompt", p);
    body.addFormDataPart("file", f.getName(), RequestBody.create(MediaType.get(mime(f)), f));
    return new Request.Builder()
        .url(OPENAI_URL)
        .header("Authorization", "Bearer " + key)
        .post(body.build())
        .build();
  }

  static Request openaiPlainRequest(String key, String model, File f) {
    return openaiPlainRequest(key, model, f, "");
  }

  static Request openaiPlainRequest(String key, String model, File f, String prompt) {
    MultipartBody.Builder body =
        new MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", model)
            .addFormDataPart("language", "ko");
    String p = cleanPrompt(prompt);
    if (!p.isEmpty()) body.addFormDataPart("prompt", p);
    body.addFormDataPart("file", f.getName(), RequestBody.create(MediaType.get(mime(f)), f));
    return new Request.Builder()
        .url(OPENAI_URL)
        .header("Authorization", "Bearer " + key)
        .post(body.build())
        .build();
  }

  // Unified .txt body: 요약 line, 40-dash separator, then [MM:SS] 나/상대 lines.
  static String build(String summary, List<Segment> segments) {
    List<Segment> clean = new ArrayList<>();
    if (segments != null)
      for (Segment s : segments) {
        if (s == null) continue;
        String text = s.text == null ? "" : s.text.replaceAll("[\\r\\n]+", " ").trim();
        if (text.isEmpty()) continue;
        clean.add(new Segment(s.ms, s.who, text));
      }
    if (clean.isEmpty()) return "";
    String sum = Transcript.cleanSummary(summary);
    if (sum.isEmpty()) sum = Gemini.shorten(clean.get(0).text, 30);
    StringBuilder out = new StringBuilder();
    out.append("요약: ").append(sum).append("\n").append(Transcript.SEPARATOR_LINE).append("\n");
    for (Segment s : clean)
      out.append("[")
          .append(Transcript.clock(s.ms))
          .append("] ")
          .append(s.who)
          .append(": ")
          .append(s.text)
          .append("\n");
    return out.toString().trim();
  }

  // Groq / OpenAI verbose_json segments: [{start, end, text}].
  static List<Segment> parseSegments(String json, String who) throws JSONException {
    List<Segment> out = new ArrayList<>();
    if (json == null || json.trim().isEmpty()) return out;
    JSONObject root = new JSONObject(json);
    JSONArray segments = root.optJSONArray("segments");
    if (segments != null) {
      for (int i = 0; i < segments.length(); i++) {
        JSONObject o = segments.optJSONObject(i);
        if (o == null) continue;
        long ms = Math.round(o.optDouble("start", 0) * 1000);
        out.add(new Segment(ms, who, o.optString("text", "")));
      }
    }
    if (out.isEmpty()) {
      String text = root.optString("text", "").trim();
      if (!text.isEmpty()) out.add(new Segment(0, who, text));
    }
    return out;
  }

  static String segmentsTranscript(String json, String who) {
    try {
      return build("", parseSegments(json, who));
    } catch (Exception e) {
      return "";
    }
  }

  static String groqTranscript(String responseJson) {
    return segmentsTranscript(responseJson, "상대");
  }

  // Deepgram speaker index 0 is shown as 나 and every other speaker as 상대; the user can flip
  // any bubble with 셀프 화자 수정 when the mapping happens to be the other way round.
  static String speakerFor(int index) {
    return index == 0 ? "나" : "상대";
  }

  // 1:1(화자 2명 이하)은 기존처럼 나/상대. 3인 이상이면 나 다음부터 '화자 1', '화자 2' … 로 확장한다.
  static Map<Integer, String> speakerLabels(Collection<Integer> ids) {
    TreeSet<Integer> sorted = new TreeSet<>();
    if (ids != null) for (Integer id : ids) if (id != null) sorted.add(id);
    Map<Integer, String> out = new LinkedHashMap<>();
    int total = sorted.size(), i = 0;
    for (int id : sorted) {
      String label = total <= 2 ? (id == 0 ? "나" : "상대") : (i == 0 ? "나" : "화자 " + i);
      out.put(id, label);
      i++;
    }
    return out;
  }

  private static String labelFor(Map<Integer, String> labels, int id) {
    String l = labels == null ? null : labels.get(id);
    return l == null ? speakerFor(id) : l;
  }

  private static final class Utter {
    final long ms;
    final int speaker;
    final String text;

    Utter(long ms, int speaker, String text) {
      this.ms = ms;
      this.speaker = speaker;
      this.text = text == null ? "" : text;
    }
  }

  static String deepgramTranscript(String responseJson) {
    if (responseJson == null || responseJson.trim().isEmpty()) return "";
    List<Utter> raw = new ArrayList<>();
    try {
      JSONObject root = new JSONObject(responseJson);
      JSONObject results = root.optJSONObject("results");
      if (results == null) return "";
      JSONArray utterances = results.optJSONArray("utterances");
      if (utterances != null && utterances.length() > 0) {
        for (int i = 0; i < utterances.length(); i++) {
          JSONObject u = utterances.optJSONObject(i);
          if (u == null) continue;
          long ms = Math.round(u.optDouble("start", 0) * 1000);
          raw.add(new Utter(ms, u.optInt("speaker", 0), u.optString("transcript", "")));
        }
      } else {
        JSONArray channels = results.optJSONArray("channels");
        if (channels != null && channels.length() > 0) {
          JSONObject channel = channels.optJSONObject(0);
          JSONArray alts = channel == null ? null : channel.optJSONArray("alternatives");
          JSONObject alt = alts == null || alts.length() == 0 ? null : alts.optJSONObject(0);
          JSONArray words = alt == null ? null : alt.optJSONArray("words");
          if (words != null) {
            List<Integer> ids = new ArrayList<>();
            for (int i = 0; i < words.length(); i++) {
              JSONObject w = words.optJSONObject(i);
              if (w != null) ids.add(w.optInt("speaker", 0));
            }
            List<Segment> out = new ArrayList<>();
            groupWords(words, out, speakerLabels(ids));
            return build("", out);
          }
        }
      }
    } catch (Exception e) {
      return "";
    }
    if (raw.isEmpty()) return "";
    List<Integer> ids = new ArrayList<>();
    for (Utter u : raw) ids.add(u.speaker);
    Map<Integer, String> labels = speakerLabels(ids);
    List<Segment> out = new ArrayList<>();
    for (Utter u : raw) out.add(new Segment(u.ms, labelFor(labels, u.speaker), u.text));
    return build("", out);
  }

  // Groups word-level diarization into utterances on speaker change, a pause or sentence end.
  static void groupWords(JSONArray words, List<Segment> out) {
    List<Integer> ids = new ArrayList<>();
    for (int i = 0; i < words.length(); i++) {
      JSONObject w = words.optJSONObject(i);
      if (w != null) ids.add(w.optInt("speaker", 0));
    }
    groupWords(words, out, speakerLabels(ids));
  }

  static void groupWords(JSONArray words, List<Segment> out, Map<Integer, String> labels) {
    int currentSpeaker = -1;
    long start = 0;
    double prevEnd = -1;
    StringBuilder text = new StringBuilder();
    for (int i = 0; i < words.length(); i++) {
      JSONObject w = words.optJSONObject(i);
      if (w == null) continue;
      int speaker = w.optInt("speaker", 0);
      double wStart = w.optDouble("start", 0), wEnd = w.optDouble("end", wStart);
      String piece = w.optString("punctuated_word", "");
      if (piece.isEmpty()) piece = w.optString("word", "");
      piece = piece.trim();
      if (piece.isEmpty()) continue;
      boolean sentenceEnd = lastChar(text) == '.' || lastChar(text) == '?' || lastChar(text) == '!';
      boolean change =
          currentSpeaker >= 0
              && (speaker != currentSpeaker
                  || (prevEnd >= 0 && wStart - prevEnd > 2.0)
                  || sentenceEnd);
      if (change) {
        out.add(new Segment(start, labelFor(labels, currentSpeaker), text.toString()));
        text.setLength(0);
        currentSpeaker = -1;
      }
      if (currentSpeaker < 0) {
        currentSpeaker = speaker;
        start = Math.round(wStart * 1000);
      }
      appendPiece(text, piece);
      prevEnd = wEnd;
    }
    if (currentSpeaker >= 0 && text.length() > 0)
      out.add(new Segment(start, labelFor(labels, currentSpeaker), text.toString()));
  }

  static char lastChar(StringBuilder sb) {
    int n = sb.length();
    return n == 0 ? 0 : sb.charAt(n - 1);
  }

  static void appendPiece(StringBuilder text, String piece) {
    if (text.length() == 0) {
      text.append(piece);
    } else if (piece.matches("[.,?!%)]+")) {
      text.append(piece);
    } else {
      text.append(' ').append(piece);
    }
  }

  static String transcribeGroq(OkHttpClient http, String key, File f) throws Exception {
    if (f.length() > SpeechAudio.LIMIT)
      return SpeechAudio.parts(f, f.getParentFile(), part -> transcribeGroq(http, key, part));
    try (Response r = http.newCall(groqRequest(key, f)).execute()) {
      String body = r.body() == null ? "" : r.body().string();
      if (!r.isSuccessful()) throw new IOException("HTTP " + r.code());
      String text = groqTranscript(body);
      if (!Continuous.formatted(text)) throw new IOException("incomplete");
      return text;
    }
  }

  static String transcribeDeepgram(OkHttpClient http, String key, File f) throws Exception {
    if (f.length() > SpeechAudio.LIMIT)
      return SpeechAudio.parts(f, f.getParentFile(), part -> transcribeDeepgram(http, key, part));
    try (Response r = http.newCall(deepgramRequest(key, f)).execute()) {
      String body = r.body() == null ? "" : r.body().string();
      if (!r.isSuccessful()) throw new IOException("HTTP " + r.code());
      String text = deepgramTranscript(body);
      if (!Continuous.formatted(text)) throw new IOException("incomplete");
      return text;
    }
  }

  static final String UNTIMED = "구간별 시각 정보 없음";
  static boolean supportsVerbose(String model) { return "whisper-1".equals(model); }
  static String transcribeOpenai(OkHttpClient http, String key, String model, File f)
      throws Exception {
    return transcribeOpenai(http, key, model, f, "");
  }

  // prompt carries partner name and the user's own vocabulary as context hints for OpenAI.
  static String transcribeOpenai(OkHttpClient http, String key, String model, File f, String prompt)
      throws Exception {
    if (f.length() > SpeechAudio.LIMIT)
      return SpeechAudio.parts(f, f.getParentFile(), part -> transcribeOpenai(http, key, model, part, prompt));
    if (supportsVerbose(model)) try (Response r = http.newCall(openaiVerboseRequest(key, model, f, prompt)).execute()) {
      String body = r.body() == null ? "" : r.body().string();
      if (r.code() == 401 || r.code() == 429) throw new IOException("HTTP " + r.code());
      if (r.isSuccessful()) {
        String text = segmentsTranscript(body, "상대");
        if (Continuous.formatted(text)) return text;
        throw new IOException("incomplete");
      }
      throw new IOException("HTTP " + r.code());
    }
    try (Response r = http.newCall(openaiPlainRequest(key, model, f, prompt)).execute()) {
      String body = r.body() == null ? "" : r.body().string();
      if (!r.isSuccessful()) throw new IOException("HTTP " + r.code());
      String plain = new JSONObject(body).optString("text", "").trim();
      if (plain.isEmpty()) throw new IOException("incomplete");
      return build(UNTIMED, Collections.singletonList(new Segment(0, "상대", plain)));
    }
  }

  // Manual entry: summary (optional) plus pasted lines. Accepts [MM:SS] lines, "나:" / "상대:"
  // lines and plain text lines (stamped 00:00, 상대).
  static String manual(String summary, String body) {
    if (body == null) return "";
    StringBuilder sb = new StringBuilder();
    String sum = Transcript.cleanSummary(summary);
    if (!sum.isEmpty()) sb.append("요약: ").append(sum).append("\n");
    sb.append(Transcript.SEPARATOR_LINE).append("\n");
    for (String piece : body.split("\\R")) {
      String line = piece.replace("\ufeff", "").trim();
      if (line.isEmpty() || Transcript.isSeparator(line)) continue;
      Matcher d = Gemini.DIALOG.matcher(line);
      if (d.matches()) {
        String rest = d.group(3).trim();
        Matcher w = Gemini.SPEAKER.matcher(rest);
        if (w.matches()) {
          String who = w.group(1).trim(), text = w.group(2).trim();
          if (who.startsWith("나")) rest = "나: " + text;
          else if (who.startsWith("상대")) rest = "상대: " + text;
          else rest = "상대: " + rest;
        } else {
          rest = "상대: " + rest;
        }
        sb.append(
                String.format(
                    Locale.ROOT, "[%02d:%s] %s", Integer.parseInt(d.group(1)), d.group(2), rest))
            .append("\n");
        continue;
      }
      Matcher w = Gemini.SPEAKER.matcher(line);
      if (w.matches() && (w.group(1).trim().startsWith("나") || w.group(1).trim().startsWith("상대"))) {
        String who = w.group(1).trim().startsWith("나") ? "나" : "상대";
        sb.append("[00:00] ").append(who).append(": ").append(w.group(2).trim()).append("\n");
      } else {
        sb.append("[00:00] 상대: ").append(line).append("\n");
      }
    }
    String normalized = Gemini.normalize(sb.toString());
    return Continuous.formatted(normalized) ? normalized : "";
  }

  static String explain(Throwable e) {
    String msg = "";
    for (Throwable t = e; t != null; t = t.getCause()) msg = String.valueOf(t.getMessage());
    if ("HTTP 401".equals(msg) || "HTTP 403".equals(msg)) return "키를 확인해 주세요";
    if ("HTTP 429".equals(msg)) return "한도 초과 · 잠시 뒤 다시 시도해 주세요";
    if (msg.startsWith("HTTP 4")) return "요청을 처리하지 못했어요 (" + msg.substring(5) + ")";
    if (msg.startsWith("HTTP 5")) return "엔진이 잠시 바빠요 · 다시 시도해 주세요";
    if ("incomplete".equals(msg)) return "대화 정리 결과가 비어 있어요";
    for (Throwable t = e; t != null; t = t.getCause()) {
      if (t instanceof java.net.UnknownHostException
          || t instanceof java.net.ConnectException
          || t instanceof java.net.SocketTimeoutException
          || t instanceof java.io.InterruptedIOException) return "인터넷 연결을 확인해 주세요";
    }
    return "다시 시도해 주세요";
  }

  static String manualEdit(String before, String summary, String body) {
    Transcript source = new Transcript(before);
    String value = Transcript.cleanSummary(summary);
    if (body == null || body.trim().isEmpty()) return "";
    String eol = source.raw.contains("\r\n") ? "\r\n" : "\n";
    boolean sameBody = Transcript.dialogue(source).equals(body.replace("\r\n", "\n"));
    if (!sameBody) {
      Transcript parsed = new Transcript(body);
      if (!Continuous.formatted(body) || parsed.headerEnd >= 0) return manual(value, body);
      String header = source.headerEnd < 0 ? Transcript.SEPARATOR_LINE + eol : source.raw.substring(0, source.headerEnd);
      String next = header + (header.endsWith("\n") ? "" : eol) + body.replace("\r\n", "\n").replace("\n", eol);
      return SummaryBackfillPolicy.manualSummary(next, value);
    }
    return value.equals(source.summary) ? source.raw : SummaryBackfillPolicy.manualSummary(source.raw, value);
  }
}
