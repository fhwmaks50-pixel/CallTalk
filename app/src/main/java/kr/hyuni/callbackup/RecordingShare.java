package kr.hyuni.callbackup;

import android.app.Activity;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.content.FileProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// 선택형 공유: 요약·브리핑·마인드맵·전사본·원본 .m4a 중 고른 것을
//  - 이미지로 공유: 세로 카드 PNG(1080px 폭, 최대 4000px 높이 페이지)로 그려 공유
//  - 텍스트로 공유: 고른 글을 하나로 합쳐 공유(원본 음성은 파일로 함께 첨부)
// 순수 텍스트 조합·파일 이름·임시 파일 정리 로직은 단위 테스트에서 바로 검증한다.
final class RecordingShare {
  static final int IMG_W = 1080;
  static final int IMG_PAD = 56;
  static final int IMG_CARD_INSET = 24;
  static final int IMG_MAX_H = 4000;
  static final int MAX_PAGES = 10;
  static final String AUTHORITY_SUFFIX = ".updates";
  static final String SHARE_DIR = "share";

  static final int OPT_SUMMARY = 0, OPT_BRIEF = 1, OPT_MAP = 2, OPT_TRANSCRIPT = 3, OPT_AUDIO = 4;
  static final int OPT_MEETING = 5, OPT_INTERVIEW = 6;
  static final int OPT_COUNT = 7;

  private RecordingShare() {}

  // 공유할 녹음/통화 한 건의 정보.
  static final class Target {
    String id = "", title = "", audioPath = "", transcriptRaw = "";
    long dateMs, durationMs;

    static Target of(Recordings.Item it) {
      Target t = new Target();
      if (it == null) return t;
      t.id = it.id == null ? "" : it.id;
      t.title = it.title == null || it.title.isEmpty() ? Recordings.titleFor(it.startedAt) : it.title;
      t.audioPath = it.path == null ? "" : it.path;
      t.dateMs = it.startedAt;
      t.durationMs = it.durationMs;
      return t;
    }

    String titleString() {
      String s = title == null ? "" : title.trim();
      return s.isEmpty() ? "녹음" : s;
    }

