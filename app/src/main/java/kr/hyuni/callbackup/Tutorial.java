package kr.hyuni.callbackup;

import android.app.Activity;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.StyleSpan;
import android.view.*;
import android.widget.*;
import java.util.*;

// Spotlight coachmark tutorial: a soft dimmed overlay with a clear hole around the highlighted
// control, an explanation card and 이전 / 다음 / 건너뛰기 buttons. Replayable from 환경 설정.
//
// v1.0.1:
//  - 카드가 상태바·내비게이션 바·컷아웃 뒤로 밀려 잘리지 않도록 안전 영역 안쪽으로 클램프
//    (TutorialLayout 순수 계산 + WindowInsets).
//  - 화면 전체를 차지하는 대상(list 등)은 구멍 위치 대신 하단 기본 자리에 카드를 둔다.
//  - Step 에 onShow(화면 전환)와 hole 탭 옵션(onHoleTap 커스텀 액션 / 다음 단계 넘어가기) 추가.
//  - 스포트라이트 구멍을 직접 탭해 다음 단계로 넘어가거나(예: 4/9 가짜 대화방 진입) 커스텀
//    액션을 실행할 수 있다.
final class Tutorial {
  static final class Step {
    final View target;
    final String title, body;
    final Runnable onShow; // 단계가 보일 때(이전/다음/구멍 탭으로 들어올 때) 실행
    final boolean holeTapAdvances; // 구멍을 탭하면 다음 단계로
    final Runnable onHoleTap; // 구멍을 탭했을 때의 커스텀 액션(있으면 다음 단계 대신)

    Step(View target, String title, String body) {
      this(target, title, body, null, false, null);
    }

    Step(View target, String title, String body, Runnable onShow) {
      this(target, title, body, onShow, false, null);
    }

    Step(
        View target,
        String title,
        String body,
        Runnable onShow,
        boolean holeTapAdvances,
        Runnable onHoleTap) {
      this.target = target;
      this.title = title;
      this.body = body;
      this.onShow = onShow;
      this.holeTapAdvances = holeTapAdvances;
      this.onHoleTap = onHoleTap;
    }
  }

  interface Done {
    void run();
  }

  static Tutorial show(Activity a, List<Step> steps, Done done) {
    if (a == null || a.isFinishing() || steps == null || steps.isEmpty()) {
      if (done != null) done.run();
      return null;
    }
    ViewGroup content = a.findViewById(android.R.id.content);
    if (content == null) {
      if (done != null) done.run();
      return null;
    }
    Tutorial t = new Tutorial(a, content, steps, done);
    t.build();
    return t;
  }

  final Activity a;
  final ViewGroup content;
  final List<Step> steps;
  final Done done;
  int index = 0;
  boolean finished;
  FrameLayout overlay;
  Spotlight spot;
  LinearLayout card;
  TextView titleView, bodyView, prevView, nextView, stepCount;
  AppTheme.Palette pal;
  Rect holeRect;
  int safeTop, safeBottom;
  boolean insetsKnown;
  int retries;

  private Tutorial(Activity a, ViewGroup content, List<Step> steps, Done done) {
    this.a = a;
    this.content = content;
    this.steps = steps;
    this.done = done;
  }

  int dp(int n) {
    return Math.round(n * a.getResources().getDisplayMetrics().density);
  }

