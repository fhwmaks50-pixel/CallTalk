package kr.hyuni.callbackup;

import android.content.Context;
import java.io.File;
import java.util.*;

// 통화방(≡ → 이 통화 삭제)과 통화 탭(꾹 눌러 다중 선택 → N개 삭제)이 함께 쓰는 삭제 도우미.
// - Drive 파일(대화 정리본 .txt · 오디오)은 영구 삭제 대신 휴지통(trashed:true)으로 옮긴다.
// - 폰의 캐시(목록 캐시 · 대기 편집 · 맥락 제안 · 브리핑)에서 그 통화의 흔적을 지운다.
// - 판정·목록 정리 부분은 순수 자바라 단위 테스트로 검증한다.
final class CallDelete {
  // 통화 삭제 결과: 정리본(.txt)조차 지우지 못했으면 FAILED, 정리본은 지웠지만 오디오를
  // 남은 대상이 있으면 PARTIAL, 모든 대상을 휴지통으로 옮겼으면 FULL.
  static final int DELETED_FAILED = 0;
  static final int DELETED_PARTIAL = 1;
  static final int DELETED_FULL = 2;

  private CallDelete() {}

  // 대상별 삭제 결과를 통화 단위 결과로 정리한다(순수 판정 — 단위 테스트 대상).
  static int outcome(boolean txtDeleted, boolean allDeleted) {
    if (!txtDeleted) return DELETED_FAILED;
    return allDeleted ? DELETED_FULL : DELETED_PARTIAL;
  }

  // 지울 Drive 파일 id 목록(대화 정리본 → 오디오 순, 중복·빈 값·로컬 항목 제외).
  static List<String> driveTargets(String txtId, String audioId) {
    List<String> out = new ArrayList<>();
    String t = txtId == null ? "" : txtId.trim();
    if (!t.isEmpty() && !LocalStore.isLocal(t)) out.add(t);
    String a = audioId == null ? "" : audioId.trim();
    // 로컬 모드의 audio 는 Drive id 가 아니라 폰 안의 파일 경로다.
    if (!a.isEmpty() && !LocalStore.isLocal(a) && !a.startsWith("/") && !out.contains(a))
      out.add(a);
    return out;
  }

  static Set<String> idsOf(String txtId) {
    Set<String> ids = new LinkedHashSet<>();
    if (txtId != null && !txtId.trim().isEmpty()) ids.add(txtId.trim());
    return ids;
  }

  // 목록 캐시에서 지우기 전에 그 통화의 전사 버전(미리보기 파일 이름)을 찾는다(순수 판정 — 단위 테스트 대상).
  static String versionOf(List<InboxCache.Item> items, String txtId) {
    if (items == null || txtId == null || txtId.isEmpty()) return "";
    for (InboxCache.Item it : items) {
      if (it != null && txtId.equals(it.id)) return it.version == null ? "" : it.version.trim();
    }
    return "";
  }

  // 지울 미리보기 버전을 정한다. 목록 캐시에서 못 찾으면(이미 지워졌거나 비어 있으면)
  // 호출부가 알고 있던 버전(fallback)을 쓰고, 둘 다 없거나 잘못됐으면 버전 없음("").
  static String versionFor(List<InboxCache.Item> items, String txtId, String fallback) {
    String v = versionOf(items, txtId);
    if ((v == null || v.isEmpty()) && fallback != null) v = fallback.trim();
    return TranscriptStore.validVersion(v) ? v : "";
  }

  // 지운 통화의 미리 받기 전사 파일을 영구 저장소(filesDir/transcripts)·예전 cacheDir에서 함께 지운다.
  static boolean removePreviews(File filesDir, File cacheDir, String version) {
    if (version == null || version.isEmpty()) return false;
    return TranscriptStore.delete(filesDir, cacheDir, version);
  }

  static List<InboxCache.Item> withoutItems(List<InboxCache.Item> items, Set<String> ids) {
    List<InboxCache.Item> kept = new ArrayList<>();
    if (items == null) return kept;
    for (InboxCache.Item it : items) {
      if (it == null) continue;
      if (ids != null && ids.contains(it.id)) continue;
      kept.add(it);
    }
    return kept;
  }

  static List<PendingEdits.Item> withoutPending(List<PendingEdits.Item> items, Set<String> ids) {
    List<PendingEdits.Item> kept = new ArrayList<>();
    if (items == null) return kept;
    for (PendingEdits.Item it : items) {
      if (it == null) continue;
      if (ids != null && ids.contains(it.id)) continue;
      kept.add(it);
    }
    return kept;
  }

