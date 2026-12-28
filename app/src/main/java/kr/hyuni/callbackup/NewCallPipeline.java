package kr.hyuni.callbackup;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;

// 새 녹음이 자동 전사되어 .txt가 Drive에 저장된 직후 한 번에 도는 정리 파이프라인(v2.14).
//   전사(이미 끝남) → 1줄 요약(비었을 때) → 맥락 교정(기존 설정 ContextCorrector가 켜져 있을 때만)
//   → (미저장 번호이고 별칭·연락처가 없을 때) AI 이름 추천 캐시.
// - 어느 단계가 실패·429·401을 만나도 이미 저장된 전사문은 절대 잃지 않는다(모두 조용히 건너뜀).
// - 사용자가 직접 고친 내용(PendingQueue/EditStamp)은 절대 덮어쓰지 않는다.
// - 로컬 전용 모드/LocalModeLocks 잠금 상태에서는 외부 호출을 0으로 막는다.
// - 꺼 둔 엔진은 키가 있어도 절대 부르지 않는다.
final class NewCallPipeline {
  private NewCallPipeline() {}

  static boolean isLocalOnly(Vault v) {
    return v == null
        || LocalModeLocks.locked(
            v.owner(), v.p.getBoolean(LocalModeLocks.PREF_LOCAL, false));
  }

  // Backup이 새 .txt 업로드·검증을 끝낸 직후 호출한다. 어떤 예외도 밖으로 던지지 않는다.
  static void afterTranscribe(
      Context context,
      Vault v,
      Drive d,
      String txtId,
      String audioName,
      String rawText,
      long recordedMs,
      BooleanSupplier active) {
    if (context == null
        || v == null
        || d == null
        || txtId == null
        || txtId.isEmpty()
        || audioName == null
        || audioName.isEmpty()
        || rawText == null
        || rawText.isEmpty()) return;
    BooleanSupplier alive = active == null ? () -> true : active;
    try {
      Context c = context.getApplicationContext();
      if (isLocalOnly(v) || !v.online()) return;
      String current = rawText;
      if (alive.getAsBoolean()) current = fillSummary(c, v, d, txtId, audioName, current);
      if (alive.getAsBoolean() && ContextCorrector.enabled(v.p))
        current = correctContext(c, v, d, txtId, audioName, current);
      // v1.2.6: 캘린더 약속 연동이 켜져 있을 때만 약속 한 건을 찾아 저장·알림·등록한다(꺼짐이면 아무 일 없음).
      if (alive.getAsBoolean()) {
        try {
          CalendarBridge.afterTranscribe(c, v, txtId, audioName, current, recordedMs, alive);
        } catch (Exception ignored) {
        }
      }
      if (alive.getAsBoolean()) {
        try {
          String title = Transcript.contact(audioName);
          if (ContactAliases.isPhoneOnly(title)
              && !AliasStore.hasAlias(c, title)
              && AliasStore.confirmedUnsaved(c, title)) {
            CallerNameSuggester.suggest(c, v, title, current, true);
          }
        } catch (Exception ignored) {
        }
      }
    } catch (Exception ignored) {
    }
  }