  void build() {
    pal = AppTheme.load(a.getSharedPreferences("vault", 0));
    overlay = new FrameLayout(a);
    overlay.setClickable(true);
    overlay.setOnApplyWindowInsetsListener(
        (v, insets) -> {
          captureInsets(insets);
          return insets;
        });
    spot = new Spotlight(a, pal.accent, this::onSpotTap);
    overlay.addView(spot, new FrameLayout.LayoutParams(-1, -1));

    card = new LinearLayout(a);
    card.setOrientation(LinearLayout.VERTICAL);
    GradientDrawable bg = new GradientDrawable();
    bg.setColor(pal.surface);
    bg.setCornerRadius(dp(20));
    bg.setStroke(Math.max(1, dp(1)), pal.divider);
    card.setBackground(bg);
    card.setElevation(dp(10));
    card.setPadding(dp(18), dp(14), dp(18), dp(12));

    LinearLayout head = new LinearLayout(a);
    head.setOrientation(LinearLayout.HORIZONTAL);
    head.setGravity(Gravity.CENTER_VERTICAL);
    stepCount = new TextView(a);
    stepCount.setTextSize(12);
    stepCount.setTextColor(pal.sub);
    stepCount.setTypeface(Typeface.DEFAULT_BOLD);
    head.addView(stepCount);
    View gap = new View(a);
    head.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
    TextView skipView = new TextView(a);
    skipView.setText("건너뛰기");
    skipView.setTextSize(13);
    skipView.setTextColor(pal.sub);
    skipView.setPadding(dp(10), dp(6), dp(2), dp(6));
    skipView.setOnClickListener(v -> finish());
    head.addView(skipView);
    card.addView(head);

    titleView = new TextView(a);
    titleView.setTextSize(18);
    titleView.setTextColor(pal.ink);
    titleView.setTypeface(Typeface.DEFAULT_BOLD);
    LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
    tl.topMargin = dp(6);
    card.addView(titleView, tl);

    bodyView = new TextView(a);
    bodyView.setTextSize(14);
    bodyView.setTextColor(pal.sub);
    bodyView.setLineSpacing(dp(3), 1f);
    LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
    bl.topMargin = dp(6);
    card.addView(bodyView, bl);

    LinearLayout foot = new LinearLayout(a);
    foot.setOrientation(LinearLayout.HORIZONTAL);
    foot.setGravity(Gravity.CENTER_VERTICAL);
    LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, -2);
    fl.topMargin = dp(12);
    prevView = button("이전", false);
    prevView.setOnClickListener(
        v -> {
          if (index > 0) {
            retries = 0;
            index--;
            update();
          }
        });
    nextView = button("다음", true);
    nextView.setOnClickListener(v -> next());
    foot.addView(prevView, new LinearLayout.LayoutParams(0, -2, 1));
    View fgap = new View(a);
    foot.addView(fgap, new LinearLayout.LayoutParams(dp(8), 1));
    foot.addView(nextView, new LinearLayout.LayoutParams(0, -2, 1));
    card.addView(foot, fl);

    FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-1, -2);
    clp.setMargins(dp(16), 0, dp(16), 0);
    clp.gravity = Gravity.BOTTOM;
    clp.bottomMargin = dp(24);
    overlay.addView(card, clp);
    content.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
    overlay.post(this::update);
  }

  TextView button(String text, boolean primary) {
    TextView b = new TextView(a);
    b.setText(text);
    b.setTextSize(15);
    b.setTypeface(Typeface.DEFAULT_BOLD);
    b.setTextColor(primary ? pal.onAccent : pal.ink);
    b.setGravity(Gravity.CENTER);
    b.setPadding(dp(12), dp(12), dp(12), dp(12));
    GradientDrawable g = new GradientDrawable();
    g.setColor(primary ? pal.accent : pal.field);
    g.setCornerRadius(dp(14));
    b.setBackground(g);
    return b;
  }

  void next() {
    if (overlay == null) return;
    if (index >= steps.size() - 1) finish();
    else {
      retries = 0;
      index++;
      update();
    }
  }

  // 다른 곳(예: 4/9 스포트라이트 구멍)에서 특정 단계로 자연스럽게 이동할 때 쓴다.
  void goTo(int i) {
    if (overlay == null || i < 0 || i >= steps.size()) return;
    retries = 0;
    index = i;
    update();
  }

  int currentIndex() {
    return index;
  }

  void onSpotTap(float x, float y) {
    if (overlay == null || holeRect == null) return;
    Step step = steps.get(index);
    int slop = dp(6);
    Rect hit =
        new Rect(
            holeRect.left - slop, holeRect.top - slop, holeRect.right + slop, holeRect.bottom + slop);
    if (!hit.contains((int) x, (int) y)) return;
    if (step.onHoleTap != null) step.onHoleTap.run();
    else if (step.holeTapAdvances) next();
  }

  // **굵게** 표시를 실제 굵은 글씨로 그린다(마크다운 기호는 화면에 보이지 않게).
  static CharSequence styledBody(String s) {
    if (s == null) return "";
    if (!s.contains("**")) return s;
    SpannableStringBuilder sb = new SpannableStringBuilder();
    int i = 0;
    while (i < s.length()) {
      int open = s.indexOf("**", i);
      if (open < 0) {
        sb.append(s, i, s.length());
        break;
      }
      sb.append(s, i, open);
      int close = s.indexOf("**", open + 2);
      if (close < 0) {
        sb.append(s, open, s.length());
        break;
      }
      int start = sb.length();
      sb.append(s, open + 2, close);
      sb.setSpan(
          new StyleSpan(Typeface.BOLD), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      i = close + 2;
    }
    return sb;
  }

  void update() {
    if (overlay == null || overlay.getParent() == null) return;
    final int at = index;
    final Step step = steps.get(index);
    stepCount.setText((index + 1) + " / " + steps.size());
    titleView.setText(step.title == null ? "" : step.title);
    bodyView.setText(styledBody(step.body));
    prevView.setVisibility(index > 0 ? View.VISIBLE : View.INVISIBLE);
    nextView.setText(index >= steps.size() - 1 ? "완료" : "다음");

    if (step.onShow != null) step.onShow.run();
    if (overlay == null) return; // onShow 가 화면을 넘기며 오버레이를 닫았을 수 있다.

    if (step.target != null && (step.target.getWidth() == 0 || !step.target.isShown())) {
      if (retries < 25) {
        retries++;
        holeRect = null;
        spot.setHole(null);
        overlay.postDelayed(
            () -> {
              if (overlay != null && index == at) update();
            },
            40);
        return;
      }
    }
    retries = 0;

    Rect trect = null;
    Rect hole = null;
    if (step.target != null && step.target.getWidth() > 0 && step.target.isShown()) {
      int[] oloc = new int[2], tloc = new int[2];
      overlay.getLocationInWindow(oloc);
      step.target.getLocationInWindow(tloc);
      int left = tloc[0] - oloc[0], top = tloc[1] - oloc[1];
      trect = new Rect(left, top, left + step.target.getWidth(), top + step.target.getHeight());
      if (trect.bottom > 0 && trect.top < overlay.getHeight()) {
        int pad = dp(6);
        hole = new Rect(trect.left - pad, trect.top - pad, trect.right + pad, trect.bottom + pad);
      } else {
        trect = null;
      }
    }
    holeRect = hole;
    spot.setHole(hole);
    final Rect target = trect;
    overlay.post(() -> layoutCard(target));
  }

  void captureInsets(WindowInsets wi) {
    if (wi == null) return;
    try {
      int top, bottom;
      if (Build.VERSION.SDK_INT >= 30) {
        Insets t =
            wi.getInsets(WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout());
        Insets b =
            wi.getInsets(WindowInsets.Type.navigationBars() | WindowInsets.Type.displayCutout());
        top = t.top;
        bottom = b.bottom;
      } else {
        top = wi.getSystemWindowInsetTop();
        bottom = wi.getSystemWindowInsetBottom();
        if (Build.VERSION.SDK_INT >= 28) {
          DisplayCutout dc = wi.getDisplayCutout();
          if (dc != null) {
            top = Math.max(top, dc.getSafeInsetTop());
            bottom = Math.max(bottom, dc.getSafeInsetBottom());
          }
        }
      }
      safeTop = Math.max(0, top);
      safeBottom = Math.max(0, bottom);
      insetsKnown = true;
    } catch (Exception ignored) {
    }
  }

  int dimen(String name) {
    try {
      int id = a.getResources().getIdentifier(name, "dimen", "android");
      return id > 0 ? a.getResources().getDimensionPixelSize(id) : 0;
    } catch (Exception e) {
      return 0;
    }
  }

  void readSafeInsets() {
    if (!insetsKnown) {
      try {
        WindowInsets wi = overlay == null ? null : overlay.getRootWindowInsets();
        if (wi != null) captureInsets(wi);
      } catch (Exception ignored) {
      }
    }
    if (!insetsKnown) {
      // API 호환 fallback: 시스템 리소스로 상태바·내비게이션 바 높이를 읽는다.
      safeTop = dimen("status_bar_height");
      safeBottom = dimen("navigation_bar_height");
    }
  }

  void layoutCard(Rect trect) {
    if (overlay == null || overlay.getParent() == null) return;
    readSafeInsets();
    int ch = card.getHeight();
    if (ch == 0) {
      overlay.post(() -> layoutCard(trect));
      return;
    }
    int oh = overlay.getHeight();
    if (oh <= 0) return;
    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) card.getLayoutParams();
    lp.topMargin = 0;
    lp.bottomMargin = 0;
    int gap = dp(14);
    boolean tooTall = ch > oh - safeTop - safeBottom - dp(8);
    boolean full =
        trect != null
            && TutorialLayout.fullScreenTarget(trect.top, trect.bottom, oh, safeTop, safeBottom);
    if (trect == null || full || tooTall) {
      lp.gravity = Gravity.BOTTOM;
      lp.bottomMargin = TutorialLayout.baseBottom(safeBottom, dp(24));
    } else if (trect.centerY() < (safeTop + oh - safeBottom) / 2) {
      lp.gravity = Gravity.TOP;
      lp.topMargin =
          TutorialLayout.topMargin(oh, ch, trect.bottom, safeTop, safeBottom, gap);
    } else {
      lp.gravity = Gravity.BOTTOM;
      lp.bottomMargin =
          TutorialLayout.bottomMargin(oh, ch, trect.top, safeTop, safeBottom, gap);
    }
    card.setLayoutParams(lp);
  }

  void removeOverlay() {
    if (overlay != null && overlay.getParent() instanceof ViewGroup) {
      try {
        ((ViewGroup) overlay.getParent()).removeView(overlay);
      } catch (Exception ignored) {
      }
    }
    overlay = null;
    holeRect = null;
  }

  // 건너뛰기·완료: 오버레이를 닫고 Done 콜백을 부른다.
  void finish() {
    if (finished) return;
    finished = true;
    removeOverlay();
    if (done != null) done.run();
  }

  // 다른 화면으로 자연스럽게 넘어갈 때(9/9 AI 설정 등): 오버레이만 조용히 닫는다.
  void dismiss() {
    finished = true;
    removeOverlay();
  }

  // Dim layer with a clear rounded hole around the highlighted control and a soft accent ring.
  static final class Spotlight extends View {
    interface Tap {
      void onTap(float x, float y);
    }

    private final Paint dim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Rect hole;
    private final float radius;
    private final Context context;
    private final Tap tap;
    private float downX, downY;

    Spotlight(Context c, int ringColor, Tap tap) {
      super(c);
      context = c;
      this.tap = tap;
      setClickable(true);
      setLayerType(LAYER_TYPE_SOFTWARE, null);
      dim.setColor(0x99000000);
      clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
      ring.setStyle(Paint.Style.STROKE);
      ring.setStrokeWidth(Math.max(1, dp(c, 2)));
      ring.setColor(ringColor);
      radius = dp(c, 14);
    }

    static float dp(Context c, int n) {
      return Math.round(n * c.getResources().getDisplayMetrics().density);
    }

    void setHole(Rect r) {
      hole = r;
      invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
      if (!isEnabled()) return false;
      switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          downX = e.getX();
          downY = e.getY();
          return true;
        case MotionEvent.ACTION_UP:
          if (tap != null
              && Math.abs(e.getX() - downX) < dp(context, 12)
              && Math.abs(e.getY() - downY) < dp(context, 12)) tap.onTap(e.getX(), e.getY());
          return true;
        case MotionEvent.ACTION_CANCEL:
          return true;
        default:
          return true;
      }
    }

    @Override
    protected void onDraw(Canvas canvas) {
      canvas.drawRect(0, 0, getWidth(), getHeight(), dim);
      if (hole != null) {
        RectF rf = new RectF(hole);
        canvas.drawRoundRect(rf, radius, radius, clear);
        canvas.drawRoundRect(rf, radius, radius, ring);
      }
    }
  }
}
