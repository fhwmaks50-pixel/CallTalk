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
import java.util.*;
import java.util.regex.*;
import okhttp3.*;
import org.json.*;

public final class RoomActivity extends ChatBase {
  Transcript doc = new Transcript("");
  static final int BG_PICK = 773;
  final List<int[]> hits = new ArrayList<>();
  String term = "", id, audio, person, personRaw, owner;
  // person이 사용자가 정한 별칭이 아니라 AI 추천 1번(배지 표시)인지.
  boolean personAi;
  volatile String localPath;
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
  final Handler handler = new Handler(Looper.getMainLooper());
  final Rows rows =
      new Rows() {
        public int getCount() {
          return doc.lines.size();
        }

        public View getView(int i, View v, ViewGroup parent) {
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
    audio = in.getStringExtra("audio");
    owner = in.getStringExtra("owner");
    markSeenOnOpen();
    personRaw = Transcript.stripCallPrefix(in.getStringExtra("title"));
    if (personRaw.isEmpty()) personRaw = "알 수 없는 상대";
    AliasRecommendations.Resolved nameRes = AliasStore.resolve(this, personRaw);
    person = nameRes.name;
    personAi = nameRes.ai;
    dateMs = in.getLongExtra("date", 0);
    jumpMs = in.getLongExtra("seekMs", -1);
    init(true, person);
    title.setTextSize(16);
    title.setSingleLine(false);
    title.setMaxLines(2);
    updateHeaderTitle();
    // 전화번호만 뜨는 상대는 상단 이름을 누르거나 ≡ → 상대 이름 지정으로 별칭을 정할 수 있다.
    title.setOnClickListener(
        v -> {
          if (ContactAliases.isPhoneOnly(personRaw)) openAliasSheet();
        });
    if (ContactAliases.isPhoneOnly(personRaw))
      title.setContentDescription(
          (personAi ? AiBadge.DESC + " " + person + " · " + personRaw : personRaw) + " 이름 지정");
    // 카톡처럼 상단 바에는 < 이름 🔍 ≡ 만 둔다. 배경·화자 뒤집기·셀프 수정·다시 전사는 ≡ 메뉴 안에 모은다.
    menuButton = action(bar, "≡", "메뉴", this::openMenu);
    menuButton.setTextSize(26);
    menuButton.setPadding(0, dp(4), 0, 0);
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
    page.addView(editBanner, 1, bannerLp);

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
                player.pause();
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
            if (ready) player.seekTo(s.getProgress(), MediaPlayer.SEEK_CLOSEST);
          }
        });
    buildEditor();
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
              d = new Drive(this);
              if (!owner.equals(d.owner)) throw new IOException("login");
              Transcript remote = new Transcript(d.read(id));
              // Original recording still on the phone? Prefer local playback over Drive streaming.
              String aName = "";
              if (!audio.isEmpty()) {
                long aSize = -1;
                try {
                  JSONObject am = d.meta(audio);
                  aName = am.optString("name", "");
                  aSize = am.optLong("size", -1);
                } catch (Exception ignored) {
                }
                if (!aName.isEmpty()) {
                  try {
                    File hit =
                        LocalAudio.find(
                            RoomActivity.this, new Vault(RoomActivity.this), aName, aSize);
                    if (hit != null) foundLocalPath = hit.getAbsolutePath();
                  } catch (Exception ignored) {
                  }
                }
              }
              PendingEdits.Item pend = PendingQueue.find(this, owner, id);
              t = pend != null && !pend.text.isEmpty() && !pend.text.equals(remote.raw)
                  ? new Transcript(pend.text)
                  : remote;
            }
            final Drive connected = d;
            final Transcript loadedDoc = t;
            final String foundLocal = foundLocalPath;
            ui(
                () -> {
                  drive = connected;
                  localPath = foundLocal;
                  doc = loadedDoc;
                  totalMs = loadedDoc.lengthMs;
                  try {
                    PendingEdits.Item pf = PendingQueue.find(RoomActivity.this, owner, id);
                    if (pf != null && pf.conflict)
                      toast("Drive 원문이 바뀌어 저장 대기 중인 수정이 있어요 · 대사를 다시 확인해 주세요");
                  } catch (Exception ignored) {
                  }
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
                    toast(local ? "대화 정리 전이에요 · 다시 정리에서 엔진을 골라 주세요" : "대화 내용이 없어요");
                    if (local) {
                      autoRetranscribe =
                          () -> {
                            if (!isFinishing() && !isDestroyed()) retranscribeSheet();
                          };
                      page.postDelayed(autoRetranscribe, 350);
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
                    if (!audio.isEmpty()) start(jumpMs);
                    jumpMs = -1;
                  }
                  checkContextPending();
                });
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
    if (selfEdit) {
      exitSelfEdit();
      return;
    }
    finish();
  }

  @Override
  protected void onPause() {
    super.onPause();
    // Leaving the room (or the app) queues any edited transcript for a quiet Drive upload.
    PendingQueue.flush(this);
  }

  // ───────────────────────── ≡ menu & sheets ─────────────────────────

  void openMenu() {
    long len = totalMs > 0 ? totalMs : doc.lengthMs;
    String when =
        dateMs > 0
            ? new java.text.SimpleDateFormat("yyyy.MM.dd HH:mm", Locale.KOREA).format(new Date(dateMs))
            : "";
    String sub = Transcript.badge(when, len);
    Sheet s = Sheet.open(this, person, sub.isEmpty() ? "통화 메뉴" : sub + " · 통화 메뉴");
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
  }

  void enterSelfEdit() {
    if (drive == null && !local) {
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
    selfEditChanged = true;
    applyLocal(before, after);
  }

  // Applies an edited transcript with zero network wait and records the pending upload marker.
  // 저장에 성공했을 때만 화면·캐시·완료 상태를 바꾼다(실패하면 입력을 유지해 다시 시도할 수 있게).
  boolean applyLocal(String before, String after) {
    if (after == null || after.equals(before)) return false;
    if (local) {
      if (!LocalStore.save(this, id, after)) {
        toast("로컬 저장에 실패했어요 · 저장 공간을 확인해 주세요");
        return false;
      }
      TempUpgradePolicy.markEdited(new Vault(this).p, id);
    } else {
      if (!PendingQueue.mark(this, owner, id, before, after)) {
        toast("수정을 저장하지 못했어요 · 저장 공간을 확인한 뒤 다시 시도해 주세요");
        return false;
      }
    }
    EditStamp.bump(this, id);
    editSeq++;
    Transcript next = new Transcript(after);
    doc = next;
    if (next.lengthMs > 0) totalMs = next.lengthMs;
    updateBadge();
    find(term);
    refreshCaches(after);
    setResult(RESULT_OK);
    rows.notifyDataSetChanged();
    return true;
  }

  // 전화번호만 뜨는 상대의 별칭을 정하면 상단 제목과 상대 말풍선 이름이 바로 바뀐다.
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
    if (doc == null || (drive == null && !local)) {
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
          if (applyLocal(before, after)) toast("대사를 추가했어요");
        });
  }

  // ───────────────────────── 다시 정리 ─────────────────────────

  void retranscribeSheet() {
    if (isFinishing() || isDestroyed()) return;
    if (doc == null || (drive == null && !local)) {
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
    runRetranscribe(engine);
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

  void runRetranscribe(String engine) {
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
                String text;
                PromptConfig cfg = PromptStore.get(app);
                String hint =
                    VocabDict.hint(new Vault(app).p.getString(VocabDict.PREF, ""), person);
                okhttp3.OkHttpClient http = localRun ? Drive.HTTP : d.http;
                if (EngineSettings.GEMINI.equals(engine)) {
                  text = new Gemini(http, key, cfg, hint).transcribe(source);
                } else if (EngineSettings.GROQ.equals(engine)) {
                  text = SpeechEngines.transcribeGroq(http, key, source);
                } else if (EngineSettings.DEEPGRAM.equals(engine)) {
                  text = SpeechEngines.transcribeDeepgram(http, key, source);
                } else {
                  text = SpeechEngines.transcribeOpenai(http, key, openaiModel, source, hint);
                }
                if (!Continuous.formatted(text)) throw new IOException("incomplete");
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
                  if (PendingQueue.find(app, ownerNow, id) != null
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
                        toast("다시 정리했어요");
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
                if (clip != null) clip.delete();
              }
            })
        .start();
  }

  void manualSheet() {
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
          String before = doc.raw;
          String raw = SpeechEngines.manual(sum.getText().toString(), body.getText().toString());
          if (raw.isEmpty()) {
            toast("대사를 한 줄 이상 적어 주세요");
            return;
          }
          s.dismiss();
          if (raw.equals(before)) {
            toast("바뀐 내용이 없어요");
            return;
          }
          if (applyLocal(before, raw)) toast("직접 입력을 저장했어요");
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
  }

  void flipSpeakers() {
    if (drive == null && !local) {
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
    if (applyLocal(before, after)) toast("화자를 뒤집었어요 · 다시 누르면 되돌려요");
  }

  // Keeps the inbox list cache and its preview file in step with the edited transcript right away.
  // 로컬 저장은 호출부(applyLocal·runRetranscribe)에서 한 번만 한다.
  void refreshCaches(String raw) {
    try {
      byte[] bytes = raw.getBytes(java.nio.charset.StandardCharsets.UTF_8);
      String version = Vault.hex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
      File preview = new File(getCacheDir(), "preview-" + version);
      try (FileOutputStream out = new FileOutputStream(preview)) {
        out.write(bytes);
      }
      Transcript parsed = new Transcript(raw);
      if (owner != null && !owner.isEmpty())
        InboxCache.update(
            new File(getFilesDir(), "inbox_cache.json"),
            owner,
            id,
            version,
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
    input.setEnabled(editing);
    input.setMaxLines(editing ? 4 : 1);
    boolean active = editing && draft.valid();
    send.setEnabled(active);
    send.setBackground(shape(active ? style.chipOnBg : style.disabledBg, 22));
    send.setImageAlpha(active ? 255 : 90);
    cancel.setEnabled(true);
    swap.setEnabled(true);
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
    if (draft != null && index == draft.index) {
      focusDraft();
      return;
    }
    if (draft != null && draft.dirty()) {
      new AlertDialog.Builder(this)
          .setTitle("다른 대사를 수정할까요?")
          .setMessage("지금 입력한 수정 내용은 사라져요.")
          .setNegativeButton("계속 편집", null)
          .setPositiveButton("전환", (d, n) -> openDraft(new BubbleEdit(doc, index)))
          .show();
      return;
    }
    openDraft(new BubbleEdit(doc, index));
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

  // Instant local save: text edits apply in memory + cache at once, Drive uploads on room exit.
  void submit() {
    if (draft == null || !draft.valid()) return;
    final BubbleEdit selected = draft;
    String before = selected.source.raw;
    String next;
    int targetIndex = selected.index;
    if (!before.equals(doc.raw)) {
      // 편집 중에 다른 대사가 추가되는 등 문서가 바뀌었다: 같은 말풍선을 현재 문서에서 다시 찾는다.
      int at = BubbleEdit.locate(doc, selected);
      if (at < 0) {
        toast("대화가 바뀌어서 고친 내용을 적용하지 못했어요 · 말풍선을 다시 길게 눌러 주세요");
        return;
      }
      BubbleEdit rebased = new BubbleEdit(doc, at);
      rebased.swapped = selected.swapped;
      rebased.text = selected.text;
      if (!rebased.valid()) return;
      before = doc.raw;
      next = rebased.next();
      targetIndex = at;
    } else {
      next = selected.next();
    }
    if (!applyLocal(before, next)) return;
    draft = null;
    getSystemService(android.view.inputmethod.InputMethodManager.class)
        .hideSoftInputFromWindow(input.getWindowToken(), 0);
    input.clearFocus();
    input.setText("");
    updateBar();
    if (targetIndex >= 0 && targetIndex < doc.lines.size())
      list.setSelectionFromTop(listPos(targetIndex), dp(8));
    toast("수정했어요");
  }

  @Override
  public void finish() {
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
    File file = new File(getFilesDir(), ContextPending.FILE);
    List<ContextPending.Item> items = ContextPending.forCall(file, id);
    if (items.isEmpty()) return;
    showContextPendingSheet(items);
  }

  void showContextPendingSheet(List<ContextPending.Item> items) {
    if (items == null || items.isEmpty() || isFinishing() || isDestroyed()) return;
    Sheet s = Sheet.open(this, "AI 대화 정리 제안", "확실하지 않은 표현은 확인을 받은 뒤 바꿔요.");
    for (ContextPending.Item it : items) {
      final ContextPending.Item item = it;
      s.row(
          "적용 · " + shorten(it.after, 26),
          "원문: " + shorten(it.before, 34) + (it.reason.isEmpty() ? "" : " · " + it.reason),
          "확인 필요",
          Sheet.YELLOW,
          () -> applyContextSuggestion(item));
    }
    s.row(
        "모두 넘기기",
        "이 제안들을 버려요",
        null,
        0,
        () -> {
          ContextPending.removeCall(new File(getFilesDir(), ContextPending.FILE), id);
          toast("제안을 넘겼어요");
        });
  }

  void applyContextSuggestion(ContextPending.Item it) {
    File file = new File(getFilesDir(), ContextPending.FILE);
    String before = doc == null ? "" : doc.raw;
    if (!before.contains(it.before)) {
      ContextPending.remove(file, id, it.before);
      toast("원문이 바뀌어서 이 제안을 넘겼어요");
      checkContextPending();
      return;
    }
    String after = ContextCorrect.applyConfirmed(before, it.before, it.after);
    if (after.equals(before)) {
      ContextPending.remove(file, id, it.before);
      toast("원문이 바뀌어서 이 제안을 넘겼어요");
      checkContextPending();
      return;
    }
    if (!applyLocal(before, after)) return;
    ContextPending.remove(file, id, it.before);
    toast("제안을 적용했어요");
    checkContextPending();
  }

  static String shorten(String s, int max) {
    if (s == null) return "";
    String t = s.replace('\n', ' ').trim();
    return t.length() <= max ? t : t.substring(0, max) + "…";
  }

  @Override
  protected void onResume() {
    super.onResume();
    KeyOverlay.offerClipboardKey(this);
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
          if (!ready) return;
          if (!drag) {
            int pos = player.getCurrentPosition();
            seek.setProgress(pos);
            display(pos);
          }
          handler.postDelayed(this, 400);
        }
      };

  Stream stream;

  void start(long ms) {
    if (drive == null && (localPath == null || !new File(localPath).isFile())) return;
    if (audio.isEmpty()) {
      toast("일치하는 녹음을 하나로 확인할 수 없어요");
      return;
    }
    if (ms >= 0) pending = ms;
    autoplay = true;
    if (ready) {
      resumeAudio();
      return;
    }
    if (player != null) return;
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
            tick.run();
          });
      player.setOnCompletionListener(
          mp -> {
            play.setText("▶");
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
          return;
        }
        stream = new Stream(drive, audio, getIntent().getLongExtra("size", 0));
        player.setDataSource(stream);
      }
      player.prepareAsync();
    } catch (Exception ex) {
      fail();
    }
  }

  void resumeAudio() {
    if (pending >= 0) {
      player.seekTo(Math.min(pending, seek.getMax()), MediaPlayer.SEEK_CLOSEST);
      pending = -1;
    }
    player.start();
    play.setText("Ⅱ");
  }

  void fail() {
    release();
    time.setText("재생 실패 · 다시 시도");
  }

  void release() {
    handler.removeCallbacks(tick);
    ready = false;
    seek.setEnabled(false);
    play.setText("▶");
    if (player != null) {
      if (stream != null) stream.close();
      player.release();
      player = null;
    }
  }

  protected void onStop() {
    autoplay = false;
    if (ready && player.isPlaying()) {
      player.pause();
      play.setText("▶");
    }
    super.onStop();
  }

  protected void onDestroy() {
    if (autoRetranscribe != null && page != null) page.removeCallbacks(autoRetranscribe);
    handler.removeCallbacksAndMessages(null);
    release();
    super.onDestroy();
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
        try (Response r = inflight.execute()) {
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
}