    String whenText() {
      String d =
          dateMs > 0
              ? new SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.KOREA).format(new Date(dateMs))
              : "";
      String du = durationMs > 0 ? durationText(durationMs) : "";
      if (!d.isEmpty() && !du.isEmpty()) return d + " · " + du;
      return d.isEmpty() ? du : d;
    }
  }

  static final class Content {
    final Target target;
    String transcript = "", summary = "", root = "";
    final List<String> briefing = new ArrayList<>(), branches = new ArrayList<>();
    final List<String> attendees = new ArrayList<>(), agenda = new ArrayList<>();
    final List<String> decisions = new ArrayList<>(), todos = new ArrayList<>();
    final List<Briefing.Qa> qa = new ArrayList<>();

    Content(Target t) {
      target = t == null ? new Target() : t;
    }

    boolean hasSummary() {
      return summary != null && !summary.trim().isEmpty();
    }

    boolean hasBriefing() {
      return !briefing.isEmpty();
    }

    boolean hasMindmap() {
      return !branches.isEmpty();
    }

    boolean hasMeeting() {
      return !attendees.isEmpty() || !agenda.isEmpty() || !decisions.isEmpty() || !todos.isEmpty();
    }

    boolean hasInterview() {
      return !qa.isEmpty();
    }

    boolean hasTranscript() {
      return transcript != null && !transcript.trim().isEmpty();
    }

    boolean hasAudio() {
      String p = target.audioPath;
      return p != null && !p.isEmpty() && new File(p).isFile();
    }
  }

  static Content load(Context c, Target t) {
    Content ct = new Content(t);
    if (c == null || t == null) return ct;
    try {
      ct.transcript = t.transcriptRaw != null && !t.transcriptRaw.isEmpty() ? t.transcriptRaw : LocalStore.read(c, t.id);
    } catch (Exception ignored) {
    }
    if (!ct.transcript.trim().isEmpty()) {
      try {
        Transcript doc = new Transcript(ct.transcript);
        if (doc.summary != null) ct.summary = doc.summary;
      } catch (Exception ignored) {
      }
    }
    try {
      Briefing.Data d = Briefing.load(c, t.id);
      if (Briefing.matches(d, ct.transcript)) {
        if (d.summary != null && !d.summary.trim().isEmpty()) ct.summary = d.summary;
        ct.briefing.addAll(d.briefing);
        ct.root = d.root == null ? "" : d.root;
        ct.branches.addAll(d.branches);
        ct.attendees.addAll(d.attendees);
        ct.agenda.addAll(d.agenda);
        ct.decisions.addAll(d.decisions);
        ct.todos.addAll(d.todos);
        ct.qa.addAll(d.qa);
        if (ct.root.isEmpty() && !ct.summary.isEmpty()) ct.root = Briefing.clean(ct.summary, 14);
      }
    } catch (Exception ignored) {
    }
    return ct;
  }

  // ───────────────────────── 순수 로직 (단위 테스트) ─────────────────────────

  static String durationText(long ms) {
    long total = Math.max(0, ms) / 1000;
    long h = total / 3600, m = total % 3600 / 60, s = total % 60;
    if (h > 0) return String.format(Locale.ROOT, "%d시간 %d분", h, m);
    if (m > 0) return String.format(Locale.ROOT, "%d분 %d초", m, s);
    return String.format(Locale.ROOT, "%d초", s);
  }

  // 공유용 임시 파일 이름(확장자 제외): YYYYMMDD_HHmm_제목(정리된 글자, 최대 24자).
  static String fileBase(String title, long dateMs) {
    long at = dateMs > 0 ? dateMs : System.currentTimeMillis();
    String stamp = new SimpleDateFormat("yyyyMMdd_HHmm", Locale.KOREA).format(new Date(at));
    String t = title == null ? "" : title.trim();
    t = t.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]+", " ");
    t = t.replaceAll("[^\\p{L}\\p{N}_-]+", "_");
    t = t.replaceAll("_+", "_").replaceAll("^_+|_+$", "");
    if (t.length() > 24) t = t.substring(0, 24).replaceAll("_+$", "");
    return t.isEmpty() ? stamp + "_녹음" : stamp + "_" + t;
  }

  // 고른 항목(빈 값은 선택 안 함)을 하나의 공유 글자로 합친다.
  static String composeText(
      String title,
      String when,
      String summary,
      List<String> briefing,
      String mapRoot,
      List<String> branches,
      String transcript) {
    return composeText(
        title, when, summary, briefing, mapRoot, branches, null, null, null, null, null, transcript);
  }

  static String composeText(
      String title,
      String when,
      String summary,
      List<String> briefing,
      String mapRoot,
      List<String> branches,
      List<String> attendees,
      List<String> agenda,
      List<String> decisions,
      List<String> todos,
      List<Briefing.Qa> qa,
      String transcript) {
    StringBuilder sb = new StringBuilder();
    String head = title == null ? "" : title.trim();
    if (!head.isEmpty()) sb.append("[").append(head).append("]");
    if (when != null && !when.trim().isEmpty()) {
      if (sb.length() > 0) sb.append(" ");
      sb.append(when.trim());
    }
    addSection(sb, "한 줄 요약", summary);
    if (briefing != null && !briefing.isEmpty()) {
      StringBuilder b = new StringBuilder();
      for (String s : briefing) {
        if (s == null || s.trim().isEmpty()) continue;
        if (b.length() > 0) b.append("\n");
        b.append("• ").append(s.trim());
      }
      addSection(sb, "전체 브리핑", b.toString());
    }
    String root = mapRoot == null ? "" : mapRoot.trim();
    boolean hasBranch = false;
    StringBuilder m = new StringBuilder();
    if (!root.isEmpty()) m.append("중심: ").append(root);
    if (branches != null) {
      for (String b : branches) {
        if (b == null || b.trim().isEmpty()) continue;
        if (m.length() > 0) m.append("\n");
        m.append("- ").append(b.trim());
        hasBranch = true;
      }
    }
    if (!root.isEmpty() || hasBranch) addSection(sb, "마인드맵", m.toString());
    addSection(sb, "회의록", meetingBody(attendees, agenda, decisions, todos));
    addSection(sb, "인터뷰", interviewBody(qa));
    addSection(sb, "전사본", transcript);
    return sb.toString().trim();
  }

  // 회의록 섹션 글(텍스트 공유·카드 PNG 공용).
  static String meetingBody(
      List<String> attendees, List<String> agenda, List<String> decisions, List<String> todos) {
    StringBuilder sb = new StringBuilder();
    if (attendees != null) {
      StringBuilder a = new StringBuilder();
      for (String s : attendees) {
        if (s == null || s.trim().isEmpty()) continue;
        if (a.length() > 0) a.append(", ");
        a.append(s.trim());
      }
      if (a.length() > 0) sb.append("참석자: ").append(a);
    }
    addBulletField(sb, "안건", agenda);
    addBulletField(sb, "결정사항", decisions);
    addBulletField(sb, "할 일", todos);
    return sb.toString().trim();
  }

  private static void addBulletField(StringBuilder sb, String name, List<String> items) {
    if (items == null) return;
    StringBuilder b = new StringBuilder();
    for (String s : items) {
      if (s == null || s.trim().isEmpty()) continue;
      if (b.length() > 0) b.append("\n");
      b.append("• ").append(s.trim());
    }
    if (b.length() == 0) return;
    if (sb.length() > 0) sb.append("\n");
    sb.append(name).append("\n").append(b);
  }

  // 인터뷰 섹션 글: Q1./A1. 쌍으로 정리한다.
  static String interviewBody(List<Briefing.Qa> qa) {
    if (qa == null) return "";
    StringBuilder sb = new StringBuilder();
    int n = 0;
    for (Briefing.Qa x : qa) {
      if (x == null) continue;
      String q = x.q == null ? "" : x.q.trim();
      String a = x.a == null ? "" : x.a.trim();
      if (q.isEmpty() && a.isEmpty()) continue;
      n++;
      if (sb.length() > 0) sb.append("\n\n");
      sb.append("Q").append(n).append(". ").append(q);
      sb.append("\nA").append(n).append(". ").append(a);
    }
    return sb.toString().trim();
  }

  private static void addSection(StringBuilder sb, String name, String body) {
    if (body == null || body.trim().isEmpty()) return;
    if (sb.length() > 0) sb.append("\n\n");
    sb.append("■ ").append(name).append("\n").append(body.trim());
  }

  // 공유용 임시 폴더에서 24시간 넘은 파일을 지운다.
  static int cleanupOld(File dir, long now) {
    if (dir == null || !dir.isDirectory()) return 0;
    File[] list = dir.listFiles();
    if (list == null) return 0;
    long cutoff = now - 24L * 60 * 60 * 1000;
    int n = 0;
    for (File f : list) {
      if (f == null || !f.isFile()) continue;
      try {
        if (f.lastModified() < cutoff && f.delete()) n++;
      } catch (Exception ignored) {
      }
    }
    return n;
  }

  static File shareDir(Context c) {
    File d = new File(c.getCacheDir(), SHARE_DIR);
    if (!d.isDirectory()) d.mkdirs();
    return d;
  }

  // ───────────────────────── 선택형 공유 시트 ─────────────────────────

  static int dp(Context c, int n) {
    return Math.round(n * c.getResources().getDisplayMetrics().density);
  }

  static void openSheet(Activity a, Target t) {
    if (a == null || a.isFinishing() || t == null) return;
    // v1.2.2: 전사본이 메모리에 없으면 큰 파일(최대 수 MB) 읽기·파싱이 필요해 UI 스레드 밖에서 준비한다.
    boolean needsLoad = t.transcriptRaw == null || t.transcriptRaw.isEmpty();
    if (!needsLoad) {
      openSheetWith(a, t, load(a, t));
      return;
    }
    final Context app = a.getApplicationContext();
    new Thread(
            () -> {
              final Content ct = load(app, t);
              a.runOnUiThread(
                  () -> {
                    if (a.isFinishing() || a.isDestroyed()) return;
                    openSheetWith(a, t, ct);
                  });
            },
            "calltalk-share-load")
        .start();
  }

  static void openSheetWith(Activity a, Target t, Content ct) {
    if (a == null || a.isFinishing() || t == null || ct == null) return;
    final AppTheme.Palette p = AppTheme.load(a.getSharedPreferences("vault", 0));
    final Sheet s = Sheet.open(a, "공유하기", ct.target.titleString() + " · 공유할 항목을 골라 주세요");

    final boolean[] avail = {
      ct.hasSummary(),
      ct.hasBriefing(),
      ct.hasMindmap(),
      ct.hasTranscript(),
      ct.hasAudio(),
      ct.hasMeeting(),
      ct.hasInterview()
    };
    final boolean[] on = new boolean[OPT_COUNT];
    on[OPT_SUMMARY] = avail[OPT_SUMMARY];
    on[OPT_BRIEF] = avail[OPT_BRIEF];
    on[OPT_MAP] = avail[OPT_MAP];
    if (!on[OPT_SUMMARY] && !on[OPT_BRIEF] && !on[OPT_MAP]) on[OPT_TRANSCRIPT] = avail[OPT_TRANSCRIPT];
    on[OPT_AUDIO] = false;
    on[OPT_MEETING] = avail[OPT_MEETING];
    on[OPT_INTERVIEW] = avail[OPT_INTERVIEW];

    final String[] labels = {
      "한 줄 요약",
      "전체 브리핑",
      "마인드맵",
      "전사본 전체",
      "원본 음성 파일 (.m4a)",
      "회의록",
      "인터뷰"
    };
    final String[] descs = {
      avail[OPT_SUMMARY] ? "핵심을 담은 한 문장" : "아직 없어요",
      avail[OPT_BRIEF] ? "핵심 내용 " + ct.briefing.size() + "개" : "아직 없어요 · 브리핑에서 먼저 만들어 주세요",
      avail[OPT_MAP] ? "가운데 주제 + 가지 " + ct.branches.size() + "개" : "아직 없어요 · 브리핑에서 먼저 만들어 주세요",
      avail[OPT_TRANSCRIPT] ? "대화 정리본 전체" : "아직 없어요 · 전사한 대화가 없어요",
      avail[OPT_AUDIO] ? "녹음 원본 파일을 함께 첨부해요" : "원본 녹음 파일이 없어요",
      avail[OPT_MEETING] ? "참석자 · 안건 · 결정사항 · 할 일" : "아직 없어요 · 브리핑 탭에서 회의록을 정리해 주세요",
      avail[OPT_INTERVIEW] ? "질문·답변 " + ct.qa.size() + "개" : "아직 없어요 · 브리핑 탭에서 인터뷰를 정리해 주세요"
    };

    final TextView[] checks = new TextView[OPT_COUNT];
    for (int i = 0; i < labels.length; i++) {
      final int idx = i;
      LinearLayout row = new LinearLayout(a);
      row.setOrientation(LinearLayout.HORIZONTAL);
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setPadding(dp(a, 4), dp(a, 12), dp(a, 4), dp(a, 12));
      row.setContentDescription(labels[i] + (avail[i] ? "" : " · 없음"));
      TextView check = new TextView(a);
      check.setGravity(Gravity.CENTER);
      check.setTextSize(15);
      check.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
      checks[i] = check;
      paintCheck(a, check, p, on[i], avail[i]);
      row.addView(check, new LinearLayout.LayoutParams(dp(a, 26), dp(a, 26)));
      LinearLayout col = new LinearLayout(a);
      col.setOrientation(LinearLayout.VERTICAL);
      LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1);
      clp.leftMargin = dp(a, 12);
      row.addView(col, clp);
      TextView name = new TextView(a);
      name.setText(labels[i]);
      name.setTextSize(16);
      name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
      name.setTextColor(avail[i] ? p.ink : p.sub);
      col.addView(name);
      TextView desc = new TextView(a);
      desc.setText(descs[i]);
      desc.setTextSize(12);
      desc.setTextColor(p.sub);
      LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
      dlp.topMargin = dp(a, 2);
      col.addView(desc, dlp);
      row.setAlpha(avail[i] ? 1f : 0.55f);
      row.setClickable(true);
      row.setOnClickListener(
          v -> {
            if (!avail[idx]) return;
            on[idx] = !on[idx];
            paintCheck(a, checks[idx], p, on[idx], true);
          });
      s.add(row, 0);
      if (i < labels.length - 1) s.divider();
    }
    s.caption(
        "이미지로 공유하면 고른 요약·브리핑·마인드맵·회의록·인터뷰·전사본을 세로 카드 PNG로 만들어요."
            + " 원본 음성을 고르면 .m4a 파일로 함께 첨부돼요.");
    s.button(
        "이미지로 공유",
        true,
        () -> {
          if (!anySelected(on)) {
            return;
          }
          s.dismiss();
          startShare(a, ct, p, on, true);
        });
    s.button(
        "텍스트로 공유",
        false,
        () -> {
          if (!anySelected(on)) {
            return;
          }
          s.dismiss();
          startShare(a, ct, p, on, false);
        });
  }

  static boolean anySelected(boolean[] on) {
    if (on == null) return false;
    for (boolean b : on) if (b) return true;
    return false;
  }

  static void paintCheck(Activity a, TextView v, AppTheme.Palette p, boolean checked, boolean enabled) {
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.OVAL);
    g.setColor(checked ? p.accent : 0x00000000);
    g.setStroke(Math.max(1, dp(a, 2)), checked ? p.accent : p.sub);
    v.setBackground(g);
    v.setText(checked ? "✓" : "");
    v.setTextColor(p.onAccent);
    v.setContentDescription(checked ? "선택됨" : "선택 안 됨");
  }

  // ───────────────────────── 공유 실행 ─────────────────────────

  static void startShare(Activity a, Content ct, AppTheme.Palette p, boolean[] on, boolean image) {
    if (a == null || ct == null || on == null) return;
    boolean anyText =
        on.length > OPT_SUMMARY && on[OPT_SUMMARY]
            || on.length > OPT_BRIEF && on[OPT_BRIEF]
            || on.length > OPT_MAP && on[OPT_MAP]
            || on.length > OPT_TRANSCRIPT && on[OPT_TRANSCRIPT]
            || on.length > OPT_MEETING && on[OPT_MEETING]
            || on.length > OPT_INTERVIEW && on[OPT_INTERVIEW];
    if (!anyText) {
      if (on.length > OPT_AUDIO && on[OPT_AUDIO]) shareAudioFiles(a, Collections.singletonList(ct.target));
      return;
    }
    final boolean withAudio = on.length > OPT_AUDIO && on[OPT_AUDIO];
    if (withAudio && !ct.hasAudio()) { shareError(a, "선택한 음성 파일을 읽을 수 없어요"); return; }
    if (!image) {
      final String text =
          composeText(
              ct.target.titleString(),
              ct.target.whenText(),
              on.length > OPT_SUMMARY && on[OPT_SUMMARY] ? ct.summary : "",
              on.length > OPT_BRIEF && on[OPT_BRIEF] ? ct.briefing : null,
              on.length > OPT_MAP && on[OPT_MAP] ? ct.root : "",
              on.length > OPT_MAP && on[OPT_MAP] ? ct.branches : null,
              on.length > OPT_MEETING && on[OPT_MEETING] ? ct.attendees : null,
              on.length > OPT_MEETING && on[OPT_MEETING] ? ct.agenda : null,
              on.length > OPT_MEETING && on[OPT_MEETING] ? ct.decisions : null,
              on.length > OPT_MEETING && on[OPT_MEETING] ? ct.todos : null,
              on.length > OPT_INTERVIEW && on[OPT_INTERVIEW] ? ct.qa : null,
              on.length > OPT_TRANSCRIPT && on[OPT_TRANSCRIPT] ? ct.transcript : "");
      new Thread(
              () -> {
                List<Uri> uris = new ArrayList<>();
                if (withAudio) {
                  Uri u = audioUri(a, new File(ct.target.audioPath));
                  if (u != null) uris.add(u);
                }
                a.runOnUiThread(
                    () -> {
                      if (a.isFinishing() || a.isDestroyed()) return;
                      if (withAudio && uris.isEmpty()) { shareError(a, "음성 파일을 준비할 수 없어요"); return; }
                    shareUris(a, uris, withAudio ? "*/*" : "text/plain", text);
                    });
              })
          .start();
      return;
    }
    new Thread(
            () -> {
              List<File> files = renderCardImages(a, ct, p, on);
              List<Uri> uris = new ArrayList<>();
              for (File f : files) {
                Uri u = uriFor(a, f);
                if (u != null) uris.add(u);
              }
              if (withAudio) {
                Uri u = audioUri(a, new File(ct.target.audioPath));
                if (u != null) uris.add(u);
              }
              final String mime =
                  withAudio ? "*/*" : "image/png";
              a.runOnUiThread(
                  () -> {
                    if (a.isFinishing() || a.isDestroyed()) return;
                    if (!completeImages(files.size(), uris.size(), withAudio)) {
                    for (File file : files) file.delete();
                    shareError(a, "이미지 10장 한도를 넘었거나 파일을 준비하지 못했어요. 전체 내용은 텍스트로 공유해 주세요.");
                    return;
                  }
                  shareUris(a, uris, mime, null);
                  });
            })
        .start();
  }

  static Uri uriFor(Context c, File f) {
    if (c == null || f == null || !f.isFile()) return null;
    try {
      return FileProvider.getUriForFile(c, c.getPackageName() + AUTHORITY_SUFFIX, f);
    } catch (Exception e) {
      return null;
    }
  }

  static void shareUris(Activity a, List<Uri> uris, String mime, String text) {
    if (uris == null) uris = new ArrayList<>();
    boolean hasText = text != null && !text.trim().isEmpty();
    if (uris.isEmpty() && !hasText) {
      return;
    }
    Intent send = new Intent();
    if (uris.size() > 1) {
      send.setAction(Intent.ACTION_SEND_MULTIPLE);
      send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, new ArrayList<>(uris));
      send.setType(mime == null ? "*/*" : mime);
      if (hasText) send.putExtra(Intent.EXTRA_TEXT, text);
    } else if (uris.size() == 1) {
      send.setAction(Intent.ACTION_SEND);
      send.putExtra(Intent.EXTRA_STREAM, uris.get(0));
      send.setType(mime == null ? "*/*" : mime);
      if (hasText) send.putExtra(Intent.EXTRA_TEXT, text);
    } else {
      send.setAction(Intent.ACTION_SEND);
      send.setType("text/plain");
      send.putExtra(Intent.EXTRA_TEXT, text);
    }
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    if (!uris.isEmpty()) {
      try {
        ClipData clip = ClipData.newUri(a.getContentResolver(), "공유", uris.get(0));
        for (int i = 1; i < uris.size(); i++) clip.addItem(new ClipData.Item(uris.get(i)));
        send.setClipData(clip);
      } catch (Exception ignored) {
      }
    }
    try {
      a.startActivity(Intent.createChooser(send, "공유하기"));
    } catch (Exception ignored) {
    }
  }

  // 여러 녹음의 원본 .m4a 묶음 공유(ACTION_SEND_MULTIPLE).
  static void shareAudioFiles(Activity a, List<Target> targets) {
    if (a == null || targets == null) return;
    new Thread(
            () -> {
              List<Uri> uris = new ArrayList<>();
              for (Target t : targets) {
                if (t == null || t.audioPath == null || t.audioPath.isEmpty()) continue;
                File f = new File(t.audioPath);
                if (!f.isFile()) continue;
                Uri u = audioUri(a, f);
                if (u != null) uris.add(u);
              }
              a.runOnUiThread(
                  () -> {
                    if (a.isFinishing() || a.isDestroyed()) return;
                    if (uris.isEmpty() || uris.size() != targets.size()) {
                      shareError(a, "선택한 음성 파일을 모두 준비하지 못했어요. 저장 공간과 파일 권한을 확인해 주세요.");
                      return;
                    }
                    String type = targets.size() == 1 ? audioMime(targets.get(0).audioPath) : "audio/*";
                    shareUris(a, uris, type, null);
                  });
            })
        .start();
  }

  // ───────────────────────── 카드 PNG 렌더링 ─────────────────────────

  static TextPaint textPaint(int color, float size, boolean bold) {
    TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    tp.setColor(color);
    tp.setTextSize(size);
    tp.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    return tp;
  }

  static StaticLayout makeLayout(CharSequence text, TextPaint tp, int width, float extraSpacing) {
    return StaticLayout.Builder.obtain(text, 0, text.length(), tp, Math.max(1, width))
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(extraSpacing, 1f)
        .setIncludePad(false)
        .build();
  }

  static final class Piece {
    int kind; // 0 글자, 1 마인드맵, 2 빈 칸
    StaticLayout layout;
    View map;
    int height;
    int gapAfter;
  }

  static final class Placement {
    Piece piece;
    int startLine, endLine, y;
  }

  static final class Page {
    final List<Placement> places = new ArrayList<>();
    int startY, y, bottom;
  }

  static void addSpacer(List<Piece> out, int h) {
    if (out.isEmpty()) return;
    Piece p = new Piece();
    p.kind = 2;
    p.height = h;
    out.add(p);
  }

  static void addLabel(List<Piece> out, String name, AppTheme.Palette p, int width) {
    SpannableString s = new SpannableString("●  " + name);
    s.setSpan(new ForegroundColorSpan(p.accent), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    Piece pc = new Piece();
    pc.kind = 0;
    pc.layout = makeLayout(s, textPaint(p.ink, 32f, true), width, 2f);
    pc.height = pc.layout.getHeight();
    pc.gapAfter = 12;
    out.add(pc);
  }

  static void addBody(List<Piece> out, String text, TextPaint tp, int width, float spacing, int gapAfter) {
    Piece pc = new Piece();
    pc.kind = 0;
    pc.layout = makeLayout(text, tp, width, spacing);
    pc.height = pc.layout.getHeight();
    pc.gapAfter = gapAfter;
    out.add(pc);
  }

  // v1.2.2: MindmapView 는 생성자에서 GestureDetector → new Handler() 를 만들기 때문에 메인
  // 스레드에서만 생성할 수 있다. 공유 카드 PNG 는 백그라운드 스레드에서 그리므로, 생성·측정·
  // 레이아웃만 메인 스레드로 넘겨 받는다(그리기 draw 는 화면에 붙지 않은 뷰라 백그라운드 가능).
  // 이전에는 백그라운드에서 만들어 "Can't create handler inside thread" 가 조용히 삼켜져
  // 공유 이미지에서 마인드맵이 항상 빠졌다.
  static MindmapView mindmapFor(
      Context c, AppTheme.Palette p, String rootText, List<String> branchTexts, int width) {
    if (c == null) return null;
    final String root = rootText == null ? "" : rootText.trim();
    final List<String> branches =
        branchTexts == null ? Collections.emptyList() : new ArrayList<>(branchTexts);
    final MindmapView[] holder = new MindmapView[1];
    Runnable make =
        () -> {
          try {
            MindmapView map = new MindmapView(c, p);
            map.set(root.isEmpty() ? "브리핑" : root, branches);
            map.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            map.layout(0, 0, map.getMeasuredWidth(), map.getMeasuredHeight());
            holder[0] = map;
          } catch (Throwable ignored) {
          }
        };
    if (Looper.myLooper() == Looper.getMainLooper()) {
      make.run();
      return holder[0];
    }
    final CountDownLatch latch = new CountDownLatch(1);
    new Handler(Looper.getMainLooper())
        .post(
            () -> {
              make.run();
              latch.countDown();
            });
    try {
      if (!latch.await(5, TimeUnit.SECONDS)) return null;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return null;
    }
    return holder[0];
  }

  static List<Piece> buildPieces(Context c, AppTheme.Palette p, Content ct, boolean[] on, int width) {
    List<Piece> out = new ArrayList<>();
    boolean sel = on != null;
    if (sel && on.length > OPT_SUMMARY && on[OPT_SUMMARY] && ct.hasSummary()) {
      addLabel(out, "한 줄 요약", p, width);
      addBody(out, ct.summary.trim(), textPaint(p.ink, 40f, true), width, 6f, 0);
    }
    if (sel && on.length > OPT_BRIEF && on[OPT_BRIEF] && ct.hasBriefing()) {
      addSpacer(out, 28);
      addLabel(out, "전체 브리핑", p, width);
      StringBuilder b = new StringBuilder();
      for (String s : ct.briefing) {
        if (s == null || s.trim().isEmpty()) continue;
        if (b.length() > 0) b.append("\n");
        b.append("• ").append(s.trim());
      }
      addBody(out, b.toString(), textPaint(p.ink, 36f, false), width, 12f, 0);
    }
    if (sel && on.length > OPT_MAP && on[OPT_MAP] && ct.hasMindmap()) {
      addSpacer(out, 28);
      addLabel(out, "마인드맵", p, width);
      try {
        String root = ct.root == null || ct.root.trim().isEmpty() ? "브리핑" : ct.root.trim();
        MindmapView map = mindmapFor(c, p, root, ct.branches, width);
        if (map != null) {
          Piece mp = new Piece();
          mp.kind = 1;
          mp.map = map;
          mp.height = Math.max(dp(c, 60), map.getMeasuredHeight());
          mp.gapAfter = 0;
          out.add(mp);
        }
      } catch (Throwable ignored) {
      }
    }
    if (sel && on.length > OPT_MEETING && on[OPT_MEETING] && ct.hasMeeting()) {
      addSpacer(out, 28);
      addLabel(out, "회의록", p, width);
      addBody(
          out,
          meetingBody(ct.attendees, ct.agenda, ct.decisions, ct.todos),
          textPaint(p.ink, 34f, false),
          width,
          10f,
          0);
    }
    if (sel && on.length > OPT_INTERVIEW && on[OPT_INTERVIEW] && ct.hasInterview()) {
      addSpacer(out, 28);
      addLabel(out, "인터뷰", p, width);
      addBody(out, interviewBody(ct.qa), textPaint(p.ink, 34f, false), width, 10f, 0);
    }
    if (sel && on.length > OPT_TRANSCRIPT && on[OPT_TRANSCRIPT] && ct.hasTranscript()) {
      addSpacer(out, 28);
      addLabel(out, "전사본", p, width);
      addBody(out, ct.transcript.trim(), textPaint(p.ink, 30f, false), width, 8f, 0);
    }
    // 마지막 조각 뒤 빈 칸은 필요 없다.
    if (!out.isEmpty()) out.get(out.size() - 1).gapAfter = 0;
    return out;
  }

  // 조각들을 최대 4000px 높이의 페이지로 나눈다. 글이 길면 페이지를 이어 붙인다.
  static List<Page> paginate(
      List<Piece> pieces, int firstStartY, int nextStartY, int maxY, int noteColor) {
    List<Page> pages = new ArrayList<>();
    Page cur = new Page();
    cur.startY = firstStartY;
    cur.y = firstStartY;
    cur.bottom = firstStartY;
    pages.add(cur);
    boolean truncated = false;
    for (Piece pc : pieces) {
      if (pc.kind == 2) {
        cur.y += pc.height;
        continue;
      }
      if (pc.kind == 1) {
        if (cur.y > cur.startY && cur.y + pc.height > maxY) {
          if (pages.size() >= MAX_PAGES) {
            truncated = true;
            break;
          }
          cur = newPage(pages, nextStartY);
        }
        Placement pl = new Placement();
        pl.piece = pc;
        pl.y = cur.y;
        cur.places.add(pl);
        cur.y += pc.height;
        cur.bottom = cur.y;
        cur.y += pc.gapAfter;
        continue;
      }
      StaticLayout L = pc.layout;
      int n = L.getLineCount();
      int line = 0;
      while (line < n) {
        int avail = maxY - cur.y;
        int lineTop = L.getLineTop(line);
        int end = line;
        while (end < n && L.getLineBottom(end) - lineTop <= avail) end++;
        if (end == line) {
          // 한 줄도 안 들어간다: 이 페이지에 이미 내용이 있으면 다음 페이지로, 빈 페이지면 한 줄만이라도 둔다.
          if (cur.y > cur.startY) {
            if (pages.size() >= MAX_PAGES) {
              truncated = true;
              line = n;
              break;
            }
            cur = newPage(pages, nextStartY);
            continue;
          }
          end = line + 1;
        }
        Placement pl = new Placement();
        pl.piece = pc;
        pl.startLine = line;
        pl.endLine = end;
        pl.y = cur.y;
        cur.places.add(pl);
        cur.y += L.getLineBottom(end - 1) - lineTop;
        cur.bottom = cur.y;
        line = end;
        if (line < n) {
          if (pages.size() >= MAX_PAGES) {
            truncated = true;
            break;
          }
          cur = newPage(pages, nextStartY);
        } else {
          cur.y += pc.gapAfter;
        }
      }
      if (truncated) break;
    }
    if (truncated) return Collections.emptyList();
    return pages;
  }

  static Page newPage(List<Page> pages, int startY) {
    Page p = new Page();
    p.startY = startY;
    p.y = startY;
    p.bottom = startY;
    pages.add(p);
    return p;
  }

  static void drawHeader(
      Canvas cv, AppTheme.Palette p, Content ct, StaticLayout titleL, StaticLayout subL) {
    int x = IMG_PAD, y = IMG_CARD_INSET + IMG_PAD;
    TextPaint bp = textPaint(p.onAccent, 28f, true);
    String label = "녹음업톡 · CallTalk";
    float tw = bp.measureText(label);
    RectF pill = new RectF(x, y, x + tw + 48, y + 58);
    Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
    f.setColor(p.accent);
    cv.drawRoundRect(pill, 29f, 29f, f);
    Paint.FontMetrics fm = bp.getFontMetrics();
    cv.drawText(label, x + 24, pill.centerY() - (fm.ascent + fm.descent) / 2f, bp);
    int ty = y + 58 + 26;
    cv.save();
    cv.translate(x, ty);
    titleL.draw(cv);
    cv.restore();
    if (subL != null) {
      cv.save();
      cv.translate(x, ty + titleL.getHeight() + 12);
      subL.draw(cv);
      cv.restore();
    }
  }

  static void drawContinuationHeader(
      Canvas cv, AppTheme.Palette p, Content ct, int pageNum, int total, int contentW) {
    StaticLayout cl =
        StaticLayout.Builder.obtain(
                ct.target.titleString() + " · " + pageNum + "/" + total + " 계속",
                0,
                (ct.target.titleString() + " · " + pageNum + "/" + total + " 계속").length(),
                textPaint(p.sub, 28f, true),
                contentW)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setMaxLines(1)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build();
    cv.save();
    cv.translate(IMG_PAD, IMG_CARD_INSET + IMG_PAD);
    cl.draw(cv);
    cv.restore();
  }

  // 고른 항목을 세로 카드 PNG(한 장 또는 여러 장)로 그려 캐시 폴더에 저장하고 파일 목록을 돌려준다.
  static List<File> renderCardImages(Context c, Content ct, AppTheme.Palette p, boolean[] on) {
    List<File> out = new ArrayList<>();
    if (c == null || ct == null || p == null) return out;
    try {
      int contentW = IMG_W - IMG_PAD * 2;
      int contentTop0 = IMG_CARD_INSET + IMG_PAD;
      int maxY = IMG_MAX_H - IMG_CARD_INSET - IMG_PAD;

      StaticLayout titleL = makeLayout(ct.target.titleString(), textPaint(p.ink, 52f, true), contentW, 4f);
      String when = ct.target.whenText();
      StaticLayout subL =
          when.isEmpty() ? null : makeLayout(when, textPaint(p.sub, 30f, false), contentW, 2f);
      int headerH = 58 + 26 + titleL.getHeight() + (subL != null ? 12 + subL.getHeight() : 0);
      int contH = 44;
      int firstStartY = contentTop0 + headerH + 36;
      int nextStartY = contentTop0 + contH + 28;

      List<Piece> pieces = buildPieces(c, p, ct, on, contentW);
      List<Page> pages = paginate(pieces, firstStartY, nextStartY, maxY, p.sub);
      if (pages.isEmpty()) return out;

      File dir = shareDir(c);
      cleanupOld(dir, System.currentTimeMillis());
      String base = fileBase(ct.target.titleString(), ct.target.dateMs);
      int total = pages.size();
      Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
      Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
      stroke.setStyle(Paint.Style.STROKE);
      stroke.setStrokeWidth(2f);
      stroke.setColor(p.hairline);
      for (int pi = 0; pi < total; pi++) {
        Page pg = pages.get(pi);
        int pageH =
            Math.min(
                IMG_MAX_H,
                Math.max(pg.bottom + IMG_PAD + IMG_CARD_INSET, contentTop0 + 220));
        Bitmap bmp = Bitmap.createBitmap(IMG_W, pageH, Bitmap.Config.ARGB_8888);
        try {
        Canvas cv = new Canvas(bmp);
        cv.drawColor(p.bg);
        fill.setColor(p.surface);
        RectF card = new RectF(IMG_CARD_INSET, IMG_CARD_INSET, IMG_W - IMG_CARD_INSET, pageH - IMG_CARD_INSET);
        cv.drawRoundRect(card, 44f, 44f, fill);
        cv.drawRoundRect(card, 44f, 44f, stroke);
        if (pi == 0) drawHeader(cv, p, ct, titleL, subL);
        else drawContinuationHeader(cv, p, ct, pi + 1, total, contentW);
        for (Placement pl : pg.places) {
          if (pl.piece.kind == 1) {
            cv.save();
            cv.translate(IMG_PAD, pl.y);
            pl.piece.map.draw(cv);
            cv.restore();
          } else if (pl.piece.layout != null) {
            StaticLayout L = pl.piece.layout;
            int top = L.getLineTop(pl.startLine);
            int bottom = L.getLineBottom(Math.max(pl.startLine, pl.endLine - 1));
            cv.save();
            cv.clipRect(IMG_PAD, pl.y, IMG_W - IMG_PAD, pl.y + (bottom - top));
            cv.translate(IMG_PAD, pl.y - top);
            L.draw(cv);
            cv.restore();
          }
        }
        File f = newImage(dir, base, pi + 1);
        out.add(f);
        try (FileOutputStream fos = new FileOutputStream(f)) {
          if (!bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)) throw new java.io.IOException();
        }
        } finally { bmp.recycle(); }
      }
    } catch (Throwable ignored) {
      for (File f : out) f.delete();
      out.clear();
    }
    return out;
  }

  static File newImage(File dir, String base, int page) throws java.io.IOException {
    return File.createTempFile("img_" + base + "_" + page + "_", ".png", dir);
  }

  static boolean completeImages(int pages, int uris, boolean audio) {
    return pages > 0 && pages <= MAX_PAGES && uris == pages + (audio ? 1 : 0);
  }

  private static void shareError(Activity a, String message) {
    if (!a.isDestroyed() && !a.isFinishing()) new android.app.AlertDialog.Builder(a)
        .setTitle("공유하지 않았어요").setMessage(message).setPositiveButton("확인", null).show();
  }

  static String audioMime(String path) {
    String ext = path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
    return switch (ext) {
      case "mp3", "mpga", "mpeg" -> "audio/mpeg";
      case "mp4", "m4a" -> "audio/mp4";
      case "wav", "aac", "flac", "ogg", "opus", "amr", "webm", "aiff" -> "audio/" + ext;
      case "3gp", "3ga" -> "audio/3gpp";
      case "awb" -> "audio/amr-wb";
      default -> "audio/*";
    };
  }

  static File shareCopy(File source, File dir) throws java.io.IOException {
    String extension = source.getName().replaceFirst("^.*\\.", "").toLowerCase(Locale.ROOT);
    if (!extension.matches("[a-z0-9]{1,8}")) extension = "audio";
    File out = File.createTempFile("audio_", "." + extension, dir);
    boolean complete = false;
    try {
      long bytes = source.length();
      java.nio.file.Files.copy(source.toPath(), out.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      if (bytes <= 0 || bytes != out.length() || bytes != source.length()) throw new java.io.IOException();
      complete = true;
      return out;
    } finally { if (!complete) out.delete(); }
  }

  private static Uri audioUri(Context c, File source) {
    if (!source.isFile() || !source.canRead() || source.length() == 0) return null;
    Uri direct = uriFor(c, source);
    if (direct != null) return direct;
    try {
      File dir = shareDir(c);
      cleanupOld(dir, System.currentTimeMillis());
      File copy = shareCopy(source, dir);
      Uri uri = uriFor(c, copy);
      if (uri == null) copy.delete();
      return uri;
    } catch (Exception unavailable) { return null; }
  }
}