  // 1) 헤더 요약이 비어 있거나 '(Deepgram 전사 · 요약 대기)' 자리 표시면 글 전용 AI로 한 줄 요약을 채운다.
  private static String fillSummary(
      Context c, Vault v, Drive d, String txtId, String audioName, String current) {
    try {
      if (!SummaryBackfillPolicy.needsSummary(current)) return current;
      String engine = CallerNameSuggester.pickEngine(v);
      if (engine.isEmpty() || !AiKeys.ready(v, engine)) return current;
      boolean localOnly = isLocalOnly(v);
      if (!AiGuard.autoTranscribeAllowed(
          localOnly, v.online(), engine, AiKeys.on(v.p, engine), AiKeys.has(v, engine)))
        return current;
      String secret = AiKeys.get(v, engine);
      if (secret.isEmpty()) return current;
      String transcript = SummaryBackfillPolicy.balancedTranscript(current);
      if (transcript.isEmpty()) return current;
      String system = SummaryBackfillPolicy.systemPrompt(PromptStore.get(c));
      String reply = SummaryBackfill.ask(v, engine, secret, system, transcript);
      String summary = SummaryBackfillPolicy.parseReply(reply);
      if (summary.isEmpty()) return current;
      String next = SummaryBackfillPolicy.replaceSummary(current, summary);
      if (next == null || next.equals(current)) return current;
      // 구분선 아래 대화가 한 글자도 바뀌지 않았을 때만 헤더의 요약 줄만 바꿔 올린다.
      if (!SummaryBackfillPolicy.bodyOf(next).equals(SummaryBackfillPolicy.bodyOf(current)))
        return current;
      String owner = v.owner();
      long stamp = EditStamp.get(c, txtId);
      if (PendingQueue.blocksWrite(c, owner, txtId)) return current;
      d.replaceText(txtId, current, next);
      if (PendingQueue.blocksWrite(c, owner, txtId) || EditStamp.get(c, txtId) != stamp)
        return current;
      SummaryBackfill.updateLocalCache(c, owner, txtId, audioName, next, meta(d, txtId));
      v.log("새 통화 요약 정리 · " + audioName);
      return next;
    } catch (Exception ignored) {
      return current;
    }
  }

  // 2) 맥락 교정은 사용자가 기존에 켜 둔 경우(ContextCorrector.PREF_ON)에만 돈다.
  private static String correctContext(
      Context c, Vault v, Drive d, String txtId, String audioName, String current) {
    String owner = v.owner();
    try {
      String engine = AiKeys.searchEngine(v);
      if (engine.isEmpty() || !AiKeys.ready(v, engine)) return current;
      boolean localOnly = isLocalOnly(v);
      if (!AiGuard.contextCorrectAllowed(localOnly, v.online(), AiKeys.on(v.p, engine)))
        return current;
      String key = AiKeys.get(v, engine);
      if (key.isEmpty()) return current;
      PromptConfig cfg = PromptStore.get(c);
      String hint =
          VocabDict.hint(v.p.getString(VocabDict.PREF, ""), Transcript.contact(audioName));
      String system = ContextCorrect.systemPrompt(cfg, hint);
      List<ContextCorrect.Change> changes = ContextCorrector.ask(v, engine, key, system, current);
      ContextCorrect.Result res = ContextCorrect.apply(current, changes);
      long stamp = EditStamp.get(c, txtId);
      boolean edited =
          PendingQueue.blocksWrite(c, owner, txtId) || EditStamp.get(c, txtId) != stamp;
      if (res.changed() && !edited) {
        d.replaceText(txtId, current, res.text);
        SummaryBackfill.updateLocalCache(
            c, owner, txtId, audioName, res.text, meta(d, txtId));
        current = res.text;
        v.log("새 통화 맥락 교정 · " + audioName);
      }
      if (!res.pending.isEmpty() && !edited) {
        ContextPending.add(
            new File(c.getFilesDir(), ContextPending.FILE),
            txtId,
            Transcript.contact(audioName),
            res.pending,
            System.currentTimeMillis());
      }
      // 주기 맥락 교정 작업이 같은 새 정리본을 또 부르지 않게 이 버전은 처리 완료로 표시한다.
      try {
        if (!edited) {
          String version =
              Vault.hex(
                  MessageDigest.getInstance("SHA-256")
                      .digest(current.getBytes(StandardCharsets.UTF_8)));
          SharedPreferences done = c.getSharedPreferences(ContextCorrector.DONE_PREFS, 0);
          done.edit().putBoolean("v_" + version, true).apply();
        }
      } catch (Exception ignored) {
      }
      return current;
    } catch (Exception ignored) {
      return current;
    }
  }

  private static JSONObject meta(Drive d, String id) {
    try {
      return d.meta(id);
    } catch (Exception e) {
      return null;
    }
  }
}
