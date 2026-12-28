package kr.hyuni.callbackup;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.text.style.BackgroundColorSpan;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.time.LocalDate;
import java.util.*;
import java.util.regex.*;
import okhttp3.*;
import org.json.*;

public final class RoomActivity extends ChatBase {
  Transcript doc = new Transcript("");
  static final int BG_PICK = 773;
  final List<int[]> hits = new ArrayList<>();
  String term = "", id, audio, person, personRaw, owner;
  // 목록에서 넘어온 전사 버전(빠른 로딩으로 미리 받아 둔 영구 전사를 바로 열 때 쓴다).
  String version;
  // person이 사용자가 정한 별칭이 아니라 AI 추천 1번(배지 표시)인지.
  boolean personAi;
  volatile String localPath;
  // Drive 원본 오디오의 파일명·크기(폰 사본을 못 찾았을 때 삭제 후 재업로드 억제에 사용).
  volatile String driveAudioName = "";
  volatile long driveAudioSize = -1;
  int cursor = -1;
  Drive drive;
  TextView counter, play, time, badge, menuButton;
  boolean ready, drag, autoplay, darkBg, probeTried, local;
  RoomStyle style = RoomStyle.lightStyle(RoomBackgrounds.DEFAULT, false);
  // 편집(applyLocal)이 일어날 때마다 올라간다. 전사가 도는 동안 사용자가 직접 고쳤는지 판별.
  volatile int editSeq;
  Runnable autoRetranscribe;
  int stampColor = 0xff445663;
  long pending = -1, totalMs = -1, dateMs, jumpMs = -1;
  int jumpIndex = -1;
  ProfileKey personKey;
  RoomBackgrounds backgrounds;
  SeekBar seek;
  MediaPlayer player;
  // AI 정리 제안 미리듣기 구간(ms) · 상단 바 '교정 제안 N' 다시 열기 버튼
  // ▶ 듣기를 누르면 제안 시각 2초 앞(previewStart)부터 10초 뒤(previewEnd)에 자동으로 멈춘다.
  long previewStart = -1, previewEnd = -1;
  LinearLayout contextBarButton;
  TextView contextBarLabel;
  final Handler handler = new Handler(Looper.getMainLooper());
  // v1.1: 방 안 위 탭 2개(듣기 ↔ 브리핑) · 단톡방 스타일 녹음 방 · 화자 이름 · 브리핑 자료
  boolean recording;
  int roomTab = 0;
  LinearLayout roomTabs, tabListenView, tabBriefView;
  TextView tabListenText, tabBriefText;
  View tabListenInd, tabBriefInd;
  ScrollView briefingScroll;
  LinearLayout briefingContent;
  int briefSub = 0;
  String briefTemplate = Briefing.TEMPLATE_DEFAULT;
  Briefing.Data briefingData;
  boolean briefingLoaded, briefingLoading;
  String briefingError = "";
  // 폰에서 불러온 녹음: 빈 방을 열어도 자동 API 전사를 하지 않는다.
  boolean noAutoTranscribe, localRecording;
  // v1.2.0: 통화녹음 방도 녹음 길이와 상관없이 듣기 | 브리핑 탭을 보여 준다(RoomTabs).
  TextView transcribeBanner;
  boolean transcribing;
  String transcribingEngine = "";
  final Rows rows =
      new Rows() {
        public int getCount() {
          return doc.lines.size();
        }

        public View getView(int i, View v, ViewGroup parent) {
          if (recording) return recordingRow(i, parent);
          Transcript.Line line = doc.lines.get(i);
          boolean mine = line.me();
          LinearLayout item = box(true);
          item.setGravity(Gravity.TOP | (mine ? Gravity.END : Gravity.START));
          item.setPadding(dp(12), dp(6), dp(12), dp(6));
          if (!mine) profiles.add(item, personRaw, 40);
          LinearLayout group = box(false);
          if (mine) {
            // A weighted spacer pushes my bubble group all the way to the right edge.
            View spacer = new View(RoomActivity.this);
            item.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
            item.addView(
                group,
                new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
          } else {
            item.addView(group);
            expand(group);
          }
          group.setGravity(mine ? Gravity.END : Gravity.START);
          group.setPadding(mine ? 0 : dp(9), 0, 0, 0);
          if (!mine) {
            String whoText =
                line.who.isEmpty() || line.who.startsWith("상대")
                    ? person
                    : Transcript.stripCallPrefix(line.who);
            // 상대 라벨에 AI 추천 이름을 쓰고 있을 때만 이름 옆에 AI 마크를 붙인다.
            boolean speakerAi = personAi && whoText.equals(person);
            LinearLayout speakerRow = box(true);
            label(speakerRow, whoText, 13, style.speaker, true);
            if (speakerAi) {
              ImageView mark = AiBadge.view(RoomActivity.this);
              LinearLayout.LayoutParams ml =
                  new LinearLayout.LayoutParams(dp(AiBadge.SPEAKER_DP), dp(AiBadge.SPEAKER_DP));
              ml.leftMargin = dp(AiBadge.GAP_DP);
              speakerRow.addView(mark, ml);
            }
            speakerRow.setPadding(dp(3), 0, 0, dp(4));
            group.addView(speakerRow);
          }
          LinearLayout row = box(true);
          row.setGravity(Gravity.BOTTOM);
          // Keep the bubble row wrapping its content; VERTICAL LinearLayout defaults to MATCH_PARENT,
          // which previously made row fill the group and left my bubbles aligned left.
          group.addView(
              row,
              new LinearLayout.LayoutParams(
                  LinearLayout.LayoutParams.WRAP_CONTENT,
                  LinearLayout.LayoutParams.WRAP_CONTENT));
          String stamp = line.ms < 0 ? "" : Transcript.clock(line.ms);
          if (mine) label(row, stamp + "  ", 11, style.stamp, false);
          if (selfEdit && mine) addFlipButton(row, i, true);
          TextView bubble = label(row, "", 16, mine ? style.myText : style.otherText, false);
          int available =
              parent.getWidth() > 0
                  ? parent.getWidth()
                  : getResources().getDisplayMetrics().widthPixels;
          bubble.setMaxWidth(
              Math.max(dp(90), Math.min((int) (available * .71), available - dp(mine ? 86 : 135))));
          android.graphics.drawable.GradientDrawable fill =
              shape(mine ? style.myBubble : style.otherBubble, 15);
          if (draft != null && draft.index == i) fill.setStroke(dp(2), style.draftBorder);
          else if (i == jumpIndex) fill.setStroke(dp(2), style.jumpBorder);
          bubble.setBackground(fill);
          bubble.setPadding(dp(13), dp(10), dp(13), dp(10));
          SpannableString text = new SpannableString(line.body);
          for (int pos : Transcript.offsets(line.body, term)) {
            boolean current = cursor >= 0 && hits.get(cursor)[0] == i && hits.get(cursor)[1] == pos;
            int hl =
                mine
                    ? (current ? style.highlightMineCur : style.highlightMine)
                    : (current ? style.highlightOtherCur : style.highlightOther);
            text.setSpan(
                new BackgroundColorSpan(hl),
                pos,
                pos + term.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
          }
          bubble.setText(text);
          if (selfEdit && !mine) addFlipButton(row, i, false);
          if (!mine) label(row, "  " + stamp, 11, style.stamp, false);
          return item;
        }
      };

  // Directional arrow shown next to each bubble only in 셀프 화자 수정 edit mode.
  void addFlipButton(LinearLayout row, int index, boolean mine) {
    TextView flip = new TextView(this);
    flip.setText(mine ? "◀" : "▶");
    flip.setTextSize(13);
    flip.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    flip.setTextColor(style.flipText);
    flip.setGravity(Gravity.CENTER);
    flip.setBackground(shape(style.flipBg, 15));
    flip.setContentDescription(mine ? "상대로 옮기기" : "나로 옮기기");
    flip.setClickable(true);
    flip.setOnClickListener(v -> flipBubble(index));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(30), dp(30));
    lp.bottomMargin = dp(3);
    if (mine) lp.leftMargin = dp(2);
    else lp.rightMargin = dp(2);
    row.addView(flip, lp);
  }

  // 대화방을 열면 그 녹음의 'New!' 배지를 즉시 지운다(인박스로 돌아오면 사라져 있음).
  void markSeenOnOpen() {
    String key = NewBadge.key(id);
    if (key.isEmpty()) return;
    Vault kv = new Vault(this);
    Set<String> seen =
        new HashSet<>(kv.p.getStringSet(NewBadge.PREF_SEEN, Collections.emptySet()));
    kv.p.edit().putStringSet(NewBadge.PREF_SEEN, NewBadge.markSeen(seen, key)).apply();
  }

  protected void onCreate(Bundle state) {
    super.onCreate(state);
    Intent in = getIntent();
    id = in.getStringExtra("id");
    local = LocalStore.isLocal(id);
    recording = in.getBooleanExtra("recording", false);
    noAutoTranscribe = in.getBooleanExtra("noAuto", false);
    localRecording = in.getBooleanExtra("localRecording", false);
    audio = in.getStringExtra("audio");
    owner = in.getStringExtra("owner");
    // v1.2.2: 혹시라도 extra 가 빠진 인텐트가 들어와도 NPE 가 나지 않게 빈 문자열로 맞춘다.
    if (audio == null) audio = "";
    if (owner == null) owner = "";
    version = in.getStringExtra("version");
    if (version == null) version = "";
    if (id == null) id = "";
    markSeenOnOpen();
    personRaw = Transcript.stripCallPrefix(in.getStringExtra("title"));
    if (personRaw.isEmpty()) personRaw = "알 수 없는 상대";
    if (recording) {
      person = personRaw;
      personAi = false;
    } else {
      AliasRecommendations.Resolved nameRes = AliasStore.resolve(this, personRaw);
      person = nameRes.name;
      personAi = nameRes.ai;
    }
    dateMs = in.getLongExtra("date", 0);
    jumpMs = in.getLongExtra("seekMs", -1);
    init(true, person);
    if (recording) query.setHint("이 녹음에서 찾기");
    title.setTextSize(16);
    title.setSingleLine(false);
    title.setMaxLines(2);
    if (recording) {
      title.setTextSize(17);
      title.setSingleLine(true);
      title.setMaxLines(1);
      title.setEllipsize(TextUtils.TruncateAt.END);
      title.setText(personRaw);
    } else {
      updateHeaderTitle();
      // 전화번호만 뜨는 상대는 상단 이름을 누르거나 ≡ → 상대 이름 지정으로 별칭을 정할 수 있다.
      title.setOnClickListener(
          v -> {
            if (ContactAliases.isPhoneOnly(personRaw)) openAliasSheet();
          });
      if (ContactAliases.isPhoneOnly(personRaw))
        title.setContentDescription(
            (personAi ? AiBadge.DESC + " " + person + " · " + personRaw : personRaw) + " 이름 지정");
    }
    // 카톡처럼 상단 바에는 < 이름 🔍 ≡ 만 둔다. 배경·화자 뒤집기·셀프 수정·다시 전사는 ≡ 메뉴 안에 모은다.
    menuButton = action(bar, "≡", "메뉴", this::openMenu);
    menuButton.setTextSize(26);
    menuButton.setPadding(0, dp(4), 0, 0);
    // 상단 바의 '교정 제안 N' 버튼. 시트를 닫거나 바깥을 눌러 사라져도
    // 이 통화에 대기 중인 제안이 남아 있으면 언제든 여기서 다시 연다(0건이면 숨김).
    // 안쪽 라벨은 노란 알약 고정색이고 바깥 껍데기는 LinearLayout이라
    // applyBackground/applyRecordingLook 의 상단 바 글자색 루프가 건드리지 않는다.
    contextBarButton = new LinearLayout(this);
    contextBarButton.setOrientation(LinearLayout.HORIZONTAL);
    contextBarButton.setGravity(Gravity.CENTER);
    contextBarButton.setClickable(true);
    contextBarButton.setContentDescription("AI 대화 정리 제안 다시 열기");
    contextBarLabel = new TextView(this);
    contextBarLabel.setTextSize(12);
    contextBarLabel.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    contextBarLabel.setTextColor(INK);
    contextBarLabel.setGravity(Gravity.CENTER);
    contextBarLabel.setSingleLine(true);
    contextBarLabel.setEllipsize(TextUtils.TruncateAt.END);
    contextBarLabel.setMaxWidth(dp(92));
    contextBarLabel.setPadding(dp(10), dp(6), dp(10), dp(6));
    contextBarLabel.setBackground(shape(YELLOW, 16));
    contextBarButton.addView(contextBarLabel, new LinearLayout.LayoutParams(-2, -2));
    contextBarButton.setVisibility(View.GONE);
    contextBarButton.setOnClickListener(v -> openContextPendingSheet());
    LinearLayout.LayoutParams contextBarLp = new LinearLayout.LayoutParams(-2, dp(48));
    contextBarLp.leftMargin = dp(2);
    // 뒤로가기(0) · 제목(1) 다음, 검색·메뉴 앞에 끼워 넣는다.
    bar.addView(contextBarButton, 2, contextBarLp);
    searchButton.setOnClickListener(v -> toggleRoomSearch());
    buildRoomTabs();
    applyRoomTabsVisibility();
    editBanner = box(true);
    editBanner.setBackground(shape(0xff123c34, 16));
    editBanner.setPadding(dp(14), dp(8), dp(8), dp(8));
    TextView guide = label(editBanner, "셀프 화자 수정 · 화살표를 누르면 화자가 바뀌어요", 12, 0xff94f1cd, false);
    expand(guide);
    TextView done = label(editBanner, "완료", 13, INK, true);
    done.setGravity(Gravity.CENTER);
    done.setPadding(dp(14), dp(6), dp(14), dp(6));
    done.setBackground(shape(YELLOW, 14));
    done.setOnClickListener(v -> exitSelfEdit());
    editBanner.setVisibility(View.GONE);
    LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(-1, -2);
    bannerLp.setMargins(dp(10), dp(2), dp(10), dp(4));
    page.addView(editBanner, 2, bannerLp);

    personKey = new ProfileKey(personRaw);
    backgrounds = new RoomBackgrounds(this);
    profiles.onAvatarClick = this::openPartnerCalls;
    LinearLayout tools = (LinearLayout) query.getParent();
    counter = label(tools, "", 12, INK, false);
    prevButton = action(tools, "↑", "이전", () -> move(-1));
    nextButton = action(tools, "↓", "다음", () -> move(1));
    playerBar = box(true);
    playerBar.setBackgroundColor(0xfff6f9fc);
    playerBar.setPadding(dp(3), dp(6), dp(12), dp(6));
    page.addView(playerBar);
    play =
        action(
            playerBar,
            "▶",
            "재생 또는 일시정지",
            () -> {
              if (ready && player.isPlaying()) {
                player.pause();                handler.removeCallbacks(tick);
                play.setText("▶");
              } else start(-1);
            });
    seek = new SeekBar(this);
    playerBar.addView(seek);
    expand(seek);
    seek.setEnabled(false);
    time = label(playerBar, "대화 불러오는 중…", 12, INK, false);
    seek.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          public void onStartTrackingTouch(SeekBar s) {
            drag = true;
          }

          public void onProgressChanged(SeekBar s, int n, boolean user) {
            if (user) display(n);
          }

          public void onStopTrackingTouch(SeekBar s) {
            drag = false;
            pending = -1;
            // 다른 위치로 옮기면 미리듣기 10초 자동 정지 구간은 해제한다.
            previewStart = -1;
            previewEnd = -1;
            if (ready) player.seekTo(s.getProgress(), MediaPlayer.SEEK_CLOSEST);
          }
        });
    buildEditor();
    transcribeBanner = new TextView(this);
    transcribeBanner.setTextSize(13);
    transcribeBanner.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    transcribeBanner.setTextColor(INK);
    transcribeBanner.setPadding(dp(14), dp(9), dp(14), dp(9));
    transcribeBanner.setBackground(shape(0xfffff3b0, 14));
    transcribeBanner.setVisibility(View.GONE);
    LinearLayout.LayoutParams tblp = new LinearLayout.LayoutParams(-1, -2);
    tblp.setMargins(dp(12), dp(6), dp(12), dp(2));
    list.addHeaderView(transcribeBanner, null, false);
    LinearLayout head = box(true);
    head.setGravity(Gravity.CENTER);
    head.setPadding(dp(8), dp(10), dp(8), dp(4));
    badge = new TextView(this);
    badge.setTextSize(12);
    badge.setTextColor(0xf2ffffff);
    badge.setGravity(Gravity.CENTER);
    badge.setSingleLine();
    badge.setPadding(dp(14), dp(6), dp(14), dp(6));
    badge.setBackground(shape(0x2e000000, 16));
    head.addView(badge);
    list.addHeaderView(head, null, false);
    updateBadge();
    list.setAdapter(rows);
    applyBackground();
    briefingScroll = new ScrollView(this);
    briefingScroll.setFillViewport(true);
    briefingScroll.setBackgroundColor(theme.bg);
    briefingScroll.setVisibility(View.GONE);
    briefingContent = new LinearLayout(this);
    briefingContent.setOrientation(LinearLayout.VERTICAL);
    briefingContent.setPadding(dp(16), dp(14), dp(16), dp(24));
    briefingScroll.addView(briefingContent, new FrameLayout.LayoutParams(-1, -2));
    page.addView(briefingScroll, new LinearLayout.LayoutParams(-1, 0, 1));
    styleRoomTabs();
    list.addOnLayoutChangeListener(
        (view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
          if (draft != null && bottom - top < oldBottom - oldTop && input.hasFocus())
            list.setSelectionFromTop(listPos(draft.index), dp(8));
        });
    list.setOnItemClickListener(
        (p, v, i, n) -> {
          int line = i - list.getHeaderViewsCount();
          if (line < 0 || line >= doc.lines.size()) return;
          start(Math.max(0, doc.lines.get(line).ms));
        });
    list.setOnItemLongClickListener(
        (p, v, i, n) -> {
          int line = i - list.getHeaderViewsCount();
          if (line < 0 || line >= doc.lines.size()) return false;
          beginEdit(line);
          return true;
        });
    worker.execute(
        () -> {
          try {
            Drive d = null;
            Transcript t;
            String foundLocalPath = null;
            if (local) {
              String text = LocalStore.read(RoomActivity.this, id);
              if (audio != null && !audio.isEmpty() && new File(audio).isFile())
                foundLocalPath = audio;
              t = new Transcript(text);
            } else {
              Vault vault = new Vault(this);
              if (owner.isEmpty() || !owner.equals(vault.owner())) throw new IOException("login");
              PendingEdits.Item pend = PendingQueue.find(this, owner, id);
              String cached = pend != null && !pend.text.isEmpty() ? pend.text : cachedTranscript();
              if (cached == null && DriveTranscripts.audioOnlyId(id)) cached = "";
              if (cached == null) {
                d = new Drive(this);
                if (!owner.equals(d.owner)) throw new IOException("login");
                cached = d.read(id);
              }
              t = new Transcript(cached);
            }
            PendingEdits.Item pf = local ? null : PendingQueue.find(this, owner, id);
            boolean conflicted = pf != null && pf.conflict;
            final Drive connected = d;
            final Transcript loadedDoc = t;
            final String foundLocal = foundLocalPath;
            ui(
                () -> {
                  drive = connected;
                  localPath = foundLocal;
                  doc = loadedDoc;
                  totalMs = loadedDoc.lengthMs;
                  loadedTranscript = true;
                  if (conflicted) comparePending(pf);
                  updateBadge();
                  find(query.getText().toString().trim());
                  if (getLastNonConfigurationInstance() instanceof BubbleEdit old) {
                    if (old.source.raw.equals(loadedDoc.raw)) openDraft(old);
                    else if (old.valid() && old.next().equals(loadedDoc.raw)) {
                      setResult(RESULT_OK);
                      list.setSelection(listPos(old.index));
                    } else toast("대화가 바뀌어서 최신 내용을 불러왔어요");
                  }
                  if (doc.lines.isEmpty()) {
                    if (recording) {
                      if (noAutoTranscribe) {
                        // 폰에서 불러온 녹음: 비용 보호를 위해 자동 API 호출 없이 둔다.
                        toast("불러온 녹음이에요 · ≡ → 다시 정리에서 엔진을 골라 전사해요");
                      } else {
                        autoRetranscribe =
                            () -> {
                              if (!isFinishing() && !isDestroyed()) autoTranscribeRecording();
                            };
                        page.postDelayed(autoRetranscribe, 350);
                      }
                    } else {
                      toast(local || DriveTranscripts.audioOnlyId(id) ? "대화 정리 전이에요 · 다시 정리에서 엔진을 골라 주세요" : "대화 내용이 없어요");
                      if (local) {
                        autoRetranscribe =
                            () -> {
                              if (!isFinishing() && !isDestroyed()) retranscribeSheet();
                            };
                        page.postDelayed(autoRetranscribe, 350);
                      }
                    }
                  }
                  if (audio.isEmpty()) time.setText("연결된 녹음 없음");
                  else {
                    display(0);
                    if (totalMs <= 0) probeLength();
                  }
                  if (jumpMs >= 0) {
                    int at = Transcript.lineAt(doc, jumpMs);
                    if (at >= 0) {
                      jumpIndex = at;
                      list.setSelectionFromTop(listPos(at), dp(24));
                    }
                    if (local || connected != null) {
                      if (!audio.isEmpty()) start(jumpMs);
                      jumpMs = -1;
                    }
                  }
                  checkContextPending();
                  // 전사본을 불러오는 동안 약속 후보가 생겼으면 열려 있는 브리핑 탭을 바로 맞춘다.
                  if (roomTab == 1) renderBriefing();
                });
            if (!local) attachDrive(connected);
          } catch (Exception e) {
            ui(() -> time.setText(local ? "로컬 녹음을 불러올 수 없어요" : Drive.explain(e)));
          }
        });
  }

  @Override
  public Object onRetainNonConfigurationInstance() {
    return draft;
  }

  @Override
  public void onBackPressed() {
    if (roomTab == 1) {
      selectRoomTab(0);
      return;
    }
    if (selfEdit) {
      exitSelfEdit();
      return;
    }
    finish();
  }

  @Override
  protected void onPause() {
    super.onPause();
    // 화면을 떠날 때 제안 미리듣기 타이머와 재생을 안전하게 해제한다.
    stopContextPreview();
    Recorder.removeListener(fieldListener);
    // Leaving the room (or the app) queues any edited transcript for a quiet Drive upload.
    PendingQueue.flush(this);
  }

  // ───────────────────────── v1.1 방 안 위 탭 · 브리핑 · 단톡방 녹음 방 ─────────────────────────

  void buildRoomTabs() {
    roomTabs = new LinearLayout(this);
    roomTabs.setOrientation(LinearLayout.HORIZONTAL);
    page.addView(roomTabs, 1, new LinearLayout.LayoutParams(-1, -2));
    tabListenView = roomTabItem("듣기", 0);
    tabBriefView = roomTabItem("브리핑", 1);
    roomTabs.addView(tabListenView, new LinearLayout.LayoutParams(0, -2, 1));
    roomTabs.addView(tabBriefView, new LinearLayout.LayoutParams(0, -2, 1));
  }

  // 지금 아는 녹음 길이(ms). 모르면 -1.
  long lengthNow() {
    if (totalMs > 0) return totalMs;
    return doc == null ? -1 : doc.lengthMs;
  }

  // 현장 녹음 방(local)과 통화녹음 방 모두 듣기 | 브리핑 탭을 보여 준다.
  // (5분 미만 통화도 브리핑을 만들 수 있다. 전사가 비었을 때의 안내는 renderBriefing의 briefable 가드가 맡는다.)
  void applyRoomTabsVisibility() {
    if (roomTabs == null) return;
    boolean show = RoomTabs.visible(local, lengthNow());
    roomTabs.setVisibility(show ? View.VISIBLE : View.GONE);
    if (!show && roomTab != 0) selectRoomTab(0);
    else if (show) styleRoomTabs();
  }

  LinearLayout roomTabItem(String label, int which) {
    LinearLayout col = new LinearLayout(this);
    col.setOrientation(LinearLayout.VERTICAL);
    col.setGravity(Gravity.CENTER_HORIZONTAL);
    col.setClickable(true);
    col.setPadding(0, dp(9), 0, 0);
    TextView t = new TextView(this);
    t.setText(label);
    t.setTextSize(14);
    t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    t.setGravity(Gravity.CENTER);
    col.addView(t);
    View ind = new View(this);
    LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(dp(28), dp(3));
    il.topMargin = dp(7);
    col.addView(ind, il);
    if (which == 0) {
      tabListenText = t;
      tabListenInd = ind;
    } else {
      tabBriefText = t;
      tabBriefInd = ind;
    }
    col.setOnClickListener(v -> selectRoomTab(which));
    return col;
  }

  void styleRoomTabs() {
    if (roomTabs == null) return;
    int bg = recording ? theme.topBar : style.headerBar;
    roomTabs.setBackgroundColor(bg);
    int selColor = recording ? theme.ink : style.headerText;
    int unselColor = recording ? theme.sub : style.stamp;
    int indColor = recording ? theme.accent : style.seekTint;
    tabListenText.setTextColor(roomTab == 0 ? selColor : unselColor);
    tabBriefText.setTextColor(roomTab == 1 ? selColor : unselColor);
    tabListenInd.setBackground(shape(roomTab == 0 ? indColor : 0x00000000, 2));
    tabBriefInd.setBackground(shape(roomTab == 1 ? indColor : 0x00000000, 2));
    tabListenView.setContentDescription(roomTab == 0 ? "듣기 · 선택됨" : "듣기");
    tabBriefView.setContentDescription(roomTab == 1 ? "브리핑 · 선택됨" : "브리핑");
  }

  // 탭 0 = 지금처럼 녹음 듣기 + 대화 말풍선, 탭 1 = 브리핑(기본·회의록·인터뷰 · 한 줄 요약 · 전체 브리핑 · 마인드맵).
  void selectRoomTab(int t) {
    if (t == 1 && roomTabs != null && roomTabs.getVisibility() != View.VISIBLE) return;
    roomTab = t;
    boolean listen = t == 0;
    if (!listen && selfEdit) exitSelfEdit();
    if (list != null) list.setVisibility(listen ? View.VISIBLE : View.GONE);
    if (playerBar != null) playerBar.setVisibility(listen ? View.VISIBLE : View.GONE);
    if (editorPanel != null) editorPanel.setVisibility(listen ? View.VISIBLE : View.GONE);
    if (!listen) {
      // 브리핑 탭으로 옮기면 재생 중이던 제안 미리듣기를 멈춘다.
      stopContextPreview();
      if (searchRow != null) searchRow.setVisibility(View.GONE);
    }
    if (briefingScroll != null) briefingScroll.setVisibility(listen ? View.GONE : View.VISIBLE);
    styleRoomTabs();
    if (!listen) renderBriefing();
  }

  // ChatBase 검색 버튼과 같은 동작. 브리핑 탭에서 누르면 듣기 탭으로 돌아와 찾는다.
  void toggleRoomSearch() {
    if (roomTab != 0) selectRoomTab(0);
    if (searchRow == null || query == null) return;
    boolean open = searchRow.getVisibility() != View.VISIBLE;
    searchRow.setVisibility(open ? View.VISIBLE : View.GONE);
    android.view.inputmethod.InputMethodManager keyboard =
        getSystemService(android.view.inputmethod.InputMethodManager.class);
    if (open) {
      query.requestFocus();
      keyboard.showSoftInput(query, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
    } else {
      query.setText("");
      keyboard.hideSoftInputFromWindow(query.getWindowToken(), 0);
    }
  }

  void updateTranscribeBanner() {
    if (transcribeBanner == null) return;
    if (transcribing) {
      transcribeBanner.setText(transcribingEngine + "로 전사하고 있어요 · 잠시만 기다려 주세요");
      transcribeBanner.setVisibility(View.VISIBLE);
    } else {
      transcribeBanner.setVisibility(View.GONE);
    }
  }

  void endTranscribe() {
    transcribing = false;
    transcribingEngine = "";
    updateTranscribeBanner();
  }

  // 녹음 방: 처음 열면 AI 대화 정리 우선순위의 사용 가능한 첫 엔진으로 자동 전사한다.
  void autoTranscribeRecording() {
    if (doc != null && !doc.lines.isEmpty()) return;
    Vault v = new Vault(this);
    if (NewCallPipeline.isLocalOnly(v) || LocalStore.deleted(this, id)) return;
    if (!v.online()) {
      toast("인터넷에 연결되면 AI로 전사할 수 있어요 · 다시 정리에서 직접 입력도 돼요");
      retranscribeSheet();
      return;
    }
    String engine = AiKeys.firstReady(v);
    if (engine.isEmpty() || !AiKeys.ready(v, engine)) {
      toast("AI 대화 정리 설정에서 사용할 엔진을 켜 주세요");
      retranscribeSheet();
      return;
    }
    if (!FullRetranscribe.RUNNING.contains(id))
      FullRetranscribe.start(this, id, new File(audio), doc == null ? "" : doc.raw);
    syncFieldProgress();
  }

  // ── 단톡방 스타일 녹음 방 ──

  String speakerName(String label) {
    return SpeakerNames.display(this, id, label == null || label.trim().isEmpty() ? "화자" : label.trim());
  }

  int[] speakerColors() {
    return theme.dark
        ? new int[] {0xffee8a70, 0xff7fb2e0, 0xfff5c96b, 0xffb99bf0, 0xfff5a3c7, 0xff9fe8cf}
        : new int[] {0xff1f7a63, 0xff2a6fb0, 0xffa8561f, 0xff7a3fa0, 0xffb5484d, 0xff3f7f4f};
  }

  int speakerColor(String label) {
    int[] c = speakerColors();
    int idx = Math.floorMod(label == null ? 0 : label.hashCode(), c.length);
    return c[idx];
  }

  TextView speakerAvatar(String name, int color) {
    TextView av = new TextView(this);
    av.setText(name == null || name.isEmpty() ? "?" : name.substring(0, 1));
    av.setTextSize(15);
    av.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    av.setTextColor(color);
    av.setGravity(Gravity.CENTER);
    int soft = AppTheme.mix(color, theme.dark ? 0xff1c2127 : 0xffffffff, 0.82f);
    av.setBackground(shape(soft, 20));
    av.setIncludeFontPadding(false);
    return av;
  }

  // 카카오톡 단톡방처럼: 내 말은 오른쪽 노란 말풍선, 다른 화자는 왼쪽에 이름·아바타와 함께.
  View recordingRow(int i, ViewGroup parent) {
    Transcript.Line line = doc.lines.get(i);
    boolean mine = line.me();
    String rawLabel = line.who == null || line.who.trim().isEmpty() ? "화자" : line.who.trim();
    String name = speakerName(rawLabel);
    int color = mine ? theme.sub : speakerColor(rawLabel);
    LinearLayout item = box(true);
    item.setGravity(Gravity.TOP | (mine ? Gravity.END : Gravity.START));
    item.setPadding(dp(12), dp(5), dp(12), dp(5));
    LinearLayout group = box(false);
    group.setGravity(mine ? Gravity.END : Gravity.START);
    if (mine) {
      View spacer = new View(this);
      item.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
      item.addView(
          group,
          new LinearLayout.LayoutParams(
              LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    } else {
      item.addView(speakerAvatar(name, color), new LinearLayout.LayoutParams(dp(40), dp(40)));
      LinearLayout.LayoutParams gl =
          new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
      gl.leftMargin = dp(8);
      item.addView(group, gl);
    }
    LinearLayout nameRow = box(true);
    nameRow.setGravity(mine ? Gravity.END : Gravity.START);
    TextView nm = label(nameRow, name, 12, color, true);
    nm.setPadding(dp(3), 0, dp(3), dp(3));
    group.addView(nameRow, new LinearLayout.LayoutParams(-1, -2));
    LinearLayout row = box(true);
    row.setGravity(Gravity.BOTTOM | (mine ? Gravity.END : Gravity.START));
    group.addView(
        row,
        new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    String stamp = line.ms < 0 ? "" : Transcript.clock(line.ms);
    if (mine) label(row, stamp + "  ", 11, theme.sub, false);
    if (selfEdit && mine) addFlipButton(row, i, true);
    TextView bubble = label(row, "", 16, mine ? style.myText : style.otherText, false);
    int available =
        parent.getWidth() > 0
            ? parent.getWidth()
            : getResources().getDisplayMetrics().widthPixels;
    bubble.setMaxWidth(
        Math.max(dp(90), Math.min((int) (available * .68), available - dp(mine ? 96 : 150))));
    android.graphics.drawable.GradientDrawable fill =
        shape(mine ? style.myBubble : style.otherBubble, 15);
    if (!mine) fill.setStroke(Math.max(1, dp(1)), theme.hairline);
    if (draft != null && draft.index == i) fill.setStroke(dp(2), style.draftBorder);
    else if (i == jumpIndex) fill.setStroke(dp(2), style.jumpBorder);
    bubble.setBackground(fill);
    bubble.setPadding(dp(13), dp(10), dp(13), dp(10));
    SpannableString text = new SpannableString(line.body);
    for (int pos : Transcript.offsets(line.body, term)) {
      boolean current = cursor >= 0 && hits.get(cursor)[0] == i && hits.get(cursor)[1] == pos;
      int hl =
          mine
              ? (current ? style.highlightMineCur : style.highlightMine)
              : (current ? style.highlightOtherCur : style.highlightOther);
      text.setSpan(
          new BackgroundColorSpan(hl), pos, pos + term.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    bubble.setText(text);
    if (selfEdit && !mine) addFlipButton(row, i, false);
    if (!mine) label(row, "  " + stamp, 11, theme.sub, false);
    return item;
  }

  // 녹음 방은 방별 배경사진·색 대신 앱 테마를 따른다.
  void applyRecordingLook() {
    style = theme.dark ? RoomStyle.darkStyle(theme.bg) : RoomStyle.lightStyle(theme.bg, false);
    darkBg = style.dark;
    page.setBackgroundColor(theme.bg);
    bar.setBackgroundColor(theme.topBar);
    android.content.res.ColorStateList tint =
        android.content.res.ColorStateList.valueOf(theme.ink);
    for (int i = 0; i < bar.getChildCount(); i++) {
      View child = bar.getChildAt(i);
      if (!(child instanceof TextView)) continue;
      TextView text = (TextView) child;
      text.setTextColor(theme.ink);
      text.setCompoundDrawableTintList(tint);
    }
    ThemeUi.systemBars(getWindow(), theme);
    stampColor = theme.sub;
    if (playerBar != null) playerBar.setBackgroundColor(theme.surface);
    if (play != null) play.setTextColor(theme.ink);
    if (time != null) time.setTextColor(theme.ink);
    if (counter != null) counter.setTextColor(theme.sub);
    if (prevButton != null) prevButton.setTextColor(theme.sub);
    if (nextButton != null) nextButton.setTextColor(theme.sub);
    if (seek != null) {
      android.content.res.ColorStateList on =
          android.content.res.ColorStateList.valueOf(theme.dark ? theme.accent : theme.heroBg);
      seek.setProgressTintList(on);
      seek.setThumbTintList(on);
      seek.setProgressBackgroundTintList(
          android.content.res.ColorStateList.valueOf(theme.divider));
    }
    if (badge != null) {
      badge.setTextColor(theme.sub);
      badge.setBackground(shape(theme.surface, 16));
    }
    if (query != null) {
      query.setTextColor(theme.ink);
      query.setHintTextColor(theme.sub);
      query.setBackground(shape(theme.surface, 12));
    }
    if (editorPanel != null) editorPanel.setBackgroundColor(theme.surface);
    if (input != null) {
      input.setTextColor(theme.ink);
      input.setHintTextColor(theme.sub);
      input.setBackground(shape(theme.field, 22));
    }
    if (speaker != null) speaker.setTextColor(theme.ink);
    if (preview != null) preview.setTextColor(theme.sub);
    if (cancel != null) cancel.setTextColor(theme.ink);
    styleRoomTabs();
    if (rows != null) rows.notifyDataSetChanged();
  }

  void openRecordingMenu() {
    long len = totalMs > 0 ? totalMs : doc.lengthMs;
    String when =
        dateMs > 0
            ? new java.text.SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.KOREA)
                .format(new Date(dateMs))
            : "";
    String sub = Transcript.badge(when, len);
    Sheet s = Sheet.open(this, person, sub.isEmpty() ? "녹음 메뉴" : sub + " · 녹음 메뉴");
    addContextPendingMenuRow(s);
    s.row(
        "화자 이름 바꾸기",
        "말풍선에 보일 이름을 붙여요 (기본 화자 " + Math.max(0, SpeakerNames.count(doc) - 1) + "명)",
        null,
        0,
        this::renameSpeakerSheet);
    s.row("다시 정리", "이 녹음만 다른 엔진이나 직접 입력으로 새로 만들어요", null, 0, this::retranscribeSheet);
    s.row("빠진 대화", "녹음에는 있는데 대화에 빠진 말을 더해요", null, 0, this::addMissedSheet);
    s.row(
        "셀프 화자 수정",
        "말풍선 옆 화살표를 눌러 화자를 바꿔요",
        selfEdit ? "수정 중" : null,
        YELLOW,
        this::enterSelfEdit);
    s.row(
        "공유하기",
        "요약·브리핑·마인드맵을 골라 이미지나 글로 공유해요",
        null,
        0,
        this::openShareSheet);
    s.row(
        "이 녹음 삭제",
        "원본 파일과 전사본·브리핑이 함께 삭제돼요",
        "삭제",
        Sheet.PILL_RED,
        this::confirmDeleteRecording);
  }

  // 선택형 공유 시트(요약·브리핑·마인드맵·전사본·원본 .m4a).
  RecordingShare.Target shareTarget() {
    RecordingShare.Target t = new RecordingShare.Target();
    t.id = id == null ? "" : id;
    t.title = recording ? personRaw : person;
    t.dateMs = dateMs > 0 ? dateMs : System.currentTimeMillis();
    t.durationMs = totalMs > 0 ? totalMs : (doc == null ? 0 : doc.lengthMs);
    t.transcriptRaw = doc == null || doc.raw == null ? "" : doc.raw;
    if (recording) t.audioPath = audio == null ? "" : audio;
    else t.audioPath = localPath == null ? "" : localPath;
    return t;
  }

  void openShareSheet() {
    RecordingShare.openSheet(this, shareTarget());
  }

  void confirmDeleteRecording() {
    new AlertDialog.Builder(this)
        .setMessage("이 녹음을 삭제할까요?\n녹음과 전사본·브리핑을 영구 삭제하며 복구할 수 없어요. 폴더에서 불러온 녹음은 휴대폰 원본이 삭제돼요. 파일 직접 선택으로 만든 사본은 원본이 남아요.")
        .setNegativeButton("취소", null)
        .setPositiveButton("삭제", (d, w) -> deleteRecordingNow())
        .show();
  }

  void deleteRecordingNow() {
    final String rid = id;
    final String rpath = audio == null ? "" : audio;
    new Thread(
            () -> {
              boolean ok = false;
              try {
                ok = Recordings.deleteById(getApplicationContext(), rid, rpath);
              } catch (Exception ignored) {
              }
              final boolean removed = ok;
              runOnUiThread(
                  () -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (removed) {
                      toast("삭제했어요");
                      setResult(RESULT_OK);
                      finish();
                    } else {
                      toast("삭제하지 못했어요 · 잠시 뒤 다시 시도해 주세요");
                    }
                  });
            })
        .start();
  }

  void renameSpeakerSheet() {
    if (doc == null || doc.lines.isEmpty()) {
      toast("전사한 대화가 아직 없어요 · 다시 정리에서 엔진을 골라 주세요");
      return;
    }
    List<String> speakers = SpeakerNames.orderedSpeakers(doc);
    Sheet s = Sheet.open(this, "화자 이름 바꾸기", "말풍선에 보일 이름이에요. 기본 이름은 그대로 둘 수 있어요.");
    for (String label : speakers) {
      int cnt = 0;
      for (Transcript.Line l : doc.lines) if (label.equals(l.who)) cnt++;
      String cur = speakerName(label);
      s.row(
          cur,
          "기본 라벨 · " + label + " · " + cnt + "마디",
          SpeakerNames.has(this, id, label) ? "지정됨" : null,
          Sheet.MINT,
          () -> renameSpeakerOne(label));
    }
    s.caption("이름은 이 기기에만 저장되고 전사문은 그대로예요.");
  }

  void renameSpeakerOne(String label) {
    Sheet s = Sheet.open(this, "화자 이름", "기본 라벨 · " + label);
    final EditText field =
        s.field(
            "예: 사장님",
            InputType.TYPE_CLASS_TEXT,
            SpeakerNames.has(this, id, label) ? speakerName(label) : "");
    field.setSingleLine(true);
    s.add(field, 8);
    s.button(
        "저장",
        true,
        () -> {
          SpeakerNames.set(this, id, label, field.getText().toString());
          s.dismiss();
          rows.notifyDataSetChanged();
          toast("화자 이름을 바꿨어요");
        });
    s.button(
        "기본 이름으로 되돌리기",
        false,
        () -> {
          SpeakerNames.set(this, id, label, "");
          s.dismiss();
          rows.notifyDataSetChanged();
        });
  }

  // ── 브리핑 탭 ──

  TextView briefChip(String text, boolean on, Runnable run) {
    TextView chip = new TextView(this);
    chip.setText(text);
    chip.setTextSize(13);
    chip.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    chip.setGravity(Gravity.CENTER);
    chip.setPadding(dp(10), dp(9), dp(10), dp(9));
    chip.setTextColor(on ? theme.onAccent : theme.sub);
    android.graphics.drawable.GradientDrawable g = shape(on ? theme.accent : theme.surface, 18);
    if (!on) g.setStroke(Math.max(1, dp(1)), theme.hairline);
    chip.setBackground(g);
    chip.setOnClickListener(v -> run.run());
    return chip;
  }

  TextView briefButton(String text, boolean primary, Runnable run) {
    TextView b = new TextView(this);
    b.setText(text);
    b.setTextSize(14);
    b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    b.setTextColor(primary ? theme.onAccent : theme.ink);
    b.setGravity(Gravity.CENTER);
    b.setPadding(dp(14), dp(12), dp(14), dp(12));
    b.setBackground(shape(primary ? theme.accent : theme.field, 16));
    b.setOnClickListener(v -> run.run());
    return b;
  }

  LinearLayout.LayoutParams cardLp(boolean topMargin) {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    if (topMargin) lp.topMargin = dp(12);
    return lp;
  }

  LinearLayout briefingCard(String title, String body, List<String> bullets, boolean summaryStyle) {
    LinearLayout card = box(false);
    android.graphics.drawable.GradientDrawable g =
        shape(summaryStyle ? theme.accentSoft : theme.surface, 18);
    if (!summaryStyle) g.setStroke(Math.max(1, dp(1)), theme.hairline);
    card.setBackground(g);
    card.setPadding(dp(16), dp(14), dp(16), dp(16));
    TextView h = new TextView(this);
    h.setText(title);
    h.setTextSize(12);
    h.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    h.setTextColor(summaryStyle ? theme.ink : theme.sub);
    card.addView(h);
    if (body != null && !body.isEmpty()) {
      TextView t = new TextView(this);
      t.setText(body);
      t.setTextSize(16);
      t.setTextColor(theme.ink);
      t.setLineSpacing(dp(4), 1f);
      t.setTextIsSelectable(true);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
      lp.topMargin = dp(6);
      card.addView(t, lp);
    }
    if (bullets != null) {
      int dotColor = theme.dark ? theme.accent : theme.heroBg;
      for (String b : bullets) {
        LinearLayout row = box(true);
        row.setGravity(Gravity.TOP);
        TextView dot = new TextView(this);
        dot.setText("•");
        dot.setTextSize(15);
        dot.setTextColor(dotColor);
        dot.setPadding(0, dp(1), dp(8), 0);
        row.addView(dot);
        TextView t = new TextView(this);
        t.setText(b);
        t.setTextSize(15);
        t.setTextColor(theme.ink);
        t.setLineSpacing(dp(3), 1f);
        t.setTextIsSelectable(true);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.topMargin = dp(8);
        card.addView(row, rlp);
      }
    }
    return card;
  }

  String briefingBlockedReason() {
    Vault v = new Vault(this);
    if (!v.online()) return "인터넷에 연결되면 브리핑을 만들 수 있어요";
    String engine = CallerNameSuggester.pickEngine(v);
    if (engine.isEmpty() || !AiKeys.ready(v, engine))
      return "글을 정리할 AI 엔진(키와 사용 켜기)이 준비되지 않았어요 · AI 대화 정리 설정에서 확인해 주세요";
    return "";
  }

  void renderBriefing() {
    if (briefingContent == null) return;
    briefingContent.removeAllViews();
    briefingContent.setBackgroundColor(theme.bg);
    // v1.2.6: 통화에서 찾은 약속 카드(📅 제목 · 날짜 시간) — 후보가 있을 때만 보인다.
    addCalendarCard();
    if (!RoomTabs.briefable(doc == null ? 0 : doc.lines.size())) {
      briefingContent.addView(
          briefingCard(
              "브리핑",
              "아직 전사한 대화가 없어요. 듣기 탭에서 전사를 마친 뒤 브리핑을 만들 수 있어요.",
              null,
              false),
          cardLp(true));
      return;
    }
    if (!briefingLoaded) {
      briefingData = Briefing.load(this, id);
      briefingLoaded = true;
    }
    // 브리핑 탭 상단 오른쪽에 작은 공유 버튼(같은 선택형 공유 시트).
    LinearLayout shareRow = box(true);
    View shareSpacer = new View(this);
    shareRow.addView(shareSpacer, new LinearLayout.LayoutParams(0, 1, 1));
    TextView shareChip = briefChip("공유", false, this::openShareSheet);
    shareChip.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_share, 0, 0, 0);
    shareChip.setCompoundDrawableTintList(
        android.content.res.ColorStateList.valueOf(theme.ink));
    shareChip.setCompoundDrawablePadding(dp(5));
    shareChip.setContentDescription("공유하기");
    shareRow.addView(shareChip);
    briefingContent.addView(shareRow, new LinearLayout.LayoutParams(-1, -2));
    addBriefTemplateChips();
    if (Briefing.TEMPLATE_DEFAULT.equals(briefTemplate)) renderDefaultBriefing();
    else renderTemplateBriefing(briefTemplate);
  }

  // ── v1.2.6 약속 캘린더 카드 ─────────────────────────────────────────

  static final int CAL_INSERT = 776;
  String pendingCalendarKey;

  String calendarAudioName() {
    if (!audio.isEmpty() && (audio.startsWith("/") || audio.contains("/"))) {
      return new File(audio).getName();
    }
    if (!driveAudioName.isEmpty()) return driveAudioName;
    return audio;
  }

  void addCalendarCard() {
    if (briefingContent == null) return;
    Vault cv = new Vault(this);
    CalendarStore.Record rec =
        CalendarStore.find(this, id, calendarAudioName(), cv.owner());
    if (rec == null || rec.event == null) return;
    if (CalendarStoreData.STATUS_IGNORED.equals(rec.status)) return;
    final CalendarStore.Record record = rec;
    LocalDate anchor = CalendarDates.parseIso(rec.anchor);
    LinearLayout card = box(false);
    android.graphics.drawable.GradientDrawable g = shape(theme.surface, 18);
    g.setStroke(Math.max(1, dp(1)), theme.hairline);
    card.setBackground(g);
    card.setPadding(dp(16), dp(14), dp(16), dp(14));
    TextView title = new TextView(this);
    title.setText(rec.event.displayLine(anchor));
    title.setTextSize(16);
    title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    title.setTextColor(theme.ink);
    title.setLineSpacing(dp(3), 1f);
    card.addView(title);
    StringBuilder sub = new StringBuilder(rec.event.confidenceLabel());
    if (!rec.event.location.isEmpty()) sub.append(" · ").append(rec.event.location);
    if (!rec.event.memo.isEmpty()) sub.append("\n").append(shorten(rec.event.memo, 120));
    TextView caption = new TextView(this);
    caption.setText(sub.toString());
    caption.setTextSize(12);
    caption.setTextColor(theme.sub);
    caption.setLineSpacing(dp(2), 1f);
    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
    clp.topMargin = dp(5);
    card.addView(caption, clp);

    String status = rec.status == null ? "" : rec.status;
    if (CalendarStoreData.STATUS_SUGGESTED.equals(status)) {
      LinearLayout row = box(true);
      TextView add = briefChip("캘린더 등록", true, () -> registerCalendarFromCard(record));
      add.setContentDescription("캘린더 등록");
      row.addView(add, new LinearLayout.LayoutParams(0, -2, 1));
      TextView skip = briefChip("무시", false, () -> ignoreCalendarCandidate(record));
      skip.setContentDescription("이 약속 무시");
      LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, -2, 1);
      slp.leftMargin = dp(6);
      row.addView(skip, slp);
      LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
      rlp.topMargin = dp(10);
      card.addView(row, rlp);
    } else if (CalendarStoreData.STATUS_REGISTERED.equals(status)) {
      LinearLayout row = box(true);
      final long eventId = rec.eventId;
      TextView view = briefChip("등록됨 · 보기", true, () -> openCalendarEvent(eventId));
      view.setContentDescription("캘린더에서 등록된 약속 보기");
      row.addView(view, new LinearLayout.LayoutParams(0, -2, 1));
      // 알림이 차단됐거나 알림을 지웠어도 앱 안에서 바로 되돌릴 수 있게 삭제 버튼을 둔다.
      TextView undo = briefChip("삭제", false, () -> undoCalendarFromCard(record));
      undo.setContentDescription("캘린더에서 이 약속 삭제하고 되돌리기");
      LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(0, -2, 1);
      ulp.leftMargin = dp(6);
      row.addView(undo, ulp);
      LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
      rlp.topMargin = dp(10);
      card.addView(row, rlp);
    } else if (CalendarStoreData.STATUS_DUPLICATE.equals(status)) {
      LinearLayout row = box(true);
      TextView dup = new TextView(this);
      dup.setText("이미 캘린더에 비슷한 약속이 있어요");
      dup.setTextSize(12);
      dup.setTextColor(theme.sub);
      row.addView(dup, new LinearLayout.LayoutParams(0, -2, 1));
      TextView skip = briefChip("무시", false, () -> ignoreCalendarCandidate(record));
      row.addView(skip);
      LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
      rlp.topMargin = dp(10);
      card.addView(row, rlp);
    }
    briefingContent.addView(card, cardLp(true));
  }

  void registerCalendarFromCard(CalendarStore.Record rec) {
    Vault v = new Vault(this);
    if (!CalendarBridge.canWrite(this)) {
      pendingCalendarKey = rec.key;
      try {
        startActivityForResult(CalendarBridge.insertIntent(rec.event), CAL_INSERT);
      } catch (Exception e) {
        toast("캘린더 앱을 열 수 없어요 · 캘린더 권한을 허용해 주세요");
      }
      return;
    }
    CalendarBridge.Outcome out = CalendarBridge.registerNow(this, v, rec);
    if (out == null) {
      toast("캘린더에 등록하지 못했어요 · 캘린더 권한과 대상 캘린더를 확인해 주세요");
      return;
    }
    if (CalendarBridge.ERR.equals(out.status)) {
      toast("캘린더를 확인하지 못했어요 · 잠시 뒤 다시 시도해 주세요");
      return;
    }
    if (CalendarStoreData.STATUS_REGISTERED.equals(out.status)) {
      CalendarBridge.cancelNotice(this, rec.key);
      toast("캘린더에 등록했어요 · 캘린더 앱에서 확인해 보세요");
    } else if (CalendarStoreData.STATUS_DUPLICATE.equals(out.status)) {
      toast("이미 캘린더에 비슷한 약속이 있어요 · 확인해 보세요");
    }
    if (roomTab == 1) renderBriefing();
  }

  void ignoreCalendarCandidate(CalendarStore.Record rec) {
    CalendarBridge.ignore(this, rec.key);
    toast("이 통화의 약속 제안을 무시했어요 · 다시 제안하지 않아요");
    if (roomTab == 1) renderBriefing();
  }

  void undoCalendarFromCard(CalendarStore.Record rec) {
    boolean ok = CalendarBridge.undoRegistration(this, rec.key);
    if (ok) toast("캘린더에서 삭제했어요 · 캘린더 앱에서 확인해 보세요");
    else toast("삭제하지 못했어요 · 캘린더 권한을 확인해 주세요");
    if (roomTab == 1) renderBriefing();
  }

  void openCalendarEvent(long eventId) {
    try {
      Intent i =
          eventId > 0
              ? CalendarBridge.viewIntent(eventId)
              : new Intent(Intent.ACTION_VIEW, android.provider.CalendarContract.CONTENT_URI);
      startActivity(i);
    } catch (Exception e) {
      toast("캘린더 앱을 열 수 없어요 · 캘린더 앱이 설치돼 있는지 확인해 주세요");
    }
  }

  // 브리핑 탭 안의 템플릿 세그먼트: 기본 | 회의록 | 인터뷰
  void addBriefTemplateChips() {
    LinearLayout tplRow = box(true);
    String[] tplKeys = {
      Briefing.TEMPLATE_DEFAULT, Briefing.TEMPLATE_MEETING, Briefing.TEMPLATE_INTERVIEW
    };
    String[] tplNames = {"기본", "회의록", "인터뷰"};
    for (int i = 0; i < tplKeys.length; i++) {
      final String key = tplKeys[i];
      boolean active = briefTemplate.equals(key);
      TextView chip =
          briefChip(
              tplNames[i],
              active,
              () -> {
                if (briefTemplate.equals(key)) return;
                briefTemplate = key;
                briefingError = "";
                renderBriefing();
              });
      chip.setContentDescription(active ? tplNames[i] + " · 선택됨" : tplNames[i]);
      LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1);
      if (i > 0) cl.leftMargin = dp(6);
      tplRow.addView(chip, cl);
    }
    LinearLayout.LayoutParams tplLp = new LinearLayout.LayoutParams(-1, -2);
    tplLp.topMargin = dp(10);
    briefingContent.addView(tplRow, tplLp);
  }

  // 기본 템플릿 화면(한 줄 요약 · 브리핑 · 마인드맵).
  void renderDefaultBriefing() {
    if (briefingData == null && !briefingLoading) {
      renderBriefingEmpty();
      return;
    }
    LinearLayout chips = box(true);
    String[] names = {"한 줄 요약", "브리핑", "마인드맵"};
    for (int i = 0; i < names.length; i++) {
      final int which = i;
      TextView chip =
          briefChip(
              names[i],
              briefSub == i,
              () -> {
                briefSub = which;
                renderBriefing();
              });
      LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, -2, 1);
      if (i > 0) cl.leftMargin = dp(6);
      chips.addView(chip, cl);
    }
    LinearLayout.LayoutParams chipsLp = new LinearLayout.LayoutParams(-1, -2);
    chipsLp.topMargin = dp(10);
    briefingContent.addView(chips, chipsLp);
    if (briefingLoading) {
      briefingContent.addView(
          briefingCard("브리핑", "브리핑을 만들고 있어요 · 잠시만 기다려 주세요", null, false),
          cardLp(true));
      return;
    }
    if (briefingData == null) return;
    if (Briefing.stale(briefingData, doc.raw)) {
      TextView warn = new TextView(this);
      warn.setText("전사문이 바뀐 뒤의 브리핑이에요 · 새로 만들면 더 정확해요");
      warn.setTextSize(12);
      warn.setTextColor(theme.sub);
      warn.setPadding(0, dp(8), 0, 0);
      briefingContent.addView(warn);
    }
    briefingContent.addView(buildBriefTab(), cardLp(true));
    if (briefingError != null && !briefingError.isEmpty()) {
      TextView err = new TextView(this);
      err.setText("브리핑을 만들지 못했어요 · " + briefingError);
      err.setTextSize(12);
      err.setTextColor(0xffb5484d);
      LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-1, -2);
      elp.topMargin = dp(8);
      briefingContent.addView(err, elp);
    }
    TextView again = briefButton("브리핑 다시 만들기", false, this::generateBriefing);
    LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
    alp.topMargin = dp(12);
    briefingContent.addView(again, alp);
  }

  void renderBriefingEmpty() {
    LinearLayout card = box(false);
    android.graphics.drawable.GradientDrawable g = shape(theme.surface, 18);
    g.setStroke(Math.max(1, dp(1)), theme.hairline);
    card.setBackground(g);
    card.setPadding(dp(16), dp(16), dp(16), dp(16));
    TextView h = new TextView(this);
    h.setText("이 녹음의 브리핑을 아직 만들지 않았어요");
    h.setTextSize(15);
    h.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    h.setTextColor(theme.ink);
    card.addView(h);
    TextView d = new TextView(this);
    d.setText("한 줄 요약 · 전체 브리핑 · 마인드맵을 글 전용 AI로 만들고 이 폰에 저장해요. 오디오는 보내지 않아요.");
    d.setTextSize(13);
    d.setTextColor(theme.sub);
    d.setLineSpacing(dp(3), 1f);
    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
    dlp.topMargin = dp(6);
    card.addView(d, dlp);
    String why = briefingBlockedReason();
    if (!why.isEmpty()) {
      TextView w = new TextView(this);
      w.setText(why);
      w.setTextSize(12);
      w.setTextColor(0xffb5484d);
      LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, -2);
      wlp.topMargin = dp(8);
      card.addView(w, wlp);
    }
    TextView btn = briefButton("브리핑 만들기", true, this::generateBriefing);
    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
    blp.topMargin = dp(12);
    card.addView(btn, blp);
    if (!why.isEmpty()) {
      TextView settings =
          briefButton(
              "AI 대화 정리 설정으로 가기",
              false,
              () -> startActivity(new Intent(this, MainActivity.class)));
      LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
      slp.topMargin = dp(8);
      card.addView(settings, slp);
    }
    briefingContent.addView(card, cardLp(true));
    if (briefingError != null && !briefingError.isEmpty()) {
      TextView err = new TextView(this);
      err.setText("브리핑을 만들지 못했어요 · " + briefingError);
      err.setTextSize(12);
      err.setTextColor(0xffb5484d);
      LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-1, -2);
      elp.topMargin = dp(8);
      briefingContent.addView(err, elp);
    }
  }

  // 회의록 · 인터뷰 템플릿 화면. 캐시가 있으면 바로 보여 주고, 없으면 수동 생성 버튼만 보여 준다.
  void renderTemplateBriefing(String template) {
    String label = Briefing.templateLabel(template);
    boolean has = briefingData != null && briefingData.hasTemplate(template);
    if (briefingLoading) {
      briefingContent.addView(
          briefingCard("브리핑", label + " 정리 중이에요 · 잠시만 기다려 주세요", null, false),
          cardLp(true));
      return;
    }
    if (!has) {
      renderTemplateEmpty(template);
      return;
    }
    if (Briefing.stale(briefingData, doc.raw)) {
      TextView warn = new TextView(this);
      warn.setText("전사문이 바뀐 뒤의 " + label + " 결과예요 · 새로 만들면 더 정확해요");
      warn.setTextSize(12);
      warn.setTextColor(theme.sub);
      warn.setPadding(0, dp(8), 0, 0);
      briefingContent.addView(warn);
    }
    addTemplateCards(template);
    if (briefingError != null && !briefingError.isEmpty()) {
      TextView err = new TextView(this);
      err.setText(label + " 정리 실패 · " + briefingError);
      err.setTextSize(12);
      err.setTextColor(0xffb5484d);
      LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-1, -2);
      elp.topMargin = dp(8);
      briefingContent.addView(err, elp);
    }
    TextView again =
        briefButton(label + " 다시 정리하기", false, () -> generateBriefing(template));
    LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
    alp.topMargin = dp(12);
    briefingContent.addView(again, alp);
  }

  void renderTemplateEmpty(String template) {
    String label = Briefing.templateLabel(template);
    String btnText =
        Briefing.TEMPLATE_MEETING.equals(template) ? "회의록 정리하기" : "인터뷰 정리하기";
    LinearLayout card = box(false);
    android.graphics.drawable.GradientDrawable g = shape(theme.surface, 18);
    g.setStroke(Math.max(1, dp(1)), theme.hairline);
    card.setBackground(g);
    card.setPadding(dp(16), dp(16), dp(16), dp(16));
    TextView h = new TextView(this);
    h.setText("아직 " + label + " 정리를 하지 않았어요");
    h.setTextSize(15);
    h.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    h.setTextColor(theme.ink);
    card.addView(h);
    TextView d = new TextView(this);
    d.setText(
        Briefing.TEMPLATE_MEETING.equals(template)
            ? "전사문을 글 전용 AI로 참석자 · 안건 · 결정사항 · 할 일로 정리해 이 폰에 저장해요. 오디오는 보내지 않아요."
            : "전사문을 글 전용 AI로 질문 · 답변으로 정리해 이 폰에 저장해요. 오디오는 보내지 않아요.");
    d.setTextSize(13);
    d.setTextColor(theme.sub);
    d.setLineSpacing(dp(3), 1f);
    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
    dlp.topMargin = dp(6);
    card.addView(d, dlp);
    String why = briefingBlockedReason();
    if (!why.isEmpty()) {
      TextView w = new TextView(this);
      w.setText(why);
      w.setTextSize(12);
      w.setTextColor(0xffb5484d);
      LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, -2);
      wlp.topMargin = dp(8);
      card.addView(w, wlp);
    }
    TextView btn = briefButton(btnText, true, () -> generateBriefing(template));
    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
    blp.topMargin = dp(12);
    card.addView(btn, blp);
    if (!why.isEmpty()) {
      TextView settings =
          briefButton(
              "AI 대화 정리 설정으로 가기",
              false,
              () -> startActivity(new Intent(this, MainActivity.class)));
      LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
      slp.topMargin = dp(8);
      card.addView(settings, slp);
    }
    briefingContent.addView(card, cardLp(true));
    if (briefingError != null && !briefingError.isEmpty()) {
      TextView err = new TextView(this);
      err.setText(label + " 정리 실패 · " + briefingError);
      err.setTextSize(12);
      err.setTextColor(0xffb5484d);
      LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-1, -2);
      elp.topMargin = dp(8);
      briefingContent.addView(err, elp);
    }
  }

  // 회의록은 항목별 섹션 카드(참석자·안건·결정사항·할 일), 인터뷰는 질문·답변 카드로 보여 준다.
  void addTemplateCards(String template) {
    if (briefingData == null) return;
    if (Briefing.TEMPLATE_MEETING.equals(template)) {
      if (!briefingData.attendees.isEmpty())
        briefingContent.addView(
            briefingCard("참석자", null, briefingData.attendees, false), cardLp(true));
      if (!briefingData.agenda.isEmpty())
        briefingContent.addView(briefingCard("안건", null, briefingData.agenda, false), cardLp(true));
      if (!briefingData.decisions.isEmpty())
        briefingContent.addView(
            briefingCard("결정사항", null, briefingData.decisions, false), cardLp(true));
      if (!briefingData.todos.isEmpty())
        briefingContent.addView(
            briefingCard("할 일", null, briefingData.todos, false), cardLp(true));
      return;
    }
    int n = 0;
    for (Briefing.Qa item : briefingData.qa) {
      if (item == null) continue;
      if ((item.q == null || item.q.trim().isEmpty())
          && (item.a == null || item.a.trim().isEmpty())) continue;
      n++;
      briefingContent.addView(qaCard(n, item), cardLp(true));
    }
  }

  LinearLayout qaCard(int n, Briefing.Qa item) {
    LinearLayout card = box(false);
    android.graphics.drawable.GradientDrawable g = shape(theme.surface, 18);
    g.setStroke(Math.max(1, dp(1)), theme.hairline);
    card.setBackground(g);
    card.setPadding(dp(16), dp(14), dp(16), dp(16));
    TextView qh = new TextView(this);
    qh.setText("질문 " + n);
    qh.setTextSize(12);
    qh.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    qh.setTextColor(theme.sub);
    card.addView(qh);
    TextView q = new TextView(this);
    q.setText(item.q == null || item.q.trim().isEmpty() ? "(질문 없음)" : item.q);
    q.setTextSize(16);
    q.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    q.setTextColor(theme.ink);
    q.setLineSpacing(dp(3), 1f);
    q.setTextIsSelectable(true);
    LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(-1, -2);
    qlp.topMargin = dp(4);
    card.addView(q, qlp);
    TextView ah = new TextView(this);
    ah.setText("답변");
    ah.setTextSize(12);
    ah.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    ah.setTextColor(theme.sub);
    LinearLayout.LayoutParams ahlp = new LinearLayout.LayoutParams(-1, -2);
    ahlp.topMargin = dp(10);
    card.addView(ah, ahlp);
    TextView a = new TextView(this);
    a.setText(item.a == null || item.a.trim().isEmpty() ? "(답변 없음)" : item.a);
    a.setTextSize(15);
    a.setTextColor(theme.ink);
    a.setLineSpacing(dp(4), 1f);
    a.setTextIsSelectable(true);
    LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
    alp.topMargin = dp(4);
    card.addView(a, alp);
    return card;
  }

  View buildBriefTab() {
    if (briefSub == 0) {
      String s =
          briefingData.summary == null || briefingData.summary.isEmpty()
              ? (doc.summary == null ? "" : doc.summary)
              : briefingData.summary;
      if (s.isEmpty()) s = "요약이 비어 있어요 · 다시 만들기를 눌러 주세요";
      return briefingCard("한 줄 요약", s, null, true);
    }
    if (briefSub == 1) {
      if (briefingData.briefing.isEmpty())
        return briefingCard("브리핑", "브리핑 내용이 비어 있어요 · 다시 만들기를 눌러 주세요", null, false);
      return briefingCard("브리핑", null, briefingData.briefing, false);
    }
    LinearLayout card = box(false);
    android.graphics.drawable.GradientDrawable g = shape(theme.surface, 18);
    g.setStroke(Math.max(1, dp(1)), theme.hairline);
    card.setBackground(g);
    card.setPadding(dp(8), dp(14), dp(8), dp(12));
    TextView h = new TextView(this);
    h.setText("마인드맵");
    h.setTextSize(12);
    h.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    h.setTextColor(theme.sub);
    h.setPadding(dp(8), 0, dp(8), 0);
    card.addView(h);
    if (briefingData.branches.isEmpty()) {
      TextView t = new TextView(this);
      t.setText("마인드맵 가지가 비어 있어요 · 다시 만들기를 눌러 주세요");
      t.setTextSize(14);
      t.setTextColor(theme.ink);
      t.setPadding(dp(8), dp(8), dp(8), dp(4));
      card.addView(t);
      return card;
    }
    String root =
        briefingData.root != null && !briefingData.root.isEmpty()
            ? briefingData.root
            : Briefing.clean(
                briefingData.summary == null ? "" : briefingData.summary, 14);
    MindmapView map = new MindmapView(this, theme);
    final String mapRoot = root.isEmpty() ? "브리핑" : root;
    map.set(mapRoot, briefingData.branches);
    map.setOnFullscreenListener(
        () ->
            MindmapFullscreen.show(
                this, mapRoot, new java.util.ArrayList<>(briefingData.branches)));
    LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, -2);
    mlp.topMargin = dp(4);
    card.addView(map, mlp);
    return card;
  }

  static String briefExplain(Throwable e) {
    String msg = "";
    for (Throwable t = e; t != null; t = t.getCause()) msg = String.valueOf(t.getMessage());
    if ("empty".equals(msg)) return "AI 응답에서 브리핑을 읽지 못했어요 · 다시 시도해 주세요";
    if (msg.contains("429")) return "AI 한도 초과 · 잠시 뒤 다시 시도해 주세요";
    if (msg.contains("401") || msg.contains("403")) return "AI 키를 확인해 주세요";
    return SpeechEngines.explain(e);
  }

  // 기존 글 전용 AI 호출(SummaryBackfill.ask)을 그대로 재사용해 브리핑을 만들고 로컬에 저장한다.
  void generateBriefing() {
    generateBriefing(Briefing.TEMPLATE_DEFAULT);
  }

  // 템플릿(기본 / 회의록 / 인터뷰)별 결과를 만들고 같은 브리핑 캐시 파일에 병합 저장한다.
  void generateBriefing(String template) {
    Vault v = new Vault(this);
    if (localRecording || NewCallPipeline.isLocalOnly(v)) {
      String chosen = CallerNameSuggester.pickEngine(v);
      confirmSend(chosen, "전사문", () -> generateBriefing(template, chosen));
    } else generateBriefing(template, "");
  }

  private void generateBriefing(String template, String confirmedEngine) {
    final String tpl = Briefing.normalizeTemplate(template);
    if (briefingLoading) return;
    if (doc == null || doc.lines.isEmpty()) {
      toast("먼저 전사를 해 주세요");
      return;
    }
    String why = briefingBlockedReason();
    if (!why.isEmpty()) {
      toast(why);
      return;
    }
    final Vault v = new Vault(this);
    final String engine = CallerNameSuggester.pickEngine(v);
    final String key = AiKeys.get(v, engine);
    if (engine.isEmpty() || key.isEmpty()) {
      toast("글을 정리할 AI 엔진이 준비되지 않았어요");
      return;
    }
    final String system = Briefing.systemPrompt(PromptStore.get(this), tpl);
    final String transcript = Briefing.transcriptForAi(doc.raw);
    final String fp = Briefing.fingerprint(doc.raw);
    final String startRaw = doc.raw;
    final Context app = getApplicationContext();
    briefingLoading = true;
    briefingError = "";
    renderBriefing();
    new Thread(
            () -> {
              try {
                if (LocalStore.deleted(app, id)) return;
                String reply = SummaryBackfill.ask(v, engine, key, system, transcript, engine.equals(confirmedEngine));
                Briefing.Data data = Briefing.parse(reply, tpl);
                if (data == null || !data.hasTemplate(tpl)) throw new java.io.IOException("empty");
                data.fp = fp;
                if (LocalStore.deleted(app, id)) return;
                if ((local && !startRaw.equals(LocalStore.read(app, id)))
                    || (!local && !owner.equals(v.owner())))
                  throw new java.io.IOException("conflict");
                if (!Briefing.save(app, id, data)) throw new java.io.IOException("briefing");
                runOnUiThread(
                    () -> {
                      if (isDestroyed() || isFinishing()) return;
                      briefingLoading = false;
                      briefingData = data;
                      briefingLoaded = true;
                      // 한 줄 요약이 있으면 전사문 헤더의 요약도 새로 맞춘다(편집 중이면 건너뜀).
                      if (data.summary != null
                          && !data.summary.isEmpty()
                          && doc != null
                          && doc.raw.equals(startRaw)
                          && draft == null) {
                        String after = SummaryBackfillPolicy.replaceSummary(doc.raw, data.summary);
                        if (!after.equals(doc.raw)) applyLocal(doc.raw, after, () -> {
                          // 요약 줄만 바뀌었으니 지문을 새 전사문으로 다시 맞춰 '오래된 브리핑' 경고를 막는다.
                          data.fp = Briefing.fingerprint(doc.raw);
                          // fsync 이 드는 저장이라 메인 스레드에서 돌리지 않는다.
                          worker.execute(() -> Briefing.save(app, id, data));
                        });
                      }
                      if (roomTab == 1) renderBriefing();
                      toast(
                          Briefing.TEMPLATE_DEFAULT.equals(tpl)
                              ? "브리핑을 만들었어요"
                              : Briefing.templateLabel(tpl) + " 정리 완료");
                    });
              } catch (Exception e) {
                final String msg = briefExplain(e);
                runOnUiThread(
                    () -> {
                      if (isDestroyed() || isFinishing()) return;
                      briefingLoading = false;
                      briefingError = msg;
                      if (roomTab == 1) renderBriefing();
                      toast(
                          (Briefing.TEMPLATE_DEFAULT.equals(tpl)
                                  ? "브리핑"
                                  : Briefing.templateLabel(tpl))
                              + " 정리 실패 · " + msg);
                    });
              }
            })
        .start();
  }

  // ───────────────────────── ≡ menu & sheets ─────────────────────────

  void openMenu() {
    if (recording) {
      openRecordingMenu();
      return;
    }
    long len = totalMs > 0 ? totalMs : doc.lengthMs;
    String when =
        dateMs > 0
            ? new java.text.SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.KOREA).format(new Date(dateMs))
            : "";
    String sub = Transcript.badge(when, len);
    Sheet s = Sheet.open(this, person, sub.isEmpty() ? "통화 메뉴" : sub + " · 통화 메뉴");
    addContextPendingMenuRow(s);
    s.row(
        "상대 이름 지정",
        ContactAliases.isPhoneOnly(personRaw)
            ? personRaw
                + " 번호에 이 앱에서만 보일 별칭을 정해요"
                + (personAi ? " · 지금은 AI 추천 이름이에요" : "")
            : person + " 이름을 이 앱에서만 바꿔요",
        AliasStore.hasAlias(this, personRaw) ? "지정됨" : (personAi ? "AI 추천" : null),
        0,
        this::openAliasSheet);
    s.row("배경화면 변경", "화자별 톡방 배경과 사진을 골라요", null, 0, this::chooseBackground);
    s.row("프로필 사진 변경", person + " 사진을 직접 고르거나 기본 사진으로 되돌려요", null, 0, this::profilePhotoSheet);
    s.row("나 ↔ 상대 화자 뒤집기", "이 통화의 모든 말풍선 화자를 한 번에 바꿔요", null, 0, this::flipSpeakers);
    s.row(
        "셀프 화자 수정",
        "말풍선 옆 화살표를 눌러 하나씩 나와 상대를 바꿔요",
        selfEdit ? "수정 중" : null,
        YELLOW,
        this::enterSelfEdit);
    s.row("빠진 대화", "녹음에는 있는데 대화에 빠진 말을 더해요", null, 0, this::addMissedSheet);
    s.row("다시 정리", "이 통화만 다른 엔진이나 직접 입력으로 새로 만들어요", null, 0, this::retranscribeSheet);
    s.row(
        "공유하기",
        "요약·브리핑·마인드맵을 골라 이미지나 글로 공유해요",
        null,
        0,
        this::openShareSheet);
    s.row(
        "이 통화 삭제",
        CallDelete.notice(local, !local),
        "삭제",
        Sheet.PILL_RED,
        this::confirmDeleteCall);
  }

  // 통화방(일반 통화) 삭제: 녹음방의 '이 녹음 삭제'와 같은 단일 확인 취소/삭제.
  void confirmDeleteCall() {
    new AlertDialog.Builder(this)
        .setMessage("이 통화를 삭제할까요?\n" + CallDelete.notice(local, !local))
        .setNegativeButton("취소", null)
        .setPositiveButton(local ? "영구 삭제" : "휴지통으로", (d, w) -> deleteCallNow())
        .show();
  }

  void deleteCallNow() {
    final String txtId = id;
    final String audioId = audio == null ? "" : audio;
    final String who = owner == null ? "" : owner;
    // 목록 캐시에서 버전을 못 찾을 때도 미리보기 파일까지 지우도록 방이 알고 있는 버전을 넘긴다.
    final String fallbackVersion = version;
    final String phoneCopy = local ? audioId : (localPath == null ? "" : localPath);
    final String audioName;
    final long audioSize;
    if (phoneCopy.isEmpty()) {
      // 폰 사본을 못 찾았으면 Drive 메타에서 받아 둔 원본 파일명·크기로 재업로드 억제를 시도한다.
      audioName = driveAudioName == null ? "" : driveAudioName;
      audioSize = driveAudioSize;
    } else {
      audioName = new File(phoneCopy).getName();
      audioSize = new File(phoneCopy).length();
    }
    final Drive d = drive;
    new Thread(
            () -> {
              int result = CallDelete.DELETED_FAILED;
              try {
                Drive conn = d;
                if (!LocalStore.isLocal(txtId) && conn == null)
                  conn = new Drive(getApplicationContext());
                result =
                    CallDelete.delete(
                        getApplicationContext(),
                        conn,
                        who,
                        txtId,
                        audioId,
                        audioName,
                        audioSize,
                        fallbackVersion);
              } catch (Exception ignored) {
              }
              final int res = result;
              runOnUiThread(
                  () -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (res == CallDelete.DELETED_FULL) {
                      toast("삭제했어요");
                      setResult(RESULT_OK);
                      finish();
                    } else if (res == CallDelete.DELETED_PARTIAL) {
                      setResult(RESULT_OK);
                      new AlertDialog.Builder(this).setMessage("대화 정리는 휴지통으로 이동했지만 오디오는 남아 있어요.")
                          .setPositiveButton("확인", null).setOnDismissListener(dlg -> finish()).show();
                    } else {
                      toast("삭제하지 못했어요 · 잠시 뒤 다시 시도해 주세요");
                    }
                  });
            })
        .start();
  }

  void enterSelfEdit() {
    if (!loadedTranscript) {
      toast("대화를 불러오는 중이에요");
      return;
    }
    if (doc.lines.isEmpty()) {
      toast("바꿀 말풍선이 없어요");
      return;
    }
    if (draft != null) cancelEdit();
    selfEdit = true;
    selfEditChanged = false;
    editBanner.setVisibility(View.VISIBLE);
    menuButton.setVisibility(View.GONE);
    rows.notifyDataSetChanged();
  }

  void exitSelfEdit() {
    if (!selfEdit) return;
    selfEdit = false;
    editBanner.setVisibility(View.GONE);
    menuButton.setVisibility(View.VISIBLE);
    rows.notifyDataSetChanged();
    if (selfEditChanged) toast("화자 수정을 마쳤어요");
  }

  // One bubble flips instantly in memory + local cache; Drive is updated quietly on room exit.
  void flipBubble(int index) {
    if (!selfEdit || index < 0 || index >= doc.lines.size()) return;
    if (draft != null && draft.index == index) cancelEdit();
    String before = doc.raw;
    String after = Transcript.flipSpeaker(before, index);
    if (after.equals(before)) return;
    applyLocal(before, after, () -> selfEditChanged = true);
  }

  // Applies an edited transcript with zero network wait and records the pending upload marker.
  // 저장에 성공했을 때만 화면·캐시·완료 상태를 바꾼다(실패하면 입력을 유지해 다시 시도할 수 있게).
  private final java.util.concurrent.ExecutorService edits =
      java.util.concurrent.Executors.newSingleThreadExecutor();
  private boolean saving;

  private void applyLocal(String before, String after, Runnable onSaved) {
    if (after == null || after.equals(before) || saving) return;
    saving = true;
    editSeq++;
    updateBar();
    edits.execute(() -> {
      boolean ok = false;
      try {
        ok = local ? LocalStore.saveIfUnchanged(this, id, before, after)
            : owner.equals(new Vault(this).owner()) && PendingQueue.mark(this, owner, id, before, after);
        if (ok) {
          EditStamp.bump(this, id);
          if (local) TempUpgradePolicy.markEdited(new Vault(this).p, id);
          ContextPending.prune(new File(getFilesDir(), ContextPending.FILE), id, after);
          refreshCaches(after);
        }
      } catch (Exception ignored) {}
      boolean saved = ok;
      if (saved && !local && (isDestroyed() || isFinishing())) PendingQueue.flush(this);
      String current = !saved && local ? LocalStore.read(this, id) : "";
      Transcript parsed = saved ? new Transcript(after) : null;
      ui(() -> {
        saving = false;
        updateBar();
        if (!saved) {
          if (local) compareEdit(after, current);
          else new AlertDialog.Builder(this).setMessage("저장 대기열을 읽거나 쓸 수 없어 수정을 보류했어요. 기존 편집은 유지돼요.")
              .setPositiveButton("확인", null).show();
          return;
        }
        doc = parsed;
        if (doc.lengthMs > 0) totalMs = doc.lengthMs;
        refreshContextButton();
        updateBadge();
        find(term);
        if (roomTab == 1) renderBriefing();
        setResult(RESULT_OK);
        rows.notifyDataSetChanged();
        onSaved.run();
      });
    });
  }

  void updateHeaderTitle() {
    if (title == null) return;
    String when =
        new java.text.SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.KOREA).format(new Date(dateMs));
    // AI 추천 이름이면 제목의 이름 바로 뒤에 AI 마크를 붙인다(personRaw는 사진·배경 키로 그대로 유지).
    title.setText(AiBadge.titleWithBadge(this, person, when, personAi, AiBadge.TITLE_DP));
  }

  void openAliasSheet() {
    AliasSheet.show(this, personRaw, doc == null ? "" : doc.raw, this::applyAlias);
  }

  void applyAlias() {
    AliasRecommendations.Resolved res = AliasStore.resolve(this, personRaw);
    person = res.name;
    personAi = res.ai;
    updateHeaderTitle();
    rows.notifyDataSetChanged();
  }

  void profilePhotoSheet() {
    Sheet s = Sheet.open(this, "프로필 사진 변경", person + "에게만 적용돼요.");
    s.row(
        "사진 고르기",
        "갤러리에서 " + person + " 사진을 선택해요",
        null,
        0,
        () -> {
          if (profiles != null) profiles.pickFor(personRaw);
        });
    s.row(
        "기본 사진으로 되돌리기",
        "직접 지정한 사진을 지우고 연락처 사진이나 기본 아이콘을 보여요",
        null,
        0,
        () -> {
          if (profiles != null) profiles.resetFor(personRaw);
        });
  }

  void openPartnerCalls(String name) {
    startActivity(
        new Intent(this, InboxActivity.class)
            .putExtra("partner", Transcript.stripCallPrefix(name == null ? "" : name))
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP));
  }

  void chooseBackground() {
    if (backgrounds == null || personKey == null) return;
    boolean photo = backgrounds.isPhoto(personKey);
    int current = backgrounds.color(personKey);
    Sheet s = Sheet.open(this, "배경화면 변경", person + " 톡방에만 적용돼요");
    for (int i = 0; i < RoomBackgrounds.NAMES.length; i++) {
      final int index = i;
      boolean checked = !photo && current == RoomBackgrounds.PRESETS[i];
      s.row(
          (checked ? "✓  " : "") + RoomBackgrounds.NAMES[i],
          null,
          checked ? "사용 중" : null,
          YELLOW,
          () -> {
            backgrounds.setColor(personKey, RoomBackgrounds.PRESETS[index]);
            applyBackground();
          });
    }
    s.row(
        (photo ? "✓  " : "") + "갤러리에서 사진 선택",
        null,
        photo ? "사용 중" : null,
        YELLOW,
        this::pickBackgroundPhoto);
    s.row(
        "기본값으로 되돌리기",
        null,
        null,
        0,
        () -> {
          backgrounds.reset(personKey);
          applyBackground();
        });
  }

  // ───────────────────────── 빠진 대사 추가 ─────────────────────────

  void addMissedSheet() {
    if (doc == null || !loadedTranscript) {
      toast("대화를 불러오는 중이에요");
      return;
    }
    final Sheet s = Sheet.open(this, "빠진 대화", "녹음에는 있는데 대화에 빠진 말을 더해요.");
    final String[] who = {"상대"};
    LinearLayout chips = box(true);
    TextView me = Sheet.chip(this, "나", false);
    TextView other = Sheet.chip(this, "상대", true);
    LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, -2, 1);
    lp1.rightMargin = dp(6);
    chips.addView(me, lp1);
    chips.addView(other, new LinearLayout.LayoutParams(0, -2, 1));
    me.setOnClickListener(
        v -> {
          who[0] = "나";
          Sheet.styleChip(me, true);
          Sheet.styleChip(other, false);
        });
    other.setOnClickListener(
        v -> {
          who[0] = "상대";
          Sheet.styleChip(me, false);
          Sheet.styleChip(other, true);
        });
    s.add(chips, 8);
    final EditText stamp =
        s.field("시각 MM:SS (비워 두면 00:00)", InputType.TYPE_CLASS_TEXT, "");
    stamp.setSingleLine(true);
    s.add(stamp, 8);
    final EditText text =
        s.field("빠진 대사", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, "");
    text.setSingleLine(false);
    text.setMinLines(3);
    text.setMaxLines(8);
    text.setGravity(Gravity.TOP | Gravity.START);
    s.add(text, 10);
    s.button(
        "추가",
        true,
        () -> {
          String body = text.getText().toString().trim();
          if (body.isEmpty()) {
            toast("대사를 입력해 주세요");
            return;
          }
          long ms = Transcript.parseStamp(stamp.getText().toString());
          if (ms < 0) {
            toast("시각은 MM:SS 형식으로 적어 주세요");
            return;
          }
          String before = doc.raw;
          String after = Transcript.addLine(before, ms, who[0], body);
          if (after.equals(before)) {
            toast("대사를 입력해 주세요");
            return;
          }
          s.dismiss();
          applyLocal(before, after, () -> toast("대사를 추가했어요"));
        });
  }

  // ───────────────────────── 다시 정리 ─────────────────────────

  void retranscribeSheet() {
    if (isFinishing() || isDestroyed()) return;
    if (doc == null || !loadedTranscript) {
      toast("대화를 불러오는 중이에요");
      return;
    }
    Sheet s =
        Sheet.open(
            this, "다시 정리", "이 통화만 새로 만들어요. 결과는 바로 바뀌고 조용히 저장돼요.");
    if (local) s.caption("선택한 AI 서버로 이 녹음 파일만 전송돼요");
    s.row(
        "Gemini",
        EngineSettings.summary(EngineSettings.GEMINI),
        "무료",
        Sheet.MINT,
        () -> pickEngine(EngineSettings.GEMINI));
    s.row(
        "Groq",
        EngineSettings.summary(EngineSettings.GROQ),
        "무료",
        Sheet.MINT,
        () -> pickEngine(EngineSettings.GROQ));
    s.row(
        "Deepgram",
        EngineSettings.summary(EngineSettings.DEEPGRAM),
        "무료 체험",
        Sheet.YELLOW,
        () -> pickEngine(EngineSettings.DEEPGRAM));
    s.row(
        "ChatGPT",
        EngineSettings.summary(EngineSettings.OPENAI),
        "유료",
        Sheet.PILL_RED,
        () -> pickEngine(EngineSettings.OPENAI));
    s.row("직접 입력", "요약과 대사를 직접 적어 넣어요", "직접", Sheet.PILL_GRAY, this::manualSheet);
  }

  void pickEngine(String engine) {
    if (audio == null || audio.isEmpty()) {
      toast("연결된 녹음 파일이 없어 다시 정리할 수 없어요");
      return;
    }
    if (drive == null && !local) {
      toast("대화를 불러오는 중이에요");
      return;
    }
    Vault kv = new Vault(this);
    if (!AiKeys.has(kv, engine)) {
      missingKeySheet(engine);
      return;
    }
    if (!AiKeys.on(kv.p, engine)) {
      toast(EngineSettings.name(engine) + " 사용이 꺼져 있어요 · AI 대화 정리 설정에서 켜 주세요");
      return;
    }
    if (localRecording || NewCallPipeline.isLocalOnly(kv)) {
      confirmSend(engine, "녹음 파일", () -> runRetranscribe(engine, false, true));
    } else runRetranscribe(engine, false);
  }

  private void confirmSend(String engine, String data, Runnable send) {
    final String selected = id;
    new AlertDialog.Builder(this).setTitle("이 녹음만 외부로 보낼까요?")
        .setMessage(data + "을 " + EngineSettings.name(engine) + " 서버에 보내요. 자동 전송은 계속 꺼져 있어요.")
        .setNegativeButton("취소", null)
        .setPositiveButton("이번만 전송", (dialog, which) -> {
          if (selected.equals(id) && !LocalStore.deleted(this, selected)) send.run();
        }).show();
  }

  void missingKeySheet(String engine) {
    String name = EngineSettings.name(engine);
    Sheet s =
        Sheet.open(
            this,
            name + " 연결이 필요해요",
            "환경 설정의 AI 대화 정리 설정에서 키를 한 번만 넣어 주세요. 다른 엔진을 고르거나 직접 입력해도 돼요.");
    s.row(
        "AI 대화 정리 설정으로 가기",
        "환경 설정에서 키를 붙여넣고 저장해요",
        null,
        0,
        () -> startActivity(new Intent(this, MainActivity.class)));
    s.row("다른 엔진 고르기", null, null, 0, this::retranscribeSheet);
    s.row("직접 입력", "요약과 대사를 직접 적어요", null, 0, this::manualSheet);
  }

  // 같은 엔진 호출을 녹음 방의 '다시 정리'와 정지 직후 자동 전체 재전사(FullRetranscribe)가 함께 쓴다.
  // 결과는 기존 통일 형식(요약:…\n----\n[MM:SS] 화자: 대사). 실패·빈 결과면 예외를 던진다.
  static String transcribeFull(
      Context app,
      String engine,
      String key,
      String openaiModel,
      String person,
      File source,
      okhttp3.OkHttpClient http,
      boolean auto)
      throws Exception {
    long durationMs = Recordings.durationOf(source);
    if (FullRetranscribe.skipAutoForDuration(auto, durationMs))
      throw new IOException("short");
    if (source.length() > SpeechAudio.LIMIT)
      return SpeechAudio.parts(source, app.getCacheDir(),
          part -> transcribeFull(app, engine, key, openaiModel, person, part, http, false));
    PromptConfig cfg = PromptStore.get(app);
    String hint = VocabDict.hint(new Vault(app).p.getString(VocabDict.PREF, ""), person);
    String text;
    if (EngineSettings.GEMINI.equals(engine)) {
      text = new Gemini(http, key, cfg, hint).transcribe(new Vault(app), source);
    } else if (EngineSettings.GROQ.equals(engine)) {
      text = SpeechEngines.transcribeGroq(http, key, source);
    } else if (EngineSettings.DEEPGRAM.equals(engine)) {
      text = SpeechEngines.transcribeDeepgram(http, key, source);
    } else {
      text = SpeechEngines.transcribeOpenai(http, key, openaiModel, source, hint);
    }
    if (!Continuous.formatted(text)) throw new IOException("incomplete");
    // 자동·수동 모두 타임스탬프 환각 필터를 거친 결과만 돌려준다.
    return FullRetranscribe.filterTranscript(text, durationMs);
  }

  void runRetranscribe(String engine, boolean auto) {
    runRetranscribe(engine, auto, false);
  }

  private void runRetranscribe(String engine, boolean auto, boolean confirmed) {
    final String audioId = audio;
    final Drive d = drive;
    final boolean localRun = local;
    final String beforeRaw = doc.raw;
    final int startEdit = editSeq;
    final long startStamp = EditStamp.get(this, id);
    final String ownerNow = owner;
    final String engineName = EngineSettings.name(engine);
    final String key = AiKeys.get(new Vault(this), engine);
    if (key.isEmpty()) {
      missingKeySheet(engine);
      return;
    }
    final String openaiModel = Vault.MODELS[new Vault(this).p.getInt("model", 0)];
    final Context app = getApplicationContext();
    if (transcribing || (recording && !FullRetranscribe.RUNNING.add(id))) {
      updateTranscribeBanner();
      return;
    }
    transcribing = true;
    transcribingEngine = engineName;
    updateTranscribeBanner();
    toast(engineName + "로 다시 정리하고 있어요 · 잠시만 기다려 주세요");
    new Thread(
            () -> {
              File clip = null;
              try {
                if (EngineSettings.WHISPER.equals(engine)) throw new IOException("native");
                File source;
                if (localRun) {
                  source = new File(audioId == null ? "" : audioId);
                  if (!source.isFile()) throw new IOException("missing");
                } else {
                  JSONObject meta = d.meta(audioId);
                  String name = meta.optString("name", "call.m4a");
                  String ext =
                      name.contains(".") ? name.substring(name.lastIndexOf('.') + 1) : "m4a";
                  ext = ext.replaceAll("[^A-Za-z0-9]", "");
                  if (ext.isEmpty()) ext = "m4a";
                  // 고유한 임시 파일: 동시에 여러 전사를 돌려도 서로 덮어쓰지 않는다.
                  clip = File.createTempFile("retranscribe_", "." + ext, app.getCacheDir());
                  d.download(audioId, clip);
                  source = clip;
                }
                long durationMs = Recordings.durationOf(source);
                if (FullRetranscribe.skipAutoForDuration(auto, durationMs)) {
                  if (!isDestroyed())
                    runOnUiThread(
                        () -> {
                          if (!isDestroyed() && !isFinishing())
                            toast("3초 미만 녹음이라 자동 전사는 건너뛰었어요");
                        });
                  return;
                }
                String rawText =
                    transcribeFull(
                        app,
                        engine,
                        key,
                        openaiModel,
                        person,
                        source,
                        AiGuard.client(localRun ? Drive.HTTP : d.http, new Vault(app), engine, key,
                            confirmed && !auto, () -> !LocalStore.deleted(app, id)),
                        auto);
                if (durationMs <= 0) durationMs = Recordings.durationOf(source);
                String text = FullRetranscribe.filterTranscript(rawText, durationMs);
                if (FullRetranscribe.emptyAfterFilter(text)) {
                  if (!isDestroyed())
                    runOnUiThread(
                        () -> {
                          if (!isDestroyed() && !isFinishing())
                            toast("대사가 확인되지 않아 새 정리본을 저장하지 않았어요");
                        });
                  return;
                }
                final String result = text;
                // 전사가 도는 동안 사용자가 대화를 직접 고쳤다면 그 편집을 덮어쓰지 않는다.
                // 화면이 다시 만들어졌어도 EditStamp가 남아 있어 다른 화면의 편집도 잡아낸다.
                boolean editedWhileRunning =
                    editSeq != startEdit || EditStamp.get(app, id) != startStamp;
                if (!editedWhileRunning && localRun) {
                  String latest = LocalStore.read(app, id);
                  if (!latest.isEmpty() && !latest.equals(beforeRaw)) editedWhileRunning = true;
                }
                if (editedWhileRunning) {
                  if (!isDestroyed())
                    runOnUiThread(
                        () -> {
                          if (!isDestroyed() && !isFinishing())
                            toast("전사 중에 대화를 고쳐서 새 정리본은 덮어쓰지 않았어요");
                        });
                  return;
                }
                Vault vault = new Vault(app);
                if (localRun) {
                  // 최신 내용 확인과 저장을 한 잠금에서 처리한다. 그 사이 편집됐으면 덮어쓰지 않는다.
                  if (!LocalStore.saveIfUnchanged(app, id, beforeRaw, result)) {
                    if (!isDestroyed())
                      runOnUiThread(
                          () -> {
                            if (!isDestroyed() && !isFinishing())
                              toast("전사 중에 대화가 바뀌어 새 정리본을 저장하지 않았어요");
                          });
                    return;
                  }
                  TempUpgradePolicy.clear(vault.p, id);
                  refreshCaches(result);
                } else {
                  if (PendingQueue.blocksWrite(app, ownerNow, id)
                      || EditStamp.get(app, id) != startStamp) {
                    if (!isDestroyed())
                      runOnUiThread(
                          () -> {
                            if (!isDestroyed() && !isFinishing())
                              toast("전사 중에 대화를 고쳐서 새 정리본은 덮어쓰지 않았어요");
                          });
                    return;
                  }
                  if (!PendingQueue.mark(app, ownerNow, id, beforeRaw, result)) {
                    if (!isDestroyed())
                      runOnUiThread(
                          () -> {
                            if (!isDestroyed() && !isFinishing())
                              toast("다시 정리 결과를 저장하지 못했어요 · 저장 공간 확인");
                          });
                    return;
                  }
                  EditStamp.bump(app, id);
                  refreshCaches(result);
                  TempUpgradePolicy.clear(vault.p, id);
                }
                if (isDestroyed() || isFinishing()) {
                  if (!localRun) PendingQueue.flush(app);
                } else {
                  runOnUiThread(
                      () -> {
                        if (isDestroyed() || isFinishing()) return;
                        if (selfEdit) {
                          selfEdit = false;
                          editBanner.setVisibility(View.GONE);
                          menuButton.setVisibility(View.VISIBLE);
                        }
                        doc = new Transcript(result);
                        if (doc.lengthMs > 0) totalMs = doc.lengthMs;
                        updateBadge();
                        find(term);
                        rows.notifyDataSetChanged();
                        setResult(RESULT_OK);
                        if (roomTab == 1) renderBriefing();
                        toast(Gemini.partial(result) ? "부분 전사만 저장됐어요 · 원음을 확인해 주세요" : "다시 정리했어요");
                      });
                }
              } catch (Exception e) {
                final String msg = SpeechEngines.explain(e);
                if (!isDestroyed())
                  runOnUiThread(
                      () -> {
                        if (!isDestroyed() && !isFinishing()) toast(engineName + " 다시 정리 실패 · " + msg);
                      });
              } finally {
                if (recording) FullRetranscribe.RUNNING.remove(id);
                if (clip != null) clip.delete();
                runOnUiThread(
                    () -> {
                      if (!isDestroyed() && !isFinishing()) endTranscribe();
                    });
              }
            })
        .start();
  }

  void manualSheet() {
    final String before = doc.raw;
    final Sheet s =
        Sheet.open(
            this,
            "직접 입력",
            "요약과 대사를 직접 적어요. [00:05] 나: 대사 형식이 아니어도 알아서 맞춰요.");
    final EditText sum = s.field("요약 (한 줄)", InputType.TYPE_CLASS_TEXT, doc.summary);
    sum.setSingleLine(true);
    s.add(sum, 8);
    final EditText body =
        s.field(
            "[00:05] 나: 여보세요",
            InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE,
            Transcript.dialogue(doc));
    body.setSingleLine(false);
    body.setMinLines(6);
    body.setMaxLines(14);
    body.setGravity(Gravity.TOP | Gravity.START);
    body.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
    s.add(body, 10);
    s.button(
        "저장",
        true,
        () -> {
          String raw = SpeechEngines.manualEdit(before, sum.getText().toString(), body.getText().toString());
          if (raw.isEmpty()) {
            toast("대사를 한 줄 이상 적어 주세요");
            return;
          }
          if (raw.equals(before)) {
            toast("바뀐 내용이 없어요");
            return;
          }
          applyLocal(before, raw, s::dismiss);
        });
  }

  // ───────────────────────── load / search / playback ─────────────────────────

  void find(String q) {
    term = q;
    hits.clear();
    cursor = -1;
    for (int i = 0; i < doc.lines.size(); i++)
      for (int offset : Transcript.offsets(doc.lines.get(i).body, q))
        hits.add(new int[] {i, offset});
    move(1);
  }

  void move(int delta) {
    if (!hits.isEmpty()) {
      cursor = Math.floorMod(cursor + delta, hits.size());
      list.setSelectionFromTop(listPos(hits.get(cursor)[0]), dp(24));
    }
    counter.setText("  " + (cursor + 1) + "/" + hits.size());
    rows.notifyDataSetChanged();
  }

  int listPos(int index) {
    return index + (list != null ? list.getHeaderViewsCount() : 0);
  }

  // Reads the recording length before playback when the transcript header has no 길이 line.
  void probeLength() {
    if (audio.isEmpty() || totalMs > 0 || probeTried) return;
    if (drive == null && (localPath == null || !new File(localPath).isFile())) return;
    probeTried = true;
    final Drive d = drive;
    final String clip = audio;
    final long bytes = getIntent().getLongExtra("size", 0);
    worker.execute(
        () -> {
          long found = -1;
          Stream source = null;
          MediaMetadataRetriever retriever = new MediaMetadataRetriever();
          try {
            String path = localPath;
            if (path != null && new File(path).isFile()) {
              retriever.setDataSource(path);
            } else {
              source = new Stream(d, clip, bytes);
              retriever.setDataSource(source);
            }
            String value = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (value != null) found = Long.parseLong(value);
          } catch (Exception ignored) {
          } finally {
            try {
              retriever.release();
            } catch (Exception ignored) {
            }
            if (source != null) source.close();
          }
          final long length = found;
          if (length <= 0) return;
          ui(
              () -> {
                if (totalMs <= 0) totalMs = length;
                updateBadge();
                if (!ready) display(0);
              });
        });
  }

  void updateBadge() {
    if (badge == null) return;
    String when =
        dateMs > 0
            ? new java.text.SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.KOREA)
                .format(new Date(dateMs))
            : "";
    long length = totalMs > 0 ? totalMs : doc.lengthMs;
    badge.setText(Transcript.badge(when, length));
    applyRoomTabsVisibility();
  }

  void flipSpeakers() {
    if (!loadedTranscript) {
      toast("대화를 불러오는 중이에요");
      return;
    }
    if (doc.lines.isEmpty()) {
      toast("바꿀 화자가 없어요");
      return;
    }
    if (draft != null) cancelEdit();
    flipAll();
  }

  void flipAll() {
    String before = doc.raw;
    String after = Transcript.swapSpeakers(before);
    if (after.equals(before)) {
      toast("바꿀 화자 표시가 없어요");
      return;
    }
    applyLocal(before, after, () -> toast("화자를 뒤집었어요 · 다시 누르면 되돌려요"));
  }

  // 빠른 로딩으로 미리 받아 둔 전사(영구 저장소 → 예전 cacheDir). 없으면 null.
  String cachedTranscript() {
    try {
      String v = version;
      if (!TranscriptStore.validVersion(v)) {
        List<InboxCache.Item> items =
            InboxCache.load(new File(getFilesDir(), "inbox_cache.json"), owner == null ? "" : owner);
        for (InboxCache.Item it : items) {
          if (it != null && id != null && id.equals(it.id)) {
            v = it.version;
            break;
          }
        }
      }
      if (!TranscriptStore.validVersion(v)) return null;
      return TranscriptStore.read(getFilesDir(), getCacheDir(), v);
    } catch (Exception e) {
      return null;
    }
  }

  // Keeps the inbox list cache and its preview file in step with the edited transcript right away.
  // 로컬 저장은 호출부(applyLocal·runRetranscribe)에서 한 번만 한다.
  void refreshCaches(String raw) {
    if (local) return;
    try {
      byte[] bytes = raw.getBytes(java.nio.charset.StandardCharsets.UTF_8);
      String newVersion =
          Vault.hex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
      // 빠른 로딩 ON이면 영구 저장소(filesDir/transcripts), OFF면 기존 cacheDir에 저장한다.
      // 알고 있던 이전 버전 미리보기는 새 버전 저장에 성공하면 바로 지운다.
      if (FastLoad.replacePreview(this, new Vault(this), version, newVersion, bytes))
        version = newVersion;
      Transcript parsed = new Transcript(raw);
      if (owner != null && !owner.isEmpty())
        InboxCache.update(
            new File(getFilesDir(), "inbox_cache.json"),
            owner,
            id,
            newVersion,
            System.currentTimeMillis(),
            parsed.summary,
            Transcript.preview(raw, ""));
    } catch (Exception ignored) {
    }
  }

  void pickBackgroundPhoto() {
    try {
      startActivityForResult(
          new Intent(Intent.ACTION_GET_CONTENT)
              .setType("image/*")
              .addCategory(Intent.CATEGORY_OPENABLE),
          BG_PICK);
    } catch (android.content.ActivityNotFoundException e) {
      toast("사진 선택 앱을 찾을 수 없어요");
    }
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request == CAL_INSERT) {
      String key = pendingCalendarKey;
      pendingCalendarKey = null;
      if (result == RESULT_OK && key != null && !key.isEmpty()) {
        CalendarStore.setStatus(this, key, CalendarStoreData.STATUS_REGISTERED, 0, "");
        CalendarBridge.cancelNotice(this, key);
        toast("캘린더에 등록했어요 · 캘린더 앱에서 확인해 보세요");
        if (roomTab == 1) renderBriefing();
      }
      return;
    }
    if (request != BG_PICK) return;
    if (result != RESULT_OK || data == null || data.getData() == null) return;
    Uri uri = data.getData();
    if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
      toast("사진 선택기에서 이미지를 선택해 주세요");
      return;
    }
    final ProfileKey who = personKey;
    final RoomBackgrounds store = backgrounds;
    worker.execute(
        () -> {
          try {
            Bitmap bitmap = RoomBackgrounds.decode(this, uri, 1280);
            store.savePhoto(who, bitmap);
            ui(
                () -> {
                  applyBackground();
                });
          } catch (Exception | OutOfMemoryError e) {
            toast("배경 사진을 불러올 수 없어요");
          }
        });
  }

  void applyBackground() {
    if (page == null || backgrounds == null || personKey == null) return;
    if (recording) {
      applyRecordingLook();
      return;
    }
    boolean photo = backgrounds.isPhoto(personKey);
    int base = backgrounds.color(personKey);
    if (photo) {
      Bitmap bitmap = BitmapFactory.decodeFile(backgrounds.photo(personKey).getPath());
      if (bitmap != null) page.setBackground(new RoomBackgrounds.Cover(bitmap));
      else {
        page.setBackgroundColor(base);
        photo = false;
      }
    } else {
      page.setBackgroundColor(base);
    }
    style = RoomStyle.of(base, photo);
    darkBg = style.dark;
    android.content.res.ColorStateList tint =
        android.content.res.ColorStateList.valueOf(style.headerText);
    for (int i = 0; i < bar.getChildCount(); i++) {
      View child = bar.getChildAt(i);
      if (!(child instanceof TextView)) continue;
      TextView text = (TextView) child;
      text.setTextColor(style.headerText);
      text.setCompoundDrawableTintList(tint);
    }
    bar.setBackgroundColor(style.headerBar);
    getWindow().setStatusBarColor(style.statusBar);
    getWindow().setNavigationBarColor(style.bg);
    int flags = getWindow().getDecorView().getSystemUiVisibility();
    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
    if (!darkBg) {
      flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
      flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
    }
    getWindow().getDecorView().setSystemUiVisibility(flags);
    stampColor = style.stamp;
    // 하단 재생 바·시크바·대화 위 배지
    if (playerBar != null) playerBar.setBackgroundColor(style.playerBar);
    if (play != null) play.setTextColor(style.playerText);
    if (time != null) time.setTextColor(style.playerText);
    if (counter != null) counter.setTextColor(style.stamp);
    if (prevButton != null) prevButton.setTextColor(style.stamp);
    if (nextButton != null) nextButton.setTextColor(style.stamp);
    if (seek != null) {
      android.content.res.ColorStateList on =
          android.content.res.ColorStateList.valueOf(style.seekTint);
      seek.setProgressTintList(on);
      seek.setThumbTintList(on);
      seek.setProgressBackgroundTintList(
          android.content.res.ColorStateList.valueOf(style.seekTrack));
    }
    if (badge != null) {
      badge.setTextColor(style.badgeText);
      badge.setBackground(shape(style.badgeBg, 16));
    }
    // 대화 검색 입력칸
    if (query != null) {
      query.setTextColor(style.otherText);
      query.setHintTextColor(style.stamp);
      query.setBackground(shape(style.editorField, 12));
    }
    // 하단 말풍선 편집 패널
    if (editorPanel != null) editorPanel.setBackgroundColor(style.editorPanel);
    if (input != null) {
      input.setTextColor(style.editorText);
      input.setHintTextColor(style.editorHint);
      input.setBackground(shape(style.editorField, 22));
    }
    if (speaker != null) speaker.setTextColor(style.editorText);
    if (preview != null) preview.setTextColor(style.editorHint);
    if (cancel != null) cancel.setTextColor(style.editorText);
    if (copy != null) {
      copy.setTextColor(style.chipText);
      copy.setBackground(shape(style.chipBg, 16));
    }
    if (draft != null || send != null) updateBar();
    if (rows != null) rows.notifyDataSetChanged();
  }

  // ───────────────────────── bubble text editor ─────────────────────────

  boolean selfEdit, selfEditChanged;
  LinearLayout editBanner;
  BubbleEdit draft;
  LinearLayout banner;
  TextView preview, speaker, cancel, copy, swap;
  EditText input;
  ImageButton send;
  LinearLayout playerBar, editorPanel;
  TextView prevButton, nextButton;

  TextView chip(LinearLayout parent, String label, Runnable run) {
    TextView button = label(parent, label, 13, style.chipText, true);
    button.setGravity(Gravity.CENTER);
    button.setPadding(dp(10), dp(6), dp(10), dp(6));
    button.setBackground(shape(style.chipBg, 16));
    button.setOnClickListener(v -> run.run());
    return button;
  }

  void buildEditor() {
    LinearLayout panel = box(false);
    editorPanel = panel;
    panel.setBackgroundColor(style.editorPanel);
    page.addView(panel);
    banner = box(true);
    banner.setPadding(dp(13), dp(7), 0, dp(2));
    panel.addView(banner);
    LinearLayout details = box(false);
    banner.addView(details);
    expand(details);
    speaker = label(details, "", 12, INK, true);
    speaker.setSingleLine();
    preview = label(details, "", 13, MUTED, false);
    preview.setSingleLine();
    preview.setEllipsize(TextUtils.TruncateAt.END);
    swap =
        chip(
            banner,
            "화자 변경",
            () -> {
              if (draft == null) return;
              draft.swapped = !draft.swapped;
              updateBar();
            });
    View gap = new View(this);
    banner.addView(gap, new LinearLayout.LayoutParams(dp(5), 1));
    copy =
        chip(
            banner,
            "복사",
            () -> {
              if (draft == null) return;
              getSystemService(android.content.ClipboardManager.class)
                  .setPrimaryClip(ClipData.newPlainText("대화", draft.text));
              if (Build.VERSION.SDK_INT < 33) toast("복사했어요");
            });
    cancel = action(banner, "×", "수정 취소", this::cancelEdit);
    cancel.setTextSize(25);
    LinearLayout compose = box(true);
    panel.addView(compose);
    compose.setPadding(dp(10), dp(7), dp(8), dp(8));
    input = new EditText(this);
    input.setHint("말풍선을 길게 눌러 내용을 수정하세요");
    input.setHintTextColor(style.editorHint);
    input.setTextColor(style.editorText);
    input.setTextSize(14);
    input.setInputType(
        InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
    input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
    input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    input.setMinHeight(dp(44));
    input.setMaxLines(4);
    input.setBackground(shape(style.editorField, 22));
    input.setPadding(dp(14), dp(10), dp(12), dp(10));
    compose.addView(input);
    expand(input);
    send = new ImageButton(this);
    send.setImageResource(R.drawable.send_edit);
    send.setContentDescription("전송 · 수정한 대화를 저장");
    LinearLayout.LayoutParams sendSize = new LinearLayout.LayoutParams(dp(44), dp(44));
    sendSize.leftMargin = dp(7);
    compose.addView(send, sendSize);
    send.setOnClickListener(v -> submit());
    input.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          public void onTextChanged(CharSequence s, int start, int before, int count) {}

          public void afterTextChanged(Editable s) {
            if (draft != null) {
              draft.text = s.toString();
              updateBar();
            }
          }
        });
    updateBar();
  }

  void updateBar() {
    boolean editing = draft != null;
    banner.setVisibility(editing ? View.VISIBLE : View.GONE);
    input.setEnabled(editing && !saving);
    input.setMaxLines(editing ? 4 : 1);
    boolean active = editing && !saving && draft.valid();
    send.setEnabled(active);
    send.setBackground(shape(active ? style.chipOnBg : style.disabledBg, 22));
    send.setImageAlpha(active ? 255 : 90);
    cancel.setEnabled(!saving);
    swap.setEnabled(!saving);
    if (editing) {
      speaker.setText("수정 중 · " + draft.speaker() + "  " + draft.line.stamp);
      preview.setText(draft.line.body);
      boolean sw = draft.swapped;
      swap.setTextColor(sw ? style.chipOnText : style.chipText);
      swap.setBackground(shape(sw ? style.chipOnBg : style.chipBg, 16));
      swap.setContentDescription("화자 바꾸기 · 현재 " + draft.speaker());
    }
  }

  void beginEdit(int index) {
    if (doc == null || index < 0 || index >= doc.lines.size() || saving) return;
    BubbleEdit target = new BubbleEdit(doc, index);
    if (draft != null && index == draft.index) {
      focusDraft();
      return;
    }
    if (draft != null && draft.dirty()) {
      new AlertDialog.Builder(this)
          .setTitle("다른 대사를 수정할까요?")
          .setMessage("지금 입력한 수정 내용은 사라져요.")
          .setNegativeButton("계속 편집", null)
          .setPositiveButton("전환", (d, n) -> {
            int at = BubbleEdit.locate(doc, target);
            if (at < 0 || saving) { toast("대화가 바뀌었어요. 다시 선택해 주세요"); return; }
            openDraft(new BubbleEdit(doc, at));
          })
          .show();
      return;
    }
    openDraft(target);
  }

  void openDraft(BubbleEdit selected) {
    draft = selected;
    input.setText(selected.text);
    input.setSelection(input.length());
    updateBar();
    rows.notifyDataSetChanged();
    focusDraft();
  }

  void focusDraft() {
    input.requestFocus();
    input.post(
        () -> {
          if (draft == null || !input.hasFocus()) return;
          getSystemService(android.view.inputmethod.InputMethodManager.class)
              .showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
          list.setSelectionFromTop(listPos(draft.index), dp(8));
        });
  }

  void cancelEdit() {
    draft = null;
    getSystemService(android.view.inputmethod.InputMethodManager.class)
        .hideSoftInputFromWindow(input.getWindowToken(), 0);
    input.clearFocus();
    input.setText("");
    updateBar();
    rows.notifyDataSetChanged();
  }

  // 저장이 끝난 뒤에만 입력을 비운다.
  void submit() {
    if (draft == null || !draft.valid() || saving) return;
    final BubbleEdit selected = draft;
    if (!local) { submitAgainst(selected, doc); return; }
    saving = true;
    updateBar();
    edits.execute(() -> {
      Transcript latest = new Transcript(LocalStore.read(this, id));
      ui(() -> {
        saving = false;
        updateBar();
        if (draft == selected) submitAgainst(selected, latest);
      });
    });
  }

  private void submitAgainst(BubbleEdit selected, Transcript latest) {
    String before = selected.source.raw;
    String next;
    int targetIndex = selected.index;
    if (!before.equals(latest.raw)) {
      // 편집 중에 다른 대사가 추가되는 등 문서가 바뀌었다: 같은 말풍선을 현재 문서에서 다시 찾는다.
      int at = BubbleEdit.locate(latest, selected);
      if (at < 0) {
        compareEdit(selected.next(), latest.raw);
        return;
      }
      BubbleEdit rebased = new BubbleEdit(latest, at);
      rebased.swapped = selected.swapped;
      rebased.text = selected.text;
      if (!rebased.valid()) return;
      before = latest.raw;
      next = rebased.next();
      targetIndex = at;
    } else {
      next = selected.next();
    }
    final int at = targetIndex;
    applyLocal(before, next, () -> {
      cancelEdit();
      if (at >= 0 && at < doc.lines.size()) list.setSelectionFromTop(listPos(at), dp(8));
      toast("수정했어요");
    });
  }

  @Override
  public void finish() {
    if (saving) { toast("저장 중이에요"); return; }
    if (selfEdit) {
      exitSelfEdit();
      return;
    }
    if (draft != null && draft.dirty()) {
      new AlertDialog.Builder(this)
          .setTitle("수정을 취소하고 나갈까요?")
          .setMessage("전송하지 않은 내용은 저장되지 않아요.")
          .setNegativeButton("계속 편집", null)
          .setPositiveButton(
              "나가기",
              (d, n) -> {
                cancelEdit();
                finish();
              })
          .show();
      return;
    }
    PendingQueue.flush(this);
    super.finish();
  }

  // ───────────────────────── AI 교정 제안 확인 ─────────────────────────

  void checkContextPending() {
    if (isFinishing() || isDestroyed() || doc == null) return;
    List<ContextPending.Item> items = pendingContextItems();
    refreshContextButton();
    if (items.isEmpty()) return;
    showContextPendingSheet(items);
  }

  List<ContextPending.Item> pendingContextItems() {
    if (id == null) return Collections.emptyList();
    return ContextPending.forCall(new File(getFilesDir(), ContextPending.FILE), id);
  }

  // 처리 안 된 제안이 남아 있는 동안 상단 바의 '교정 제안 N' 버튼을 보여 주고, 0건이면 즉시 숨긴다.
  void refreshContextButton() {
    if (contextBarButton == null || doc == null) return;
    int count = pendingContextItems().size();
    if (count <= 0) {
      contextBarButton.setVisibility(View.GONE);
      return;
    }
    contextBarLabel.setText("교정 제안 " + count);
    contextBarButton.setContentDescription("AI 대화 정리 제안 " + count + "건 다시 열기");
    contextBarButton.setVisibility(View.VISIBLE);
  }

  // 상단 버튼·≡ 메뉴에서 제안 시트를 다시 연다.
  void openContextPendingSheet() {
    if (doc == null || isFinishing() || isDestroyed()) return;
    List<ContextPending.Item> items = pendingContextItems();
    refreshContextButton();
    if (items.isEmpty()) return;
    showContextPendingSheet(items);
  }

  // ≡ 메뉴에 남은 제안 수만큼 재열기 항목을 추가한다(남은 제안이 없으면 생략).
  void addContextPendingMenuRow(Sheet s) {
    int count = pendingContextItems().size();
    if (count <= 0) return;
    s.row(
        "AI 대화 정리 제안 (" + count + "건)",
        "확인을 기다리는 제안을 다시 열어 적용하거나 넘겨요",
        "확인 필요",
        Sheet.YELLOW,
        this::openContextPendingSheet);
  }

  void showContextPendingSheet(final List<ContextPending.Item> items) {
    if (items == null || items.isEmpty() || isFinishing() || isDestroyed()) return;
    refreshContextButton();
    final Sheet s = Sheet.open(this, "AI 대화 정리 제안", "확실하지 않은 표현은 확인을 받은 뒤 바꿔요.");
    // 시트를 어떻게 닫았든(적용·넘기기·바깥 터치·뒤로) 상단 버튼을 다시 맞추고 미리듣기를 멈춘다.
    s.dialog.setOnDismissListener(
        d -> {
          refreshContextButton();
          stopContextPreview();
        });
    final String raw = doc == null ? "" : doc.raw;
    for (ContextPending.Item it : items) {
      final ContextPending.Item item = it;
      String label = "AI 추천 · " + shorten(it.after, 24);
      String desc = "원문: " + shorten(it.before, 34) + (it.reason.isEmpty() ? "" : " · " + it.reason);
      List<String> actionTexts = new ArrayList<>();
      List<Runnable> actions = new ArrayList<>();
      // 짧은 단어·구절 제안처럼 before/after에 [MM:SS]가 없어도 전사문 본문에서 그 구절이 나온 줄의 시각을 찾는다.
      String previewText = ContextPending.previewButtonText(it.before, it.after, raw);
      if (previewText != null) {
        final long previewFrom = ContextPending.previewStartMs(it.before, it.after, raw);
        actionTexts.add(previewText);
        actions.add(() -> previewContextSegment(previewFrom));
      }
      actionTexts.add("직접 입력");
      actions.add(
          () -> {
            s.dismiss();
            showContextCustomDialog(item);
          });
      actionTexts.add("적용");
      actions.add(
          () -> {
            s.dismiss();
            applyContextSuggestion(item);
          });
      // 행 자체를 누르면 기존처럼 AI 추천을 그대로 적용한다.
      s.rowWithActions(
          label,
          desc,
          "확인 필요",
          Sheet.YELLOW,
          actionTexts.toArray(new String[0]),
          actions.toArray(new Runnable[0]),
          () -> applyContextSuggestion(item));
    }
    s.row(
        "모두 넘기기",
        "이 제안들을 버려요",
        null,
        0,
        () -> {
          ContextPending.removeCall(new File(getFilesDir(), ContextPending.FILE), id);
          refreshContextButton();
          toast("제안을 넘겼어요");
        });
  }

  void applyContextSuggestion(ContextPending.Item it) {
    chooseCorrection(it, it.after, false);
  }

  private void chooseCorrection(ContextPending.Item it, String word, boolean custom) {
    String raw = doc == null ? "" : doc.raw;
    List<Integer> hits = ContextCorrect.positions(raw, it.before);
    if (hits.isEmpty()) {
      ContextPending.remove(new File(getFilesDir(), ContextPending.FILE), id, it.before);
      toast("원문이 바뀌어서 이 제안을 넘겼어요");
      checkContextPending();
      return;
    }
    if (hits.size() == 1) {
      saveCorrection(it, raw, hits.get(0), word, custom);
      return;
    }
    String[] choices = new String[hits.size()];
    for (int n = 0; n < choices.length; n++) {
      int at = hits.get(n), end = at + it.before.length();
      choices[n] = (n + 1) + ". " + raw.substring(Math.max(0, at - 32), at) + "【" + it.before
          + "】" + raw.substring(end, Math.min(raw.length(), end + 32));
    }
    new AlertDialog.Builder(this).setTitle("고칠 위치를 선택해 주세요")
        .setItems(choices, (dialog, which) -> saveCorrection(it, raw, hits.get(which), word, custom))
        .setNegativeButton("취소", null).show();
  }

  private void saveCorrection(ContextPending.Item it, String raw, int at, String word, boolean custom) {
    if (doc == null || !raw.equals(doc.raw)) { toast("대화가 바뀌었어요. 다시 선택해 주세요"); return; }
    String next = ContextCorrect.replaceAt(raw, it.before, word, at);
    applyLocal(raw, next, () -> {
      ContextPending.remove(new File(getFilesDir(), ContextPending.FILE), id, it.before);
      if (custom) { refreshContextButton(); offerVocabAdd(word); }
      else checkContextPending();
    });
  }

  // '직접 입력' 대화상자: 원문과 AI 추천을 보여 주고, 입력칸(초기값 AI 추천)에
  // 실제 문구를 직접 받아 적용한다. 빈칸이나 원문과 똑같은 값은 적용하지 않는다.
  void showContextCustomDialog(final ContextPending.Item it) {
    if (it == null || isFinishing() || isDestroyed()) return;
    LinearLayout box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(dp(22), dp(8), dp(22), dp(4));
    TextView orig = new TextView(this);
    orig.setText("원문\n" + it.before);
    orig.setTextSize(13);
    orig.setTextColor(theme.sub);
    orig.setLineSpacing(dp(2), 1f);
    box.addView(orig, new LinearLayout.LayoutParams(-1, -2));
    TextView rec = new TextView(this);
    rec.setText("AI 추천\n" + it.after);
    rec.setTextSize(13);
    rec.setTextColor(theme.sub);
    rec.setLineSpacing(dp(2), 1f);
    LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(-1, -2);
    rl.topMargin = dp(8);
    box.addView(rec, rl);
    final EditText input = new EditText(this);
    input.setText(it.after);
    input.setHint("바꿀 문구를 직접 입력하세요");
    input.setHintTextColor(theme.sub);
    input.setTextColor(theme.ink);
    input.setTextSize(16);
    input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
    input.setSingleLine(false);
    input.setMinLines(1);
    input.setMaxLines(4);
    input.setGravity(Gravity.TOP | Gravity.START);
    input.setBackground(shape(theme.field, 12));
    input.setPadding(dp(14), dp(12), dp(14), dp(12));
    input.setContentDescription("직접 입력할 문구");
    LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(-1, -2);
    il.topMargin = dp(12);
    box.addView(input, il);
    final TextView hint = new TextView(this);
    hint.setText("입력칸을 고쳐 실제 문구로 바꿔 주세요 · 빈칸이나 원문 그대로는 적용되지 않아요");
    hint.setTextSize(12);
    hint.setTextColor(theme.sub);
    hint.setLineSpacing(dp(2), 1f);
    LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, -2);
    hl.topMargin = dp(8);
    box.addView(hint, hl);

    final AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("직접 입력")
            .setView(box)
            .setNegativeButton("취소", null)
            .setPositiveButton("적용", null)
            .create();
    dialog.show();
    dialog
        .getButton(AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(
            v -> {
              String word =
                  ContextCorrect.customReplacement(it.before, input.getText().toString());
              if (word.isEmpty()) {
                // 토스트 없이 같은 대화상자 안에서 이유를 바로 보여 준다(빈칸·원문 그대로는 적용 방지).
                hint.setText("빈칸이거나 원문과 똑같아서 적용할 수 없어요 · 다른 문구를 입력해 주세요");
                hint.setTextColor(theme.ink);
                return;
              }
              dialog.dismiss();
              applyContextCustom(it, word);
            });
    input.requestFocus();
    input.post(input::selectAll);
    try {
      Window w = dialog.getWindow();
      if (w != null)
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
    } catch (Exception ignored) {
    }
  }

  // '직접 입력'으로 바꾼 문구를 대화 본문에 반영하고, 입력한 단어를 자주 쓰는 단어에 등록할지 묻는다.
  void applyContextCustom(ContextPending.Item it, String userWord) {
    chooseCorrection(it, userWord, true);
  }

  // 직접 입력한 단어가 아직 '자주 쓰는 단어'에 없고 한도 안이면 등록할지 묻는다.
  // 질문이 끝나면(네·아니오·취소 모두) 남은 제안 시트를 이어서 연다.
  void offerVocabAdd(String word) {
    Vault kv = new Vault(this);
    String csv = kv.p.getString(VocabDict.PREF, "");
    if (!VocabDict.canAdd(csv, word)) {
      continueContextCustom();
      return;
    }
    final String target = VocabDict.normalize(word);
    AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("자주 쓰는 단어")
            .setMessage("자주 쓰는 단어에도 등록하겠습니까?\n\n· " + target)
            .setNegativeButton("아니오", null)
            .setPositiveButton("네", (d, w) -> addVocabWord(target))
            .create();
    dialog.setOnDismissListener(d -> continueContextCustom());
    dialog.show();
  }

  // '네'를 눌렀을 때만 VocabDict.PREF(자주 쓰는 단어, VocabBoard와 같은 vault prefs)에 저장한다.
  void addVocabWord(String word) {
    Vault kv = new Vault(this);
    String csv = kv.p.getString(VocabDict.PREF, "");
    String next = VocabDict.addWord(csv, word);
    if (!next.equals(VocabDict.clean(csv))) {
      kv.p.edit().putString(VocabDict.PREF, next).apply();
      toast("자주 쓰는 단어에 추가했어요");
    } else {
      toast("자주 쓰는 단어에 추가하지 못했어요");
    }
  }

  // 직접 입력 교정 뒤: 상단 버튼을 맞추고 남은 제안이 있으면 시트를 다시 연다.
  void continueContextCustom() {
    if (isFinishing() || isDestroyed()) return;
    refreshContextButton();
    List<ContextPending.Item> left = pendingContextItems();
    if (!left.isEmpty()) showContextPendingSheet(left);
  }

  static String shorten(String s, int max) {
    if (s == null) return "";
    String t = s.replace('\n', ' ').trim();
    return t.length() <= max ? t : t.substring(0, max) + "…";
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (!recording) AliasStore.preload(this, this::applyAlias);
    if (recording) {
      Recorder.addListener(fieldListener);
      syncFieldProgress();
    }
    KeyOverlay.offerClipboardKey(this);
    refreshContextButton();
    // 알림에서 등록·삭제한 결과가 브리핑 탭 약속 카드에 바로 반영되게 한다.
    if (roomTab == 1) renderBriefing();
  }

  // 교정 알림으로 다른 통화를 열 때 기존 화면이 재사용되면 새 통화로 다시 시작한다.
  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    if (intent == null) return;
    String nextId = intent.getStringExtra("id");
    if (nextId != null && !nextId.equals(id)) {
      setIntent(intent);
      finish();
      startActivity(intent);
    }
  }

  // ───────────────────────── audio playback ─────────────────────────

  void display(int ms) {
    long total = ready && seek.getMax() > 0 ? seek.getMax() : totalMs;
    time.setText(Transcript.clock(ms) + " / " + (total > 0 ? Transcript.clock(total) : "--:--"));
  }

  final Runnable tick =
      new Runnable() {
        public void run() {
          if (!ready || player == null || !player.isPlaying() || !playbackVisible) return;
          if (!drag) {
            int pos = player.getCurrentPosition();
            if (previewEnd > 0 && pos >= previewEnd) {
              // 미리듣기 10초가 지나면 자동으로 멈춘다(같은 버튼을 다시 누르면 처음부터 다시 듣기).
              previewStart = -1;
              previewEnd = -1;
              player.pause();
              handler.removeCallbacks(this);
              seek.setProgress(pos);
              display(pos);
              play.setText("▶");
              return;
            }
            seek.setProgress(pos);
            display(pos);
          }
          handler.postDelayed(this, 400);
        }
      };

  Stream stream;

  boolean start(long ms) {
    previewStart = -1;
    previewEnd = -1;
    if (drive == null && (localPath == null || !new File(localPath).isFile())) return false;
    if (audio.isEmpty()) {
      toast("일치하는 녹음을 하나로 확인할 수 없어요");
      return false;
    }
    if (ms >= 0) pending = ms;
    autoplay = true;
    if (ready) {
      resumeAudio();
      return true;
    }
    if (player != null) return true;
    time.setText("연결 중… / " + (totalMs > 0 ? Transcript.clock(totalMs) : "--:--"));
    player = new MediaPlayer();
    try {
      player.setAudioAttributes(
          new AudioAttributes.Builder()
              .setUsage(AudioAttributes.USAGE_MEDIA)
              .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
              .build());
      player.setOnErrorListener(
          (mp, w, x) -> {
            fail();
            return true;
          });
      player.setOnPreparedListener(
          mp -> {
            if (mp != player) return;
            ready = true;
            seek.setMax(mp.getDuration());
            seek.setEnabled(true);
            if (mp.getDuration() > 0) {
              totalMs = mp.getDuration();
              updateBadge();
            }
            if (autoplay) resumeAudio();
            else display(0);
          });
      player.setOnCompletionListener(
          mp -> {
            handler.removeCallbacks(tick);
            play.setText("▶");
            previewStart = -1;
            previewEnd = -1;
            pending = 0;
          });
      boolean playingLocal = false;
      String path = localPath;
      if (path != null && new File(path).isFile()) {
        try {
          player.setDataSource(path);
          playingLocal = true;
        } catch (Exception ex) {
          localPath = null;
        }
      }
      if (!playingLocal) {
        if (drive == null) {
          fail();
          return false;
        }
        stream = new Stream(drive, audio, getIntent().getLongExtra("size", 0));
        player.setDataSource(stream);
      }
      player.prepareAsync();
      return true;
    } catch (Exception ex) {
      fail();
      return false;
    }
  }

  // AI 대화 정리 제안의 ▶ 듣기: 제안 시각 2초 앞부터 약 10초 재생하고 자동으로 멈춘다.
  // 같은 버튼을 다시 누르면 일시정지, 한 번 더 누르면 이어 듣기(토글).
  void previewContextSegment(long fromMs) {
    if (fromMs < 0) return;
    if (audio == null || audio.isEmpty()) {
      toast("일치하는 녹음을 하나로 확인할 수 없어요");
      return;
    }
    boolean samePreview = previewStart == fromMs && previewEnd > 0;
    if (samePreview && ready && player != null) {
      if (player.isPlaying()) {
        player.pause();
        handler.removeCallbacks(tick);
        play.setText("▶");
      } else {
        if (roomTab != 0) selectRoomTab(0);
        player.start();
        handler.removeCallbacks(tick);
        handler.post(tick);
        play.setText("Ⅱ");
      }
      return;
    }
    if (roomTab != 0) selectRoomTab(0);
    // 실제로 재생/준비를 시작했을 때만 미리듣기 구간을 기억한다(조기 리턴 시 상태 불일치 방지).
    if (start(fromMs)) {
      previewStart = fromMs;
      previewEnd = ContextPending.previewEndMs(fromMs);
    }
  }

  // 제안 미리듣기 구간(10초 자동 정지)을 해제한다. 미리듣기 중이면 재생도 멈춘다.
  void stopContextPreview() {
    boolean inPreview = previewStart >= 0 || previewEnd > 0;
    previewStart = -1;
    previewEnd = -1;
    if (inPreview && ready && player != null && player.isPlaying()) {
      player.pause();
      handler.removeCallbacks(tick);
      if (play != null) play.setText("▶");
    }
  }

  void resumeAudio() {
    if (pending >= 0) {
      player.seekTo(Math.min(pending, seek.getMax()), MediaPlayer.SEEK_CLOSEST);
      pending = -1;
    }
    if (!playbackVisible) return;
    player.start();
    handler.removeCallbacks(tick);
    handler.post(tick);
    play.setText("Ⅱ");
  }

  void fail() {
    release();
    time.setText("재생 실패 · 다시 시도");
  }

  void release() {
    handler.removeCallbacks(tick);
    previewStart = -1;
    previewEnd = -1;
    ready = false;
    seek.setEnabled(false);
    play.setText("▶");
    if (player != null) {
      if (stream != null) stream.close();
      player.release();
      player = null;
    }
  }

  private boolean playbackVisible;

  @Override protected void onStart() {
    super.onStart();
    playbackVisible = true;
  }

  protected void onStop() {
    playbackVisible = false;
    handler.removeCallbacks(tick);
    autoplay = false;
    if (ready && player.isPlaying()) {
      player.pause();
      handler.removeCallbacks(tick);
      play.setText("▶");
    }
    super.onStop();
  }

  protected void onDestroy() {
    edits.shutdown();
    MindmapFullscreen.dismiss();
    if (autoRetranscribe != null && page != null) page.removeCallbacks(autoRetranscribe);
    handler.removeCallbacksAndMessages(null);
    release();
    super.onDestroy();
  }

  // 전체화면 마인드맵의 가로 전환 등으로 화면 설정이 바뀌면 Activity 를 다시 만들지 않고
  // 레이아웃만 다시 잡는다(configChanges). 열려 있는 전체화면 지도는 새 크기에 맞춰 맞춤한다.
  @Override
  public void onConfigurationChanged(android.content.res.Configuration newConfig) {
    super.onConfigurationChanged(newConfig);
    if (page != null) page.requestLayout();
    MindmapFullscreen.refitIfShowing();
  }

  // Cache only the current range. Authentication and 401 retries go through the Drive client.
  static final class Stream extends MediaDataSource {
    final Drive d;
    final String id;
    long size = -1, base = -1;
    byte[] chunk = new byte[0];
    volatile Call inflight;
    volatile boolean closed;

    Stream(Drive d, String id, long length) {
      this.size = length > 0 ? length : -1;
      this.d = d;
      this.id = id;
    }

    public long getSize() throws IOException {
      if (size < 0)
        try {
          size = d.meta(id).getLong("size");
        } catch (Exception e) {
          throw new IOException(e);
        }
      return size;
    }

    public int readAt(long pos, byte[] dst, int off, int count) throws IOException {
      if (closed || pos >= getSize()) return -1;
      if (count == 0) return 0;
      if (base < 0 || pos < base || pos >= base + chunk.length) {
        long end = Math.min(size - 1, pos + 524287);
        inflight =
            d.http.newCall(
                new Request.Builder()
                    .url(Drive.BASE + "/" + id + "?alt=media")
                    .header("Range", "bytes=" + pos + "-" + end)
                    .build());
        // close() 가 check 와 할당 사이에 끼어들어도 곷 취소되지 않은 채 남지 않게 한다.
        if (closed) {
          inflight.cancel();
          throw new IOException("closed");
        }
        try (Response r = inflight.execute()) {
          if (closed) throw new IOException("closed");
          if (r.code() != 206 || !r.header("Content-Range", "").startsWith("bytes " + pos + "-"))
            throw new IOException();
          chunk = r.body().bytes();
          if (chunk.length == 0) throw new IOException();
          base = pos;
        }
      }
      int i = (int) (pos - base), n = Math.min(count, chunk.length - i);
      System.arraycopy(chunk, i, dst, off, n);
      return n;
    }

    public void close() {
      closed = true;
      if (inflight != null) inflight.cancel();
    }
  }

  private void compareEdit(String draftText, String current) {
    android.widget.TextView text = new android.widget.TextView(this);
    text.setPadding(dp(20), dp(12), dp(20), dp(12));
    text.setTextIsSelectable(true);
    text.setText("저장된 대화\n" + current + "\n\n내 수정안\n" + draftText);
    android.widget.ScrollView scroll = new android.widget.ScrollView(this);
    scroll.addView(text);
    new AlertDialog.Builder(this)
        .setTitle("저장하지 못했어요 · 두 내용을 확인해 주세요")
        .setView(scroll)
        .setNegativeButton("입력 유지", null)
        .setPositiveButton("최신 내용 다시 열기", (dialog, which) -> recreate())
        .show();
  }

  private final Recorder.Listener fieldListener = this::syncFieldProgress;

  private void syncFieldProgress() {
    if (!recording || id == null || isFinishing() || isDestroyed() || transcribing || saving) return;
    if (FullRetranscribe.RUNNING.contains(id)) {
      transcribeBanner.setText("전체 전사 중 · 완료되면 대화가 갱신돼요");
      transcribeBanner.setVisibility(View.VISIBLE);
      return;
    }
    updateTranscribeBanner();
    if (doc == null || draft != null || selfEdit) return;
    String before = doc.raw;
    worker.execute(() -> {
      String current = LocalStore.read(this, id);
      if (current.isEmpty() || before.equals(current)) return;
      ui(() -> {
        if (draft != null || selfEdit || doc == null || !before.equals(doc.raw)) return;
        doc = new Transcript(current);
        find(term);
        rows.notifyDataSetChanged();
        updateBadge();
      });
    });
  }

  boolean loadedTranscript;

  private void attachDrive(Drive connected) {
    try {
      Vault v = new Vault(this);
      if (!v.online() || !owner.equals(v.owner())) throw new IOException();
      Drive d = connected == null ? new Drive(this) : connected;
      if (!owner.equals(d.owner)) throw new IOException();
      ui(() -> {
        drive = d;
        if (jumpMs >= 0 && !audio.isEmpty()) { start(jumpMs); jumpMs = -1; }
      });
      if (audio.isEmpty()) return;
      JSONObject meta = d.meta(audio);
      driveAudioName = meta.optString("name");
      driveAudioSize = meta.optLong("size", -1);
      File localCopy = LocalAudio.verified(this, v, owner, audio, driveAudioName, driveAudioSize, meta.optString("sha256Checksum"));
      if (localCopy != null) localPath = localCopy.getAbsolutePath();
      ui(() -> { if (totalMs <= 0 && !ready) probeLength(); });
    } catch (Exception unavailable) {
      ui(() -> { if (drive == null) time.setText("오프라인 · 저장된 대화만 표시"); });
    }
  }

  private void comparePending(PendingEdits.Item snapshot) {
    worker.execute(() -> {
      try {
        Drive d = new Drive(this);
        if (!owner.equals(d.owner)) return;
        String remote = DriveTranscripts.readPending(d, snapshot.id);
        ui(() -> {
          if (draft != null || !owner.equals(new Vault(this).owner())) return;
          TextView content = new TextView(this);
          content.setPadding(dp(20), dp(12), dp(20), dp(12));
          content.setTextIsSelectable(true);
          content.setText("편집 전\n" + snapshot.base + "\n\n내 수정\n" + snapshot.text
              + "\n\n현재 Drive\n" + remote + "\n\n선택하지 않은 버전은 대화에서 사라집니다.");
          ScrollView scroll = new ScrollView(this);
          scroll.addView(content);
          new AlertDialog.Builder(this).setTitle("동기화 보류 · 두 버전 비교")
              .setView(scroll).setNeutralButton("나중에", null)
              .setNegativeButton("Drive 사용", (dialog,n) -> resolvePending(snapshot, remote, false))
              .setPositiveButton("내 수정 적용", (dialog,n) -> resolvePending(snapshot, remote, true)).show();
        });
      } catch (Exception e) { ui(() -> toast("편집 충돌 · 온라인에서 다시 열어 두 버전을 확인해 주세요")); }
    });
  }

  private void resolvePending(PendingEdits.Item snapshot, String remote, boolean useEdit) {
    edits.execute(() -> {
      if (!PendingQueue.resolve(this, owner, snapshot, remote, useEdit)) {
        ui(() -> toast("대기 중인 수정이 바뀌었어요 · 다시 확인해 주세요"));
        return;
      }
      String chosen = useEdit ? snapshot.text : remote;
      EditStamp.bump(this, id);
      refreshCaches(chosen);
      if (useEdit) PendingQueue.flush(this, owner);
      ui(() -> {
        doc = new Transcript(chosen);
        updateBadge();
        find(term);
        rows.notifyDataSetChanged();
        setResult(RESULT_OK);
      });
    });
  }
}
