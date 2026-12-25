package kr.hyuni.callbackup;

import android.app.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;

// Light, Kakao/Toss-style bottom sheet that now follows the app theme (라이트·다크·파스텔):
// rounded top corners, thin dividers, charcoal/ink title, muted subtitle, pill badges and
// thick soft section bars. Used for every 메뉴·안내·설정 시트.
final class Sheet {
  static final int BG = 0xffffffff,
      INK = 0xff191f28,
      SUB = 0xff6b7684,
      HANDLE = 0xffd1d6db,
      DIVIDER = 0xffeef0f2,
      FIELD = 0xfff2f4f6,
      CHEVRON = 0xffb0b8c1,
      MINT = 0xffe0f4ea,
      YELLOW = 0xfffee504,
      PILL_RED = 0xfffde7e3,
      PILL_GRAY = 0xffeef1f4,
      WHITE = 0xffffffff,
      DARK = 0xff191f28;
  // Legacy names kept so older callers keep compiling.
  static final int GREEN = 0xff123c34, CARD = 0xfff7f8fa;

  final Activity activity;
  final Dialog dialog;
  final LinearLayout column;
  final ScrollView scroll;
  final AppTheme.Palette pal;

  private Sheet(Activity a, Dialog d, LinearLayout col, ScrollView sc, AppTheme.Palette p) {
    activity = a;
    dialog = d;
    column = col;
    scroll = sc;
    pal = p;
  }

  static int dp(Activity a, int n) {
    return Math.round(n * a.getResources().getDisplayMetrics().density);
  }

  int dp(int n) {
    return dp(activity, n);
  }

  static AppTheme.Palette palette(Activity a) {
    return AppTheme.load(a.getSharedPreferences("vault", 0));
  }

