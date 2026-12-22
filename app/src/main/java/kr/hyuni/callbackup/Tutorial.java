package kr.hyuni.callbackup;

import android.app.Activity;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import java.util.*;

// Spotlight coachmark tutorial: a soft dimmed overlay with a clear hole around the highlighted
// control, an explanation card and 이전 / 다음 / 건너뛰기 buttons. Replayable from 환경 설정.
final class Tutorial {
  static final class Step {
    final View target;
    final String title, body;

    Step(View target, String title, String body) {
      this.target = target;
      this.title = title;
      this.body = body;
    }
  }

  interface Done {
    void run();
  }

  static void show(Activity a, List<Step> steps, Done done) {
    if (a == null || a.isFinishing() || steps == null || steps.isEmpty()) {
      if (done != null) done.run();
      return;
    }
    ViewGroup content = a.findViewById(android.R.id.content);
    if (content == null) {
      if (done != null) done.run();
      return;
    }
    new Tutorial(a, content, steps, done).build();
  }

  final Activity a;
  final ViewGroup content;
  final List<Step> steps;
  final Done done;
  int index = 0;
  FrameLayout overlay;
  Spotlight spot;
  LinearLayout card;
  TextView titleView, bodyView, prevView, nextView, stepCount;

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
    overlay = new FrameLayout(a);
    overlay.setClickable(true);
    spot = new Spotlight(a);
    overlay.addView(spot, new FrameLayout.LayoutParams(-1, -1));

    card = new LinearLayout(a);
    card.setOrientation(LinearLayout.VERTICAL);
    GradientDrawable bg = new GradientDrawable();
    bg.setColor(0xffffffff);
    bg.setCornerRadius(dp(20));
    card.setBackground(bg);
    card.setElevation(dp(10));
    card.setPadding(dp(18), dp(14), dp(18), dp(12));

    LinearLayout head = new LinearLayout(a);
    head.setOrientation(LinearLayout.HORIZONTAL);
    head.setGravity(Gravity.CENTER_VERTICAL);
    stepCount = new TextView(a);
    stepCount.setTextSize(12);
    stepCount.setTextColor(0xff6b7684);
    stepCount.setTypeface(Typeface.DEFAULT_BOLD);
    head.addView(stepCount);
    View gap = new View(a);
    head.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
    TextView skipView = new TextView(a);
    skipView.setText("건너뛰기");
    skipView.setTextSize(13);
    skipView.setTextColor(0xff6b7684);
    skipView.setPadding(dp(10), dp(6), dp(2), dp(6));
    skipView.setOnClickListener(v -> finish());
    head.addView(skipView);
    card.addView(head);

    titleView = new TextView(a);
    titleView.setTextSize(18);
    titleView.setTextColor(0xff191f28);
    titleView.setTypeface(Typeface.DEFAULT_BOLD);
    LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-1, -2);
    tl.topMargin = dp(6);
    card.addView(titleView, tl);

    bodyView = new TextView(a);
    bodyView.setTextSize(14);
    bodyView.setTextColor(0xff4e5968);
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
            index--;
            update();
          }
        });
    nextView = button("다음", true);
    nextView.setOnClickListener(
        v -> {
          if (index >= steps.size() - 1) finish();
          else {
            index++;
            update();
          }
        });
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
    b.setTextColor(0xff191f28);
    b.setGravity(Gravity.CENTER);
    b.setPadding(dp(12), dp(12), dp(12), dp(12));
    GradientDrawable g = new GradientDrawable();
    g.setColor(primary ? 0xfffee504 : 0xfff2f4f6);
    g.setCornerRadius(dp(14));
    b.setBackground(g);
    return b;
  }

  void update() {
    if (overlay == null || overlay.getParent() == null) return;
    Step step = steps.get(index);
    stepCount.setText((index + 1) + " / " + steps.size());
    titleView.setText(step.title == null ? "" : step.title);
    bodyView.setText(step.body == null ? "" : step.body);
    prevView.setVisibility(index > 0 ? View.VISIBLE : View.INVISIBLE);
    nextView.setText(index >= steps.size() - 1 ? "완료" : "다음");

    Rect trect = null;
    Rect hole = null;
    if (step.target != null && step.target.getWidth() > 0) {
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
    spot.setHole(hole);
    final Rect target = trect;
    overlay.post(() -> layoutCard(target));
  }

  void layoutCard(Rect trect) {
    if (overlay == null || overlay.getParent() == null) return;
    int ch = card.getHeight();
    if (ch == 0) {
      overlay.post(() -> layoutCard(trect));
      return;
    }
    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) card.getLayoutParams();
    int oh = overlay.getHeight();
    lp.topMargin = 0;
    lp.bottomMargin = 0;
    if (trect == null) {
      lp.gravity = Gravity.BOTTOM;
      lp.bottomMargin = dp(24);
    } else if (trect.centerY() < oh / 2) {
      lp.gravity = Gravity.TOP;
      lp.topMargin = Math.max(dp(16), Math.min(oh - ch - dp(16), trect.bottom + dp(14)));
    } else {
      lp.gravity = Gravity.BOTTOM;
      lp.bottomMargin = Math.max(dp(16), Math.min(oh - ch - dp(16), oh - trect.top + dp(14)));
    }
    card.setLayoutParams(lp);
  }

  void finish() {
    if (overlay != null && overlay.getParent() instanceof ViewGroup) {
      try {
        ((ViewGroup) overlay.getParent()).removeView(overlay);
      } catch (Exception ignored) {
      }
    }
    overlay = null;
    if (done != null) done.run();
  }

  // Dim layer with a clear rounded hole around the highlighted control and a soft yellow ring.
  static final class Spotlight extends View {
    private final Paint dim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Rect hole;
    private final float radius;
    private final Context context;

    Spotlight(Context c) {
      super(c);
      context = c;
      setLayerType(LAYER_TYPE_SOFTWARE, null);
      dim.setColor(0x99000000);
      clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
      ring.setStyle(Paint.Style.STROKE);
      ring.setStrokeWidth(Math.max(1, dp(c, 2)));
      ring.setColor(0xfffee504);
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
