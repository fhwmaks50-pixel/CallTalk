package kr.hyuni.callbackup;

import android.content.Context;
import java.io.File;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// 현장 녹음 정지 후 자동 파이프라인(녹음 서비스가 원본 .m4a 저장을 마친 뒤 시작):
//   1) 원본 .m4a 전체를 기존 전체 전사 파이프라인(RoomActivity.transcribeFull)으로 다시 돌려 최종 전사본으로 교체
//   2) 그 전사본에 AI 맥락 교정을 딱 한 번 (AiKeys.searchEngine(v) — Gemini 기본, OpenAI 를 켜 두면 GPT)
//   3) 브리핑·마인드맵 생성 (기존 Briefing/SummaryBackfill.ask, 글 전용 엔진 CallerNameSuggester.pickEngine)
// 각 단계는 서로 독립적이다. 교정이 실패·건너뜀이어도 브리핑은 진행하고, 어느 단계가 실패해도 녹음·전사본은 유지된다.
// 로컬 전용 모드(AiGuard/LocalModeLocks)나 오프라인이면 자동 전송하지 않는다.
// 이미 같은 전사문으로 브리핑이 만들어져 있으면 다시 만들지 않는다(중복 실행·화면 재진입 방지).
final class FullRetranscribe {
  // 같은 녹음 id 에 대한 자동 파이프라인이 동시에 두 번 돌지 않게 한다.
  static final Set<String> RUNNING = ConcurrentHashMap.newKeySet();
  // 재생 길이가 확인됐고 이보다 짧으면 자동 전사를 건너뛴다(너무 짧은 녹음의 환각 방지).
  static final long AUTO_MIN_DURATION_MS = 3000L;

  private FullRetranscribe() {}

  // 순수 가드(단위 테스트 대상): 길이를 모를 때(<=0)는 막지 않고, 0 < 길이 < 3000 이면 건너뛴다.
  static boolean tooShortForAutoTranscribe(long durationMs) {
    return durationMs > 0 && durationMs < AUTO_MIN_DURATION_MS;
  }

  // 자동 경로에서만 3초 미만 스킵 가드를 적용한다(수동 다시 정리는 사용자가 확인한 요청 — 단위 테스트 대상).
  static boolean skipAutoForDuration(boolean auto, long durationMs) {
    return auto && tooShortForAutoTranscribe(durationMs);
  }

  // 자동 전사 결과에 타임스탬프 환각 필터를 적용한다(순수 함수 — 단위 테스트 대상).
  // 실제 길이(+여유)보다 뒤 시각으로 찍힌 가짜 줄을 지운다. 길이를 모를 때(<=0)는 원문 그대로.
  // 대사 줄이 있었는데 모두 지워졌으면 빈 문자열(= 저장하지 않을 결과)을 돌려준다.
  static String filterTranscript(String text, long durationMs) {
    if (text == null) return "";
    if (durationMs <= 0) return text;
    return Transcript.dropHallucinated(text, durationMs, Transcript.HALLUCINATION_GRACE_MS);
  }

  // 3초 미만 스킵 · 환각 필터를 거친 뒤 저장할 대화가 비었는지(순수 판정 — 단위 테스트 대상).
  static boolean emptyAfterFilter(String text) {
    return text == null || text.trim().isEmpty();
  }

  static void start(Context context, String id, File audio, String draftRaw) {
    if (context == null || id == null || id.isEmpty() || audio == null || !audio.isFile()) return;
    if (!RUNNING.add(id)) return;
    final Context app = context.getApplicationContext();
    try {
      Thread th =
          new Thread(
              () -> {
                try {
                  run(app, id, audio, draftRaw);
                } finally {
                  RUNNING.remove(id);
                }
              },
              "calltalk-full-retranscribe");
      th.setDaemon(true);
      th.start();
    } catch (Exception e) {
      RUNNING.remove(id);
    }
  }

  // 자동 맥락 교정을 보내도 되는지(순수 함수 — 단위 테스트 대상). 로컬 전용·오프라인·꺼진 엔진·키 없음은 거부.
  static boolean autoCorrectAllowed(
      boolean localOnly, boolean online, String engine, boolean engineOn, boolean hasKey) {
    if (engine == null || engine.isEmpty()) return false;
    return AiGuard.contextCorrectAllowed(localOnly, online, engineOn) && hasKey;
  }

