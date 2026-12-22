package kr.hyuni.callbackup;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.*;

// '자주 쓰는 단어'(VocabDict.PREF)를 카톡방 스타일 알약(칩) 보드로 편집하는 시트.
// - 입력칸 바로 위 1층부터 왼쪽→오른쪽으로 알약을 쌓고, 넘치면 2층·3층으로 위로 올라간다.
// - Enter(IME_ACTION_SEND) 또는 동그란 ↑ 버튼으로 추가, 알약의 × 로 삭제.
// - 추가/삭제 즉시 저장(쉼표 구분 문자열 그대로)하며 확인 토스트는 띄우지 않는다.
// - 모든 색은 현재 앱 테마(AppTheme.Palette)를 따른다.
final class VocabBoard {
  private final MainActivity host;
  private final AppTheme.Palette pal;
  private final List<String> words;
  private final int maxWordPx;

  private BottomUpPillLayout pillBoard;
  private ScrollView scroll;
  private TextView emptyHint;
  private TextView countLabel;
  private TextView sendButton;
  private EditText input;

  private VocabBoard(MainActivity host, List<String> words) {
    this.host = host;
    this.pal = host.t;
    this.words = words;
    int screenW = host.getResources().getDisplayMetrics().widthPixels;
    this.maxWordPx = Math.max(host.dp(80), screenW - host.dp(20 + 20 + 10 + 10 + 14 + 2 + 38 + 8));
  }

  static void show(MainActivity host) {
    List<String> stored = WordPills.parse(host.p.getString(VocabDict.PREF, ""));
    new VocabBoard(host, new ArrayList<>(stored)).open();
  }

