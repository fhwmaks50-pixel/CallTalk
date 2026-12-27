package kr.hyuni.callbackup;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;

// CallTalk v1.1 — 현장 녹음 전용 창.
// - 상단: ‹ (창만 닫고 녹음은 서비스에서 계속) · 가운데 '현장 녹음'
// - 큰 타이머 + 깜빡이는 빨간 점 + Recorder.level() 을 따라 움직이는 막대 파형
// - 가운데: 1분마다 올라오는 조각 전사 문장 스크롤(새 줄이 오면 맨 아래로 자동 스크롤) + 상태 한 줄
// - 하단: 큰 빨간 '정지' 버튼 → Recorder.stop(this) → 원본 .m4a 마무리·저장 후 finish()
public final class RecordingActivity extends ChatBase {
  static final int RED = 0xffe5484d;
  static final int[] SPEAKER_COLORS = {
    0xff0ea5e9, 0xff10b981, 0xfff59e0b, 0xffa78bfa, 0xfff472b6, 0xff38bdf8
  };

  final Handler ticker = new Handler(Looper.getMainLooper());
  final Recorder.Listener recListener = this::onRecorderChanged;

  View dot;
  TextView timerText, elapsedLine, statusText, stopBtn, chunkOffNotice;
  WaveView wave;
  ScrollView scroll;
  LinearLayout linesBox;
  LinearLayout hintBox;

