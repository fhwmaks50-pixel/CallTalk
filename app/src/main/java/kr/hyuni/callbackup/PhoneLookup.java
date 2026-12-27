package kr.hyuni.callbackup;

import android.content.SharedPreferences;
import java.io.IOException;
import java.net.URLEncoder;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;
import org.json.*;

// v1.2.0: 미저장 번호의 상호명을 웹에서 확인하는 도우미.
// 1) 무료 버튼: 브라우저로 번호 검색 링크를 연다(네이버·Google, 비용 0원).
// 2) AI 자동 조회(토글 기본 OFF): Gemini 구글 검색 그라운딩으로 상호명을 확인한다.
//    - 검색 근거(groundingMetadata)가 있고 이름이 확실히 확인될 때만 그 이름을 쓴다.
//    - 확인되지 않으면 "", 그러면 기존 대화 내용 기반 AI 이름 추천(2순위)으로 넘어간다.
//    - API 호출은 사용자의 Gemini 키로만 하고, 로컬 전용 모드·엔진 꺼짐·키 없음은 아무것도 하지 않는다.
final class PhoneLookup {
  static final String PREF_ON = "phoneWebLookupConsent";
  static final String DISCLOSURE = "미저장 번호의 실제 전화번호를 Gemini와 Google 검색에 자동 전송해 상호명을 확인해요. 설정에서 언제든 끌 수 있어요.";
  static final String UNKNOWN = "UNKNOWN";
  static final OkHttpClient HTTP =
      new OkHttpClient.Builder()
          .connectTimeout(8, TimeUnit.SECONDS)
          .readTimeout(30, TimeUnit.SECONDS)
          .callTimeout(45, TimeUnit.SECONDS)
          .build();

  private PhoneLookup() {}

  static boolean enabled(SharedPreferences p) {
    return p != null && p.getBoolean(PREF_ON, false);
  }

  static void setEnabled(Vault v, boolean on) {
    if (v == null || v.p == null) return;
    v.p.edit().putBoolean(PREF_ON, on).apply();
  }

  static String searchQuery(String phone) {
    String p = phone == null ? "" : phone.trim();
    return p.isEmpty() ? "" : "\"" + p + "\"";
  }

  static String naverUrl(String phone) {
    return "https://search.naver.com/search.naver?query=" + enc(searchQuery(phone));
  }

  static String googleUrl(String phone) {
    return "https://www.google.com/search?q=" + enc(searchQuery(phone));
  }

  static String enc(String s) {
    try {
      return URLEncoder.encode(s == null ? "" : s, "UTF-8");
    } catch (Exception e) {
      return s == null ? "" : s;
    }
  }

  static String webPrompt(String phone) {
    return "전화번호 "
        + (phone == null ? "" : phone.trim())
        + " 의 상호명(가게·업체·기관·병원 등)을 구글 검색으로 확인하세요."
        + " 검색 결과에서 이 번호가 확실히 어떤 업체의 번호인지 확인되면 그 이름만 한국어 18자 이내로 한 줄 출력하세요."
        + " 확실하지 않거나 검색 결과가 없으면 "
        + UNKNOWN
        + " 이라고만 출력하세요. 추측하지 마세요."
        + " 설명·따옴표·번호매기기 없이 한 줄만 출력하세요.";
  }

  // Gemini 응답에서 확실히 확인된 상호명 하나만 꺼낸다. UNKNOWN·빈 값·번호 자체는 "".
  static String parseConfirmed(String reply) {
    if (reply == null) return "";
    String best = "";
    for (String piece : reply.replace("\ufeff", "").split("\\R")) {
      String t = piece.trim();
      if (t.isEmpty()) continue;
      t = t.replace("**", "").replace("__", "").replace("`", "").trim();
      t = t.replaceFirst("^(?:이름|상호명|업체명|결과|답)\\s*[:：]\\s*", "").trim();
      t = t.replaceFirst("^[-*•·]+\\s*", "").trim();
      if (t.isEmpty()) continue;
      String upper = t.toUpperCase(Locale.ROOT);
      if (upper.contains(UNKNOWN)) continue;
      if (t.contains("확인할 수 없")
          || t.contains("확인되지 않")
          || t.contains("알 수 없")
          || t.equals("없음")) continue;
      best = t;
      break;
    }
    if (best.isEmpty()) return "";
    List<String> clean = new ArrayList<>();
    ContactAliases.addSuggestion(clean, best);
    if (clean.isEmpty()) return "";
    String name = clean.get(0);
    if (ContactAliases.isPhoneOnly(name)) return "";
    if (name.replaceAll("[^가-힣A-Za-z]", "").length() < 2) return "";
    return name;
  }

  // Gemini 답변에 실제 구글 검색 근거가 붙었는지. 검색 없이 지어낸 이름은 믿지 않는다.
  static boolean grounded(JSONObject result) {
    if (result == null) return false;
    try {
      JSONObject candidate = result.getJSONArray("candidates").getJSONObject(0);
      JSONObject meta = candidate.optJSONObject("groundingMetadata");
      if (meta == null) return false;
      JSONArray chunks = meta.optJSONArray("groundingChunks");
      if (chunks != null && chunks.length() > 0) return true;
      JSONArray queries = meta.optJSONArray("webSearchQueries");
      return queries != null && queries.length() > 0;
    } catch (Exception e) {
      return false;
    }
  }

  static JSONObject searchPayload(String phone) throws JSONException {
    return new JSONObject()
        .put(
            "contents",
            new JSONArray()
                .put(
                    new JSONObject()
                        .put(
                            "parts",
                            new JSONArray()
                                .put(new JSONObject().put("text", webPrompt(phone))))))
        .put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())))
        .put("generationConfig", new JSONObject().put("temperature", 0));
  }

  static boolean localOnly(Vault v) {
    return v == null
        || LocalModeLocks.locked(
            v.owner(), v.p.getBoolean(LocalModeLocks.PREF_LOCAL, false));
  }

  // Gemini 구글 검색 그라운딩으로 번호의 상호명을 확인한다. 실패·미확인·차단 상태는 "".
  static String confirm(Vault v, String phone) {
    if (v == null || phone == null || !ContactAliases.isPhoneOnly(phone)) return "";
    if (!enabled(v.p) || localOnly(v) || !v.online()) return "";
    if (!AiKeys.ready(v, EngineSettings.GEMINI)) return "";
    if (!AiGuard.autoTranscribeAllowed(
        false,
        v.online(),
        EngineSettings.GEMINI,
        AiKeys.on(v.p, EngineSettings.GEMINI),
        AiKeys.has(v, EngineSettings.GEMINI))) return "";
    String secret = AiKeys.get(v, EngineSettings.GEMINI);
    if (secret.isEmpty()) return "";
    try {
      OkHttpClient guarded = AiGuard.client(HTTP, v, EngineSettings.GEMINI, secret, false, () -> enabled(v.p));
      JSONObject payload = searchPayload(phone);
      JSONObject result;
      try {
        result = AiSearch.generate(guarded, secret, Continuous.PRIMARY, payload);
      } catch (IOException e) {
        if (!Continuous.fallback(String.valueOf(e.getMessage()))) throw e;
        result = AiSearch.generate(guarded, secret, Continuous.SECONDARY, payload);
      }
      if (!grounded(result)) return "";
      return parseConfirmed(AiSearch.extractGemini(result));
    } catch (Exception e) {
      return "";
    }
  }
}