  private GradientDrawable round(int color, int radiusDp, boolean topOnly) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    float r = host.dp(radiusDp);
    if (topOnly) g.setCornerRadii(new float[] {r, r, r, r, 0, 0, 0, 0});
    else g.setCornerRadius(r);
    return g;
  }

  private void open() {
    LinearLayout wrap = new LinearLayout(host);
    wrap.setOrientation(LinearLayout.VERTICAL);
    wrap.setBackground(round(pal.sheetBg, 24, true));
    wrap.setPadding(host.dp(20), host.dp(10), host.dp(20), host.dp(16));
    wrap.setClipToPadding(false);

    View handle = new View(host);
    handle.setBackground(host.bg(pal.handle, 2));
    LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(host.dp(36), host.dp(4));
    hl.gravity = Gravity.CENTER_HORIZONTAL;
    hl.bottomMargin = host.dp(14);
    wrap.addView(handle, hl);

    // 제목 + 개수 배지
    LinearLayout titleRow = new LinearLayout(host);
    titleRow.setOrientation(LinearLayout.HORIZONTAL);
    titleRow.setGravity(Gravity.CENTER_VERTICAL);
    TextView title = new TextView(host);
    title.setText("자주 쓰는 단어");
    title.setTextSize(19);
    title.setTypeface(Typeface.DEFAULT_BOLD);
    title.setTextColor(pal.ink);
    titleRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
    countLabel = new TextView(host);
    countLabel.setTextSize(12);
    countLabel.setTypeface(Typeface.DEFAULT_BOLD);
    countLabel.setTextColor(pal.sub);
    countLabel.setPadding(host.dp(10), host.dp(4), host.dp(10), host.dp(4));
    countLabel.setBackground(host.bg(pal.field, 30));
    titleRow.addView(countLabel);
    wrap.addView(titleRow);

    TextView subtitle = new TextView(host);
    subtitle.setText(
        "대화 정리와 교정에서 이 단어들로 맞춰 적어요. 띄어쓰기는 그대로 들어가고, 쉼표로 여러 개를 한 번에 넣어도 돼요.");
    subtitle.setTextSize(13);
    subtitle.setTextColor(pal.sub);
    subtitle.setLineSpacing(host.dp(2), 1f);
    LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
    sl.topMargin = host.dp(4);
    wrap.addView(subtitle, sl);

    // ── 알약 보드: 입력칸 바로 위에서 아래→위로 쌓이는 스크롤 영역 ──
    FrameLayout boardBox = new FrameLayout(host);
    boardBox.setBackground(host.bg(pal.bg, 18));
    int boardH =
        Math.max(
            host.dp(120),
            Math.min(
                host.dp(220),
                Math.round(host.getResources().getDisplayMetrics().heightPixels * 0.26f)));
    LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, boardH);
    bl.topMargin = host.dp(12);
    wrap.addView(boardBox, bl);

    scroll = new ScrollView(host);
    scroll.setFillViewport(true);
    scroll.setVerticalScrollBarEnabled(false);
    scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
    boardBox.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

    pillBoard = new BottomUpPillLayout(host, host.dp(8), host.dp(8));
    pillBoard.setPadding(host.dp(10), host.dp(10), host.dp(10), host.dp(10));
    scroll.addView(pillBoard, new FrameLayout.LayoutParams(-1, -2));

    emptyHint = new TextView(host);
    emptyHint.setText("아직 등록한 단어가 없어요\n아래에 단어를 입력하고 ↑ 를 눌러 보세요");
    emptyHint.setTextSize(13);
    emptyHint.setTextColor(pal.sub);
    emptyHint.setGravity(Gravity.CENTER);
    emptyHint.setLineSpacing(host.dp(3), 1f);
    emptyHint.setClickable(false);
    boardBox.addView(emptyHint, new FrameLayout.LayoutParams(-1, -1));

    // ── 채팅방 스타일 입력 바 ──
    LinearLayout inputBar = new LinearLayout(host);
    inputBar.setOrientation(LinearLayout.HORIZONTAL);
    inputBar.setGravity(Gravity.CENTER_VERTICAL);
    inputBar.setBackground(host.bg(pal.field, 24));
    inputBar.setPadding(host.dp(16), host.dp(4), host.dp(4), host.dp(4));
    LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(-1, -2);
    il.topMargin = host.dp(10);
    wrap.addView(inputBar, il);

    input = new EditText(host);
    input.setHint("단어 입력...");
    input.setHintTextColor(pal.sub);
    input.setTextColor(pal.ink);
    input.setTextSize(16);
    input.setBackground(null);
    input.setSingleLine(true);
    input.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
    input.setImeOptions(EditorInfo.IME_ACTION_SEND);
    input.setPadding(0, host.dp(10), host.dp(8), host.dp(10));
    input.setSaveEnabled(false);
    inputBar.addView(input, new LinearLayout.LayoutParams(0, -2, 1));

    sendButton = new TextView(host);
    sendButton.setText("↑");
    sendButton.setTextSize(20);
    sendButton.setTypeface(Typeface.DEFAULT_BOLD);
    sendButton.setGravity(Gravity.CENTER);
    sendButton.setContentDescription("단어 추가");
    sendButton.setClickable(true);
    sendButton.setFocusable(false);
    sendButton.setFocusableInTouchMode(false);
    inputBar.addView(sendButton, new LinearLayout.LayoutParams(host.dp(42), host.dp(42)));

    TextView note = new TextView(host);
    note.setText("추가·삭제는 바로 저장돼요 · 바깥을 누르면 닫혀요");
    note.setTextSize(12);
    note.setTextColor(pal.sub);
    note.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
    nl.topMargin = host.dp(8);
    wrap.addView(note, nl);

    // 기존 단어는 애니메이션 없이 조용히 채운다.
    for (String word : words) pillBoard.addView(pill(word));
    updateEmpty();
    updateCount();
    updateSendState();

    input.addTextChangedListener(
        new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int a, int b, int c) {}

          public void onTextChanged(CharSequence s, int a, int b, int c) {}

          public void afterTextChanged(Editable s) {
            updateSendState();
          }
        });

    // 키보드 Enter(IME_ACTION_SEND/DONE/GO)와 하드웨어 Enter 모두 추가로 동작한다.
    input.setOnEditorActionListener(
        (v, actionId, event) -> {
          if (actionId == EditorInfo.IME_ACTION_SEND
              || actionId == EditorInfo.IME_ACTION_DONE
              || actionId == EditorInfo.IME_ACTION_GO
              || actionId == EditorInfo.IME_NULL) {
            addFromInput();
            return true;
          }
          return false;
        });
    input.setOnKeyListener(
        (v, keyCode, event) -> {
          if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
              && event.getAction() == KeyEvent.ACTION_DOWN) {
            addFromInput();
            return true;
          }
          return false;
        });
    sendButton.setOnClickListener(v -> addFromInput());

    Dialog dialog = new Dialog(host);
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
    dialog.setContentView(wrap);
    dialog.setCancelable(true);
    dialog.setCanceledOnTouchOutside(true);
    Window w = dialog.getWindow();
    if (w != null) {
      w.setBackgroundDrawable(new ColorDrawable(0));
      w.setGravity(Gravity.BOTTOM);
      w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
      w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
      WindowManager.LayoutParams lp = w.getAttributes();
      lp.width = WindowManager.LayoutParams.MATCH_PARENT;
      lp.dimAmount = pal.dark ? 0.62f : 0.35f;
      w.setAttributes(lp);
    }
    dialog.setOnDismissListener(d -> host.rebuild());
    dialog.show();
    if (w != null) {
      w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
    }
    // 처음 열 때는 1층(바닥 줄)이 보이도록 맨 아래로 맞춘다(첫 레이아웃 뒤 한 번).
    pillBoard.afterNextLayout(
        () -> scroll.scrollTo(0, Math.max(0, pillBoard.getHeight() - scroll.getHeight())));
  }

  // 알약 하나: ( 단어  × ). × 는 손가락으로 누르기 편하게 38dp 너비를 준다.
  private View pill(final String word) {
    LinearLayout pill = new LinearLayout(host);
    pill.setOrientation(LinearLayout.HORIZONTAL);
    pill.setGravity(Gravity.CENTER_VERTICAL);
    GradientDrawable bg = host.bg(pal.surface, 21);
    bg.setStroke(Math.max(1, host.dp(1)), pal.cardBorder);
    pill.setBackground(bg);
    pill.setPadding(host.dp(14), 0, host.dp(2), 0);
    pill.setMinimumHeight(host.dp(42));

    TextView label = new TextView(host);
    label.setText(word);
    label.setTextSize(15);
    label.setTextColor(pal.ink);
    label.setSingleLine(true);
    label.setEllipsize(TextUtils.TruncateAt.END);
    label.setMaxWidth(maxWordPx);
    label.setPadding(0, host.dp(9), 0, host.dp(9));
    pill.addView(label);

    final TextView close = new TextView(host);
    close.setText("×");
    close.setTextSize(18);
    close.setTextColor(pal.sub);
    close.setGravity(Gravity.CENTER);
    close.setMinWidth(host.dp(38));
    close.setMinHeight(host.dp(38));
    close.setPadding(host.dp(8), 0, host.dp(8), 0);
    close.setContentDescription(word + " 지우기");
    close.setClickable(true);
    close.setOnClickListener(v -> removePill(word, pill, close));
    pill.addView(close);
    return pill;
  }

  private void updateSendState() {
    if (sendButton == null || input == null) return;
    boolean ready = !input.getText().toString().trim().isEmpty();
    sendButton.setBackground(
        host.bg(ready ? pal.accent : AppTheme.mix(pal.field, pal.sub, 0.30f), 21));
    sendButton.setTextColor(ready ? pal.onAccent : pal.sub);
    sendButton.setAlpha(ready ? 1f : 0.7f);
  }

  private void updateEmpty() {
    if (emptyHint != null) emptyHint.setVisibility(words.isEmpty() ? View.VISIBLE : View.GONE);
  }

  private void updateCount() {
    if (countLabel != null) countLabel.setText(words.size() + "개");
  }

  private void save() {
    host.p.edit().putString(VocabDict.PREF, WordPills.format(words)).apply();
  }

  private void addFromInput() {
    if (input == null) return;
    String text = input.getText().toString();
    if (text.trim().isEmpty()) {
      input.setText("");
      return;
    }
    List<String> next = WordPills.add(words, text);
    int oldSize = words.size();
    int added = next.size() - oldSize;
    input.setText("");
    updateSendState();
    if (added <= 0) {
      // 중복이거나 가득 찬 경우: 토스트 대신 이미 있는 알약을 살짝 튀겨 알려 준다.
      for (String token : WordPills.splitInput(text)) {
        int existing = indexOfWord(token);
        if (existing >= 0 && existing < pillBoard.getChildCount()) {
          pulse(pillBoard.getChildAt(existing));
          break;
        }
      }
      return;
    }
    words.clear();
    words.addAll(next);
    save();
    for (int i = oldSize; i < words.size(); i++) {
      View pill = pill(words.get(i));
      pill.setAlpha(0f);
      pill.setTranslationY(-host.dp(28));
      pillBoard.addView(pill);
    }
    updateEmpty();
    updateCount();
    final int firstNew = oldSize;
    final int lastNew = words.size() - 1;
    pillBoard.afterNextLayout(
        () -> {
          for (int i = firstNew; i <= lastNew && i < pillBoard.getChildCount(); i++) {
            View pill = pillBoard.getChildAt(i);
            ObjectAnimator drop =
                ObjectAnimator.ofFloat(pill, "translationY", -host.dp(28), 0f);
            drop.setDuration(240);
            drop.setInterpolator(new OvershootInterpolator(1.4f));
            ObjectAnimator fade = ObjectAnimator.ofFloat(pill, "alpha", 0f, 1f);
            fade.setDuration(160);
            fade.setInterpolator(new DecelerateInterpolator());
            AnimatorSet set = new AnimatorSet();
            set.playTogether(drop, fade);
            set.start();
          }
          revealPill(lastNew);
        });
  }

  private int indexOfWord(String word) {
    String key = word == null ? "" : word.trim().toLowerCase(Locale.ROOT);
    for (int i = 0; i < words.size(); i++) {
      if (words.get(i).toLowerCase(Locale.ROOT).equals(key)) return i;
    }
    return -1;
  }

  // 너무 길어져 스크롤이 생겼을 때 새 알약이 화면 안에 들어오도록 부드럽게 옮긴다.
  private void revealPill(int index) {
    if (scroll == null || index < 0 || index >= pillBoard.getChildCount()) return;
    View pill = pillBoard.getChildAt(index);
    int top = pill.getTop() - host.dp(8);
    int bottom = pill.getBottom() + host.dp(8);
    int viewTop = scroll.getScrollY();
    int viewBottom = viewTop + scroll.getHeight();
    if (top < viewTop) scroll.smoothScrollTo(0, Math.max(0, top));
    else if (bottom > viewBottom)
      scroll.smoothScrollTo(0, Math.max(0, bottom - scroll.getHeight()));
  }

  private void pulse(View v) {
    ObjectAnimator up = ObjectAnimator.ofFloat(v, "scaleX", 1f, 1.06f);
    ObjectAnimator upY = ObjectAnimator.ofFloat(v, "scaleY", 1f, 1.06f);
    AnimatorSet first = new AnimatorSet();
    first.playTogether(up, upY);
    first.setDuration(90);
    AnimatorSet back = new AnimatorSet();
    back.playTogether(
        ObjectAnimator.ofFloat(v, "scaleX", 1.06f, 1f),
        ObjectAnimator.ofFloat(v, "scaleY", 1.06f, 1f));
    back.setDuration(110);
    back.setInterpolator(new DecelerateInterpolator());
    AnimatorSet whole = new AnimatorSet();
    whole.playSequentially(first, back);
    whole.start();
  }

  // × 를 누르면 140ms 동안 scale 1→0.6·alpha 1→0 으로 작아진 뒤 목록에서 뺀다.
  private void removePill(final String word, final View pill, TextView close) {
    if (pill.getParent() == null) return;
    close.setOnClickListener(null);
    close.setEnabled(false);
    ObjectAnimator sx = ObjectAnimator.ofFloat(pill, "scaleX", 1f, 0.6f);
    ObjectAnimator sy = ObjectAnimator.ofFloat(pill, "scaleY", 1f, 0.6f);
    ObjectAnimator fade = ObjectAnimator.ofFloat(pill, "alpha", 1f, 0f);
    AnimatorSet set = new AnimatorSet();
    set.playTogether(sx, sy, fade);
    set.setDuration(140);
    set.setInterpolator(new DecelerateInterpolator());
    set.addListener(
        new AnimatorListenerAdapter() {
          private boolean ended;

          @Override
          public void onAnimationEnd(Animator animation) {
            if (ended) return;
            ended = true;
            finishRemove(word, pill);
          }
        });
    set.start();
  }

  private void finishRemove(String word, View pill) {
    int idx = words.indexOf(word);
    if (idx < 0 || pill.getParent() == null) return;
    // 빼기 전 나머지 알약들의 자리를 기록해 두고, 재배치 뒤 부드럽게 제자리로 내려앉힌다.
    final Map<View, Integer> oldTops = new IdentityHashMap<>();
    for (int i = 0; i < pillBoard.getChildCount(); i++) {
      View child = pillBoard.getChildAt(i);
      if (child != pill) oldTops.put(child, child.getTop());
    }
    words.remove(idx);
    save();
    pillBoard.removeView(pill);
    updateEmpty();
    updateCount();
    if (words.isEmpty() && scroll != null) scroll.scrollTo(0, 0);
    pillBoard.afterNextLayout(
        () -> {
          for (int i = 0; i < pillBoard.getChildCount(); i++) {
            View child = pillBoard.getChildAt(i);
            Integer old = oldTops.get(child);
            if (old == null) continue;
            int delta = old - child.getTop();
            if (delta != 0) {
              child.setTranslationY(delta);
              child
                  .animate()
                  .translationY(0f)
                  .setDuration(180)
                  .setInterpolator(new DecelerateInterpolator())
                  .start();
            }
          }
        });
  }
}
