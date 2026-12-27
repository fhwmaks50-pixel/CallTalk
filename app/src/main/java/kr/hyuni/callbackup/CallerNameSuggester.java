package kr.hyuni.callbackup;

import android.content.Context;
import java.util.*;

// 미저장 번호 상대의 별칭을 AI에게 추천받아 AliasStore에 캐시한다.
// - 보내는 것은 대화 글뿐이다(오디오·파일 절대 전송 안 함).
// - 사용자가 켠 글 전용 엔진(Gemini/Groq/ChatGPT) 중 순위가 가장 높은 것만 쓴다. 꺼 둔 엔진은 건너뛴다.
// - 로컬 전용 모드(LocalModeLocks)에서는 어떤 경우에도 외부 호출을 하지 않는다.
// - 자동 파이프라인은 연락처에 이미 있는 번호이거나 이미 별칭이 있으면 건너뛴다.
final class CallerNameSuggester {
  static final class Outcome {
    final List<String> suggestions = new ArrayList<>();
    String message = "";

    Outcome() {}

    Outcome(List<String> list, String message) {
      if (list != null) suggestions.addAll(list);
      this.message = message == null ? "" : message;
    }

    boolean ok() {
      return !suggestions.isEmpty();
    }
  }

  private CallerNameSuggester() {}

  static boolean isLocalOnly(Vault v) {
    return v == null
        || LocalModeLocks.locked(
            v.owner(), v.p.getBoolean(LocalModeLocks.PREF_LOCAL, false));
  }

  static String pickEngine(Vault v) {
    if (v == null) return "";
    return ContactAliases.pickTextEngine(
        AiKeys.priority(v.p),
        AiKeys.enabledSet(v.p),
        new LinkedHashSet<>(AiKeys.available(v)));
  }

  // UI 버튼이나 자동 파이프라인을 부르기 전에 막힌 이유. 쓸 수 있으면 "".
  static String blockedReason(Context c, Vault v) {
    if (v == null) return "AI 이름 추천을 지금 쓸 수 없어요";
    if (isLocalOnly(v)) return "로컬 전용 모드에서는 AI 이름 추천을 쓸 수 없어요";
    if (!v.online()) return "인터넷에 연결되면 AI 이름을 추천해 드려요";
    String engine = pickEngine(v);
    if (engine.isEmpty()) {
      Set<String> keys = AiKeys.available(v);
      if (keys.isEmpty()) return "AI 엔진 키를 먼저 연결해 주세요";
      return "사용으로 켠 AI 엔진이 없어요 · AI 대화 정리 설정에서 켜 주세요";
    }
    if (!AiKeys.ready(v, engine)) return "사용으로 켠 AI 엔진이 없어요";
    if (!AiGuard.autoTranscribeAllowed(
        false, v.online(), engine, AiKeys.on(v.p, engine), AiKeys.has(v, engine)))
      return "AI 이름 추천을 지금 쓸 수 없어요";
    return "";
  }

  static Outcome suggest(
      Context context, Vault v, String rawTitle, String transcriptRaw, boolean automatic) {
    if (context == null || v == null || rawTitle == null) return new Outcome();
    if (!ContactAliases.isPhoneOnly(rawTitle)) return new Outcome();
    Context c = context.getApplicationContext();
    String owner = v.owner();
    if (automatic) {
      if (AliasStore.hasAlias(c, rawTitle) || !AliasStore.confirmedUnsaved(c, rawTitle))
        return new Outcome();
    }
    String blocked = blockedReason(c, v);
    if (!blocked.isEmpty()) return new Outcome(null, blocked);
    String engine = pickEngine(v);
    boolean localOnly = isLocalOnly(v);
    boolean online = v.online();
    boolean on = AiKeys.on(v.p, engine);
    boolean hasKey = AiKeys.has(v, engine);
    if (!ContactAliases.recommendAllowed(
        true, false, false, localOnly, online, engine, on, hasKey))
      return new Outcome(null, "AI 이름 추천을 지금 쓸 수 없어요");
    String secret = AiKeys.get(v, engine);
    if (secret.isEmpty()) return new Outcome(null, "AI 엔진 키를 먼저 연결해 주세요");
    // v1.2.0: 1순위 — AI 자동 조회 토글이 켜져 있으면 Gemini 구글 검색으로 번호의 상호명을 먼저 확인한다.
    // 웹에서 상호명이 확실히 확인되면 대화 내용 기반 AI 추천(추측)은 생략한다.
    if (PhoneLookup.enabled(v.p) && AliasStore.confirmedUnsaved(c, rawTitle)) {
      String confirmed = PhoneLookup.confirm(v, rawTitle);
      if (!confirmed.isEmpty()) {
        List<String> found = Collections.singletonList(confirmed);
        if (!owner.equals(v.owner())) return new Outcome();
        AliasStore.cacheSuggestions(c, owner, rawTitle, found);
        return new Outcome(found, "");
      }
    }
    // 2순위 — 웹에서 확인되지 않을 때만 대화 내용으로 AI 추천을 받는다.
    String transcript = ContactAliases.transcriptSnippet(transcriptRaw);
    if (transcript.isEmpty()) return new Outcome(null, "대화 내용이 없어서 이름을 추천할 수 없어요");

    boolean business = ContactAliases.isTollFreeOrBusiness(rawTitle);
    String system = ContactAliases.buildSystemPrompt(business);
    String user = ContactAliases.privatePrompt(business, transcript);
    String reply;
    try {
      reply = SummaryBackfill.ask(v, engine, secret, system, user);
    } catch (Exception e) {
      String msg = String.valueOf(e.getMessage());
      if (msg.contains("429"))
        return new Outcome(null, "AI 한도에 걸려 추천을 받지 못했어요 · 잠시 뒤 다시 시도해 주세요");
      if (msg.contains("401") || msg.contains("403"))
        return new Outcome(null, "AI 키를 확인해 주세요");
      return new Outcome(null, "이름을 추천하지 못했어요 · 다시 시도해 주세요");
    }
    List<String> res = ContactAliases.parseSuggestions(reply);
    if (res.isEmpty()) return new Outcome(null, "추천할 이름을 찾지 못했어요");
    if (!owner.equals(v.owner())) return new Outcome();
    AliasStore.cacheSuggestions(c, owner, rawTitle, res);
    return new Outcome(res, "");
  }
}