  boolean sawRecording, stopping, ticking, atBottom = true, shownChunkOff;
  boolean nameDialogShown;
  long lastElapsed;
  private EditText nameInput;
  private String restoredTitle;
  int blinkPhase, idleTicks, shownLines;
  String shownStatus = "";

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    stopping = Recorder.isFinalizing() || saved != null && saved.getBoolean("stopping");
    if (saved != null) restoredTitle = saved.getString("recordingTitle");
    buildUi();
    if (stopping) {
      stopBtn.setEnabled(false);
      stopBtn.setText("저장 중…");
    }
  }

  void buildUi() {
    LinearLayout root = box(false);
    root.setBackgroundColor(theme.bg);
    root.setOnApplyWindowInsetsListener(
        (v, i) -> {
          v.setPadding(
              i.getSystemWindowInsetLeft(),
              i.getSystemWindowInsetTop(),
              i.getSystemWindowInsetRight(),
              i.getSystemWindowInsetBottom());
          return i;
        });
    ThemeUi.systemBars(getWindow(), theme);

    // ── 상단 바: ‹ · 현장 녹음(가운데) ──
    LinearLayout bar = box(true);
    bar.setBackgroundColor(theme.topBar);
    bar.setPadding(dp(8), dp(8), dp(8), dp(8));
    TextView back = label(bar, "‹", 32, theme.ink, false);
    back.setGravity(Gravity.CENTER);
    back.setLayoutParams(new LinearLayout.LayoutParams(dp(46), dp(46)));
    back.setContentDescription("뒤로");
    back.setBackgroundResource(android.R.drawable.list_selector_background);
    // 뒤로 가기 = 창만 닫는다. 녹음은 포그라운드 서비스에서 계속된다.
    back.setOnClickListener(v -> finish());
    LinearLayout titleCol = box(false);
    titleCol.setGravity(Gravity.CENTER);
    TextView title = label(titleCol, "현장 녹음", 19, theme.ink, true);
    title.setGravity(Gravity.CENTER);
    bar.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1));
    View spacer = new View(this);
    bar.addView(spacer, new LinearLayout.LayoutParams(dp(46), dp(1)));
    root.addView(bar, new LinearLayout.LayoutParams(-1, -2));

    // ── 타이머 + 빨간 점 + 파형 + 상태 한 줄 ──
    LinearLayout timerBox = box(false);
    timerBox.setGravity(Gravity.CENTER_HORIZONTAL);
    timerBox.setPadding(dp(20), dp(20), dp(20), dp(6));
    LinearLayout timerRow = box(true);
    timerRow.setGravity(Gravity.CENTER);
    dot = new View(this);
    dot.setBackground(shape(RED, 6));
    timerRow.addView(dot, new LinearLayout.LayoutParams(dp(12), dp(12)));
    timerText = label(timerRow, "00:00", 44, theme.ink, true);
    timerText.setIncludeFontPadding(false);
    timerText.setPadding(dp(12), 0, 0, 0);
    timerBox.addView(timerRow);
    wave = new WaveView(this, theme.ink);
    LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, dp(48));
    wlp.setMargins(dp(32), dp(8), dp(32), 0);
    timerBox.addView(wave, wlp);
    statusText = label(timerBox, "", 13, theme.sub, false);
    statusText.setGravity(Gravity.CENTER);
    statusText.setPadding(0, dp(6), 0, 0);
    root.addView(timerBox, new LinearLayout.LayoutParams(-1, -2));

    // 1분 조각 전사가 꺼져 있으면 가운데 영역에 짧은 안내를 보여 준다(기본값 = 꺼짐).
    chunkOffNotice =
        label(root, "1분 조각 전사 꺼짐 · API 절약 중 · 원본 녹음은 그대로 저장돼요", 12, theme.sub, true);
    chunkOffNotice.setGravity(Gravity.CENTER);
    chunkOffNotice.setPadding(dp(12), dp(7), dp(12), dp(7));
    chunkOffNotice.setBackground(shape(theme.surfaceAlt, 14));
    LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
    nlp.setMargins(dp(20), dp(4), dp(20), dp(2));
    chunkOffNotice.setLayoutParams(nlp);
    chunkOffNotice.setVisibility(View.GONE);

    // ── 가운데: 조각 전사 스크롤 영역 ──
    scroll = new ScrollView(this);
    scroll.setFillViewport(true);
    scroll.setBackgroundColor(theme.bg);
    scroll.setOnScrollChangeListener(
        (v, sx, sy, osx, osy) -> {
          View child = scroll.getChildAt(0);
          if (child == null) return;
          atBottom = child.getBottom() - scroll.getHeight() - sy <= dp(56);
        });
    linesBox = box(false);
    linesBox.setPadding(dp(16), dp(8), dp(16), dp(18));

    hintBox = box(false);
    hintBox.setBackground(bubble(theme.surface, 22, theme.cardBorder));
    hintBox.setPadding(dp(20), dp(18), dp(20), dp(18));
    elapsedLine = label(hintBox, "지금까지 00:00 녹음했어요", 16, theme.ink, true);
    elapsedLine.setGravity(Gravity.CENTER);
    boolean localOnly = NewCallPipeline.isLocalOnly(new Vault(this));
    TextView info1 = label(hintBox, localOnly ? "로컬 전용 · 녹음은 폰 안에만 저장돼요" : "자동 전사 시 녹음이 선택한 AI 서버로 전송돼요", 14, theme.sub, false);
    info1.setGravity(Gravity.CENTER);
    info1.setPadding(0, dp(10), 0, 0);
    TextView info2 =
        label(hintBox, localOnly ? "자동 전송을 하지 않아요" : "1분 조각 전사를 켜면 1분마다 전사한 문장이 여기에 올라와요", 13, theme.sub, false);
    info2.setGravity(Gravity.CENTER);
    info2.setPadding(0, dp(4), 0, 0);
    TextView info3 =
        label(hintBox, localOnly ? "다시 정리에서 이 녹음만 직접 전송할 수 있어요" : "정지 후 설정에 따라 전체 전사 · 맥락 교정 · 브리핑을 정리해요", 13, theme.sub, false);
    info3.setGravity(Gravity.CENTER);
    info3.setPadding(0, dp(4), 0, 0);
    LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
    hlp.topMargin = dp(8);
    linesBox.addView(hintBox, hlp);
    scroll.addView(linesBox, new ViewGroup.LayoutParams(-1, -2));
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

    // ── 하단: 큰 빨간 정지 버튼 ──
    LinearLayout bottom = box(false);
    bottom.setPadding(dp(20), dp(10), dp(20), dp(24));
    stopBtn = label(bottom, "■  정지", 20, 0xffffffff, true);
    stopBtn.setGravity(Gravity.CENTER);
    stopBtn.setPadding(dp(16), dp(18), dp(16), dp(18));
    stopBtn.setBackground(shape(RED, 28));
    stopBtn.setContentDescription("녹음 정지");
    stopBtn.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
    stopBtn.setOnClickListener(v -> stopAndFinish());
    root.addView(bottom, new LinearLayout.LayoutParams(-1, -2));

    setContentView(root);
  }

  final Runnable tick =
      new Runnable() {
        public void run() {
          if (isFinishing() || isDestroyed()) return;
          boolean rec = Recorder.isRecording();
          if (rec) {
            sawRecording = true;
            lastElapsed = Math.max(0, System.currentTimeMillis() - Recorder.startedAt());
          }
          timerText.setText(Recorder.clock(lastElapsed));
          elapsedLine.setText("지금까지 " + Recorder.clock(lastElapsed) + " 녹음했어요");
          blinkPhase = (blinkPhase + 1) % 10;
          dot.setAlpha(rec ? (blinkPhase < 5 ? 1f : 0.2f) : 0.25f);
          wave.push(rec ? Recorder.level() : 0f);
          boolean chunkOff = !Recorder.chunkOn();
          if (chunkOff != shownChunkOff) {
            shownChunkOff = chunkOff;
            chunkOffNotice.setVisibility(chunkOff ? View.VISIBLE : View.GONE);
          }
          syncLines();
          syncStatus(rec);

          if (!rec && !Recorder.isFinalizing() && !stopping) {
            if (sawRecording) {
              // 알림·배너의 정지 등 바깥에서 녹음이 끝난 경우: 목록으로 돌아간다.
              showDiscardIfAny();
              finish();
              return;
            }
            idleTicks++;
            if (!Recorder.isStarting() && idleTicks > 20) {
              showErrorAndFinish();
              return;
            }
          } else if (rec) {
            idleTicks = 0;
          }
          ticker.postDelayed(this, 60);
        }
      };

  void syncStatus(boolean rec) {
    String s;
    if (stopping || Recorder.isFinalizing()) s = "원본을 저장하고 정리하는 중…";
    else if (rec) {
      s = Recorder.liveStatus();
      if (s == null) s = "";
    } else s = "";
    if (s.equals(shownStatus)) return;
    shownStatus = s;
    statusText.setText(s);
    statusText.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
  }

  // 1분 조각 전사 확정 줄을 줄어들거나 늘어난 만큼만 다시 그린다.
  LiveTranscriber.Line shownFirst;

  void syncLines() {
    List<LiveTranscriber.Line> lines = Recorder.liveLines();
    int n = lines.size();
    if (n < shownLines || (shownLines > 0 && n > 0 && shownFirst != lines.get(0))) {
      // 새 녹음이 시작되어 목록이 줄어든 경우: 힌트만 남기고 다시 그린다.
      linesBox.removeAllViews();
      linesBox.addView(hintBox, new LinearLayout.LayoutParams(-1, -2));
      shownLines = 0;
    }
    hintBox.setVisibility(n > 0 ? View.GONE : View.VISIBLE);
    if (n > shownLines) {
      boolean grew = false;
      for (int i = shownLines; i < n; i++) {
        LiveTranscriber.Line l = lines.get(i);
        if (l == null || l.text == null || l.text.trim().isEmpty()) continue;
        linesBox.addView(lineRow(l), new LinearLayout.LayoutParams(-1, -2));
        grew = true;
      }
      shownFirst = lines.get(0);
      shownLines = n;
      if (grew && atBottom) {
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
      }
    }
  }

  View lineRow(LiveTranscriber.Line l) {
    LinearLayout row = box(false);
    row.setPadding(0, dp(5), 0, dp(5));
    LinearLayout head = box(true);
    head.setPadding(dp(4), 0, dp(4), dp(3));
    label(head, l.speaker, 13, speakerColor(l.speaker), true);
    TextView ts = label(head, "[" + Transcript.clock(l.ms) + "]", 11, theme.sub, false);
    ts.setPadding(dp(6), 0, 0, 0);
    row.addView(head);
    boolean mine = "나".equals(l.speaker);
    TextView bubble = label(row, l.text, 16, theme.ink, false);
    bubble.setPadding(dp(13), dp(9), dp(13), dp(9));
    bubble.setBackground(bubble(mine ? theme.accentSoft : theme.surface, 16, theme.cardBorder));
    bubble.setMaxWidth(Math.max(dp(160), getResources().getDisplayMetrics().widthPixels - dp(88)));
    return row;
  }

  int speakerColor(String who) {
    if (who == null) return SPEAKER_COLORS[0];
    return SPEAKER_COLORS[Math.floorMod(who.hashCode(), SPEAKER_COLORS.length)];
  }

  void onRecorderChanged() {
    if (isFinishing() || isDestroyed() || stopping) return;
    if (Recorder.isRecording()) sawRecording = true;
    else if (sawRecording && !Recorder.isFinalizing()) {
      if (!showDiscardIfAny()) showErrorAndFinish();
      else finish();
    }
  }

  // 3초 미만·무음으로 버려졌으면 저장 안내를 토스트로 보여 준다(한 번만).
  boolean showDiscardIfAny() {
    String discard = Recorder.lastDiscardReason();
    if (discard == null || discard.isEmpty()) return false;
    Recorder.clearDiscardReason();
    toast(discard);
    return true;
  }

  void stopAndFinish() {
    if (stopping) return;
    stopping = true;
    stopBtn.setEnabled(false);
    stopBtn.setText("저장 중…");
    stopBtn.setBackground(shape(0xffb9bec6, 28));
    Recorder.stop(this);
    waitStop();
  }

  // Recorder.stop → 서비스가 PCM 을 AAC(.m4a)로 마무리·색인하고 초안을 저장할 때까지 기다린다.
  // 저장이 끝나면 바로 나가지 않고 '녹음 이름 지정' 다이얼로그를 띄운다(자동 전사는 백그라운드에서 계속).
  void waitStop() {
    if (isFinishing() || isDestroyed()) return;
    if (saveFinished(Recorder.isRecording(), Recorder.isFinalizing())) {
      String err = Recorder.error;
      if (err != null && !err.isEmpty()) {
        showErrorAndFinish();
        return;
      }
      // 3초 미만·무음이라 버려졌으면 이름 지정 창 없이 안내만 띄우고 닫는다.
      if (showDiscardIfAny()) {
        finish();
        return;
      }
      String savedId = Recorder.lastSavedId();
      long at = Recorder.lastSavedAt() > 0 ? Recorder.lastSavedAt() : Recorder.startedAt();
      if (savedId != null && !savedId.isEmpty()) showNameDialog(savedId, at);
      else finish();
      return;
    }
    ticker.postDelayed(this::waitStop, 200);
  }

  // 정지 직후 녹음 이름 지정: 표시 이름(title)만 바꾸고 파일 경로·id·전사본은 그대로 둔다.
  void showNameDialog(String id, long startedAt) {
    if (nameDialogShown || isFinishing() || isDestroyed()) return;
    nameDialogShown = true;
    LinearLayout box = box(false);
    box.setPadding(dp(22), dp(8), dp(22), dp(4));
    final EditText input = new EditText(this);
    nameInput = input;
    input.setText(restoredTitle == null ? Recordings.titleFor(startedAt) : restoredTitle);
    input.setSingleLine(true);
    input.setTextSize(17);
    input.setTextColor(theme.ink);
    input.setHintTextColor(theme.sub);
    input.setInputType(InputType.TYPE_CLASS_TEXT);
    input.setBackground(bubble(theme.field, 12, theme.cardBorder));
    input.setPadding(dp(14), dp(12), dp(14), dp(12));
    input.setSelectAllOnFocus(true);
    input.setContentDescription("녹음 이름");
    box.addView(input, new LinearLayout.LayoutParams(-1, -2));
    TextView hint =
        label(box, "목록과 브리핑에 표시할 이름이에요 (비워 두면 기본 이름)", 12, theme.sub, false);
    LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
    hlp.topMargin = dp(8);
    hint.setLayoutParams(hlp);
    final AlertDialog dialog =
        new AlertDialog.Builder(this)
            .setTitle("녹음 이름 지정")
            .setView(box)
            .setNegativeButton("건너뛰기", (d, w) -> finish())
            .setPositiveButton(
                "저장",
                (d, w) -> {
                  final String title = input.getText().toString();
                  final Context app = getApplicationContext();
                  new Thread(
                          () -> {
                            try {
                              Recordings.setTitle(app, id, title);
                            } catch (Exception ignored) {
                            }
                            runOnUiThread(this::finish);
                          })
                      .start();
                })
            .setOnCancelListener(d -> finish())
            .create();
    dialog.show();
    input.requestFocus();
    input.post(input::selectAll);
    try {
      Window w = dialog.getWindow();
      if (w != null) w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
    } catch (Exception ignored) {}
  }

  void showErrorAndFinish() {
    String err = Recorder.error;
    if (err != null && !err.isEmpty()) {
      Recorder.error = "";
      new android.app.AlertDialog.Builder(this).setMessage(err).setPositiveButton("확인", null)
          .setOnDismissListener(d -> finish()).show();
      return;
    }
    finish();
  }

  @Override
  protected void onResume() {
    super.onResume();
    Recorder.addListener(recListener);
    Recorder.syncChunkPreference(this);
    if (Recorder.isRecording()) sawRecording = true;
    if (!ticking) {
      ticking = true;
      ticker.post(tick);
    }
    if (stopping) waitStop();
  }

  @Override
  protected void onPause() {
    ticking = false;
    Recorder.removeListener(recListener);
    ticker.removeCallbacksAndMessages(null);
    super.onPause();
  }

  @Override
  void find(String term) {
    // 검색 없는 화면
  }

  // 단순 모서리 둥근 배경(테두리 포함).
  android.graphics.drawable.GradientDrawable bubble(int color, int radius, int border) {
    android.graphics.drawable.GradientDrawable d = new android.graphics.drawable.GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    if (border != 0) d.setStroke(Math.max(1, dp(1)), border);
    return d;
  }

  // 음량(0~1)을 따라 움직이는 20개 막대 파형. 오래된 막대는 왼쪽으로 밀려난다.
  static final class WaveView extends View {
    static final int BARS = 20;
    final float[] vals = new float[BARS];
    final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final float density;
    final RectF rect = new RectF();

    WaveView(Context c, int color) {
      super(c);
      density = c.getResources().getDisplayMetrics().density;
      paint.setColor(color);
      paint.setAlpha(190);
    }

    void push(float level) {
      float v = Math.max(0f, Math.min(1f, level));
      float amp = (float) Math.min(1.0, Math.sqrt(v) * 1.15f);
      System.arraycopy(vals, 1, vals, 0, BARS - 1);
      vals[BARS - 1] = amp;
      invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
      super.onDraw(canvas);
      int w = getWidth(), h = getHeight();
      if (w <= 0 || h <= 0) return;
      float gap = 4f * density;
      float barW = (w - gap * (BARS - 1)) / BARS;
      if (barW <= 0) return;
      float cy = h / 2f;
      float r = Math.min(barW / 2f, 6f * density);
      for (int i = 0; i < BARS; i++) {
        float bh = Math.max(h * 0.10f, h * (0.10f + 0.78f * vals[i]));
        float left = i * (barW + gap);
        float top = cy - bh / 2f;
        rect.set(left, top, left + barW, top + bh);
        canvas.drawRoundRect(rect, r, r, paint);
      }
    }
  }

  static boolean saveFinished(boolean recording, boolean finalizing) {
    return !recording && !finalizing;
  }

  @Override protected void onSaveInstanceState(Bundle out) {
    super.onSaveInstanceState(out);
    out.putBoolean("stopping", stopping);
    if (nameInput != null) out.putString("recordingTitle", nameInput.getText().toString());
  }
}
