package kr.hyuni.callbackup;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.util.*;

// 브리핑 탭의 마인드맵 그림. 가운데 주제 알약에서 좌우 가지 알약으로 곡선을 뻗는다.
final class MindmapView extends View {
  static final int[] LIGHT =
      {0xff7de0bb, 0xff7fb6e8, 0xfff5b971, 0xffc9a7f0, 0xfff29bb8, 0xffa8d98a};
  static final int[] DARK =
      {0xff2f8f72, 0xff3d6f9e, 0xffa8763d, 0xff7a5fa8, 0xffa85a78, 0xff5f8f4f};

  private final AppTheme.Palette theme;
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private String root = "";
  private final List<String> branches = new ArrayList<>();

  MindmapView(Context c, AppTheme.Palette p) {
    super(c);
    theme = p == null ? AppTheme.of(AppTheme.LIGHT) : p;
  }

  void set(String rootText, List<String> branchTexts) {
    root = rootText == null ? "" : rootText.trim();
    branches.clear();
    if (branchTexts != null)
      for (String b : branchTexts) if (b != null && !b.trim().isEmpty()) branches.add(b.trim());
    requestLayout();
    invalidate();
  }

  private int dp(float v) {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }

  private float sp(float v) {
    return v * getResources().getDisplayMetrics().scaledDensity;
  }

  private int columns() {
    return Math.max(1, (branches.size() + 1) / 2);
  }

  @Override
  protected void onMeasure(int wSpec, int hSpec) {
    int w = MeasureSpec.getSize(wSpec);
    if (w <= 0) w = dp(320);
    int perColumn = branches.isEmpty() ? 1 : (branches.size() + 1) / 2;
    int h = dp(70) + perColumn * dp(46) + dp(22);
    setMeasuredDimension(w, h);
  }

  private String fit(String text, float maxWidth) {
    paint.setTextSize(sp(12.5f));
    if (paint.measureText(text) <= maxWidth) return text;
    String s = text;
    while (s.length() > 1 && paint.measureText(s + "…") > maxWidth) s = s.substring(0, s.length() - 1);
    return s.trim() + "…";
  }

  @Override
  protected void onDraw(Canvas c) {
    super.onDraw(c);
    float w = getWidth(), h = getHeight();
    if (w <= 0 || h <= 0) return;
    float cx = w / 2f, cy = h / 2f;
    float gap = dp(22);

    // 가운데 주제 알약
    paint.setTypeface(Typeface.DEFAULT_BOLD);
    paint.setTextSize(sp(15f));
    String rootText = root.isEmpty() ? "브리핑" : root;
    float rootMax = w * 0.40f;
    rootText = fit(rootText, rootMax);
    paint.setTextSize(sp(15f));
    float rootTw = paint.measureText(rootText);
    float rootW = rootTw + dp(28), rootH = dp(38);
    RectF rootRect = new RectF(cx - rootW / 2f, cy - rootH / 2f, cx + rootW / 2f, cy + rootH / 2f);
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(theme.heroBg);
    c.drawRoundRect(rootRect, rootH / 2f, rootH / 2f, paint);
    paint.setColor(theme.heroText);
    paint.setTextAlign(Paint.Align.CENTER);
    Paint.FontMetrics fm = paint.getFontMetrics();
    c.drawText(rootText, cx, cy - (fm.ascent + fm.descent) / 2f, paint);

    // 좌우 가지
    List<Integer> left = new ArrayList<>(), right = new ArrayList<>();
    for (int i = 0; i < branches.size(); i++) (i % 2 == 0 ? left : right).add(i);
    float top = dp(26), bottom = h - dp(24);
    float colMax = Math.max(dp(56), w / 2f - rootW / 2f - gap - dp(12));
    drawSide(c, left, -1, cx, cy, rootRect, top, bottom, colMax);
    drawSide(c, right, 1, cx, cy, rootRect, top, bottom, colMax);
    paint.setTextAlign(Paint.Align.LEFT);
  }

  private void drawSide(
      Canvas c,
      List<Integer> ids,
      int side,
      float cx,
      float cy,
      RectF rootRect,
      float top,
      float bottom,
      float colMax) {
    int n = ids.size();
    if (n == 0) return;
    float span = bottom - top;
    for (int k = 0; k < n; k++) {
      int idx = ids.get(k);
      float by = top + span * (k + 0.5f) / n;
      int color = (theme.dark ? DARK : LIGHT)[idx % (theme.dark ? DARK : LIGHT).length];
      paint.setTypeface(Typeface.DEFAULT_BOLD);
      String text = fit(branches.get(idx), colMax - dp(22));
      float tw = paint.measureText(text);
      float bw = Math.min(colMax, tw + dp(22)), bh = dp(30);
      float bx = side < 0 ? cx - rootRect.width() / 2f - dp(12) - bw : cx + rootRect.width() / 2f + dp(12);
      RectF pill = new RectF(bx, by - bh / 2f, bx + bw, by + bh / 2f);

      // 곡선
      paint.setStyle(Paint.Style.STROKE);
      paint.setColor(color);
      paint.setStrokeWidth(dp(1.6f));
      paint.setAlpha(210);
      Path path = new Path();
      float sx = side < 0 ? rootRect.left : rootRect.right;
      float ex = side < 0 ? pill.right : pill.left;
      path.moveTo(sx, cy);
      float mx = (sx + ex) / 2f;
      path.cubicTo(mx, cy, mx, by, ex, by);
      c.drawPath(path, paint);
      paint.setAlpha(255);

      // 알약
      paint.setStyle(Paint.Style.FILL);
      paint.setColor(color);
      c.drawRoundRect(pill, bh / 2f, bh / 2f, paint);
      paint.setColor(theme.dark ? 0xffffffff : 0xff191f28);
      paint.setTextAlign(Paint.Align.CENTER);
      Paint.FontMetrics fm = paint.getFontMetrics();
      c.drawText(text, pill.centerX(), by - (fm.ascent + fm.descent) / 2f, paint);
    }
  }
}
