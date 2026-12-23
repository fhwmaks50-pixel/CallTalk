package kr.hyuni.callbackup;

import android.animation.ValueAnimator;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.*;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.text.InputType;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.common.api.ApiException;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public final class InboxActivity extends ChatBase {
  final ArrayList<Entry> all = new ArrayList<>(), shown = new ArrayList<>();
  final ExecutorService previews = Executors.newFixedThreadPool(3);
  final ExecutorService searchPool = Executors.newSingleThreadExecutor();
  final ExecutorService aiPool = Executors.newSingleThreadExecutor();
  final ExecutorService prefetchPool = Executors.newSingleThreadExecutor();
  final ExecutorService aliasPool = Executors.newSingleThreadExecutor();
  final Handler timer = new Handler(Looper.getMainLooper());
  final Handler saver = new Handler(Looper.getMainLooper());
  final Handler aiTimer = new Handler(Looper.getMainLooper());
  volatile int epoch, search;
  volatile String aiEngine = "";
  Future<?> searchJob, prefetchJob;
  volatile boolean screenActive = true;
  long lastListNotify;
  long badgeBaseline;
  Set<String> badgeSeen = Collections.emptySet();
  int aiTicket;
  boolean aiLoading, aiTried, bodyLoading;
  String aiQuery = "";
  final List<AiCard> aiCards = new ArrayList<>();
  Drive drive;
  TextView status, gearButton, filterBar, voiceButton;
  Vault vault;
  String owner = "";
  String partnerFilter = "";
  boolean loaded, scrolling, pendingListUpdate, saveQueued, tutorialShowing;
  LinearLayout skeleton, aiPanel, searchSkeleton;
  ValueAnimator pulse;
  View pulseView;
  static final int SKELETON_ROWS = 9;
  static final int VOICE = 20;
  static final int SIGN_IN = 11;
  static final int BATTERY = 13;
  static final int AI_TUTORIAL = 14;
  static final String PREF_BACKUP_WANTED = "firstBackupWanted";
  static final String PREF_BATTERY_ASKED = "batteryOptAsked";
  boolean lastLocalPerm;
  // v1.0.2: 가짜 데모 화면 위 인터랙티브 튜토리얼(1~8/13) · 첫 실행 배터리 최적화 제외 창.
  // 8/13 다음 → MainActivity 의 실제 AI 대화 정리 설정 화면에서 9~13/13 스포트라이트.
  Tutorial tutorialRef;
  TutorialDemoView demoScreens;
  View demoOverlay;
  boolean pendingBatteryGate, pendingAiOnboarding;

  static final class Entry {
    String title, id, audio, name, when, version, preview, excerpt, summary;
    long date, size, modified, textSize;
    boolean loading;

    Entry(JSONObject t, JSONObject a) throws Exception {
      id = t.getString("id");
      name = t.getString("name");
      title = Transcript.contact(name);
      audio = a == null ? "" : a.getString("id");
      size = a == null ? 0 : a.optLong("size", 0);
      version = t.optString("sha256Checksum", "");
      textSize = t.optLong("size", 0);
      summary = "";
      try {
        modified = Instant.parse(t.getString("modifiedTime")).toEpochMilli();
      } catch (Exception e) {
        modified = 0;
      }
      JSONObject source = a == null ? t : a, props = source.optJSONObject("appProperties");
      long fallback = Instant.parse(source.getString("modifiedTime")).toEpochMilli();
      date = Transcript.date(name, props == null ? fallback : props.optLong("recorded", fallback));
      when =
          DateTimeFormatter.ofPattern("yy.MM.dd  HH:mm")
              .withZone(ZoneId.systemDefault())
              .format(Instant.ofEpochMilli(date));
    }

    Entry(InboxCache.Item cached) {
      id = cached.id;
      name = cached.name;
      title =
          Transcript.contact(
              cached.title == null || cached.title.isEmpty() ? cached.name : cached.title);
      audio = cached.audio == null ? "" : cached.audio;
      size = cached.size;
      version = cached.version == null ? "" : cached.version;
      date = cached.date;
      modified = cached.modified;
      summary = cached.summary == null ? "" : cached.summary;
      when =
          DateTimeFormatter.ofPattern("yy.MM.dd  HH:mm")
              .withZone(ZoneId.systemDefault())
              .format(Instant.ofEpochMilli(date));
      preview = cached.preview == null || cached.preview.isEmpty() ? null : cached.preview;
    }

    InboxCache.Item cacheItem() {
      String saved = preview == null || preview.startsWith("미리보기 실패") ? "" : preview;
      String sum = summary == null ? "" : summary;
      if (sum.isEmpty() && !saved.isEmpty()) sum = saved;
      return new InboxCache.Item(id, name, title, audio, size, version, date, saved, modified, sum);
    }
  }

  static final class AiCard {
    final Entry entry;
    final long ms;
    final String reason;

    AiCard(Entry entry, long ms, String reason) {
      this.entry = entry;
      this.ms = ms;
      this.reason = reason == null ? "" : reason;
    }
  }

  File cacheFile() {
    return new File(getFilesDir(), "inbox_cache.json");
  }

  final Rows rows =
      new Rows() {
        public int getCount() {
          return shown.size();
        }

        public View getView(int i, View old, ViewGroup p) {
          Entry e = shown.get(i);
          SwipeCallRow swipe = new SwipeCallRow(InboxActivity.this, theme.bg);
          LinearLayout row = box(true);
          row.setPadding(dp(18), dp(13), dp(17), dp(13));
          profiles.add(row, e.title, 52);
          LinearLayout body = box(false);
          row.addView(body);
          expand(body);
          body.setPadding(dp(14), 0, 0, 0);
          LinearLayout head = box(true);
          body.addView(head);
          AliasRecommendations.Resolved nameRes =
              AliasStore.resolve(InboxActivity.this, e.title);
          TextView who = label(head, nameRes.name, 17, theme.ink, true);
          who.setSingleLine();
          who.setEllipsize(TextUtils.TruncateAt.END);
          boolean freshEntry = isNewEntry(e);
          if (nameRes.ai) {
            // AI 추천 이름이면 이름 바로 옆에 AI 마크를 붙이고, 이름만 먼저 줄어들게 한다.
            ImageView mark = AiBadge.view(InboxActivity.this);
            LinearLayout.LayoutParams ml =
                new LinearLayout.LayoutParams(dp(AiBadge.ROW_DP), dp(AiBadge.ROW_DP));
            ml.leftMargin = dp(AiBadge.GAP_DP);
            head.addView(mark, ml);
            View spacer = new View(InboxActivity.this);
            head.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
            TextView freshView = freshEntry ? addNewBadge(head) : null;
            TextView whenView = label(head, e.when, 12, theme.sub, false);
            int right = measureWidth(whenView);
            if (freshView != null) right += measureWidth(freshView) + dp(12);
            int headWidth =
                getResources().getDisplayMetrics().widthPixels - dp(18 + 17 + 52 + 14);
            int maxWidth =
                Math.max(
                    dp(64),
                    headWidth - right - dp(AiBadge.ROW_DP + AiBadge.GAP_DP) - dp(8));
            who.setMaxWidth(maxWidth);
          } else {
            expand(who);
            if (freshEntry) addNewBadge(head);
            label(head, e.when, 12, theme.sub, false);
          }
          String line = e.excerpt != null ? e.excerpt : e.preview;
          TextView sub = label(body, line == null ? "대화 불러오는 중…" : line, 14, theme.sub, false);
          sub.setMaxLines(2);
          sub.setEllipsize(TextUtils.TruncateAt.END);
          sub.setPadding(0, dp(4), 0, 0);
          if (line == null && !e.loading && (drive != null || LocalStore.isLocal(e.id))) {
            e.loading = true;
            int ticket = epoch;
            Drive d = drive;
            previews.execute(
                () -> {
                  if (ticket != epoch) return;
                  try {
                    String rawText = read(d, e);
                    String s = Transcript.preview(rawText, e.name);
                    Transcript parsed = new Transcript(rawText);
                    ui(
                        () -> {
                          if (ticket == epoch) {
                            e.preview = s.isEmpty() ? "빈 대화" : s;
                            e.summary = parsed.summary;
                            rows.notifyDataSetChanged();
                            scheduleCacheSave(ticket, owner);
                          }
                        });
                  } catch (Exception ex) {
                    ui(
                        () -> {
                          if (ticket == epoch) {
                            e.preview = "미리보기 실패 · 눌러서 다시 열기";
                            rows.notifyDataSetChanged();
                          }
                        });
                  }
                });
          }
          swipe.enabled = vault.p.getBoolean("swipeCall", true);
          swipe.setOnSwipeCall(() -> requestCall(e));
          // 스와이프가 아닌 일반 탭은 이 줄의 클릭으로 받아 대화방을 연다.
          swipe.setOnClickListener(v -> openRoom(e, -1));
          swipe.setContent(row);
          LinearLayout wrap = box(false);
          wrap.addView(swipe, new LinearLayout.LayoutParams(-1, -2));
          View hair = new View(InboxActivity.this);
          hair.setBackgroundColor(theme.hairline);
          LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
          hl.leftMargin = dp(18 + 52 + 14);
          wrap.addView(hair, hl);
          return wrap;
        }
      };

  // 오른쪽 스와이프 → 전화 앱(ACTION_DIAL). 번호가 제목/파일명에 없으면 연락처에서 이름으로 찾는다.
  void requestCall(Entry e) {
    String found = DialTarget.extract(e.title);
    if (found.isEmpty()) found = DialTarget.extract(e.name);
    if (!found.isEmpty()) {
      openDialer(found);
      return;
    }
    if (!Profiles.allowed(this)) {
      toast("연락처 권한이 필요해요 · 설정에서 연락처 권한을 허용해 주세요");
      return;
    }
    final String partner = e.title;
    previews.execute(
        () -> {
          List<DialTarget.Match> matches = DialTarget.lookupMatches(this, partner);
          ui(
              () -> {
                if (matches.isEmpty()) {
                  toast("전화번호가 없어요");
                  return;
                }
                Set<Long> ids = new HashSet<>();
                for (DialTarget.Match m : matches) ids.add(m.contactId);
                Set<String> numbers = new HashSet<>();
                for (DialTarget.Match m : matches) numbers.add(m.number);
                if (ids.size() == 1 && numbers.size() == 1) {
                  openDialer(matches.get(0).number);
                  return;
                }
                // 동명이인 또는 번호가 여러 개면 엉뚱한 곳으로 걸리지 않게 번호 선택창을 띄운다.
                Sheet s = Sheet.open(this, partner, "어느 번호로 전화할까요?");
                for (DialTarget.Match m : matches.subList(0, Math.min(matches.size(), 8))) {
                  s.row(
                      m.number,
                      m.name.isEmpty() ? m.name : m.name + " · " + m.number,
                      null,
                      0,
                      () -> openDialer(m.number));
                }
              });
        });
  }

  void openDialer(String number) {
    String uri = DialTarget.uri(number);
    if (uri.isEmpty()) {
      toast("전화번호가 없어요");
      return;
    }
    try {
      startActivity(new Intent(Intent.ACTION_DIAL, android.net.Uri.parse(uri)));
    } catch (Exception ex) {
      toast("전화 앱을 열 수 없어요");
    }
  }

  String read(Drive d, Entry e) throws Exception {
    if (LocalStore.isLocal(e.id)) return LocalStore.read(this, e.id);
    if (e.textSize > Drive.MAX_TEXT) throw new IOException("too large");
    if (!e.version.matches("[a-fA-F0-9]{64}")) return d.read(e.id);
    File f = new File(getCacheDir(), "preview-" + e.version);
    try {
      if (f.isFile()) return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    } catch (IOException ignored) {
    }
    String s = d.read(e.id);
    try {
      byte[] b = s.getBytes(StandardCharsets.UTF_8);
      if (Vault.hex(MessageDigest.getInstance("SHA-256").digest(b))
          .equalsIgnoreCase(e.version)) {
        File tmp = File.createTempFile("txt", "part", getCacheDir());
        try {
          Files.write(tmp.toPath(), b);
          tmp.renameTo(f);
        } finally {
          tmp.delete();
        }
      }
    } catch (IOException ignored) {
    }
    return s;
  }

  // Full transcript kept on the phone from an earlier preview download, or null when absent.
  String cachedText(Entry e) {
    if (LocalStore.isLocal(e.id)) {
      String local = LocalStore.read(this, e.id);
      return local == null || local.trim().isEmpty() ? null : local;
    }
    try {
      if (e.version == null || !e.version.matches("[a-fA-F0-9]{64}")) return null;
      File f = new File(getCacheDir(), "preview-" + e.version);
      if (!f.isFile() || f.length() > 4000000) return null;
      return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    } catch (Exception ex) {
      return null;
    }
  }

  String sha(String text) {
    try {
      return Vault.hex(
          MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (Exception e) {
      return "";
    }
  }

  // 9 skeleton rows while the whole list loads; 3 rows as the footer while Stage 2 searches.
  LinearLayout buildSkeleton(int count) {
    LinearLayout column = box(false);
    column.setPadding(0, dp(2), 0, 0);
    int bar = theme.skeleton;
    int[] widths = {120, 150, 98, 134, 108, 142, 116, 156, 102};
    for (int i = 0; i < count; i++) {
      LinearLayout row = box(true);
      row.setPadding(dp(18), dp(13), dp(17), dp(13));
      View circle = new View(this);
      circle.setBackground(shape(bar, 26));
      row.addView(circle, new LinearLayout.LayoutParams(dp(52), dp(52)));
      LinearLayout body = box(false);
      body.setPadding(dp(14), dp(3), 0, 0);
      row.addView(body, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
      LinearLayout head = box(true);
      body.addView(head);
      View name = new View(this);
      name.setBackground(shape(bar, 7));
      head.addView(name, new LinearLayout.LayoutParams(dp(widths[i % widths.length]), dp(15)));
      View gap = new View(this);
      head.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
      View time = new View(this);
      time.setBackground(shape(bar, 6));
      head.addView(time, new LinearLayout.LayoutParams(dp(44), dp(12)));
      View line = new View(this);
      line.setBackground(shape(bar, 6));
      LinearLayout.LayoutParams lineLp =
          new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(13));
      lineLp.topMargin = dp(11);
      body.addView(line, lineLp);
      column.addView(
          row, new LinearLayout.LayoutParams(-1, LinearLayout.LayoutParams.WRAP_CONTENT));
    }
    column.setVisibility(View.GONE);
    return column;
  }

  void showSkeleton(boolean on) {
    if (skeleton == null || list == null) return;
    if (on) {
      list.setVisibility(View.GONE);
      skeleton.setVisibility(View.VISIBLE);
      startPulse(skeleton);
    } else {
      if (pulseView == skeleton) stopPulse();
      skeleton.setVisibility(View.GONE);
      list.setVisibility(View.VISIBLE);
    }
    updateSearchSkeleton();
  }

  void startPulse(View target) {
    if (pulse != null && pulse.isRunning() && pulseView == target) return;
    pulseView = target;
    if (pulse == null) {
      pulse = ValueAnimator.ofFloat(0.45f, 1f);
      pulse.setDuration(750);
      pulse.setRepeatMode(ValueAnimator.REVERSE);
      pulse.setRepeatCount(ValueAnimator.INFINITE);
      pulse.addUpdateListener(
          a -> {
            View v = pulseView;
            if (v != null) v.setAlpha((float) a.getAnimatedValue());
          });
    }
    pulse.start();
  }

  void stopPulse() {
    if (pulse != null) {
      pulse.cancel();
      if (pulseView != null) pulseView.setAlpha(1f);
      pulseView = null;
    }
  }

  // Shows the small 3-row skeleton below the Stage 1 results while Drive full-text / AI search runs.
  void updateSearchSkeleton() {
    if (searchSkeleton == null || query == null || skeleton == null) return;
    boolean querying = !query.getText().toString().trim().isEmpty();
    boolean show = querying && (bodyLoading || aiLoading) && skeleton.getVisibility() != View.VISIBLE;
    if (show) {
      if (searchSkeleton.getVisibility() != View.VISIBLE) searchSkeleton.setVisibility(View.VISIBLE);
      if (pulseView != searchSkeleton) startPulse(searchSkeleton);
    } else {
      if (searchSkeleton.getVisibility() == View.VISIBLE) searchSkeleton.setVisibility(View.GONE);
      if (pulseView == searchSkeleton) stopPulse();
    }
  }

  protected void onCreate(Bundle state) {
    super.onCreate(state);
    init(false, "통화");
    vault = new Vault(this);
    refreshNewBadge();
    AiKeys.resync(vault);
    if (!vault.p.contains("archiveStart"))
      vault.p.edit().putLong("archiveStart", System.currentTimeMillis()).commit();
    Backup.schedule(vault);
    Backlog.schedule(vault);
    SummaryBackfill.schedule(vault);
    // Flush edits left behind by a forced close, and refresh the optional remote prompt rules.
    PendingQueue.flush(this);
    PromptStore.refresh(this);
    gearButton = action(bar, "⚙︎", "설정", () -> startActivity(new Intent(this, MainActivity.class)));
    gearButton.setTextSize(25);
    // 테마가 다크로 저장돼 있으면 첫 실행부터 설정 아이콘이 보이도록 생성 시점에 글자색을 맞춘다.
    gearButton.setTextColor(theme.ink);
    status = new TextView(this);
    status.setTextColor(theme.sub);
    status.setPadding(dp(20), dp(6), dp(16), dp(12));
    page.addView(status, 2);
    status.setOnClickListener(
        v -> {
          if (isLocalOnly()) load();
          else if (vault.owner().isEmpty()) showDriveConnectSheet();
          else load();
        });
    filterBar = new TextView(this);
    filterBar.setTextColor(theme.ink);
    filterBar.setTextSize(13);
    filterBar.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    filterBar.setPadding(dp(14), dp(9), dp(14), dp(9));
    filterBar.setBackground(shape(theme.pillMint, 16));
    filterBar.setVisibility(View.GONE);
    filterBar.setOnClickListener(v -> clearPartnerFilter());
    LinearLayout.LayoutParams fbl = new LinearLayout.LayoutParams(-1, -2);
    fbl.setMargins(dp(16), 0, dp(16), dp(8));
    page.addView(filterBar, 3, fbl);
    // Avatar tap filters the list to that partner; photo picking is in ≡ → 프로필 사진 변경.
    profiles.onAvatarClick = this::filterByPartner;
    aiPanel = box(false);
    aiPanel.setPadding(dp(16), dp(2), dp(16), dp(6));
    page.addView(aiPanel, 3, new LinearLayout.LayoutParams(-1, -2));
    skeleton = buildSkeleton(SKELETON_ROWS);
    page.addView(skeleton, 4, new LinearLayout.LayoutParams(-1, 0, 1));

    // Search bar extras: voice search mic right next to the text field, plus IME search action.
    LinearLayout tools = (LinearLayout) query.getParent();
    TextView mic = action(tools, "", "음성 검색", this::listen);
    mic.setCompoundDrawablesWithIntrinsicBounds(0, android.R.drawable.ic_btn_speak_now, 0, 0);
    mic.setCompoundDrawableTintList(ColorStateList.valueOf(theme.ink));
    mic.setPadding(0, dp(8), 0, 0);
    voiceButton = mic;
    query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
    query.setOnEditorActionListener(
        (v, actionId, event) -> {
          String q = query.getText().toString().trim();
          find(q);
          PartnerQuery pq = PartnerQuery.parse(q);
          if (pq.hasTerm()) runAiNow(pq.term, pq.partner);
          return true;
        });

    searchSkeleton = buildSkeleton(3);
    list.addFooterView(searchSkeleton, null, false);
    list.setAdapter(rows);
    list.setOnScrollListener(
        new AbsListView.OnScrollListener() {
          public void onScrollStateChanged(AbsListView view, int state) {
            scrolling = state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE;
            if (!scrolling && pendingListUpdate) {
              pendingListUpdate = false;
              String q = query.getText().toString().trim();
              if (q.isEmpty()) showAll();
              else find(q);
            }
          }

          public void onScroll(AbsListView view, int first, int visible, int total) {}
        });
    list.setOnItemClickListener(
        (p, v, i, id) -> {
          if (i < 0 || i >= shown.size()) return;
          openRoom(shown.get(i), -1);
        });
    Updater.check(this, false);
    ContextCorrector.schedule(this);
    Intent launch = getIntent();
    if (launch != null) {
      String partner = launch.getStringExtra("partner");
      if (partner != null && !partner.isEmpty()) {
        String pn = Transcript.stripCallPrefix(partner).trim();
        if (!pn.isEmpty()) {
          query.setText("@" + pn + " ");
          query.setSelection(query.length());
          partnerFilter = pn;
          filterBar.setText("@" + pn + " · 불러오는 중…");
          filterBar.setVisibility(View.VISIBLE);
        }
      }
    }
    if (launch != null && launch.getBooleanExtra("tutorial", false)) {
      page.postDelayed(() -> showTutorial(false), 600);
    } else {
      page.postDelayed(this::maybeOnboarding, 650);
    }
  }

  // ───────────────────────── partner filter (@이름 검색 · 아바타 탭) ─────────────────────────

  void filterByPartner(String name) {
    String t = Transcript.stripCallPrefix(name == null ? "" : name).trim();
    if (t.isEmpty()) return;
    String text = "@" + t + " ";
    query.setText(text);
    query.setSelection(query.length());
    find(text);
  }

  void clearPartnerFilter() {
    query.setText("");
    find("");
  }

  // ───────────────────────── first-run onboarding & tutorial ─────────────────────────

  void maybeOnboarding() {
    if (vault == null || isFinishing() || isDestroyed()) return;
    if (vault.p.getBoolean("onboardingDone", false)) return;
    if (isLocalOnly()) {
      finishOnboarding();
    } else if (vault.owner().isEmpty()) {
      showDriveConnectSheet();
    } else if (!vault.p.contains("policy")) {
      showPolicyPicker();
    } else {
      finishOnboarding();
    }
  }

  void continueOnboarding() {
    if (vault == null || vault.p.getBoolean("onboardingDone", false)) return;
    if (!vault.owner().isEmpty() && !vault.p.contains("policy")) showPolicyPicker();
    else if (!vault.owner().isEmpty() || isLocalOnly()) finishOnboarding();
  }

  void showDriveConnectSheet() {
    Sheet s =
        Sheet.open(
            this,
            "백업을 켤까요?",
            "Google Drive에 통화 녹음을 안전하게 백업하고 대화를 정리해요. 백업 없이 폰 안에서만 쓸 수도 있어요.");
    s.row(
        "백업 켜두기",
        "Google 계정으로 연결해 드라이브에 안전하게 백업해요",
        "추천",
        Sheet.MINT,
        () -> {
          vault.p.edit().putBoolean(PREF_BACKUP_WANTED, true).apply();
          startActivityForResult(Drive.client(this).getSignInIntent(), SIGN_IN);
        });
    s.row(
        "백업 없이 로컬로만 쓰기",
        "드라이브 연결 없이 폰 안에서만 대화를 정리해요 · 폰 녹음은 지우지 않아요",
        null,
        0,
        this::chooseLocalOnly);
  }

  void chooseLocalOnly() {
    // onboardingDone 은 9단계 튜토리얼이 완전히 닫힐 때 저장한다.
    vault.p
        .edit()
        .putBoolean(LocalModeLocks.PREF_LOCAL, true)
        .putBoolean(PREF_BACKUP_WANTED, false)
        .putBoolean("instantAll", false)
        .putInt("policy", 0)
        .apply();
    Backup.setEnabled(vault, false);
    owner = "";
    // 로컬 선택 직후에도 목록 로드·워커는 튜토리얼과 무관하게 바로 돌린다.
    kickBackground();
    load();
    finishOnboarding();
  }

  void showPolicyPicker() {
    Sheet s =
        Sheet.open(
            this,
            "폰에 남은 녹음 정리",
            "드라이브에 잘 저장된 뒤, 폰에 있는 녹음을 언제 지울지 골라요. 나중에 환경 설정에서 바꿀 수 있어요.");
    s.row(
        "서버에 백업 후 원본 삭제",
        "드라이브 저장을 확인한 직후 폰에서 지워요",
        null,
        0,
        () -> {
          vault.p.edit().putBoolean("instantAll", true).apply();
          enableWantedBackup();
          kickBackground();
          finishOnboarding();
        });
    s.row(
        "백업 후 7일간 폰에 보관",
        "7일 뒤 서버에만 보관",
        "추천",
        Sheet.MINT,
        () -> choosePolicy(2, 7));
    s.row(
        "날짜 직접 정하기",
        "원하는 일수를 직접 적어요",
        null,
        0,
        this::showPolicyDays);
    s.row("지우지 않기 (백업만)", "폰에 있는 녹음은 그대로 둬요", null, 0, () -> choosePolicy(0, 7));
  }

  void showPolicyDays() {
    final Sheet s =
        Sheet.open(this, "백업 후 며칠간 폰에 보관", "드라이브에 저장이 확인된 날부터 며칠 뒤에 폰에서 지울지 골라요.");
    final EditText e = s.field("보관 일수 (1에서 36500)", InputType.TYPE_CLASS_NUMBER, "30");
    e.setSingleLine(true);
    s.add(e, 10);
    s.button(
        "저장",
        true,
        () -> {
          try {
            int n = Integer.parseInt(e.getText().toString().trim());
            if (n < 1 || n > 36500) throw new NumberFormatException();
            s.dismiss();
            choosePolicy(2, n);
          } catch (Exception ex) {
            toast("1에서 36500 사이로 입력하세요");
          }
        });
  }

  void choosePolicy(int mode, int days) {
    vault.p.edit().putBoolean("instantAll", false).putInt("policy", mode).putInt("days", days).apply();
    enableWantedBackup();
    kickBackground();
    finishOnboarding();
  }

  // 첫 설정에서 '백업 켜두기'를 골랐다면 보관 정책을 확정한 뒤 실제 자동 백업을 켠다.
  void enableWantedBackup() {
    if (vault == null || !vault.p.getBoolean(PREF_BACKUP_WANTED, false)) return;
    if (vault.owner().isEmpty() || isLocalOnly()) return;
    vault.p.edit().putBoolean(PREF_BACKUP_WANTED, false).apply();
    Backup.setEnabled(vault, true);
  }

  // v1.0.1: 가짜 튜토리얼이 떠 있는 동안에도 목록 로드·동기화·백업·전사·요약 워커를
  // 절대 멈추거나 미루지 않는다. 정책·로컬 선택 직후와 단계 전환 때마다 다시 보장한다.
  void kickBackground() {
    if (vault == null) return;
    try {
      Backup.schedule(vault);
    } catch (Exception ignored) {
    }
    try {
      Backlog.schedule(vault);
    } catch (Exception ignored) {
    }
    try {
      SummaryBackfill.schedule(vault);
    } catch (Exception ignored) {
    }
    try {
      ContextCorrector.schedule(this);
    } catch (Exception ignored) {
    }
    if (!loaded) load();
    else if (!owner.equals(vault.owner())) load();
  }

  void finishOnboarding() {
    if (vault == null || isFinishing() || isDestroyed()) return;
    kickBackground();
    page.postDelayed(this::afterOnboardingBeforeTutorial, 350);
  }

  // 보관 정책 선택 직후, 튜토리얼 시작 전에 배터리 최적화 제외 창을 한 번 띄운다.
  void afterOnboardingBeforeTutorial() {
    if (vault == null || isFinishing() || isDestroyed()) return;
    if (vault.p.getBoolean("onboardingDone", false)) return;
    if (tutorialShowing || pendingAiOnboarding || pendingBatteryGate) return;
    if (!batteryIgnoring() && !vault.p.getBoolean(PREF_BATTERY_ASKED, false)) {
      askBatteryExemption();
      return;
    }
    showTutorial(true);
  }

  boolean batteryIgnoring() {
    try {
      PowerManager pm = getSystemService(PowerManager.class);
      return pm == null || pm.isIgnoringBatteryOptimizations(getPackageName());
    } catch (Exception e) {
      return true;
    }
  }

  void askBatteryExemption() {
    vault.p.edit().putBoolean(PREF_BATTERY_ASKED, true).apply();
    pendingBatteryGate = true;
    Intent request =
        new Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            android.net.Uri.parse("package:" + getPackageName()));
    try {
      startActivityForResult(request, BATTERY);
    } catch (Exception e) {
      // 일부 기기에서 직접 허용 창이 막히면 배터리 최적화 설정 목록으로 안전하게 폴백한다.
      try {
        startActivityForResult(
            new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), BATTERY);
      } catch (Exception e2) {
        onBatteryGateReturn();
      }
    }
  }

  void onBatteryGateReturn() {
    if (!pendingBatteryGate) return;
    pendingBatteryGate = false;
    if (vault == null || isFinishing() || isDestroyed()) return;
    if (vault.p.getBoolean("onboardingDone", false)) return;
    if (tutorialShowing || pendingAiOnboarding) return;
    page.postDelayed(() -> showTutorial(true), 120);
  }

  // ── v1.0.2 인터랙티브 튜토리얼 1~8/13 (가짜 목록·가짜 대화방 → 8/13 다음 → 실제 AI 설정 9~13/13) ──

  void showTutorial(boolean onboarding) {
    showTutorial(onboarding, 0);
  }

  void showTutorial(boolean onboarding, int startIndex) {
    if (tutorialShowing || isFinishing() || isDestroyed() || pendingAiOnboarding) return;
    if (vault != null && onboarding && vault.p.getBoolean("onboardingDone", false)) return;
    ViewGroup content = findViewById(android.R.id.content);
    if (content == null) return;
    // 가짜 화면이 떠 있는 동안에도 실제 목록·백업·전사·요약은 뒤에서 계속 돈다.
    kickBackground();
    removeDemo();
    removeDemoOverlay();
    demoScreens = new TutorialDemoView(this);
    demoOverlay = demoScreens.root;
    content.addView(demoOverlay, new FrameLayout.LayoutParams(-1, -1));
    List<Tutorial.Step> steps = buildTutorialSteps(demoScreens, onboarding);
    Tutorial.Options opt = new Tutorial.Options();
    opt.startIndex = Math.max(0, Math.min(startIndex, steps.size() - 1));
    opt.displayOffset = 0;
    opt.displayTotal = TutorialDemo.STEP_COUNT; // 1~13 전체 단계 번호
    opt.endLabel = "다음"; // 8/13 다음 → 9/13 실제 설정 화면
    opt.onEndNext = () -> openAiTutorial(onboarding);
    tutorialShowing = true;
    tutorialRef = Tutorial.show(this, steps, () -> onTutorialClosed(onboarding), opt);
    if (tutorialRef == null) {
      tutorialShowing = false;
      removeDemo();
      removeDemoOverlay();
    }
  }

  void removeDemoOverlay() {
    if (demoOverlay != null && demoOverlay.getParent() instanceof ViewGroup) {
      try {
        ((ViewGroup) demoOverlay.getParent()).removeView(demoOverlay);
      } catch (Exception ignored) {
      }
    }
    demoOverlay = null;
  }

  List<Tutorial.Step> buildTutorialSteps(final TutorialDemoView demo, final boolean onboarding) {
    List<Tutorial.Step> steps = new ArrayList<>();
    // 1/13 ~ 4/13: 가짜 통화 목록
    steps.add(
        new Tutorial.Step(
            demo.tools,
            TutorialDemo.TITLES[0],
            TutorialDemo.BODIES[0],
            demo::showList,
            true,
            null));
    steps.add(
        new Tutorial.Step(
            demo.status,
            TutorialDemo.TITLES[1],
            TutorialDemo.BODIES[1],
            demo::showList,
            true,
            null));
    steps.add(
        new Tutorial.Step(
            demo.aiNameArea,
            TutorialDemo.TITLES[2],
            TutorialDemo.BODIES[2],
            demo::showList,
            true,
            null));
    // 4/13: 구멍(가짜 대화방 1줄)을 직접 탭하거나 다음을 누르면 5/13 가짜 대화방으로 자연스럽게 전환
    steps.add(
        new Tutorial.Step(
            demo.focusRow,
            TutorialDemo.TITLES[3],
            TutorialDemo.BODIES[3],
            demo::showList,
            false,
            () -> {
              if (tutorialRef != null) tutorialRef.goTo(4);
            }));
    // 5/13 ~ 8/13: 가짜 대화방
    steps.add(
        new Tutorial.Step(
            demo.bubbleTap,
            TutorialDemo.TITLES[4],
            TutorialDemo.BODIES[4],
            demo::showRoom,
            true,
            null));
    steps.add(
        new Tutorial.Step(
            demo.bubbleEdit,
            TutorialDemo.TITLES[5],
            TutorialDemo.BODIES[5],
            demo::showRoom,
            true,
            null));
    steps.add(
        new Tutorial.Step(
            demo.roomTools,
            TutorialDemo.TITLES[6],
            TutorialDemo.BODIES[6],
            demo::showRoom,
            true,
            null));
    steps.add(
        new Tutorial.Step(
            demo.bottomArea,
            TutorialDemo.TITLES[7],
            TutorialDemo.BODIES[7],
            demo::showRoom,
            true,
            null));
    return steps;
  }

  void dismissTutorialOverlay() {
    if (tutorialRef != null) {
      tutorialRef.dismiss();
      tutorialRef = null;
    }
    tutorialShowing = false;
  }

  void removeDemo() {
    if (demoOverlay != null && demoOverlay.getParent() instanceof ViewGroup) {
      try {
        ((ViewGroup) demoOverlay.getParent()).removeView(demoOverlay);
      } catch (Exception ignored) {
      }
    }
    demoOverlay = null;
    demoScreens = null;
  }

  // 8/13 다음: 별도 aiGuide 화면 대신 실제 설정 > 환경 설정 > AI 대화 정리 설정 화면을 열고
  // 그 위에서 9~13/13 카드별 스포트라이트를 이어서 보여 준다.
  void openAiTutorial(boolean onboarding) {
    pendingAiOnboarding = onboarding && vault != null && !vault.p.getBoolean("onboardingDone", false);
    dismissTutorialOverlay();
    removeDemo();
    kickBackground();
    try {
      startActivityForResult(
          new Intent(this, MainActivity.class)
              .putExtra("aiTutorial", true)
              .putExtra("aiTutorialOnboarding", pendingAiOnboarding),
          AI_TUTORIAL);
    } catch (Exception e) {
      boolean wasOnboarding = pendingAiOnboarding;
      pendingAiOnboarding = false;
      if (wasOnboarding && vault != null)
        vault.p.edit().putBoolean("onboardingDone", true).apply();
      revealRealList();
    }
  }

  // 튜토리얼을 건너뛰거나(완료) 닫았을 때: 이제부터 실제 최신순 목록을 바로 보여 준다.
  void onTutorialClosed(boolean onboarding) {
    tutorialShowing = false;
    tutorialRef = null;
    removeDemo();
    if (onboarding && vault != null) vault.p.edit().putBoolean("onboardingDone", true).apply();
    revealRealList();
  }

  // MainActivity 의 9~13/13 스포트라이트에서 돌아왔을 때.
  //  - 9/13 에서 '이전' → 8/13 가짜 대화방으로 복귀
  //  - 13/13 완료·건너뛰기 → 온보딩 완료 저장 후 이미 불러와 둔 실제 최신순 목록을 바로 보여 준다.
  void onAiTutorialClosed(boolean wasOnboarding, Intent data) {
    if (data != null && data.getBooleanExtra("tutorialBack", false)) {
      pendingAiOnboarding = false; // 다시 8/13 부터 이어 간다(온보딩은 아직 끝나지 않음)
      showTutorial(wasOnboarding, TutorialDemo.DEMO_STEPS - 1);
      return;
    }
    if (wasOnboarding && vault != null) {
      vault.p.edit().putBoolean("onboardingDone", true).apply();
      kickBackground();
    }
    revealRealList();
  }

  // 이미 뒤에서 불러와 둔 실제 목록을 그대로 눈앞에 보여 준다(튜토리얼 종료 직후).
  void revealRealList() {
    if (vault == null) return;
    if (!loaded) load();
    if (!all.isEmpty()) {
      String q = query.getText().toString().trim();
      if (q.isEmpty()) showAll();
      else find(q);
    }
    if (rows != null) rows.notifyDataSetChanged();
  }

  @Override
  public void onBackPressed() {
    if (pendingBatteryGate) return;
    if (tutorialShowing && tutorialRef != null) {
      // 뒤로 가기 = 건너뛰기 (실제 목록으로 복귀).
      tutorialRef.finish();
      return;
    }
    super.onBackPressed();
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    if (intent == null) return;
    String partner = intent.getStringExtra("partner");
    if (partner != null && !partner.isEmpty()) filterByPartner(partner);
    if (intent.getBooleanExtra("tutorial", false)) {
      page.postDelayed(() -> showTutorial(false), 500);
    }
  }

  // ── 새 녹음 'New!' 알약 배지 (규칙은 순수 자바 NewBadge) ──
  void refreshNewBadge() {
    long stored = vault.p.getLong(NewBadge.PREF_BASELINE, 0L);
    if (NewBadge.needsBaseline(stored)) {
      stored = NewBadge.initialBaseline(stored, System.currentTimeMillis());
      vault.p.edit().putLong(NewBadge.PREF_BASELINE, stored).apply();
    }
    badgeBaseline = stored;
    Set<String> saved = vault.p.getStringSet(NewBadge.PREF_SEEN, null);
    badgeSeen = saved == null ? Collections.emptySet() : new HashSet<>(saved);
  }

  boolean isNewEntry(Entry e) {
    return NewBadge.isNew(e.date, badgeBaseline, e.id, badgeSeen);
  }

  // 대화방을 여는 순간 New! 를 걷어 간다. 돌아오면 배지가 사라져 있다.
  void markSeen(Entry e) {
    String key = NewBadge.key(e.id);
    if (key.isEmpty() || badgeSeen.contains(key)) return;
    badgeSeen = NewBadge.markSeen(badgeSeen, key);
    vault.p.edit().putStringSet(NewBadge.PREF_SEEN, badgeSeen).apply();
    rows.notifyDataSetChanged();
  }

  // 상대 이름 옆에 붙는 작은 알약 배지. 이름(weight 1·말줄임)이 먼저 줄고 배지·시각은 밀리지 않는다.
  TextView addNewBadge(LinearLayout head) {
    TextView fresh = label(head, "New!", 10, theme.onAccent, true);
    fresh.setSingleLine();
    fresh.setIncludeFontPadding(false);
    fresh.setPadding(dp(7), dp(3), dp(7), dp(3));
    fresh.setBackground(shape(theme.accent, 20));
    fresh.setContentDescription("새 녹음");
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
    lp.leftMargin = dp(6);
    lp.rightMargin = dp(6);
    fresh.setLayoutParams(lp);
    return fresh;
  }

  int measureWidth(View v) {
    v.measure(
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
    return v.getMeasuredWidth();
  }

  void openRoom(Entry e, long seekMs) {
    markSeen(e);
    Intent i =
        new Intent(this, RoomActivity.class)
            .putExtra("id", e.id)
            .putExtra("audio", e.audio)
            .putExtra("title", e.title)
            .putExtra("date", e.date)
            .putExtra("size", e.size)
            .putExtra("owner", owner);
    if (seekMs >= 0) i.putExtra("seekMs", seekMs);
    startActivityForResult(i, 10);
  }

  void listen() {
    try {
      Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
      i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
      i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR");
      i.putExtra(RecognizerIntent.EXTRA_PROMPT, "찾을 내용을 말씀해 주세요");
      startActivityForResult(i, VOICE);
    } catch (ActivityNotFoundException e) {
      toast("이 기기에서는 음성 인식을 쓸 수 없어요");
    }
  }

  protected void onResume() {
    super.onResume();
    screenActive = true;
    AppTheme.Palette fresh = AppTheme.load(getSharedPreferences("vault", 0));
    if (theme == null || !fresh.key.equals(theme.key)) {
      theme = fresh;
      applyTheme();
    }
    // 대화방에서 돌아왔을 때 New! 가 바로 사라지도록 열어 본 목록을 다시 읽는다.
    if (vault != null) {
      refreshNewBadge();
      rows.notifyDataSetChanged();
      // 배터리 최적화 창에서 돌아왔을 때 onActivityResult 가 오지 않는 기기도 받아 준다.
      if (pendingBatteryGate) page.postDelayed(this::onBatteryGateReturn, 400);
    }
    if (isLocalOnly()) {
      boolean ok = localPermissionsOk();
      if (!loaded || ok != lastLocalPerm) {
        lastLocalPerm = ok;
        load();
      }
    } else if (!loaded || !owner.equals(vault.owner())) load();
    else {
      startPrefetch(epoch);
      if (drive != null) {
        final Drive recDrive = drive;
        final int recTicket = epoch;
        aliasPool.execute(() -> maybeFetchAliasRecs(recDrive, recTicket));
      }
    }
    Updater.checkOnResume(this);
    KeyOverlay.offerClipboardKey(this);
    if (vault != null) worker.execute(() -> {
      String e = isLocalOnly() ? "" : AiKeys.searchEngine(vault);
      aiEngine = e == null ? "" : e;
    });
  }

  boolean localPermissionsOk() {
    try {
      String perm =
          Build.VERSION.SDK_INT >= 33
              ? "android.permission.READ_MEDIA_AUDIO"
              : "android.permission.READ_EXTERNAL_STORAGE";
      boolean audioOk =
          checkSelfPermission(perm) == android.content.pm.PackageManager.PERMISSION_GRANTED;
      boolean allOk =
          Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
      return audioOk && allOk;
    } catch (Exception e) {
      return false;
    }
  }

  protected void onStop() {
    screenActive = false;
    if (prefetchJob != null && !pendingAiOnboarding) prefetchJob.cancel(true);
    if (loaded && !owner.isEmpty()) {
      final String who = owner;
      final List<Entry> snapshot = new ArrayList<>(all);
      worker.execute(() -> writeCache(who, snapshot));
    }
    super.onStop();
  }

  protected void onActivityResult(int code, int result, Intent data) {
    super.onActivityResult(code, result, data);
    if (code == BATTERY) {
      onBatteryGateReturn();
      return;
    }
    if (code == AI_TUTORIAL) {
      boolean wasOnboarding = pendingAiOnboarding;
      pendingAiOnboarding = false;
      onAiTutorialClosed(wasOnboarding, data);
      return;
    }
    if (code == SIGN_IN) {
      try {
        GoogleSignIn.getSignedInAccountFromIntent(data).getResult(ApiException.class);
        vault.p.edit().putBoolean(LocalModeLocks.PREF_LOCAL, false).apply();
        AiKeys.resync(vault);
        if (vault.p.contains("policy")) enableWantedBackup();
        Backup.schedule(vault);
        Backlog.schedule(vault);
        SummaryBackfill.schedule(vault);
        ContextCorrector.schedule(this);
        if (LocalModeLocks.shouldClearLocalMode(vault.owner()))
          toast("Google Drive를 연결했어요 · 잠긴 기능이 모두 열렸어요");
      } catch (ApiException e) {
        toast("Google 로그인 오류 " + e.getStatusCode() + " · 서명과 OAuth 등록 확인");
        if (vault.owner().isEmpty()) showDriveConnectSheet();
      }
      if (!owner.equals(vault.owner())) load();
      continueOnboarding();
      return;
    }
    if (code == VOICE) {
      if (result == RESULT_OK && data != null) {
        ArrayList<String> texts = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (texts != null && !texts.isEmpty()) {
          String text = texts.get(0).trim();
          if (!text.isEmpty()) {
            query.setText(text);
            query.setSelection(query.length());
            find(text);
          }
        }
      } else if (result != RESULT_CANCELED) {
        toast("음성을 알아듣지 못했어요");
      }
      return;
    }
    if (code == 10 && result == RESULT_OK) loaded = false;
    Updater.back(this, code);
  }

  void writeCache(String who, List<Entry> entries) {
    List<InboxCache.Item> items = new ArrayList<>(entries.size());
    for (Entry e : entries) items.add(e.cacheItem());
    InboxCache.save(cacheFile(), who, items);
  }

  void scheduleCacheSave(int ticket, String who) {
    if (ticket != epoch || who == null || who.isEmpty() || saveQueued) return;
    saveQueued = true;
    saver.postDelayed(
        () -> {
          saveQueued = false;
          if (ticket != epoch) return;
          final ArrayList<Entry> snapshot = new ArrayList<>(all);
          worker.execute(
              () -> {
                if (ticket != epoch) return;
                writeCache(who, snapshot);
              });
        },
        1500);
  }

  // Drive 통화녹음_백업/_별칭추천.json 을 하루 한 번(또는 modifiedTime이 바뀌었을 때)만 받아
  // AliasStore(sugg:·ai_auto:)에 넣는다. 미저장 번호는 이 추천 1번을 AI 마크와 함께 바로 보여 준다.
  // Drive를 이름으로 찾고(파일 ID 고정 없음), 어떤 실패도 조용히 넘긴다.
  void maybeFetchAliasRecs(Drive d, int ticket) {
    if (d == null || isLocalOnly()) return;
    try {
      long now = System.currentTimeMillis();
      if (!AliasRecommendations.dueForCheck(now, AliasStore.recCheckedAt(this))) return;
      String root = d.folder("root", Drive.ROOT, false);
      if (root == null) {
        AliasStore.markRecChecked(this, now);
        return;
      }
      List<JSONObject> found =
          d.list(
              root,
              "name=" + Drive.quote(AliasRecommendations.FILE_NAME)
                  + " and mimeType!='" + Drive.DIR + "'");
      if (found == null || found.isEmpty()) {
        AliasStore.markRecChecked(this, now);
        return;
      }
      JSONObject file = found.get(0);
      for (JSONObject f : found) {
        if (f.optString("modifiedTime", "").compareTo(file.optString("modifiedTime", "")) > 0)
          file = f;
      }
      String remoteModified = file.optString("modifiedTime", "");
      if (!AliasRecommendations.needsApply(remoteModified, AliasStore.recModified(this))) {
        AliasStore.markRecChecked(this, now);
        return;
      }
      String json = d.readLimited(file.getString("id"), AliasRecommendations.MAX_BYTES);
      Map<String, List<String>> recs = AliasRecommendations.parse(json);
      if (recs.isEmpty()) {
        // 빈 파일·깨진 JSON이면 지금까지의 추천을 지우지 않고 다음 확인 때 다시 시도한다.
        AliasStore.markRecChecked(this, now);
        return;
      }
      AliasStore.applyDriveRecommendations(this, recs);
      AliasStore.markRecSynced(this, remoteModified, now);
      if (ticket != epoch) return;
      ui(
          () -> {
            if (ticket != epoch) return;
            String q = query.getText().toString().trim();
            if (q.isEmpty()) showAll();
            else find(q);
          });
    } catch (Exception ignored) {
    }
  }

  // 로컬 전용 모드(Google Drive 미연결): 폰 녹음 + 앱 내부 local_transcripts/*.txt 목록.
  void loadLocal(final int ticket) {
    showSkeleton(true);
    status.setText("폰 안 녹음을 불러오는 중…");
    worker.execute(
        () -> {
          List<InboxCache.Item> items = LocalStore.items(this, vault);
          if (ticket != epoch) return;
          final List<Entry> restored = new ArrayList<>(items.size());
          for (InboxCache.Item item : items) restored.add(new Entry(item));
          restored.sort(Comparator.comparingLong((Entry item) -> item.date).reversed());
          ui(
              () -> {
                if (ticket != epoch) return;
                all.clear();
                all.addAll(restored);
                showSkeleton(false);
                if (!all.isEmpty()) profiles.offer();
                String q = query.getText().toString().trim();
                if (q.isEmpty()) showAll();
                else find(q);
                showLocalStatus();
              });
        });
  }

  boolean isLocalOnly() {
    return vault != null
        && LocalModeLocks.isLocalMode(
            vault.owner(), vault.p.getBoolean(LocalModeLocks.PREF_LOCAL, false));
  }

  // 첫 실행·Drive 미연결 상태에서 로컬 전용 모드와 구분해 보여 줄 안내.
  String emptyStatusText() {
    if (isLocalOnly()) return "로컬 모드 · 폰에서 녹음을 찾지 못했어요 · 설정에서 폴더와 권한 확인  ›";
    if (vault == null || !vault.p.getBoolean("onboardingDone", false))
      return "백업을 켤지, 로컬로만 쓸지 골라 주세요  ›";
    return "Google Drive에 연결하거나 백업 없이 로컬로만 쓸지 골라 주세요  ›";
  }

  void showLocalStatus() {
    if (all.isEmpty()) status.setText(emptyStatusText());
    else status.setText("로컬 모드 · 폰 안에서만 · " + all.size() + "건   ·   ↻ 새로고침");
  }

  String fullStatus() {
    if (owner.isEmpty()) {
      if (isLocalOnly()) return "로컬 모드 · 폰 안에서만 · " + all.size() + "건   ·   ↻ 새로고침";
      return emptyStatusText();
    }
    return "전체 " + all.size() + "건   ·   ↻ 새로고침";
  }

  void applyTheme() {
    page.setBackgroundColor(theme.bg);
    if (list != null) list.setBackgroundColor(theme.bg);
    bar.setBackgroundColor(theme.topBar);
    if (searchRow != null) searchRow.setBackgroundColor(theme.topBar);
    ThemeUi.systemBars(getWindow(), theme);
    if (title != null) title.setTextColor(theme.ink);
    if (gearButton != null) gearButton.setTextColor(theme.ink);
    if (searchButton != null) {
      searchButton.setTextColor(theme.ink);
      searchButton.setCompoundDrawableTintList(ColorStateList.valueOf(theme.ink));
    }
    if (query != null) {
      query.setTextColor(theme.ink);
      query.setHintTextColor(theme.sub);
      query.setBackground(shape(theme.surface, 12));
    }
    if (status != null) status.setTextColor(theme.sub);
    if (voiceButton != null)
      voiceButton.setCompoundDrawableTintList(ColorStateList.valueOf(theme.ink));
    if (filterBar != null) {
      filterBar.setTextColor(theme.ink);
      filterBar.setBackground(shape(theme.pillMint, 16));
    }
    if (rows != null) rows.notifyDataSetChanged();
    // 이미 떠 있는 AI 검색 카드도 새 테마 색으로 다시 그린다.
    if (aiPanel != null && !aiCards.isEmpty()) renderAi(aiCards);
  }

  void load() {
    final int ticket = ++epoch;
    search++;
    loaded = true;
    owner = vault.owner();
    all.clear();
    shown.clear();
    rows.notifyDataSetChanged();
    pendingListUpdate = false;
    if (searchJob != null) searchJob.cancel(true);
    bodyLoading = false;
    if (drive != null) drive.http.dispatcher().cancelAll();
    drive = null;
    if (owner.isEmpty()) {
      if (isLocalOnly()) {
        loadLocal(ticket);
        return;
      }
      // 첫 실행·Drive 미연결: 아직 모드를 고르지 않았거나 연결 전이므로 로컬 모드로 보여 주지 않는다.
      showSkeleton(false);
      all.clear();
      shown.clear();
      rows.notifyDataSetChanged();
      status.setText(emptyStatusText());
      return;
    }
    final String who = owner;
    worker.execute(
        () -> {
          List<InboxCache.Item> cached = InboxCache.load(cacheFile(), who);
          if (ticket != epoch) return;
          final Map<String, InboxCache.Item> byId = new HashMap<>();
          if (!cached.isEmpty()) {
            for (InboxCache.Item item : cached) byId.put(item.id, item);
            final List<Entry> restored = new ArrayList<>(cached.size());
            for (InboxCache.Item item : cached) restored.add(new Entry(item));
            restored.sort(Comparator.comparingLong((Entry item) -> item.date).reversed());
            ui(
                () -> {
                  if (ticket != epoch) return;
                  all.clear();
                  all.addAll(restored);
                  showSkeleton(false);
                  String q = query.getText().toString().trim();
                  if (q.isEmpty()) showAll();
                  else find(q);
                  status.setText("저장된 목록 " + all.size() + "건 · 최신 목록 확인 중…");
                });
          } else {
            ui(
                () -> {
                  if (ticket != epoch) return;
                  showSkeleton(true);
                  status.setText("");
                });
          }
          sync(ticket, who, byId);
        });
  }

  List<Entry> monthEntries(
      Drive d, JSONObject m, Map<String, InboxCache.Item> cachedById, Map<String, PendingEdits.Item> pendingById)
      throws Exception {
    Map<String, List<String>> byName = new HashMap<>();
    Map<String, JSONObject> audio = new HashMap<>();
    List<JSONObject> texts = new ArrayList<>();
    for (JSONObject o : d.list(m.getString("id"), "")) {
      String n = o.getString("name");
      if (Drive.DIR.equals(o.optString("mimeType"))) continue;
      if (LocalStore.isAudioName(n)) {
        audio.put(o.getString("id"), o);
        byName.computeIfAbsent(Transcript.stem(n), x -> new ArrayList<>()).add(o.getString("id"));
      } else if (n.toLowerCase(Locale.ROOT).endsWith(".txt")) {
        // 너무 큰 텍스트 파일은 미리보기 다운로드 대상에서 제외해 메모리 부족을 막는다.
        if (o.optLong("size", 0) <= Drive.MAX_TEXT) texts.add(o);
      }
    }
    List<Entry> out = new ArrayList<>();
    for (JSONObject t : texts) {
      JSONObject props = t.optJSONObject("appProperties");
      String id =
          Transcript.pair(
              byName.get(Transcript.stem(t.getString("name"))),
              props == null ? "" : props.optString("audioId"));
      Entry entry = new Entry(t, audio.get(id));
      InboxCache.Item old = cachedById.get(entry.id);
      // Same modifiedTime as when the summary was saved: reuse it and skip the .txt download.
      if (old != null && InboxCache.reuseSummary(old, entry.version, entry.modified)) {
        entry.summary = old.summary == null ? "" : old.summary;
        entry.preview = old.preview;
      }
      PendingEdits.Item pend = pendingById.get(entry.id);
      if (pend != null && !pend.text.isEmpty()) {
        Transcript pt = new Transcript(pend.text);
        entry.summary = pt.summary;
        entry.preview = Transcript.preview(pend.text, entry.name);
        entry.version = sha(pend.text);
        entry.modified = pend.updatedAt;
      }
      out.add(entry);
    }
    return out;
  }

  void sync(final int ticket, final String who, final Map<String, InboxCache.Item> cachedById) {
    try {
      Drive d = new Drive(this, null, () -> ticket == epoch);
      String root = d.folder("root", Drive.ROOT, false);
      List<JSONObject> months = new ArrayList<>();
      if (root != null) {
        for (JSONObject m : d.list(root, "mimeType='" + Drive.DIR + "'")) {
          if (m.optString("name").matches("\\d{4}-\\d{2}")) months.add(m);
        }
        months.sort(Comparator.comparing((JSONObject o) -> o.optString("name")).reversed());
      }
      final Drive connection = d;
      final Map<String, PendingEdits.Item> pendingById = PendingQueue.map(this);
      // Make the connection available for previews and body search even while the skeleton
      // stays up and no month has published a list yet.
      ui(
          () -> {
            if (ticket == epoch) drive = connection;
          });
      // 통화녹음_백업/_별칭추천.json 을 하루 한 번/파일이 바뀌었을 때만 조용히 받아 온다.
      aliasPool.execute(() -> maybeFetchAliasRecs(connection, ticket));
      List<Entry> fetched = new ArrayList<>();
      int total = months.size();
      if (total == 0) {
        publish(ticket, connection, new ArrayList<>(fetched), true, 0, 0);
        writeCache(who, fetched);
        return;
      }
      boolean published = false;
      boolean hasNew = false;
      int monthsSincePublish = 0;
      for (int i = 0; i < total; i++) {
        if (ticket != epoch) return;
        JSONObject m = months.get(i);
        List<Entry> chunk = monthEntries(connection, m, cachedById, pendingById);
        if (ticket != epoch) return;
        fetched.addAll(chunk);
        if (!chunk.isEmpty()) hasNew = true;
        fetched.sort(Comparator.comparingLong((Entry item) -> item.date).reversed());
        boolean done = i + 1 == total;
        monthsSincePublish++;
        // Never push an empty snapshot before the scan finishes: older months may hold the
        // first transcript, so keep the skeleton (and any cached list) until then.
        boolean publishNow =
            InboxSync.shouldPublish(
                done, published, hasNew, fetched.isEmpty(), monthsSincePublish);
        if (publishNow) {
          List<Entry> copy = new ArrayList<>(fetched);
          publish(ticket, connection, copy, done, i + 1, total);
          writeCache(who, copy);
          published = true;
          hasNew = false;
          monthsSincePublish = 0;
        }
      }
    } catch (Exception e) {
      final String message = Drive.explain(e);
      ui(
          () -> {
            if (ticket != epoch) return;
            showSkeleton(false);
            if (all.isEmpty()) status.setText(message + " · 눌러서 재시도");
            else
              status.setText(
                  "저장된 목록 " + all.size() + "건 · " + message + " · 눌러서 재시도");
          });
    }
  }

  void publish(
      final int ticket,
      final Drive connection,
      final List<Entry> entries,
      final boolean done,
      final int processed,
      final int total) {
    final boolean keepSkeleton = InboxSync.keepSkeleton(entries.isEmpty(), done);
    ui(
        () -> {
          if (ticket != epoch) return;
          drive = connection;
          if (!keepSkeleton) {
            all.clear();
            all.addAll(entries);
            if (!all.isEmpty()) profiles.offer();
            showSkeleton(false);
          }
          if (done) startPrefetch(ticket);
          String q = query.getText().toString().trim();
          if (q.isEmpty()) {
            partnerFilter = "";
            if (filterBar != null) filterBar.setVisibility(View.GONE);
            if (scrolling) pendingListUpdate = true;
            else showAll();
            status.setText(
                done
                    ? fullStatus()
                    : "최근 " + processed + "/" + total + "개월 · " + all.size() + "건 불러오는 중…");
          } else {
            if (done) find(q);
            else status.setText("전체 " + all.size() + "건 · 최신 목록 확인 중…");
          }
        });
  }

  void showAll() {
    shown.clear();
    for (Entry e : all) {
      e.excerpt = null;
      shown.add(e);
    }
    rows.notifyDataSetChanged();
  }

  // 전화번호만 뜨는 상대에 저장한 별칭도 이름·@이름 검색에 걸리게 한다.
  boolean partnerMatches(String partner, Entry e) {
    if (e == null) return false;
    if (PartnerQuery.matches(partner, e.title, e.name)) return true;
    String alias = AliasStore.display(this, e.title);
    return !alias.equals(e.title) && PartnerQuery.matches(partner, alias, alias);
  }

  String cachedHaystack(Entry e) {
    return (e.title
            + "\n"
            + AliasStore.display(this, e.title)
            + "\n"
            + e.name
            + "\n"
            + (e.summary == null ? "" : e.summary)
            + "\n"
            + (e.preview == null ? "" : e.preview))
        .toLowerCase(Locale.ROOT);
  }

  String cachedExcerpt(Entry e, String q) {
    String lower = q.toLowerCase(Locale.ROOT);
    if (e.preview != null
        && !e.preview.isEmpty()
        && e.preview.toLowerCase(Locale.ROOT).contains(lower)) return Rules.excerpt(e.preview, q);
    if (e.summary != null && e.summary.toLowerCase(Locale.ROOT).contains(lower))
      return Rules.excerpt(e.summary, q);
    return null;
  }

  // Two-stage search:
  //  Stage 1 (0 ms) filters cached titles / numbers / summaries and shows them immediately.
  //  Stage 2 runs in the background (local cached transcripts, then Drive full-text search and
  //  optional AI natural-language matching) and merges new hits under the Stage 1 results.
  void find(String term) {
    final String q = term == null ? "" : term.trim();
    final int ticket = ++search;
    timer.removeCallbacksAndMessages(null);
    if (searchJob != null) searchJob.cancel(true);
    bodyLoading = false;
    shown.clear();
    for (Entry e : all) e.excerpt = null;
    final PartnerQuery pq = PartnerQuery.parse(q);
    final String partner = pq.partner;
    final String keyword = pq.term;
    partnerFilter = partner;
    if (!q.equals(aiQuery)) {
      aiTimer.removeCallbacksAndMessages(null);
      aiTicket++;
      aiLoading = false;
      aiTried = false;
      aiQuery = "";
      aiCards.clear();
      if (aiPanel != null) aiPanel.removeAllViews();
    }
    if (q.isEmpty()) {
      partnerFilter = "";
      if (filterBar != null) filterBar.setVisibility(View.GONE);
      showAll();
      status.setText(fullStatus());
      updateSearchSkeleton();
      return;
    }
    if (keyword.isEmpty()) {
      // @이름 만 입력하면 그 상대의 통화를 모두 보여 준다.
      for (Entry e : all) {
        if (partner.isEmpty() || partnerMatches(partner, e)) shown.add(e);
      }
      rows.notifyDataSetChanged();
      if (partner.isEmpty()) {
        if (filterBar != null) filterBar.setVisibility(View.GONE);
        status.setText("검색어를 입력해 주세요");
      } else {
        if (filterBar != null) {
          filterBar.setText(PartnerQuery.chipText(partner, shown.size()));
          filterBar.setVisibility(View.VISIBLE);
        }
        status.setText(partner + " · " + shown.size() + "건   ·   ↻ 새로고침");
      }
      updateSearchSkeleton();
      return;
    }
    String lower = keyword.toLowerCase(Locale.ROOT);
    for (Entry e : all) {
      if (!partner.isEmpty() && !partnerMatches(partner, e)) continue;
      if (cachedHaystack(e).contains(lower)) {
        e.excerpt = cachedExcerpt(e, keyword);
        shown.add(e);
      }
    }
    rows.notifyDataSetChanged();
    if (filterBar != null) {
      if (partner.isEmpty()) filterBar.setVisibility(View.GONE);
      else {
        filterBar.setText(PartnerQuery.chipText(partner, shown.size()));
        filterBar.setVisibility(View.VISIBLE);
      }
    }
    status.setText((partner.isEmpty() ? "검색 " : "@" + partner + " 검색 ") + shown.size() + "건");
    scheduleAi(keyword, partner);
    final Drive d = drive;
    bodyLoading = true;
    updateSearchSkeleton();
    final List<Entry> snapshot = new ArrayList<>(all);
    searchJob = searchPool.submit(() -> stage2(ticket, keyword, lower, d, snapshot, partner));
  }

  void stage2(
      int ticket, String q, String lower, Drive d, List<Entry> snapshot, String partner) {
    Map<String, Entry> byId = new HashMap<>();
    for (Entry e : snapshot) byId.put(e.id, e);
    Set<String> hitIds = new HashSet<>();
    try {
      // 1) full transcripts already cached on the phone
      for (Entry e : snapshot) {
        if (ticket != search || Thread.currentThread().isInterrupted()) return;
        if (!partner.isEmpty() && !partnerMatches(partner, e)) continue;
        String body = cachedText(e);
        if (body == null) continue;
        if (body.toLowerCase(Locale.ROOT).contains(lower) && hitIds.add(e.id))
          mergeBodyHit(ticket, e.id, body, q);
      }
      // 2) Drive full-text search over the .txt transcripts in the backup folder (connected only)
      if (d != null)
        Search.run(
            d,
            q,
            hit -> {
              if (ticket != search || Thread.currentThread().isInterrupted()) return false;
              Entry known = byId.get(hit.id());
              if (known == null) return true;
              if (!partner.isEmpty() && !partnerMatches(partner, known)) return true;
              if (hitIds.add(hit.id())) mergeBodyHit(ticket, hit.id(), hit.body(), q);
              return true;
            });
    } catch (Exception ignored) {
    } finally {
      ui(
          () -> {
            if (ticket != search) return;
            bodyLoading = false;
            if (!query.getText().toString().trim().isEmpty())
              status.setText("본문 포함 " + shown.size() + "건");
            updateSearchSkeleton();
          });
    }
  }

  void mergeBodyHit(int ticket, String id, String body, String q) {
    final String clip = Rules.excerpt(body, q);
    ui(
        () -> {
          if (ticket != search) return;
          Entry target = null;
          for (Entry e : all)
            if (e.id.equals(id)) {
              target = e;
              break;
            }
          if (target == null) return;
          target.excerpt = clip;
          if (!containsShown(target)) {
            shown.add(target);
            shown.sort(Comparator.comparingLong((Entry item) -> item.date).reversed());
          }
          rows.notifyDataSetChanged();
          status.setText("본문 포함 " + shown.size() + "건");
        });
  }

  boolean containsShown(Entry e) {
    for (Entry x : shown) if (x.id.equals(e.id)) return true;
    return false;
  }

  // ───────────────────────── AI natural-language search ─────────────────────────

  // AI 검색은 로컬 전용 모드가 아니고, 온라인이며, 그 엔진의 사용 스위치와 키가 있을 때만 쓴다.
  boolean aiSearchAllowed(String engine) {
    if (vault == null || engine == null || engine.isEmpty()) return false;
    return AiGuard.aiSearchAllowed(
        isLocalOnly(), vault.online(), AiKeys.on(vault.p, engine), AiKeys.has(vault, engine));
  }

  void scheduleAi(String keyword, String partner) {
    aiTimer.removeCallbacksAndMessages(null);
    if (keyword == null || keyword.length() < 2) return;
    String engine = aiEngine;
    if (!aiSearchAllowed(engine)) return;
    final String who = partner == null ? "" : partner;
    final String aiKey = AiSearch.queryKey(keyword, who);
    if (aiKey.equals(aiQuery) && (aiLoading || aiTried)) return;
    final String asked = keyword;
    aiTimer.postDelayed(() -> runAiNow(asked, who), 1100);
  }

  void runAiNow(String keyword, String partner) {
    if (keyword == null || keyword.length() < 2) return;
    final String engine = aiEngine;
    if (!aiSearchAllowed(engine)) return;
    final String who = partner == null ? "" : partner;
    final String aiKey = AiSearch.queryKey(keyword, who);
    if (aiKey.equals(aiQuery) && (aiLoading || aiTried)) return;
    aiQuery = aiKey;
    aiTried = true;
    aiLoading = true;
    final int ticket = ++aiTicket;
    final List<Entry> snapshot = new ArrayList<>(all);
    final String asked = keyword;
    updateSearchSkeleton();
    aiPool.execute(
        () -> {
          try {
            // 전송 직전 한 번 더 확인한다(설정이 바뀌었거나 로컬 모드가 됐으면 보내지 않음).
            if (!aiSearchAllowed(engine)) throw new IOException("blocked");
            PromptConfig cfg = PromptStore.get(this);
            List<Entry> pool = new ArrayList<>();
            for (Entry e : snapshot)
              if (who.isEmpty() || partnerMatches(who, e)) pool.add(e);
            List<AiSearch.Candidate> candidates = buildCandidates(pool, asked, cfg.maxCandidates);
            String keyStr = AiKeys.get(vault, engine);
            List<AiSearch.Picked> picked =
                AiSearch.search(AiSearch.HTTP, engine, keyStr, cfg, asked, candidates);
            Map<String, AiSearch.Candidate> byRef = new HashMap<>();
            for (AiSearch.Candidate c : candidates) byRef.put(c.ref, c);
            final List<AiCard> cards = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (AiSearch.Picked p : picked) {
              AiSearch.Candidate c = byRef.get(p.ref);
              if (c == null || !seen.add(c.id)) continue;
              Entry e = null;
              for (Entry x : pool)
                if (x.id.equals(c.id)) {
                  e = x;
                  break;
                }
              if (e == null) continue;
              cards.add(new AiCard(e, p.ms, p.reason));
            }
            ui(
                () -> {
                  if (ticket != aiTicket) return;
                  aiLoading = false;
                  // 검색창이 같은 검색어·상대일 때만 결과를 보여 준다(예전엔 내부 식별자와 직접 비교해 늘 버렸다).
                  if (!AiSearch.sameQuery(query.getText().toString(), asked, who)) {
                    updateSearchSkeleton();
                    return;
                  }
                  aiCards.clear();
                  aiCards.addAll(cards);
                  renderAi(cards);
                  updateSearchSkeleton();
                });
          } catch (Exception err) {
            ui(
                () -> {
                  if (ticket == aiTicket) {
                    aiLoading = false;
                    updateSearchSkeleton();
                  }
                });
          }
        });
  }

  List<AiSearch.Candidate> buildCandidates(List<Entry> snapshot, String q, int max) {
    String[] words = q.toLowerCase(Locale.ROOT).trim().split("\\s+");
    Map<String, Integer> scores = new HashMap<>();
    Map<String, String> snippets = new HashMap<>();
    for (Entry e : snapshot) {
      String cached = cachedText(e);
      String title = (e.title + " " + e.name).toLowerCase(Locale.ROOT);
      String summary = e.summary == null ? "" : e.summary;
      String preview = e.preview == null ? "" : e.preview;
      String hay = (summary + " " + preview).toLowerCase(Locale.ROOT);
      String full = cached == null ? "" : cached.toLowerCase(Locale.ROOT);
      int score = 0;
      for (String w : words) {
        if (w.isEmpty()) continue;
        if (title.contains(w)) score += 4;
        if (hay.contains(w)) score += 2;
        if (!full.isEmpty() && full.contains(w)) score += 3;
      }
      scores.put(e.id, score);
      snippets.put(e.id, buildSnippet(e, cached, words));
    }
    List<Entry> pool = new ArrayList<>(snapshot);
    pool.sort(
        (a, b) -> {
          int c = Integer.compare(scores.getOrDefault(b.id, 0), scores.getOrDefault(a.id, 0));
          return c != 0 ? c : Long.compare(b.date, a.date);
        });
    int limit = Math.max(5, Math.min(40, max));
    List<AiSearch.Candidate> out = new ArrayList<>();
    for (Entry e : pool) {
      if (out.size() >= limit) break;
      if (out.size() >= 10 && scores.getOrDefault(e.id, 0) == 0) break;
      out.add(
          new AiSearch.Candidate(
              "c" + (out.size() + 1),
              e.id,
              AliasStore.display(this, e.title),
              e.when,
              e.summary == null ? "" : e.summary,
              snippets.get(e.id)));
    }
    return out;
  }

  String buildSnippet(Entry e, String cached, String[] words) {
    if (cached != null) {
      Transcript t = new Transcript(cached);
      StringBuilder sb = new StringBuilder();
      for (Transcript.Line l : t.lines) {
        if (sb.length() > 200) break;
        String lower = l.body.toLowerCase(Locale.ROOT);
        boolean hit = false;
        for (String w : words)
          if (!w.isEmpty() && lower.contains(w)) {
            hit = true;
            break;
          }
        if (hit || sb.length() == 0) {
          if (sb.length() > 0) sb.append(" ");
          sb.append(l.stamp.isEmpty() ? "" : l.stamp + " ");
          sb.append(l.who.isEmpty() ? "" : l.who + ": ");
          sb.append(l.body);
        }
      }
      String s = sb.toString().trim();
      if (!s.isEmpty()) return s.length() > 240 ? s.substring(0, 240) + "…" : s;
    }
    if (e.summary != null && !e.summary.isEmpty()) return e.summary;
    return e.preview == null ? "" : e.preview;
  }

  void renderAi(List<AiCard> cards) {
    if (aiPanel == null) return;
    aiPanel.removeAllViews();
    if (cards == null || cards.isEmpty()) return;
    TextView head = new TextView(this);
    head.setText("AI 검색 결과 " + cards.size() + "건");
    head.setTextSize(12);
    head.setTextColor(theme.sub);
    head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    head.setPadding(dp(2), dp(2), 0, dp(6));
    aiPanel.addView(head);
    int count = Math.min(cards.size(), 6);
    for (int i = 0; i < count; i++) {
      final AiCard card = cards.get(i);
      LinearLayout boxCard = box(false);
      boxCard.setBackground(shape(theme.surfaceAlt, 16));
      boxCard.setPadding(dp(14), dp(11), dp(14), dp(11));
      boxCard.setClickable(true);
      LinearLayout top = box(true);
      TextView title = label(top, AliasStore.display(this, card.entry.title), 15, theme.ink, true);
      expand(title);
      title.setSingleLine();
      title.setEllipsize(TextUtils.TruncateAt.END);
      if (card.ms >= 0) {
        TextView stamp = label(top, Transcript.clock(card.ms), 11, theme.onAccent, true);
        stamp.setPadding(dp(8), dp(3), dp(8), dp(3));
        stamp.setBackground(shape(theme.accent, 10));
      }
      boxCard.addView(top);
      TextView meta = new TextView(this);
      meta.setText(card.entry.when + (card.reason.isEmpty() ? "" : " · " + card.reason));
      meta.setTextSize(12);
      meta.setTextColor(theme.sub);
      meta.setPadding(0, dp(4), 0, 0);
      boxCard.addView(meta);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
      lp.bottomMargin = dp(8);
      aiPanel.addView(boxCard, lp);
      boxCard.setOnClickListener(v -> openRoom(card.entry, card.ms));
    }
  }

  boolean canPrefetch() {
    if (!screenActive || vault == null) return false;
    try {
      PowerManager pm = getSystemService(PowerManager.class);
      if (pm != null && pm.isPowerSaveMode()) return false;
      BatteryManager bm = getSystemService(BatteryManager.class);
      if (bm != null) {
        int cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        if (cap > 0 && cap <= 15) return false;
      }
      return vault.online();
    } catch (Exception e) {
      return false;
    }
  }

  // Background prefetch: fills every remaining 요약 into the local cache, recent calls first,
  // one request at a time while the screen is in front and the battery is healthy. Each result is
  // written to its versioned preview file at once and the inbox cache index is saved right after.
  void startPrefetch(int ticket) {
    if (prefetchJob != null) prefetchJob.cancel(true);
    final Drive d = drive;
    if (d == null || !loaded || owner.isEmpty() || !canPrefetch()) return;
    prefetchJob =
        prefetchPool.submit(
            () -> {
              List<Entry> snapshot = new ArrayList<>(all);
              int done = 0;
              for (Entry e : snapshot) {
                if (ticket != epoch || Thread.currentThread().isInterrupted() || !screenActive)
                  return;
                if (e.preview != null && !e.preview.isEmpty()) continue;
                if (e.loading) continue;
                if (!canPrefetch()) break;
                e.loading = true;
                boolean ok = false;
                try {
                  String rawText = read(d, e);
                  String s = Transcript.preview(rawText, e.name);
                  Transcript parsed = new Transcript(rawText);
                  final String preview = s.isEmpty() ? "빈 대화" : s;
                  final String summary = parsed.summary;
                  ui(() -> applyPrefetched(ticket, e, preview, summary));
                  ok = true;
                } catch (Exception ex) {
                  ui(() -> e.loading = false);
                }
                done++;
                if (ok && done % 8 == 0) {
                  try {
                    Thread.sleep(120);
                  } catch (InterruptedException stop) {
                    return;
                  }
                }
              }
              ui(
                  () -> {
                    if (ticket != epoch) return;
                    rows.notifyDataSetChanged();
                    showPrefetchProgress();
                  });
            });
  }

  void applyPrefetched(int ticket, Entry e, String preview, String summary) {
    e.preview = preview;
    e.summary = summary;
    long now = android.os.SystemClock.elapsedRealtime();
    if (now - lastListNotify > 600) {
      lastListNotify = now;
      if (ticket == epoch) {
        rows.notifyDataSetChanged();
        showPrefetchProgress();
      }
    }
    scheduleCacheSave(ticket, owner);
  }

  // Subtle count in the status line while the background prefetch fills remaining summaries.
  void showPrefetchProgress() {
    if (status == null || query == null) return;
    if (!query.getText().toString().trim().isEmpty()) return;
    int ready = 0;
    for (Entry e : all) if (e.preview != null && !e.preview.isEmpty()) ready++;
    if (ready >= all.size()) status.setText(fullStatus());
    else status.setText("전체 " + all.size() + "건 · 요약 준비 " + ready + "/" + all.size() + "   ·   ↻ 새로고침");
  }

  protected void onDestroy() {
    epoch++;
    search++;
    aiTicket++;
    timer.removeCallbacksAndMessages(null);
    saver.removeCallbacksAndMessages(null);
    aiTimer.removeCallbacksAndMessages(null);
    stopPulse();
    if (searchJob != null) searchJob.cancel(true);
    if (prefetchJob != null) prefetchJob.cancel(true);
    if (drive != null) drive.http.dispatcher().cancelAll();
    previews.shutdownNow();
    searchPool.shutdownNow();
    aiPool.shutdownNow();
    prefetchPool.shutdownNow();
    aliasPool.shutdownNow();
    super.onDestroy();
  }
}
