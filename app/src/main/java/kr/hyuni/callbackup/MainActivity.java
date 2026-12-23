package kr.hyuni.callbackup;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.*;
import android.widget.*;
import com.google.android.gms.auth.api.identity.*;
import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.common.api.ApiException;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
  static final int INK = 0xff103c3c,
      MINT = 0xff94f1cd,
      GRAY = 0xff557070,
      PAPER = 0xffeff5f2;
  static final String ISSUES_URL = "https://github.com/fhwmaks50-pixel/CallTalk/issues/new";
  static final String SPONSOR_URL = "https://qr.kakaopay.com/Ej9FN6or6";
  Vault v;
  SharedPreferences p;
  AppTheme.Palette t;
  LinearLayout mainRoot, headerBar, body, nav;
  TextView headerTitle;
  ScrollView page;
  TextView pending, stats, logs, activity, details, networkLabel, checkResult;
  Switch backupToggle;
  long nextScan;
  volatile boolean scanning;
  int tab;
  String sub = "";
  // v1.0.1: 인터랙티브 튜토리얼 9/9(AI 방식 선택 & API 설정)로 열린 화면인지.
  boolean aiGuide;
  final ExecutorService io = Executors.newFixedThreadPool(2);
  Future<?> searchJob;
  final Handler handler = new Handler(Looper.getMainLooper());
  final Runnable ticker =
      new Runnable() {
        public void run() {
          if (tab == 0 && sub.isEmpty()) refresh();
          handler.postDelayed(this, 2500);
        }
      };

  int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  GradientDrawable bg(int color, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    return d;
  }

  LinearLayout stack(LinearLayout parent, int pad) {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    l.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
    if (parent != null) parent.addView(l, new LinearLayout.LayoutParams(-1, -2));
    return l;
  }

  // 카드 배경: 테마 카드 테두리를 1dp 둘러 파스텔 카드도 배경과 또렷이 구분된다.
  GradientDrawable cardBg(int color, int radius) {
    GradientDrawable d = bg(color, radius);
    int stroke = color == t.heroBg ? AppTheme.mix(t.heroBg, t.accent, 0.30f) : t.cardBorder;
    d.setStroke(Math.max(1, dp(1)), stroke);
    return d;
  }

  // 상단 헤더·바깥 배경·상태바·내비게이션 바를 현재 테마 색으로 맞춘다.
  void applyShellTheme() {
    if (mainRoot != null) mainRoot.setBackgroundColor(t.paper);
    if (page != null) page.setBackgroundColor(t.paper);
    if (headerBar != null) headerBar.setBackgroundColor(t.topBar);
    if (headerTitle != null) headerTitle.setTextColor(t.ink);
    ThemeUi.systemBars(getWindow(), t);
  }

  LinearLayout card(int color) {
    LinearLayout l = stack(body, 18);
    ((LinearLayout.LayoutParams) l.getLayoutParams()).bottomMargin = dp(14);
    l.setBackground(cardBg(color, 22));
    return l;
  }

  TextView text(LinearLayout l, String s, int size, int color, boolean bold) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(size);
    t.setTextColor(color);
    t.setPadding(0, dp(4), 0, dp(6));
    t.setLineSpacing(dp(3), 1);
    if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
    l.addView(t);
    return t;
  }

  void label(LinearLayout l, String s) {
    text(l, s, 18, t.ink, true);
  }

  void hint(LinearLayout l, String s) {
    text(l, s, 14, t.sub, false);
  }

  Button btn(LinearLayout l, String title, boolean primary, Runnable run) {
    Button b = new Button(this);
    b.setText(title);
    b.setAllCaps(false);
    b.setTextSize(15);
    b.setTextColor(t.ink);
    b.setBackground(bg(primary ? t.accentSoft : t.field, 14));
    b.setElevation(0);
    b.setStateListAnimator(null);
    b.setOnClickListener(x -> run.run());
    LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(-1, -2);
    a.topMargin = dp(8);
    l.addView(b, a);
    return b;
  }

  EditText input(LinearLayout l, String hint, int type) {
    EditText e = new EditText(this);
    e.setHint(hint);
    e.setHintTextColor(t.sub);
    e.setTextColor(t.ink);
    e.setTextSize(16);
    e.setInputType(type);
    e.setSingleLine();
    e.setSaveEnabled(false);
    l.addView(e);
    return e;
  }

  void toast(String s) {
    Toast.makeText(this, s, Toast.LENGTH_LONG).show();
  }

  void openUrl(String url) {
    try {
      startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    } catch (Exception e) {
      toast("브라우저를 열 수 없어요");
    }
  }

  void confirm(String title, String msg, Runnable run) {
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setMessage(msg)
        .setNegativeButton("취소", null)
        .setPositiveButton("확인", (d, i) -> run.run())
        .show();
  }

  public void onCreate(Bundle state) {
    super.onCreate(state);
    v = new Vault(this);
    p = v.p;
    t = AppTheme.load(p);
    aiGuide = getIntent() != null && getIntent().getBooleanExtra("aiGuide", false);
    if (!p.contains("archiveStart"))
      p.edit().putLong("archiveStart", System.currentTimeMillis()).commit();
    mainRoot = stack(null, 0);
    mainRoot.setOnApplyWindowInsetsListener(
        (view, in) -> {
          view.setPadding(
              in.getSystemWindowInsetLeft(),
              in.getSystemWindowInsetTop(),
              in.getSystemWindowInsetRight(),
              in.getSystemWindowInsetBottom());
          return in;
        });
    headerBar = stack(mainRoot, 18);
    headerTitle =
        text(headerBar, "‹   설정   /   녹음업톡 " + BuildConfig.VERSION_NAME, 21, t.ink, true);
    headerTitle.setOnClickListener(
        x -> {
          if (aiGuide) finishAiGuide();
          else finish();
        });
    nav = stack(headerBar, 0);
    nav.setOrientation(LinearLayout.HORIZONTAL);
    page = new ScrollView(this);
    mainRoot.addView(page, new LinearLayout.LayoutParams(-1, 0, 1));
    body = stack(null, 16);
    body.setPadding(dp(16), 0, dp(16), dp(32));
    page.addView(body);
    setContentView(mainRoot);
    applyShellTheme();
    tab = state == null ? 0 : state.getInt("tab", 0);
    if (aiGuide) {
      tab = 2;
      sub = "ai";
    }
    renderPage(tab, 0);
    if (Build.VERSION.SDK_INT >= 33
        && !p.getBoolean("noticeAsked", false)
        && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
            != PackageManager.PERMISSION_GRANTED) {
      p.edit().putBoolean("noticeAsked", true).apply();
      requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 51);
    }
    Backup.schedule(v);
    Backlog.schedule(v);
    SummaryBackfill.schedule(v);
  }

  protected void onSaveInstanceState(Bundle s) {
    super.onSaveInstanceState(s);
    s.putInt("tab", tab);
  }

  protected void onResume() {
    super.onResume();
    Shimmer.setAllActive(true);
    handler.post(ticker);
    KeyOverlay.offerClipboardKey(this);
  }

  protected void onPause() {
    handler.removeCallbacks(ticker);
    Shimmer.setAllActive(false);
    super.onPause();
  }

  protected void onDestroy() {
    io.shutdownNow();
    super.onDestroy();
  }

  public void onBackPressed() {
    if (aiGuide) {
      finishAiGuide();
      return;
    }
    if (!sub.isEmpty()) {
      sub = "";
      renderPage(2, 0);
      return;
    }
    if (tab != 0) show(0);
    else super.onBackPressed();
  }

  void show(int target) {
    sub = "";
    renderPage(target, 0);
  }

  void rebuild() {
    int keep = page != null ? page.getScrollY() : 0;
    renderPage(tab, keep);
  }

  void renderPage(int target, int keep) {
    if (searchJob != null) searchJob.cancel(true);
    t = AppTheme.load(p);
    applyShellTheme();
    if (aiGuide) {
      target = 2;
      sub = "ai";
    }
    tab = target;
    body.removeAllViews();
    nav.removeAllViews();
    page.scrollTo(0, 0);
    String[] titles = {"백업 현황", "", "환경 설정"};
    for (int i = 0; i < 3; i++) {
      if (i == 1 || aiGuide) continue;
      int n = i;
      Button b = btn(nav, titles[i], false, () -> show(n));
      b.setLayoutParams(new LinearLayout.LayoutParams(0, dp(48), 1));
      if (i == target) {
        b.setTextColor(t.navActiveText);
        b.setBackground(bg(t.navActiveBg, 15));
      }
    }
    if (aiGuide) {
      headerTitle.setTextSize(18);
      headerTitle.setText("‹   9 / 9   AI 방식 선택 & API 설정");
    } else {
      headerTitle.setTextSize(21);
      headerTitle.setText("‹   설정   /   녹음업톡 " + BuildConfig.VERSION_NAME);
    }
    if (!sub.isEmpty()) aiPage();
    else if (tab == 0) home();
    else if (tab == 1) search();
    else settings();
    if (keep > 0) page.post(() -> page.scrollTo(0, keep));
  }

  boolean ready() {
    if (v.owner().isEmpty()) {
      toast("먼저 Google 계정을 연결하세요");
      return false;
    }
    return true;
  }

  // ───────────────────────── 백업 현황 ─────────────────────────

  void home() {
    final boolean lock = locked();
    LinearLayout l = card(t.heroBg);
    nextScan = 0;
    networkLabel = text(l, v.condition(), 14, t.heroSub, true);
    pending = text(l, "확인 중…", 29, t.heroText, true);
    stats = text(l, "", 15, t.heroText, false);
    activity = text(l, "", 14, t.heroSub, false);
    details = text(l, "", 13, t.heroText, false);
    backupToggle = new Switch(this);
    backupToggle.setText("자동 백업");
    backupToggle.setTextColor(t.ink);
    backupToggle.setTextSize(19);
    backupToggle.setTypeface(Typeface.DEFAULT_BOLD);
    backupToggle.setMinHeight(dp(58));
    backupToggle.setPadding(dp(16), dp(6), dp(16), dp(6));
    backupToggle.setBackground(bg(t.accentSoft, 15));
    backupToggle.setChecked(!lock && v.enabled());
    ThemeUi.tintSwitch(backupToggle, t);
    backupToggle.setOnCheckedChangeListener(
        (view, on) -> {
          if (lock) {
            toast(LocalModeLocks.UNLOCK_MESSAGE);
            return;
          }
          if (v.enabled() == on) return;
          Backup.setEnabled(v, on);
          if (on && v.owner().isEmpty()) toast("Google 계정을 연결하면 시작해요");
          nextScan = 0;
          refresh();
        });
    if (lock) {
      backupToggle.setEnabled(false);
      backupToggle.setAlpha(0.75f);
    }
    l.addView(
        lockWrap(backupToggle, lock, 44, this::showUnlockSheet),
        new LinearLayout.LayoutParams(-1, -2));

    l = card(t.surface);
    addRow(l, "녹음 폴더 및 권한", "Google Drive 연결과 폰 권한을 확인해요", () -> show(2));

    // 최근 기록은 기본 접힌 아코디언으로만 보여 준다. 백업 조건은 환경 설정에만 둔다.
    l = card(t.surface);
    l.setPadding(dp(18), dp(12), dp(18), dp(12));
    final TextView accordion = text(l, "최근 기록 보기 ▾", 15, t.ink, true);
    final TextView logBody = text(l, p.getString("logs", "아직 백업 기록이 없어요."), 13, t.sub, false);
    logBody.setVisibility(View.GONE);
    logs = logBody;
    accordion.setOnClickListener(
        x -> {
          boolean open = logBody.getVisibility() != View.VISIBLE;
          logBody.setVisibility(open ? View.VISIBLE : View.GONE);
          accordion.setText(open ? "최근 기록 숨기기 ▴" : "최근 기록 보기 ▾");
        });
    refresh();
  }

  void refresh() {
    if (networkLabel != null) networkLabel.setText(v.condition());
    TextView dest = pending;
    if (stats != null)
      stats.setText(
          "오늘   백업 "
              + p.getInt("up" + Vault.today(), 0)
              + "건    삭제 "
              + p.getInt("del" + Vault.today(), 0)
              + "건");
    if (logs != null) logs.setText(p.getString("logs", "아직 백업 기록이 없어요."));
    if (backupToggle != null && !locked() && backupToggle.isChecked() != v.enabled())
      backupToggle.setChecked(v.enabled());
    if (activity != null)
      activity.setText(
          locked()
              ? "로컬 모드 · Google Drive 연결 전"
              : !v.enabled()
                  ? "자동 백업 꺼짐"
                  : v.owner().isEmpty()
                      ? "Google 로그인 대기"
                      : !v.online()
                          ? "인터넷 연결 대기"
                          : !v.backupBlockedReason().isEmpty()
                              ? "백업 조건 대기 · " + v.backupBlockedReason()
                              : p.getString("progress", "첫 검사 대기"));
    String last = p.getString("lastError", "");
    if (details != null && details.getTag() instanceof String summary)
      details.setText(summary + (last.isEmpty() ? "" : "\n최근 오류  " + last));
    if (scanning || SystemClock.elapsedRealtime() < nextScan) return;
    nextScan = SystemClock.elapsedRealtime() + 60000;
    scanning = true;
    TextView extra = details;
    io.submit(
        () -> {
          try {
            long bytes = 0;
            int count = 0, ok = 0, skip = 0, hold = 0;
            String owner = v.owner(), partial = "";
            boolean readable = false;
            for (String path : v.roots()) if (new File(path).canRead()) readable = true;
            for (File f : v.files()) {
              String k = Vault.key(owner, f, f.length(), f.lastModified());
              if (v.ledger(k).getLong("skip" + k, 0) > System.currentTimeMillis()) {
                skip++;
                continue;
              }
              if (v.ledger(k).contains("ok" + k) && v.ledger(k).contains("digest" + k)) {
                ok++;
                if (v.ledger(k).getBoolean("hold" + k, false)) hold++;
              } else {
                bytes += f.length();
                count++;
                if (partial.isEmpty()) partial = v.ledger(k).getString("partial" + k, "");
              }
            }
            String summary =
                readable ? count + "개  ·  " + Formatter.formatFileSize(this, bytes) : "폴더·권한 확인";

            String note =
                "기기 내 검증 완료 "
                    + ok
                    + "개 · 정리 보류 "
                    + hold
                    + "개 · 제외 "
                    + skip
                    + "개"
                    + (partial.isEmpty() ? "" : "\n이어올리기  " + partial)
                    + (v.scanErrors == 0 ? "" : "\n읽기 오류 " + v.scanErrors + "건");
            runOnUiThread(
                () -> {
                  if (dest != pending) {
                    nextScan = 0;
                    return;
                  }
                  dest.setText(summary);
                  extra.setTag(note);
                  String latest = p.getString("lastError", "");
                  extra.setText(note + (latest.isEmpty() ? "" : "\n최근 오류  " + latest));
                });
          } finally {
            scanning = false;
          }
        });
  }

  // ───────────────────────── 환경 설정 ─────────────────────────

  void settings() {
    driveCard();
    deleteCard();
    boolean lock = locked();
    LinearLayout g = card(t.surface);
    addRow(g, "전부 읽음", newBadgeReadAllSummary(), this::markAllNewRead);
    rowDivider(g);
    addRow(
        g,
        "백업 조건",
        lock ? "Google Drive 연결 후 바꿀 수 있어요" : BackupPolicy.summary(v.backupPolicy()),
        lock ? this::showUnlockSheet : this::backupConditionSheet,
        lock);
    rowDivider(g);
    addRow(g, "앱 테마", AppTheme.name(t.key), this::themeSheet);
    rowDivider(g);
    addRow(g, "AI 대화 정리 설정", aiSummary(), this::openAiSettings);
    rowDivider(g);
    addRow(g, "자주 쓰는 단어", vocabSummary(), this::vocabSheet);
    rowDivider(g);
    addSwitchRow(g, "밀어서 전화 걸기", "목록에서 오른쪽으로 밀면 전화 앱을 열어요", "swipeCall", true);
    rowDivider(g);
    addSwitchRow(
        g,
        "공유된 백업 폴더에 백업",
        "백업 폴더가 다른 사람과 공유돼 있으면 자동 백업을 멈춰요. 켜면 공유 폴더에도 올려요",
        "allowSharedBackup",
        false);

    g = card(t.surface);
    addRow(
        g,
        "연락처 사진 연동",
        Profiles.allowed(this) ? "허용됨" : "허용 안 함",
        this::profileSheet);
    rowDivider(g);
    addRow(g, "배터리·알림 설정", null, this::batterySheet);
    rowDivider(g);
    addSwitchRow(
        g,
        "업데이트 알림 받기",
        "끄면 자동 알림을 멈춰요 · 직접 확인은 가능해요",
        UpdateGate.PREF_NOTIFY,
        true);
    rowDivider(g);
    addRow(g, "튜토리얼 다시 보기", "주요 버튼을 한 번 더 둘러봐요", this::replayTutorial);
    rowDivider(g);
    addRow(g, "버전 " + BuildConfig.VERSION_NAME + " · 업데이트 확인", null, this::versionSheet);
    rowDivider(g);
    addRow(g, "문의하기 / 버그 제보", "GitHub 이슈로 남겨 주세요", () -> openUrl(ISSUES_URL));
    rowDivider(g);
    addRow(g, "☕ 개발자 후원하기", "카카오페이로 응원해 주세요", () -> openUrl(SPONSOR_URL));
  }

  // 설정의 '전부 읽음': NewBadge 기준 시각을 지금으로 올리고 seen 을 비워 인박스의 모든 New! 를 지운다.
  // 토스트 없이 이 줄의 설명만 조용히 갱신한다.
  String newBadgeReadAllSummary() {
    long at = p.getLong("newBadgeReadAllAt", 0L);
    if (at <= 0) return "새 녹음 New! 배지를 모두 지워요";
    String when = new java.text.SimpleDateFormat("MM.dd HH:mm", Locale.KOREA).format(new Date(at));
    return "마지막 전부 읽음 " + when + " · 새 녹음 New! 배지를 모두 지워요";
  }

  void markAllNewRead() {
    long now = System.currentTimeMillis();
    long baseline = NewBadge.markAllBaseline(p.getLong(NewBadge.PREF_BASELINE, 0L), now);
    p.edit()
        .putLong(NewBadge.PREF_BASELINE, baseline)
        .putStringSet(NewBadge.PREF_SEEN, NewBadge.clearSeen())
        .putLong("newBadgeReadAllAt", now)
        .apply();
    rebuild();
  }

  String aiSummary() {
    String ready = AiKeys.firstReady(v);
    if (!ready.isEmpty()) return EngineSettings.name(ready) + "로 대화를 정리해요";
    Set<String> keys = AiKeys.available(v);
    return keys.isEmpty() ? "키를 연결해 주세요" : "사용으로 켠 엔진이 없어요";
  }

  String vocabSummary() {
    List<String> words = VocabDict.parse(p.getString(VocabDict.PREF, ""));
    if (words.isEmpty()) return "대화 정리에 쓸 단어를 직접 등록해요";
    String head = String.join(", ", words.subList(0, Math.min(3, words.size())));
    return words.size() + "개 · " + head + (words.size() > 3 ? " …" : "");
  }

  void addRow(LinearLayout l, String labelText, String desc, Runnable run) {
    addRow(l, labelText, desc, run, false);
  }

  void addRow(LinearLayout l, String labelText, String desc, Runnable run, boolean lockedRow) {
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(0, dp(13), 0, dp(13));
    row.setClickable(true);
    LinearLayout texts = new LinearLayout(this);
    texts.setOrientation(LinearLayout.VERTICAL);
    TextView nameView = new TextView(this);
    nameView.setText(labelText);
    nameView.setTextSize(16);
    // 잠긴 줄도 글자는 또렷하게 두고, 잠금 표시(자물쇠)만 살짝 흐리게 보여 준다.
    nameView.setTextColor(t.ink);
    texts.addView(nameView);
    if (desc != null && !desc.isEmpty()) {
      TextView d = new TextView(this);
      d.setText(desc);
      d.setTextSize(13);
      d.setTextColor(t.sub);
      d.setSingleLine();
      d.setEllipsize(TextUtils.TruncateAt.END);
      LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
      dlp.topMargin = dp(2);
      texts.addView(d, dlp);
    }
    row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
    if (lockedRow) {
      ImageView lock = new ImageView(this);
      lock.setImageResource(R.drawable.lock_chain_overlay);
      lock.setScaleType(ImageView.ScaleType.FIT_CENTER);
      lock.setContentDescription("Google Drive 연결 필요");
      lock.setAlpha(0.9f);
      LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(52), dp(34));
      llp.leftMargin = dp(8);
      row.addView(lock, llp);
    } else {
      TextView arrow = new TextView(this);
      arrow.setText("›");
      arrow.setTextSize(20);
      arrow.setTextColor(t.chevron);
      LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-2, -2);
      alp.leftMargin = dp(8);
      row.addView(arrow, alp);
    }
    row.setOnClickListener(x -> run.run());
    l.addView(row, new LinearLayout.LayoutParams(-1, -2));
  }

  void addSwitchRow(LinearLayout l, String title, String desc, String key, boolean def) {
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(0, dp(10), 0, dp(10));
    LinearLayout texts = new LinearLayout(this);
    texts.setOrientation(LinearLayout.VERTICAL);
    TextView titleView = new TextView(this);
    titleView.setText(title);
    titleView.setTextSize(16);
    titleView.setTextColor(t.ink);
    texts.addView(titleView);
    if (desc != null && !desc.isEmpty()) {
      TextView d = new TextView(this);
      d.setText(desc);
      d.setTextSize(13);
      d.setTextColor(t.sub);
      texts.addView(d);
    }
    row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
    Switch sw = new Switch(this);
    sw.setTextSize(13);
    sw.setTextColor(t.ink);
    sw.setChecked(p.getBoolean(key, def));
    ThemeUi.tintSwitch(sw, t);
    sw.setOnCheckedChangeListener((b, on) -> p.edit().putBoolean(key, on).apply());
    row.addView(sw);
    l.addView(row, new LinearLayout.LayoutParams(-1, -2));
  }

  void rowDivider(LinearLayout l) {
    View line = new View(this);
    line.setBackgroundColor(t.divider);
    l.addView(line, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));
  }

  boolean locked() {
    return LocalModeLocks.locked(
        v == null ? "" : v.owner(), p.getBoolean(LocalModeLocks.PREF_LOCAL, false));
  }

  // Drive가 없을 때 잠긴 카드 위에 은은한 어두운 막 + 은사슬·금자물쇠 이미지를 얹는다.
  FrameLayout lockWrap(View content, boolean lock, int lockHeightDp, Runnable onLockedTap) {
    FrameLayout frame = new FrameLayout(this);
    frame.addView(content, new FrameLayout.LayoutParams(-1, -2));
    if (!lock) return frame;
    // 잠긴 동안에는 아래 컨트롤을 TalkBack·키보드가 읽거나 포커스하지 못하게 막는다.
    content.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    content.setFocusable(false);
    content.setFocusableInTouchMode(false);
    if (content instanceof ViewGroup)
      ((ViewGroup) content).setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
    View dim = new View(this);
    dim.setBackground(bg(t.lockTint, 22));
    dim.setClickable(true);
    dim.setFocusable(true);
    dim.setContentDescription(LocalModeLocks.CAPTION);
    dim.setOnClickListener(x -> onLockedTap.run());
    frame.addView(dim, new FrameLayout.LayoutParams(-1, -1));
    LinearLayout center = new LinearLayout(this);
    center.setOrientation(LinearLayout.VERTICAL);
    center.setGravity(Gravity.CENTER_HORIZONTAL);
    ImageView img = new ImageView(this);
    img.setImageResource(R.drawable.lock_chain_overlay);
    img.setScaleType(ImageView.ScaleType.FIT_CENTER);
    img.setAlpha(0.95f);
    img.setContentDescription("Google Drive 연결 필요");
    center.addView(img, new LinearLayout.LayoutParams(-1, dp(lockHeightDp)));
    TextView cap = new TextView(this);
    cap.setText(LocalModeLocks.CAPTION);
    cap.setTextSize(11);
    cap.setTypeface(Typeface.DEFAULT_BOLD);
    cap.setTextColor(t.ink);
    cap.setPadding(dp(10), dp(4), dp(10), dp(4));
    cap.setBackground(bg(t.pillMint, 30));
    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
    clp.topMargin = dp(4);
    clp.gravity = Gravity.CENTER_HORIZONTAL;
    center.addView(cap, clp);
    FrameLayout.LayoutParams ctr = new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER);
    ctr.leftMargin = dp(10);
    ctr.rightMargin = dp(10);
    frame.addView(center, ctr);
    frame.setClickable(true);
    frame.setOnClickListener(x -> onLockedTap.run());
    return frame;
  }

  void showUnlockSheet() {
    Sheet s =
        Sheet.open(
            this,
            "Google Drive를 연결하면 열려요",
            "백업과 폰에 남은 녹음 정리는 Google Drive를 연결해야 안전하게 쓸 수 있어요. 연결하면 잠긴 기능이 바로 열려요.");
    s.row(
        "연결하기",
        "Google 계정으로 로그인해 드라이브를 연결해요",
        "추천",
        Sheet.MINT,
        () -> startActivityForResult(Drive.client(this).getSignInIntent(), 11));
    s.caption("연결 전에는 폰 녹음을 지우지 않고, 원본은 그대로 둬요.");
  }

  void themeSheet() {
    final Sheet s =
        Sheet.open(
            this,
            "앱 테마",
            "목록·환경 설정·백업 현황·시트 색이 바로 바뀌어요. 대화방 배경화면은 통화방마다 따로예요.");
    for (final AppTheme.Palette pal :
        new AppTheme.Palette[] {
          AppTheme.of(AppTheme.LIGHT),
          AppTheme.of(AppTheme.DARK),
          AppTheme.of(AppTheme.MINT),
          AppTheme.of(AppTheme.PINK),
          AppTheme.of(AppTheme.LAVENDER),
          AppTheme.of(AppTheme.BUTTER)
        }) {
      s.themeRow(
          pal,
          pal.key.equals(t.key),
          () -> {
            AppTheme.save(p, pal.key);
            t = AppTheme.load(p);
            rebuild();
          });
    }
  }

  void driveCard() {
    LinearLayout l = card(t.surface);
    label(l, "Google Drive 및 녹음 폴더");
    if (v.owner().isEmpty()) {
      hint(l, "구글 드라이브에 통화 녹음을 백업하고 대화를 정리해요. 연결하면 잠긴 기능이 바로 열려요.");
      btn(
          l,
          "Google Drive 연결",
          true,
          () -> startActivityForResult(Drive.client(this).getSignInIntent(), 11));
    } else {
      hint(l, v.owner() + "\n통화녹음_백업 / 연-월");
      checkResult = text(l, p.getString("diagnosis", ""), 14, t.sub, false);
      btn(l, "Google Drive 연결 점검", true, this::testDrive);
      btn(
          l,
          "로그아웃",
          false,
          () ->
              Drive.client(this)
                  .signOut()
                  .addOnCompleteListener(
                      task -> {
                        Backup.setEnabled(v, false);
                        Backlog.schedule(v);
                        SummaryBackfill.schedule(v);
                        PendingSync.cancel(this);
                        p.edit()
                            .remove("geminiAt")
                            .remove("enabled")
                            .remove("diagnosis")
                            .apply();
                        show(0);
                      }));
    }
    hint(l, "구글 드라이브에 저장된 대화도 함께 찾으려고 파일 접근 권한을 써요.");
    toggle(l, "녹음 폴더 전체 자동 찾기", "recursive", true);

    String perm =
        Build.VERSION.SDK_INT >= 33
            ? "android.permission.READ_MEDIA_AUDIO"
            : "android.permission.READ_EXTERNAL_STORAGE";
    boolean audioOk = checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    boolean allOk = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
    if (audioOk && allOk) {
      TextView pill = new TextView(this);
      pill.setText("폰 권한 정상");
      pill.setTextSize(12);
      pill.setTypeface(Typeface.DEFAULT_BOLD);
      pill.setTextColor(t.ink);
      pill.setPadding(dp(10), dp(6), dp(10), dp(6));
      pill.setBackground(bg(t.pillMint, 30));
      LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, -2);
      pl.topMargin = dp(8);
      pl.bottomMargin = dp(4);
      l.addView(pill, pl);
    } else {
      if (!audioOk)
        btn(
            l,
            "오디오 읽기 요청",
            false,
            () ->
                requestPermissions(
                    Build.VERSION.SDK_INT <= 29
                        ? new String[] {perm, "android.permission.WRITE_EXTERNAL_STORAGE"}
                        : new String[] {perm},
                    10));
      if (Build.VERSION.SDK_INT >= 30 && !allOk)
        btn(
            l,
            "모든 파일 접근 설정",
            false,
            () ->
                confirm(
                    "모든 파일 접근",
                    "다른 앱이 만든 녹음을 직접 찾고 지우기 위한 넓은 권한이에요. 선택한 폴더만 검사합니다.",
                    () -> {
                      try {
                        startActivityForResult(
                            new Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:" + getPackageName())),
                            12);
                      } catch (Exception e) {
                        startActivityForResult(
                            new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), 12);
                      }
                    }));
    }
    List<String> missing = new ArrayList<>();
    for (String path : v.paths()) {
      File f = new File(path);
      boolean exists = f.exists();
      if (!exists) {
        missing.add(PathFormat.friendly(path, false));
        continue;
      }
      addFolderRow(
          l, PathFormat.friendly(path), PathFormat.folderState(true, f.canRead()), path);
    }
    if (!missing.isEmpty()) text(l, TextUtils.join("   ·   ", missing), 12, t.sub, false);
    btn(
        l,
        "＋ 폴더 추가",
        false,
        () -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 13));
    btn(
        l,
        "기본 녹음 폴더 자동 찾기",
        false,
        () -> {
          Set<String> set = v.paths();
          set.addAll(Vault.DEFAULT);
          paths(set);
        });
  }

  void addFolderRow(LinearLayout l, String labelText, String state, String path) {
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.CENTER_VERTICAL);
    row.setPadding(0, dp(9), 0, dp(9));
    row.setClickable(true);
    TextView nameView = new TextView(this);
    nameView.setText(labelText);
    nameView.setTextSize(14);
    nameView.setTextColor(t.ink);
    nameView.setSingleLine();
    nameView.setEllipsize(TextUtils.TruncateAt.END);
    row.addView(nameView, new LinearLayout.LayoutParams(0, -2, 1));
    TextView st = new TextView(this);
    st.setText(state + " ›");
    st.setTextSize(12);
    st.setTextColor(t.sub);
    st.setPadding(dp(8), 0, 0, 0);
    row.addView(st);
    row.setOnClickListener(
        x ->
            confirm(
                "폴더 제외",
                path + "\n파일은 그대로 둡니다.",
                () -> {
                  Set<String> s = v.paths();
                  s.remove(path);
                  paths(s);
                }));
    l.addView(row, new LinearLayout.LayoutParams(-1, -2));
  }

  LinearLayout radioRow(String title, String desc, boolean checked, Runnable run) {
    LinearLayout row = new LinearLayout(this);
    row.setOrientation(LinearLayout.VERTICAL);
    row.setPadding(0, dp(6), 0, dp(6));
    row.setClickable(true);
    RadioButton rb = new RadioButton(this);
    rb.setText(title);
    rb.setTextSize(16);
    rb.setTextColor(t.ink);
    rb.setTypeface(checked ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    rb.setChecked(checked);
    rb.setClickable(false);
    rb.setFocusable(false);
    rb.setPadding(0, dp(2), 0, dp(2));
    // 선택된 라디오 표시는 테마와 관계없이 배경 대비가 충분한 색을 쓴다(다크에서는 노란 액센트).
    int radioOn = t.dark ? t.accent : t.heroBg;
    rb.setButtonTintList(
        new android.content.res.ColorStateList(
            new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}},
            new int[] {radioOn, t.chevron}));
    row.addView(rb);
    if (desc != null && !desc.isEmpty()) {
      TextView d = new TextView(this);
      d.setText(desc);
      d.setTextSize(13);
      d.setTextColor(t.sub);
      LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
      dl.leftMargin = dp(32);
      row.addView(d, dl);
    }
    row.setOnClickListener(v -> run.run());
    return row;
  }

  void deleteCard() {
    final boolean lock = locked();
    LinearLayout l = stack(null, 18);
    l.setBackground(cardBg(t.surface, 22));
    label(l, "폰에 남은 녹음 정리");
    hint(l, "드라이브에 잘 저장된 뒤, 폰에 있는 녹음을 언제 지울지 골라요.");
    final boolean instant = !lock && p.getBoolean("instantAll", false);
    final int mode = lock ? 0 : p.getInt("policy", 2), days = p.getInt("days", 7);
    final boolean selDays = !instant && mode == 2;
    final boolean selNone = lock || (!instant && mode == 0);

    l.addView(
        radioRow(
            "서버에 백업 후 원본 삭제",
            "드라이브 저장을 확인한 직후 폰에서 지워요",
            instant,
            () -> {
              if (locked()) {
                toast(LocalModeLocks.UNLOCK_MESSAGE);
                return;
              }
              if (p.getBoolean("instantAll", false)) return;
              confirm(
                  "서버에 백업 후 원본 삭제",
                  "기존 녹음과 새 녹음 모두, 드라이브 저장을 확인한 직후 폰에서 지워요. 실패하거나 대화 정리가 보류된 파일은 지우지 않아요.",
                  () -> {
                    p.edit().putBoolean("instantAll", true).apply();
                    rebuild();
                  });
            }));

    l.addView(
        radioRow(
            "백업 후 " + days + "일간 폰에 보관",
            days + "일 뒤 서버에만 보관",
            selDays,
            () -> {
              if (locked()) {
                toast(LocalModeLocks.UNLOCK_MESSAGE);
                return;
              }
              if (p.getBoolean("instantAll", false) || p.getInt("policy", 2) != 2)
                savePolicy(2, days);
            }));

    if (selDays) {
      LinearLayout daysBox = new LinearLayout(this);
      daysBox.setOrientation(LinearLayout.HORIZONTAL);
      daysBox.setGravity(Gravity.CENTER_VERTICAL);
      daysBox.setPadding(dp(32), 0, 0, dp(10));
      final EditText daysInput = new EditText(this);
      daysInput.setText(String.valueOf(days));
      daysInput.setTextSize(15);
      daysInput.setTextColor(t.ink);
      daysInput.setInputType(InputType.TYPE_CLASS_NUMBER);
      daysInput.setSingleLine(true);
      daysInput.setSaveEnabled(false);
      daysInput.setGravity(Gravity.CENTER);
      daysInput.setPadding(dp(8), dp(8), dp(8), dp(8));
      daysInput.setBackground(bg(t.field, 12));
      daysBox.addView(daysInput, new LinearLayout.LayoutParams(dp(64), -2));
      TextView unit = new TextView(this);
      unit.setText("일");
      unit.setTextSize(14);
      unit.setTextColor(t.ink);
      unit.setPadding(dp(6), 0, 0, 0);
      daysBox.addView(unit);
      for (int quick : new int[] {7, 30, 90}) {
        final int q = quick;
        TextView chip = Sheet.chip(this, q + "일", days == q);
        chip.setTextSize(12);
        chip.setPadding(dp(8), dp(6), dp(8), dp(6));
        chip.setOnClickListener(clicked -> daysInput.setText(String.valueOf(q)));
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
        cl.leftMargin = dp(6);
        daysBox.addView(chip, cl);
      }
      TextView apply = new TextView(this);
      apply.setText("적용");
      apply.setTextSize(12);
      apply.setTypeface(Typeface.DEFAULT_BOLD);
      apply.setTextColor(t.onAccent);
      apply.setPadding(dp(10), dp(6), dp(10), dp(6));
      apply.setBackground(bg(t.accent, 12));
      apply.setOnClickListener(
          clicked -> {
            try {
              int n = Integer.parseInt(daysInput.getText().toString().trim());
              if (n < 1 || n > 36500) throw new NumberFormatException();
              savePolicy(2, n);
            } catch (Exception ex) {
              toast("1에서 36500 사이로 입력하세요");
            }
          });
      LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-2, -2);
      al.leftMargin = dp(6);
      daysBox.addView(apply, al);
      l.addView(daysBox);
    }

    l.addView(
        radioRow(
            "지우지 않기 (백업만)",
            "폰에 있는 녹음은 그대로 둬요",
            selNone,
            () -> {
              if (locked()) {
                toast(LocalModeLocks.UNLOCK_MESSAGE);
                return;
              }
              if (!p.getBoolean("instantAll", false) && p.getInt("policy", 2) == 0) return;
              confirm(
                  "지우지 않기 (백업만)",
                  "폰에 있는 녹음은 그대로 두고 드라이브에만 백업해요.",
                  () -> savePolicy(0, days));
            }));

    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(14);
    body.addView(lockWrap(l, lock, 170, this::showUnlockSheet), lp);
  }

  void backupConditionSheet() {
    BackupPolicy.Settings cur = v.backupPolicy();
    Sheet s = Sheet.open(this, "백업 조건", "이 조건을 채울 때만 자동 백업이 돌아가요.");
    s.caption("네트워크");
    s.row(
        "Wi-Fi에서만",
        "모바일 데이터는 쓰지 않아요",
        cur.wifiOnly ? "사용 중" : null,
        Sheet.YELLOW,
        () -> setCond(true, cur.chargeOnly, cur.minBattery));
    s.row(
        "모바일 데이터 허용",
        "Wi-Fi가 없어도 백업해요",
        !cur.wifiOnly ? "사용 중" : null,
        Sheet.YELLOW,
        () -> setCond(false, cur.chargeOnly, cur.minBattery));
    s.sectionDivider();
    s.caption("충전");
    s.row(
        "충전 중일 때만",
        "배터리를 쓰는 동안에는 멈춰요",
        cur.chargeOnly ? "사용 중" : null,
        Sheet.YELLOW,
        () -> setCond(cur.wifiOnly, true, cur.minBattery));
    s.row(
        "배터리 사용 중에도",
        "충전하지 않아도 백업해요",
        !cur.chargeOnly ? "사용 중" : null,
        Sheet.YELLOW,
        () -> setCond(cur.wifiOnly, false, cur.minBattery));
    s.sectionDivider();
    s.caption("배터리 하한");
    for (int b : BackupPolicy.BATTERY_CHOICES) {
      final int choice = b;
      s.row(
          BackupPolicy.batteryLabel(choice),
          choice <= 0 ? "배터리와 상관없이 백업해요" : "배터리가 " + choice + "% 아래로 내려가면 잠시 멈춰요",
          cur.minBattery == choice ? "사용 중" : null,
          Sheet.YELLOW,
          () -> setCond(cur.wifiOnly, cur.chargeOnly, choice));
    }
  }

  void setCond(boolean wifiOnly, boolean chargeOnly, int minBattery) {
    p.edit()
        .putBoolean(BackupPolicy.PREF_WIFI, wifiOnly)
        .putBoolean(BackupPolicy.PREF_CHARGE, chargeOnly)
        .putInt(BackupPolicy.PREF_BATTERY, minBattery)
        .apply();
    Backup.reschedule(v);
    SummaryBackfill.schedule(v);
    rebuild();
  }

  void vocabSheet() {
    VocabBoard.show(this);
  }

  void profileSheet() {
    final Sheet s =
        Sheet.open(
            this,
            "연락처 사진 연동",
            "대화방 ≡ 메뉴의 프로필 사진 변경에서 사진을 직접 지정하거나 기본 사진으로 되돌릴 수 있어요. 연락처를 허용하면 이름이나 번호로 사진을 찾아요. 직접 선택한 사진은 이 기기에만 저장돼요.");
    boolean ok = Profiles.allowed(this);
    s.row(
        ok ? "연락처 사진 사용 중" : "연락처 사진 사용 허용",
        ok ? "권한 관리로 이동" : "연락처에서 상대 사진을 찾아요",
        ok ? "허용됨" : null,
        ok ? Sheet.MINT : 0,
        () -> {
          if (!Profiles.allowed(this)
              && (!p.getBoolean("profileAsked", false)
                  || shouldShowRequestPermissionRationale(
                      android.Manifest.permission.READ_CONTACTS))) Profiles.request(this);
          else
            startActivityForResult(
                new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())),
                12);
        });
  }

  void batterySheet() {
    Sheet s =
        Sheet.open(
            this,
            "배터리·알림 설정",
            "백업 현황에서 자동 백업을 켜면 화면을 닫아도 진행돼요. 절전 정책에 따라 작업이 지연될 수 있어요.");
    s.row(
        "앱 배터리·백그라운드 설정 열기",
        "배터리 최적화에서 녹음업톡을 예외로 둘 수 있어요",
        null,
        0,
        () -> {
          try {
            startActivity(
                new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
          } catch (Exception e) {
            toast("기기 설정에서 녹음업톡을 선택하세요");
          }
        });
    s.row(
        "상단 진행 알림 설정",
        "백업 진행률과 대화 정리 알림을 켜고 꺼요",
        null,
        0,
        () -> {
          try {
            startActivity(
                new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
          } catch (Exception e) {
            toast("휴대폰 설정에서 녹음업톡 알림을 허용하세요");
          }
        });
  }

  void replayTutorial() {
    startActivity(
        new Intent(this, InboxActivity.class)
            .putExtra("tutorial", true)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP));
  }

  void versionSheet() {
    Sheet s =
        Sheet.open(
            this,
            "녹음업톡 " + BuildConfig.VERSION_NAME,
            "버전 코드 " + BuildConfig.VERSION_CODE + " · 통화 녹음 백업과 대화 정리");
    s.row(
        "업데이트 확인",
        "GitHub Releases의 최신 버전과 업데이트 내역을 확인해요",
        null,
        0,
        () -> Updater.check(this, true));
    s.row("문의하기 / 버그 제보", "GitHub 이슈로 남겨 주세요", null, 0, () -> openUrl(ISSUES_URL));
    s.row("☕ 개발자 후원하기", "카카오페이로 응원해 주세요", null, 0, () -> openUrl(SPONSOR_URL));
  }

  void openAiSettings() {
    sub = "ai";
    renderPage(2, 0);
  }

  void aiPage() {
    if (aiGuide) {
      aiGuidePage();
      return;
    }
    LinearLayout head = card(t.surface);
    head.setPadding(dp(18), dp(12), dp(18), dp(12));
    TextView back = text(head, "‹  환경 설정", 15, t.sub, true);
    back.setOnClickListener(
        x -> {
          sub = "";
          renderPage(2, 0);
        });
    LinearLayout l = card(t.surface);
    AiSettingsPanel.build(this, l);
  }

  // v1.0.1 튜토리얼 9/9: AI 방식 선택 & API 설정. 위에 방식별 장단점 요약 카드를 보여 주고
  // 아래에 실제 AiSettingsPanel(키 입력·순위·맥락 교정·온디바이스 모델)을 그대로 이어 붙인다.
  void aiGuidePage() {
    LinearLayout intro = card(t.surface);
    LinearLayout head = new LinearLayout(this);
    head.setOrientation(LinearLayout.HORIZONTAL);
    head.setGravity(Gravity.CENTER_VERTICAL);
    TextView step = new TextView(this);
    step.setText("9 / 9");
    step.setTextSize(13);
    step.setTextColor(t.sub);
    step.setTypeface(Typeface.DEFAULT_BOLD);
    head.addView(step);
    View gap = new View(this);
    head.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
    TextView skip = new TextView(this);
    skip.setText("건너뛰기");
    skip.setTextSize(14);
    skip.setTextColor(t.sub);
    skip.setPadding(dp(10), dp(6), dp(2), dp(6));
    skip.setOnClickListener(x -> finishAiGuide());
    head.addView(skip);
    intro.addView(head);

    text(intro, AiGuide.TITLE, 20, t.ink, true);
    text(intro, AiGuide.INTRO, 14, t.sub, false);
    for (AiGuide.Card c : AiGuide.cards(LocalModel.engineReady(), LocalModel.exists(this)))
      intro.addView(aiGuideCard(c));
    text(intro, AiGuide.PANEL_HINT, 12, t.sub, false);

    LinearLayout l = card(t.surface);
    AiSettingsPanel.build(this, l);

    LinearLayout foot = card(t.surface);
    btn(foot, "완료 · 최신 목록 보기", true, this::finishAiGuide);
    text(foot, "나중에 환경 설정 → AI 대화 정리 설정에서 언제든 바꿀 수 있어요.", 12, t.sub, false);
  }

  View aiGuideCard(AiGuide.Card c) {
    LinearLayout box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setBackground(bg(t.surfaceAlt, 16));
    box.setPadding(dp(14), dp(12), dp(14), dp(12));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.topMargin = dp(10);
    box.setLayoutParams(lp);

    LinearLayout head = new LinearLayout(this);
    head.setOrientation(LinearLayout.HORIZONTAL);
    head.setGravity(Gravity.CENTER_VERTICAL);
    TextView name = new TextView(this);
    name.setText(c.name);
    name.setTextSize(15);
    name.setTextColor(t.ink);
    name.setTypeface(Typeface.DEFAULT_BOLD);
    head.addView(name);
    int tone =
        "유료".equals(c.badge)
            ? Sheet.PILL_RED
            : ("무료 체험".equals(c.badge) ? Sheet.YELLOW : Sheet.MINT);
    TextView badge = Sheet.pill(this, c.badge, tone, t.ink);
    LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
    bl.leftMargin = dp(6);
    head.addView(badge, bl);
    box.addView(head);

    TextView good = new TextView(this);
    good.setText("장점 · " + c.pros);
    good.setTextSize(13);
    good.setTextColor(t.ink);
    good.setLineSpacing(dp(2), 1f);
    LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(-1, -2);
    gl.topMargin = dp(7);
    box.addView(good, gl);

    TextView bad = new TextView(this);
    bad.setText("단점 · " + c.cons);
    bad.setTextSize(13);
    bad.setTextColor(t.sub);
    bad.setLineSpacing(dp(2), 1f);
    LinearLayout.LayoutParams bd = new LinearLayout.LayoutParams(-1, -2);
    bd.topMargin = dp(4);
    box.addView(bad, bd);

    if (c.note != null && !c.note.isEmpty()) {
      TextView note = new TextView(this);
      note.setText(c.note);
      note.setTextSize(12);
      note.setTextColor(t.sub);
      note.setLineSpacing(dp(2), 1f);
      LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
      nl.topMargin = dp(5);
      box.addView(note, nl);
    }
    return box;
  }

  void finishAiGuide() {
    if (aiGuide) setResult(RESULT_OK);
    finish();
  }

  String policy() {
    if (locked()) return "지우지 않기 (백업만)";
    if (p.getBoolean("instantAll", false)) return "서버에 백업 후 원본 삭제";
    return switch (p.getInt("policy", 2)) {
      case 0 -> "지우지 않기 (백업만)";
      case 1 -> "새 녹음은 바로 삭제 · 기존은 7일 보관";
      default -> "백업 후 " + p.getInt("days", 7) + "일간 폰에 보관";
    };
  }

  void toggle(LinearLayout l, String title, String key, boolean def) {
    Switch s = new Switch(this);
    s.setText(title);
    s.setTextColor(t.ink);
    s.setMinHeight(dp(52));
    s.setChecked(p.getBoolean(key, def));
    ThemeUi.tintSwitch(s, t);
    s.setOnCheckedChangeListener(
        (b, on) -> {
          p.edit().putBoolean(key, on).apply();
          Backup.schedule(v);
        });
    l.addView(s);
  }

  void savePolicy(int mode, int days) {
    if (locked()) {
      toast(LocalModeLocks.UNLOCK_MESSAGE);
      return;
    }
    p.edit().putBoolean("instantAll", false).putInt("policy", mode).putInt("days", days).apply();
    rebuild();
  }

  void paths(Set<String> s) {
    Set<String> excluded = new HashSet<>(p.getStringSet("excluded", Collections.emptySet()));
    excluded.addAll(v.paths());
    excluded.removeAll(s);
    p.edit().putStringSet("paths", s).putStringSet("excluded", excluded).apply();
    rebuild();
  }

  public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
    super.onRequestPermissionsResult(code, perms, results);
    if (code == 51) {
      renderPage(tab, 0);
      return;
    }
    rebuild();
  }

  void report(String msg) {
    if (isDestroyed()) return;
    p.edit().putString("diagnosis", msg).apply();
    v.log(msg);
    if (checkResult != null) checkResult.setText(msg);
    toast(msg);
  }

  void testDrive() {
    if (!ready()) return;
    try {
      if (checkResult != null) checkResult.setText("Google 권한 확인 중…");
      Identity.getAuthorizationClient(this)
          .authorize(Drive.authorization(this))
          .addOnSuccessListener(this, this::handleGrant)
          .addOnFailureListener(this, e -> report("인증 · " + Drive.explain(e)));
    } catch (Exception e) {
      report("인증 · " + Drive.explain(e));
    }
  }

  void handleGrant(AuthorizationResult g) {
    try {
      if (g.hasResolution()) {
        startIntentSenderForResult(g.getPendingIntent().getIntentSender(), 42, null, 0, 0, 0);
        return;
      }
      if (checkResult != null) checkResult.setText("드라이브 용량·폴더 읽기 점검 중…");
      io.submit(
          () -> {
            try {
              String status = new Drive(this, g).diagnose();
              runOnUiThread(
                  () -> {
                    p.edit().remove("lastError").putString("progress", "점검 완료 · 백업 실행 대기").apply();
                    report(status);
                  });
            } catch (Exception e) {
              runOnUiThread(() -> report("Drive 점검 · " + Drive.explain(e)));
            }
          });
    } catch (Exception e) {
      report("인증 · " + Drive.explain(e));
    }
  }

  protected void onActivityResult(int code, int result, Intent data) {
    super.onActivityResult(code, result, data);
    Updater.back(this, code);
    if (code == KeyOverlay.REQ) {
      KeyOverlay.afterOverlayResult(this, code);
      return;
    }
    if (code == KeyGuide.REQ) {
      KeyGuide.afterPermission(this, result);
      return;
    }
    if (code == 42) {
      if (result != RESULT_OK || data == null) {
        report("Drive 권한 승인 취소");
        return;
      }
      try {
        handleGrant(Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data));
      } catch (Exception e) {
        report("인증 · " + Drive.explain(e));
      }
      return;
    }
    if (code == 11) {
      try {
        GoogleSignIn.getSignedInAccountFromIntent(data).getResult(ApiException.class);
        p.edit().putBoolean(LocalModeLocks.PREF_LOCAL, false).apply();
        AiKeys.resync(v);
        Backup.schedule(v);
        Backlog.schedule(v);
        SummaryBackfill.schedule(v);
        ContextCorrector.schedule(this);
        if (!v.owner().isEmpty()) toast("Google Drive를 연결했어요 · 잠긴 기능이 모두 열렸어요");
      } catch (ApiException e) {
        toast("Google 로그인 오류 " + e.getStatusCode() + " · 서명과 OAuth 등록 확인");
      }
      rebuild();
    } else if (code == 12) rebuild();
    else if (code == 13 && result == RESULT_OK && data != null) {
      try {
        Uri uri = data.getData();
        String[] a = android.provider.DocumentsContract.getTreeDocumentId(uri).split(":", 2);
        if (!"com.android.externalstorage.documents".equals(uri.getAuthority()) || a.length != 2)
          throw new Exception();
        String base = a[0].equals("primary") ? Vault.BASE : "/storage/" + a[0];
        String path = new File(base, a[1]).getCanonicalPath();
        if (!path.startsWith(base + "/") || !new File(path).isDirectory()) throw new Exception();
        confirm(
            "녹음 폴더 추가",
            path + "\n하위 폴더를 포함해 녹음으로 분류된 파일에 현재 삭제 정책이 적용돼요.\n" + policy(),
            () -> {
              Set<String> s = v.paths();
              s.add(path);
              paths(s);
            });
      } catch (Exception e) {
        toast("모든 파일 접근 허용 후 기기 내 하위 폴더를 선택하세요");
      }
    }
  }

  void choose() {
    if (!ready()) return;
    if (!v.enabled()) {
      toast("백업 현황에서 자동 백업을 켜 주세요");
      return;
    }
    List<File> fs = v.files();
    if (fs.isEmpty()) {
      toast("기기에 녹음이 없어요");
      return;
    }
    String[] names = new String[fs.size()];
    for (int i = 0; i < names.length; i++)
      names[i] = fs.get(i).getName() + "  ·  " + Formatter.formatFileSize(this, fs.get(i).length());
    new AlertDialog.Builder(this)
        .setTitle("기기 녹음 선택")
        .setItems(
            names,
            (d, i) -> {
              File f = fs.get(i);
              String id = Vault.key(v.owner(), f, f.length(), f.lastModified());
              confirm(
                  "한 건만 대화 정리할까요?",
                  f.getAbsolutePath() + "\n백업 후 유료 대화 정리를 요청합니다. 재시도 시 비용이 다시 발생할 수 있어요.",
                  () -> {
                    Backup.now(v, id);
                    show(0);
                  });
            })
        .show();
  }

  void search() {
    LinearLayout l = card(t.surface);
    label(l, "대화 검색");
    EditText e = input(l, "상대방 이름 또는 통화 내용", InputType.TYPE_CLASS_TEXT);
    TextView state = text(l, "Drive 색인 반영까지 시간이 걸릴 수 있어요.", 14, t.sub, false);
    LinearLayout results = stack(body, 0);
    Runnable find =
        () -> {
          String term = e.getText().toString().trim();
          if (term.isEmpty() || !ready()) return;
          if (searchJob != null) searchJob.cancel(true);
          results.removeAllViews();
          state.setText("월별 폴더를 검색하고 있어요…");
          Object tag = new Object();
          results.setTag(tag);
          searchJob =
              io.submit(
                  () -> {
                    try {
                      int[] count = {0};
                      Search.run(
                          new Drive(this),
                          term,
                          h -> {
                            if (Thread.currentThread().isInterrupted()) return false;
                            count[0]++;
                            runOnUiThread(
                                () -> {
                                  if (results.getTag() != tag) return;
                                  LinearLayout row = stack(results, 16);
                                  row.setBackground(cardBg(t.surface, 18));
                                  ((LinearLayout.LayoutParams) row.getLayoutParams()).bottomMargin =
                                      dp(10);
                                  hint(row, h.date());
                                  label(row, h.title());
                                  hint(row, Rules.excerpt(h.body(), term));
                                  row.setOnClickListener(x -> detail(h));
                                });
                            return true;
                          });
                      runOnUiThread(
                          () -> {
                            if (results.getTag() == tag) state.setText("검색 결과 " + count[0] + "건");
                          });
                    } catch (Exception err) {
                      runOnUiThread(
                          () -> {
                            if (results.getTag() == tag)
                              state.setText("검색 중단 · " + Vault.error(err));
                          });
                    }
                  });
        };
    btn(l, "검색하기", true, find);
    e.setOnEditorActionListener(
        (x, i, k) -> {
          find.run();
          return true;
        });
  }

  void detail(Search.Hit h) {
    ScrollView scroll = new ScrollView(this);
    LinearLayout box = stack(null, 18);
    scroll.addView(box);
    hint(box, h.date());
    text(box, h.body(), 17, t.ink, false).setTextIsSelectable(true);
    AlertDialog.Builder b =
        new AlertDialog.Builder(this)
            .setTitle(h.title())
            .setView(scroll)
            .setNegativeButton("닫기", null);
    if (!h.url().isEmpty())
      b.setPositiveButton(
          "Drive 녹음 열기",
          (d, i) -> {
            try {
              startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(h.url())));
            } catch (Exception e) {
              toast("Drive 또는 브라우저를 설치하세요");
            }
          });
    b.show();
  }
}