  static GradientDrawable round(int color, int radius, boolean topOnly) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    float r = radius;
    if (topOnly) g.setCornerRadii(new float[] {r, r, r, r, 0, 0, 0, 0});
    else g.setCornerRadius(r);
    return g;
  }

  // Maps the legacy semantic badge colors (YELLOW/MINT/PILL_RED/PILL_GRAY) to the active theme.
  static int tone(Activity a, int color) {
    AppTheme.Palette p = palette(a);
    if (color == YELLOW) return p.accent;
    if (color == MINT) return p.pillMint;
    if (color == PILL_RED) return p.pillRed;
    if (color == PILL_GRAY || color == 0) return p.pillGray;
    return color;
  }

  static TextView pill(Activity a, String text, int color, int textColor) {
    AppTheme.Palette p = palette(a);
    int bg = tone(a, color);
    TextView t = new TextView(a);
    t.setText(text);
    t.setTextSize(11);
    t.setTextColor(bg == p.accent || textColor == WHITE ? p.onAccent : p.ink);
    t.setTypeface(Typeface.DEFAULT_BOLD);
    t.setSingleLine();
    t.setPadding(dp(a, 8), dp(a, 3), dp(a, 8), dp(a, 3));
    t.setBackground(round(bg, 30, false));
    return t;
  }

  static Sheet open(Activity a, String title, String subtitle) {
    AppTheme.Palette p = palette(a);
    LinearLayout wrap = new LinearLayout(a);
    wrap.setOrientation(LinearLayout.VERTICAL);
    wrap.setBackground(round(p.sheetBg, dp(a, 24), true));
    wrap.setPadding(dp(a, 20), dp(a, 10), dp(a, 20), dp(a, 24));

    View handle = new View(a);
    handle.setBackground(round(p.handle, dp(a, 2), false));
    LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(a, 36), dp(a, 4));
    hl.gravity = Gravity.CENTER_HORIZONTAL;
    hl.bottomMargin = dp(a, 16);
    wrap.addView(handle, hl);

    if (title != null && !title.isEmpty()) {
      TextView t = new TextView(a);
      t.setText(title);
      t.setTextSize(19);
      t.setTextColor(p.ink);
      t.setTypeface(Typeface.DEFAULT_BOLD);
      wrap.addView(t);
    }
    if (subtitle != null && !subtitle.isEmpty()) {
      TextView s = new TextView(a);
      s.setText(subtitle);
      s.setTextSize(13);
      s.setTextColor(p.sub);
      s.setLineSpacing(dp(a, 3), 1f);
      LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
      sl.topMargin = dp(a, 5);
      wrap.addView(s, sl);
    }

    ScrollView sc = new ScrollView(a);
    LinearLayout col = new LinearLayout(a);
    col.setOrientation(LinearLayout.VERTICAL);
    sc.addView(col);
    LinearLayout.LayoutParams sl2 = new LinearLayout.LayoutParams(-1, -2);
    sl2.topMargin = dp(a, 12);
    wrap.addView(sc, sl2);

    Dialog d = new Dialog(a);
    d.requestWindowFeature(Window.FEATURE_NO_TITLE);
    d.setContentView(wrap);
    d.setCancelable(true);
    d.setCanceledOnTouchOutside(true);
    Window w = d.getWindow();
    if (w != null) {
      w.setBackgroundDrawable(new ColorDrawable(0));
      w.setGravity(Gravity.BOTTOM);
      w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
      w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
      WindowManager.LayoutParams lp = w.getAttributes();
      lp.width = WindowManager.LayoutParams.MATCH_PARENT;
      lp.dimAmount = p.dark ? 0.62f : 0.35f;
      w.setAttributes(lp);
    }
    d.show();
    if (w != null) w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
    return new Sheet(a, d, col, sc, p);
  }

  void capHeight() {
    final int limit = (int) (activity.getResources().getDisplayMetrics().heightPixels * 0.76);
    scroll.post(
        () -> {
          if (column.getHeight() > limit) {
            ViewGroup.LayoutParams lp = scroll.getLayoutParams();
            lp.height = limit;
            scroll.setLayoutParams(lp);
          }
        });
  }

  void divider() {
    View line = new View(activity);
    line.setBackgroundColor(pal.divider);
    int h = Math.max(1, Math.round(activity.getResources().getDisplayMetrics().density * 0.8f));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, h);
    column.addView(line, lp);
  }

  // Thick 8dp soft-gray section bar that unmistakably splits groups inside a sheet.
  Sheet sectionDivider() {
    View bar = new View(activity);
    GradientDrawable g = new GradientDrawable();
    g.setColor(pal.section);
    g.setCornerRadius(dp(4));
    bar.setBackground(g);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(2, dp(8)));
    lp.topMargin = dp(8);
    lp.bottomMargin = dp(2);
    column.addView(bar, lp);
    return this;
  }

  // Flat row: label + optional pill badge + chevron, optional one-line description underneath.
  Sheet row(String label, String desc, String badge, int badgeColor, Runnable action) {
    LinearLayout item = new LinearLayout(activity);
    item.setOrientation(LinearLayout.VERTICAL);
    item.setPadding(dp(2), dp(15), dp(2), dp(15));
    item.setClickable(true);

    LinearLayout top = new LinearLayout(activity);
    top.setOrientation(LinearLayout.HORIZONTAL);
    top.setGravity(Gravity.CENTER_VERTICAL);
    TextView name = new TextView(activity);
    name.setText(label == null ? "" : label);
    name.setTextSize(16);
    name.setTextColor(pal.ink);
    name.setTypeface(Typeface.DEFAULT_BOLD);
    top.addView(name);
    if (badge != null && !badge.isEmpty()) {
      TextView b = pill(activity, badge, badgeColor == 0 ? PILL_GRAY : badgeColor, pal.ink);
      LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
      bl.leftMargin = dp(8);
      top.addView(b, bl);
    }
    View gap = new View(activity);
    top.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
    TextView arrow = new TextView(activity);
    arrow.setText("›");
    arrow.setTextSize(20);
    arrow.setTextColor(pal.chevron);
    top.addView(arrow);
    item.addView(top);

    if (desc != null && !desc.isEmpty()) {
      TextView d = new TextView(activity);
      d.setText(desc);
      d.setTextSize(13);
      d.setTextColor(pal.sub);
      d.setLineSpacing(dp(2), 1f);
      LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
      dl.topMargin = dp(4);
      item.addView(d, dl);
    }
    column.addView(item, new LinearLayout.LayoutParams(-1, -2));
    item.setOnClickListener(
        v -> {
          dismiss();
          if (action != null) action.run();
        });
    divider();
    capHeight();
    return this;
  }

  // Flat row with an inline pill action: the row itself still dismisses the sheet and runs
  // rowAction, while the pill (e.g. ▶ 00:07 듣기) runs action WITHOUT closing the sheet.
  Sheet rowWithAction(
      String label,
      String desc,
      String badge,
      int badgeColor,
      String actionText,
      Runnable action,
      Runnable rowAction) {
    LinearLayout item = new LinearLayout(activity);
    item.setOrientation(LinearLayout.VERTICAL);
    item.setPadding(dp(2), dp(15), dp(2), dp(15));
    item.setClickable(true);

    LinearLayout top = new LinearLayout(activity);
    top.setOrientation(LinearLayout.HORIZONTAL);
    top.setGravity(Gravity.CENTER_VERTICAL);
    TextView name = new TextView(activity);
    name.setText(label == null ? "" : label);
    name.setTextSize(16);
    name.setTextColor(pal.ink);
    name.setTypeface(Typeface.DEFAULT_BOLD);
    top.addView(name);
    if (badge != null && !badge.isEmpty()) {
      TextView b = pill(activity, badge, badgeColor == 0 ? PILL_GRAY : badgeColor, pal.ink);
      LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
      bl.leftMargin = dp(8);
      top.addView(b, bl);
    }
    View gap = new View(activity);
    top.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
    TextView arrow = new TextView(activity);
    arrow.setText("›");
    arrow.setTextSize(20);
    arrow.setTextColor(pal.chevron);
    top.addView(arrow);
    item.addView(top);

    boolean hasAction = actionText != null && !actionText.isEmpty() && action != null;
    if ((desc != null && !desc.isEmpty()) || hasAction) {
      LinearLayout line = new LinearLayout(activity);
      line.setOrientation(LinearLayout.HORIZONTAL);
      line.setGravity(Gravity.CENTER_VERTICAL);
      if (desc != null && !desc.isEmpty()) {
        TextView d = new TextView(activity);
        d.setText(desc);
        d.setTextSize(13);
        d.setTextColor(pal.sub);
        d.setLineSpacing(dp(2), 1f);
        line.addView(d, new LinearLayout.LayoutParams(0, -2, 1));
      }
      if (hasAction) {
        TextView act = new TextView(activity);
        act.setText(actionText);
        act.setTextSize(13);
        act.setTypeface(Typeface.DEFAULT_BOLD);
        act.setTextColor(pal.ink);
        act.setSingleLine(true);
        act.setGravity(Gravity.CENTER);
        act.setPadding(dp(12), dp(7), dp(12), dp(7));
        act.setBackground(round(pal.pillMint, 18, false));
        act.setClickable(true);
        act.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-2, -2);
        al.leftMargin = dp(10);
        line.addView(act, al);
      }
      LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
      dl.topMargin = dp(4);
      item.addView(line, dl);
    }
    column.addView(item, new LinearLayout.LayoutParams(-1, -2));
    item.setOnClickListener(
        v -> {
          dismiss();
          if (rowAction != null) rowAction.run();
        });
    divider();
    capHeight();
    return this;
  }

  // Flat row with several pill actions laid out side by side under the description
  // (e.g. ▶ 듣기 · 직접 입력 · 적용). Tapping the row itself dismisses the sheet and runs
  // rowAction, while each pill runs only its own action (the caller decides whether to dismiss).
  // The last pill is drawn as the primary (accent) action; the earlier ones use the soft pill.
  Sheet rowWithActions(
      String label,
      String desc,
      String badge,
      int badgeColor,
      String[] actionTexts,
      Runnable[] actions,
      Runnable rowAction) {
    LinearLayout item = new LinearLayout(activity);
    item.setOrientation(LinearLayout.VERTICAL);
    item.setPadding(dp(2), dp(15), dp(2), dp(15));
    item.setClickable(true);

    LinearLayout top = new LinearLayout(activity);
    top.setOrientation(LinearLayout.HORIZONTAL);
    top.setGravity(Gravity.CENTER_VERTICAL);
    TextView name = new TextView(activity);
    name.setText(label == null ? "" : label);
    name.setTextSize(16);
    name.setTextColor(pal.ink);
    name.setTypeface(Typeface.DEFAULT_BOLD);
    top.addView(name);
    if (badge != null && !badge.isEmpty()) {
      TextView b = pill(activity, badge, badgeColor == 0 ? PILL_GRAY : badgeColor, pal.ink);
      LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
      bl.leftMargin = dp(8);
      top.addView(b, bl);
    }
    View gap = new View(activity);
    top.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
    TextView arrow = new TextView(activity);
    arrow.setText("›");
    arrow.setTextSize(20);
    arrow.setTextColor(pal.chevron);
    top.addView(arrow);
    item.addView(top);

    if (desc != null && !desc.isEmpty()) {
      TextView d = new TextView(activity);
      d.setText(desc);
      d.setTextSize(13);
      d.setTextColor(pal.sub);
      d.setLineSpacing(dp(2), 1f);
      LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
      dl.topMargin = dp(4);
      item.addView(d, dl);
    }

    int n = actionTexts == null ? 0 : actionTexts.length;
    if (actions != null && actions.length < n) n = actions.length;
    if (n > 0) {
      LinearLayout line = new LinearLayout(activity);
      line.setOrientation(LinearLayout.HORIZONTAL);
      line.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
      for (int i = 0; i < n; i++) {
        String text = actionTexts[i];
        Runnable run = actions[i];
        if (text == null || text.isEmpty() || run == null) continue;
        boolean primary = i == n - 1;
        TextView act = new TextView(activity);
        act.setText(text);
        act.setTextSize(13);
        act.setTypeface(Typeface.DEFAULT_BOLD);
        act.setTextColor(primary ? pal.onAccent : pal.ink);
        act.setSingleLine(true);
        act.setGravity(Gravity.CENTER);
        act.setPadding(dp(12), dp(7), dp(12), dp(7));
        act.setBackground(round(primary ? pal.accent : pal.pillMint, 18, false));
        act.setClickable(true);
        act.setOnClickListener(v -> run.run());
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-2, -2);
        if (line.getChildCount() > 0) al.leftMargin = dp(8);
        line.addView(act, al);
      }
      if (line.getChildCount() > 0) {
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(-1, -2);
        ll.topMargin = dp(8);
        item.addView(line, ll);
      }
    }

    column.addView(item, new LinearLayout.LayoutParams(-1, -2));
    item.setOnClickListener(
        v -> {
          dismiss();
          if (rowAction != null) rowAction.run();
        });
    divider();
    capHeight();
    return this;
  }

  // Theme picker row: color-dot preview + theme name + optional 사용 중 badge.
  Sheet themeRow(AppTheme.Palette choice, boolean checked, Runnable action) {
    LinearLayout item = new LinearLayout(activity);
    item.setOrientation(LinearLayout.HORIZONTAL);
    item.setGravity(Gravity.CENTER_VERTICAL);
    item.setPadding(dp(2), dp(12), dp(2), dp(12));
    item.setClickable(true);

    View dot = new View(activity);
    GradientDrawable ring = new GradientDrawable();
    ring.setShape(GradientDrawable.OVAL);
    ring.setColor(choice.dot);
    ring.setStroke(Math.max(1, dp(2)), choice.dotRing);
    dot.setBackground(ring);
    item.addView(dot, new LinearLayout.LayoutParams(dp(28), dp(28)));

    View preview = new View(activity);
    GradientDrawable pv = new GradientDrawable();
    pv.setCornerRadius(dp(10));
    pv.setColor(choice.bg);
    pv.setStroke(Math.max(1, dp(1)), choice.divider);
    preview.setBackground(pv);
    LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(dp(40), dp(26));
    pl.leftMargin = dp(8);
    item.addView(preview, pl);

    TextView name = new TextView(activity);
    name.setText(choice.name);
    name.setTextSize(16);
    name.setTextColor(pal.ink);
    name.setTypeface(checked ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(0, -2, 1);
    nl.leftMargin = dp(12);
    item.addView(name, nl);

    if (checked) {
      TextView badge = pill(activity, "사용 중", YELLOW, pal.ink);
      item.addView(badge);
    }
    TextView arrow = new TextView(activity);
    arrow.setText("›");
    arrow.setTextSize(20);
    arrow.setTextColor(pal.chevron);
    LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-2, -2);
    al.leftMargin = dp(8);
    item.addView(arrow, al);

    column.addView(item, new LinearLayout.LayoutParams(-1, -2));
    item.setOnClickListener(
        v -> {
          dismiss();
          if (action != null) action.run();
        });
    divider();
    capHeight();
    return this;
  }

  Sheet caption(String text) {
    TextView t = new TextView(activity);
    t.setText(text);
    t.setTextSize(13);
    t.setTextColor(pal.sub);
    t.setLineSpacing(dp(3), 1f);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(6);
    lp.topMargin = dp(8);
    column.addView(t, lp);
    return this;
  }

  Sheet add(View v, int bottomMargin) {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(activity, bottomMargin);
    column.addView(v, lp);
    capHeight();
    return this;
  }

  EditText field(String hint, int inputType, String value) {
    EditText e = new EditText(activity);
    e.setHint(hint);
    e.setHintTextColor(pal.sub);
    e.setTextColor(pal.ink);
    e.setTextSize(15);
    e.setInputType(inputType);
    e.setBackground(round(pal.field, dp(activity, 14), false));
    e.setPadding(dp(14), dp(12), dp(14), dp(12));
    e.setSaveEnabled(false);
    if (value != null) e.setText(value);
    return e;
  }

  TextView button(String text, boolean primary, Runnable run) {
    TextView b = new TextView(activity);
    b.setText(text);
    b.setTextSize(15);
    b.setTypeface(Typeface.DEFAULT_BOLD);
    b.setTextColor(primary ? pal.onAccent : pal.ink);
    b.setGravity(Gravity.CENTER);
    b.setPadding(dp(14), dp(14), dp(14), dp(14));
    b.setBackground(round(primary ? pal.accent : pal.field, dp(activity, 16), false));
    b.setOnClickListener(v -> run.run());
    add(b, 8);
    return b;
  }

  static TextView chip(Activity a, String text, boolean selected) {
    TextView t = new TextView(a);
    t.setText(text);
    t.setTextSize(14);
    t.setTypeface(Typeface.DEFAULT_BOLD);
    t.setGravity(Gravity.CENTER);
    t.setPadding(dp(a, 12), dp(a, 10), dp(a, 12), dp(a, 10));
    styleChip(t, selected);
    return t;
  }

  static void styleChip(TextView t, boolean selected) {
    AppTheme.Palette p = AppTheme.load(t.getContext().getSharedPreferences("vault", 0));
    t.setTextColor(selected ? p.onAccent : p.sub);
    GradientDrawable g = new GradientDrawable();
    g.setColor(selected ? p.accent : p.field);
    g.setCornerRadius(16 * t.getResources().getDisplayMetrics().density);
    t.setBackground(g);
  }

  void dismiss() {
    try {
      if (dialog.isShowing()) dialog.dismiss();
    } catch (Exception ignored) {
    }
  }
}