  // 브리핑·마인드맵 자동 생성을 해도 되는지(같은 경계: 로컬 전용·오프라인·꺼진 엔진·키 없음은 거부).
  static boolean briefingAllowed(
      boolean localOnly, boolean online, String engine, boolean engineOn, boolean hasKey) {
    if (engine == null || engine.isEmpty()) return false;
    return AiGuard.contextCorrectAllowed(localOnly, online, engineOn) && hasKey;
  }

  static void run(Context app, String id, File audio, String draftRaw) {
    try {
      Vault v = new Vault(app);
      if (LocalStore.deleted(app, id) || NewCallPipeline.isLocalOnly(v) || !v.online()) return;
      String engine = AiKeys.firstReady(v);
      if (engine.isEmpty() || !AiKeys.ready(v, engine) || EngineSettings.WHISPER.equals(engine)) return;
      String key = AiKeys.get(v, engine);
      if (key.isEmpty()) return;
      int mi = v.p.getInt("model", 0);
      if (mi < 0 || mi >= Vault.MODELS.length) mi = 0;
      String openaiModel = Vault.MODELS[mi];
      // 안전 가드: 실제 재생 길이가 3초 미만이면 자동 전사를 하지 않는다.
      long durationMs = Recordings.durationOf(audio);
      if (skipAutoForDuration(true, durationMs)) return;
      if (!AiGuard.current(v, engine, key, false) || LocalStore.deleted(app, id)) return;
      String text = RoomActivity.transcribeFull(app, engine, key, openaiModel, "", audio,
          AiGuard.client(Drive.HTTP, v, engine, key, false, () -> !LocalStore.deleted(app, id)), true);
      if (!AiGuard.current(v, engine, key, false) || text == null || text.trim().isEmpty()) return;
      // 타임스탬프 환각 필터: 실제 길이(+여유)보다 뒤 시각으로 찍힌 가짜 줄은 지운다.
      // 모든 줄이 지워지면 빈 결과로 보아 저장하지 않는다(환각 드라마 방지).
      if (durationMs > 0) {
        text = filterTranscript(text, durationMs);
        if (emptyAfterFilter(text)) return;
      }
      String expected = draftRaw == null ? "" : draftRaw;
      String current = LocalStore.read(app, id);
      // 그새 사용자가 방에서 고쳤거나 다른 전사본이 들어왔으면 덮어쓰지 않는다.
      if (!current.equals(expected)) return;
      if (!LocalStore.saveIfUnchanged(app, id, current, text)) return;
      TempUpgradePolicy.clear(v.p, id);
      Recorder.fullDoneSeq++;
      Recorder.notifyChanged();
      // 2) 전체 전사가 끝난 시점에 이 전사본만 대상으로 맥락 교정을 딱 한 번 실행한다.
      String finalText = correctOnce(app, v, id, audio, text);
      // 3) 이어서 브리핑·마인드맵을 만든다(교정이 건너뛰어져도 독립적으로 진행).
      briefingOnce(app, v, id, finalText);
    } catch (Exception ignored) {
    }
  }