  // 실제 삭제(방·목록 공용). txtId 는 대화 정리본 id(로컬이면 local:...), audioId 는 Drive 오디오 id 또는
  // 로컬 경로. audioName/audioSize 는 폰에 남은 원본을 찾아 백업 재업로드를 막는 데만 쓴다(없으면 건너뜀).
  static int delete(
      Context c,
      Drive d,
      String owner,
      String txtId,
      String audioId,
      String audioName,
      long audioSize,
      String fallbackVersion) {
    if (c == null || txtId == null || txtId.isEmpty()) return DELETED_FAILED;
    if (LocalStore.isLocal(txtId))
      return deleteLocal(c, owner, txtId, audioId, fallbackVersion) ? DELETED_FULL : DELETED_FAILED;
    if (d == null) return DELETED_FAILED;
    List<String> targets = driveTargets(txtId, audioId);
    if (targets.isEmpty()) return DELETED_FAILED;
    boolean txtOk = false, allOk = true;
    for (int i = 0; i < targets.size(); i++) {
      String target = targets.get(i);
      boolean targetOk = false;
      try {
        targetOk = d.trash(target);
      } catch (Exception e) {
        // 이미 휴지통에 있거나 사라진 파일(404)은 삭제된 것으로 본다.
        targetOk = "HTTP 404".equals(String.valueOf(e.getMessage()));
      }
      if (!targetOk) allOk = false;
      // driveTargets 는 대화 정리본(txtId)을 항상 맨 앞에 둔다.
      if (i == 0) txtOk = targetOk;
    }
    // 정리본을 지우지 못했으면 아무것도 정리하지 않는다.
    if (!txtOk) return DELETED_FAILED;
    // 정리본이 사라졌으면 오디오만 실패한 부분 성공이라도 캐시·재업로드 억제는 반드시 한다.
    cleanupCaches(c, owner, txtId, fallbackVersion);
    suppressReupload(c, owner, audioName, audioSize);
    return outcome(txtOk, allOk);
  }

  static boolean deleteLocal(
      Context c, String owner, String txtId, String audioId, String fallbackVersion) {
    boolean any = false;
    try {
      File tf = LocalStore.fileFor(c, txtId);
      if (tf != null && tf.isFile() && tf.delete()) any = true;
    } catch (Exception ignored) {
    }
    try {
      if (audioId != null && audioId.startsWith("/")) {
        File af = new File(audioId);
        if (af.isFile() && af.delete()) any = true;
      }
    } catch (Exception ignored) {
    }
    if (cleanupCaches(c, owner, txtId, fallbackVersion)) any = true;
    return any;
  }

  // 목록 캐시·대기 편집·맥락 제안·브리핑에서 그 통화를 지운다(파일이 실제로 지워지면 true).
  // fallbackVersion 은 목록 캐시에서 버전을 못 찾을 때 미리보기 파일을 지우는 데 쓴다.
  static boolean cleanupCaches(
      Context c, String owner, String txtId, String fallbackVersion) {
    if (c == null || txtId == null || txtId.isEmpty()) return false;
    boolean any = false;
    Set<String> ids = idsOf(txtId);
    String version = "";
    try {
      File cache = new File(c.getFilesDir(), "inbox_cache.json");
      List<InboxCache.Item> items = InboxCache.load(cache, owner);
      version = versionFor(items, txtId, fallbackVersion);
      List<InboxCache.Item> kept = withoutItems(items, ids);
      if (kept.size() != items.size() && InboxCache.save(cache, owner, kept)) any = true;
    } catch (Exception ignored) {
    }
    try {
      // 빠른 로딩으로 미리 받아 둔 전사(preview-<version>)도 함께 정리한다.
      if (removePreviews(c.getFilesDir(), c.getCacheDir(), version)) any = true;
    } catch (Exception ignored) {
    }
    try {
      if (PendingQueue.remove(c, owner, txtId)) any = true;
    } catch (Exception ignored) {
    }
    try {
      File file = new File(c.getFilesDir(), ContextPending.FILE);
      if (ContextPending.removeCall(file, txtId)) any = true;
    } catch (Exception ignored) {
    }
    try {
      File brief = Briefing.fileFor(c, txtId);
      if (brief != null && brief.isFile() && brief.delete()) any = true;
    } catch (Exception ignored) {
    }
    try {
      TempUpgradePolicy.clear(new Vault(c).p, txtId);
    } catch (Exception ignored) {
    }
    return any;
  }

  // 폰에 남은 원본이 있으면 백업이 같은 통화를 다시 올리지 않게 보관 표시를 남긴다.
  static void suppressReupload(Context c, String owner, String audioName, long audioSize) {
    if (c == null || audioName == null || audioName.trim().isEmpty()) return;
    String name = audioName.trim();
    if (name.toLowerCase(Locale.ROOT).endsWith(".txt")) name = name.substring(0, name.length() - 4);
    try {
      Vault v = new Vault(c);
      File local = LocalAudio.find(c, v, name, audioSize > 0 ? audioSize : -1);
      if (local != null) Backup.suppressReupload(c, owner, local);
    } catch (Exception ignored) {
    }
  }
}