  // 정지 후 전체 전사본에 대한 1회 자동 맥락 교정.
  // 확실한 오타는 조용히 저장하고, 숫자·애매한 변경은 ContextPending 에 '확인 필요' 제안으로 남긴다.
  static String correctOnce(Context app, Vault v, String id, File audio, String raw) {
    try {
      boolean localOnly = NewCallPipeline.isLocalOnly(v);
      boolean online = v != null && v.online();
      String engine = v == null ? "" : AiKeys.searchEngine(v);
      if (v == null
          || !autoCorrectAllowed(localOnly, online, engine, AiKeys.on(v.p, engine), AiKeys.has(v, engine)))
        return raw;
      String key = AiKeys.get(v, engine);
      if (key.isEmpty()) return raw;
      String hint = VocabDict.hint(v.p.getString(VocabDict.PREF, ""), "");
      String system = ContextCorrect.systemPrompt(PromptStore.get(app), hint);
      if (!ContextCorrector.enabled(v.p) || LocalStore.deleted(app, id)) return raw;
      List<ContextCorrect.Change> changes = ContextCorrector.ask(v, engine, key, system, raw);
      ContextCorrect.Result res = ContextCorrect.apply(raw, changes);
      // 응답을 기다리는 동안 사용자가 방에서 고쳤으면 자동 적용하지 않는다.
      String latest = LocalStore.read(app, id);
      if (!latest.equals(raw)) return raw;
      String out = raw;
      if (res.changed() && LocalStore.saveIfUnchanged(app, id, raw, res.text)) {
        out = res.text;
        TempUpgradePolicy.clear(v.p, id);
        Recorder.fullDoneSeq++;
        Recorder.notifyChanged();
      }
      if (!res.pending.isEmpty()) {
        String title = titleOf(audio);
        ContextPending.add(
            new File(app.getFilesDir(), ContextPending.FILE),
            id,
            title,
            res.pending,
            System.currentTimeMillis());
        if (audio != null) {
          InboxCache.Item item =
              new InboxCache.Item(
                  id,
                  audio.getName(),
                  title,
                  audio.getAbsolutePath(),
                  audio.length(),
                  "",
                  audio.lastModified(),
                  "",
                  audio.lastModified(),
                  "");
          ContextCorrector.notifyPending(app, item);
        }
      }
      return out;
    } catch (Exception e) {
      return raw; // 401/429/네트워크 오류 등: 전체 전사본을 그대로 둔다
    }
  }

  // 전체 전사본(교정본)으로 브리핑·마인드맵을 1회 생성해 Briefing 캐시(filesDir/briefings/<id>.json)에 저장한다.
  // - 엔진은 RoomActivity.generateBriefing 과 같은 글 전용 엔진 선택(CallerNameSuggester.pickEngine)을 따른다.
  // - 이미 같은 전사문(fp)으로 브리핑이 있으면 다시 만들지 않는다.
  // - 한 줄 요약이 나오면 기존 generateBriefing 처럼 전사문 헤더 요약도 새로 맞춘다.
  static String briefingOnce(Context app, Vault v, String id, String raw) {
    try {
      if (raw == null || raw.trim().isEmpty() || v == null) return raw;
      // 이미 같은 전사문으로 만들어 둔 브리핑이 있으면 건너뛴다(중복 실행·재진입 방지).
      Briefing.Data existing = Briefing.load(app, id);
      if (existing != null && !Briefing.stale(existing, raw)) return raw;
      boolean localOnly = NewCallPipeline.isLocalOnly(v);
      boolean online = v.online();
      String engine = CallerNameSuggester.pickEngine(v);
      if (engine.isEmpty()) return raw;
      if (!briefingAllowed(localOnly, online, engine, AiKeys.on(v.p, engine), AiKeys.has(v, engine)))
        return raw;
      String key = AiKeys.get(v, engine);
      if (key.isEmpty()) return raw;
      String system = Briefing.systemPrompt(PromptStore.get(app));
      String transcript = Briefing.transcriptForAi(raw);
      if (transcript == null || transcript.trim().isEmpty()) return raw;
      String fp = Briefing.fingerprint(raw);
      if (LocalStore.deleted(app, id)) return raw;
      String reply = SummaryBackfill.ask(v, engine, key, system, transcript);
      Briefing.Data data = Briefing.parse(reply);
      if (data == null || data.empty()) return raw;
      data.fp = fp;
      // 응답을 기다리는 동안 사용자가 전사본을 고쳤으면 덮어쓰지 않는다.
      String latest = LocalStore.read(app, id);
      if (!latest.equals(raw)) return raw;
      Briefing.save(app, id, data);
      // 한 줄 요약이 있으면 전사문 헤더 요약도 새로 맞춘다.
      if (data.summary != null && !data.summary.isEmpty()) {
        String after = SummaryBackfillPolicy.replaceSummary(raw, data.summary);
        if (after != null && !after.equals(raw) && LocalStore.saveIfUnchanged(app, id, raw, after)) {
          data.fp = Briefing.fingerprint(after);
          Briefing.save(app, id, data);
          Recorder.fullDoneSeq++;
          Recorder.notifyChanged();
          return after;
        }
      }
      return raw;
    } catch (Exception e) {
      return raw; // 브리핑 실패: 전사본·녹음은 그대로 둔다
    }
  }

  static String titleOf(File audio) {
    return audio == null ? "" : Transcript.stem(audio.getName());
  }
}
