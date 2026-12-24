package kr.hyuni.callbackup;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.os.Build;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewParent;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.*;

// 브리핑 탭의 마인드맵(v1.2.0 개선).
// - 가지가 많아져도 노드를 좁히지 않고 넉넉한 콘텐츠 캔버스에 온전한 문구로 배치한다(자동 2줄).
// - 한 손가락 드래그로 상하좌우 이동, 두 손가락 핀치로 0.4x~2.5x 확대·축소.
// - 처음에는 전체가 보이게 맞춤(fit). 더블탭, '↺ 맞춤' 버튼, 전체화면에서 '닫기' 버튼 제공.
// - 오른쪽 위 버튼은 안드로이드 벡터 아이콘(4모서리 브래킷 전체화면, X 닫기)을 쓴다.
// - 가지를 탭하면 전체 문구를 작은 팝업으로 보여 준다.
final class MindmapView extends FrameLayout {
  static final int[] LIGHT =
      {0xff7de0bb, 0xff7fb6e8, 0xfff5b971, 0xffc9a7f0, 0xfff29bb8, 0xffa8d98a};
  static final int[] DARK =
      {0xff2f8f72, 0xff3d6f9e, 0xffa8763d, 0xff7a5fa8, 0xffa85a78, 0xff5f8f4f};
  static final String FIT_LABEL = "↺ 맞춤";
  static final String FULL_LABEL = "전체화면";
  static final String CLOSE_LABEL = "닫기";
  static final String DESC_FULLSCREEN = "전체화면";
  static final String DESC_CLOSE = "닫기";
  static final String DESC_FIT = "맞춤";
  // v1.2.1: 모든 버튼을 같은 34dp 높이의 알약으로 맞춘다(맞춤=글자 알약, 전체화면·닫기=아이콘만 34dp 정사각).
  static final int BUTTON_DP = 34;
  static final int ICON_DP = 18;

  interface OnFullscreenListener {
    void onFullscreen();
  }

  private final AppTheme.Palette theme;
  private final MapCanvas canvas;
  private final TextView fitButton;
  private final ImageButton fullButton, closeButton;
  private final LinearLayout buttons;
  private final FrameLayout.LayoutParams buttonsLp;
  private OnFullscreenListener fullscreenListener;
  private boolean fullscreenMode;
  private int insetTop, insetRight;

  MindmapView(Context c, AppTheme.Palette p) {
    super(c);
    theme = p == null ? AppTheme.of(AppTheme.LIGHT) : p;
    canvas = new MapCanvas(c);
    addView(canvas, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

    buttons = new LinearLayout(c);
    buttons.setOrientation(LinearLayout.HORIZONTAL);
    buttons.setGravity(Gravity.CENTER_VERTICAL);

    fitButton = makePillButton(FIT_LABEL, DESC_FIT);
    fitButton.setOnClickListener(v -> fitView());
    buttons.addView(
        fitButton, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(BUTTON_DP)));

    fullButton = makeIconButton(R.drawable.ic_fullscreen, DESC_FULLSCREEN);
    fullButton.setOnClickListener(
        v -> {
          if (fullscreenListener != null) fullscreenListener.onFullscreen();
        });
    LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(dp(BUTTON_DP), dp(BUTTON_DP));
    flp.leftMargin = dp(6);
    buttons.addView(fullButton, flp);

    closeButton = makeIconButton(R.drawable.ic_close, DESC_CLOSE);
    closeButton.setVisibility(GONE);
    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(BUTTON_DP), dp(BUTTON_DP));
    clp.leftMargin = dp(6);
    buttons.addView(closeButton, clp);

    buttonsLp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    buttonsLp.gravity = Gravity.TOP | Gravity.END;
    applyButtonMargins();
    addView(buttons, buttonsLp);

    // 전체화면에서는 화면 끝(노치·시스템 바)을 피해 버튼 줄을 안쪽으로 넣는다(가로에서 '닫기'가 잘리지 않게).
    setOnApplyWindowInsetsListener(
        (v, insets) -> {
          if (fullscreenMode && insets != null) {
            try {
              if (Build.VERSION.SDK_INT >= 30) {
                Insets in =
                    insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                insetTop = in.top;
                insetRight = in.right;
              } else {
                insetTop = insets.getSystemWindowInsetTop();
                insetRight = insets.getSystemWindowInsetRight();
              }
              applyButtonMargins();
            } catch (Exception ignored) {
            }
          }
          return insets;
        });
  }

  private int dp(float v) {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }

  private void applyButtonMargins() {
    int top = dp(8) + (fullscreenMode ? insetTop : 0);
    int end = dp(8) + (fullscreenMode ? insetRight : 0);
    buttonsLp.setMargins(0, top, end, 0);
    buttons.setLayoutParams(buttonsLp);
  }

  private android.graphics.drawable.GradientDrawable pillBackground() {
    android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
    g.setColor(theme.dark ? 0xcc2a2f36 : 0xeeffffff);
    g.setCornerRadius(dp(BUTTON_DP / 2f));
    g.setStroke(Math.max(1, dp(1)), theme.cardBorder);
    return g;
  }

  // 글자 알약('↺ 맞춤'): 고정 34dp 높이, 좌우 12dp, 최소 너비 없음.
  private TextView makePillButton(String label, String desc) {
    TextView b = new TextView(getContext());
    b.setText(label);
    b.setTextSize(11.5f);
    b.setTypeface(Typeface.DEFAULT_BOLD);
    b.setTextColor(theme.ink);
    b.setGravity(Gravity.CENTER);
    b.setSingleLine(true);
    b.setIncludeFontPadding(false);
    b.setMinWidth(0);
    b.setMinimumWidth(0);
    b.setMinHeight(0);
    b.setMinimumHeight(0);
    b.setPadding(dp(12), 0, dp(12), 0);
    b.setBackground(pillBackground());
    b.setContentDescription(desc);
    return b;
  }

  // 아이콘만 있는 정사각 알약(34dp × 34dp, 가운데 18dp 벡터 아이콘 — 유튜브 전체화면 버튼처럼).
  private ImageButton makeIconButton(int iconRes, String desc) {
    ImageButton b = new ImageButton(getContext());
    b.setImageResource(iconRes);
    b.setScaleType(ImageView.ScaleType.FIT_CENTER);
    int pad = Math.round((BUTTON_DP - ICON_DP) / 2f * getResources().getDisplayMetrics().density);
    b.setPadding(pad, pad, pad, pad);
    b.setImageTintList(ColorStateList.valueOf(theme.ink));
    b.setBackground(pillBackground());
    b.setContentDescription(desc);
    b.setMinimumWidth(0);
    b.setMinimumHeight(0);
    return b;
  }

  void setOnFullscreenListener(OnFullscreenListener listener) {
    fullscreenListener = listener;
  }

  // 전체화면 모드: 카드 안 '전체화면' 아이콘 대신 '닫기'(X) 아이콘 버튼을 보여 준다.
  void setFullscreenMode(boolean fullscreen, Runnable onClose) {
    fullscreenMode = fullscreen;
    fullButton.setVisibility(fullscreen ? GONE : VISIBLE);
    closeButton.setVisibility(fullscreen ? VISIBLE : GONE);
    closeButton.setOnClickListener(
        v -> {
          if (onClose != null) onClose.run();
        });
    applyButtonMargins();
    requestApplyInsets();
  }

  boolean isFullscreenMode() {
    return fullscreenMode;
  }

  void set(String rootText, List<String> branchTexts) {
    canvas.set(rootText, branchTexts);
  }

  void fitView() {
    canvas.fitView();
  }

  // 다음 measure 때 새 화면 크기로 전체 맞춤한다(가로↔세로 회전 뒤).
  void requestFit() {
    canvas.requestFit();
  }

  MindmapViewport viewport() {
    return canvas.viewport;
  }

  MindmapLayout.Result layout() {
    return canvas.layout;
  }

  void handleTap(float vx, float vy) {
    canvas.handleTap(vx, vy);
  }

  // 실제 그림·패닝·핀치 줌을 담당하는 캔버스.
  private final class MapCanvas extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final MindmapLayout.Measure measurer =
        (text, px) -> {
          paint.setTextSize(px);
          return paint.measureText(text);
        };
    private final MindmapViewport viewport = new MindmapViewport();
    private final ScaleGestureDetector scaleDetector;
    private final GestureDetector tapDetector;
    private String root = "";
    private final List<String> branches = new ArrayList<>();
    private MindmapLayout.Result layout;
    private boolean needFit = true;
    private float lastX, lastY;
    private boolean dragging;

    MapCanvas(Context c) {
      super(c);
      setFocusable(true);
      setClickable(true);
      paint.setTypeface(Typeface.DEFAULT_BOLD);
      scaleDetector =
          new ScaleGestureDetector(
              c,
              new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector d) {
                  viewport.zoomBy(d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                  invalidate();
                  return true;
                }
              });
      tapDetector =
          new GestureDetector(
              c,
              new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDown(MotionEvent e) {
                  return true;
                }

                @Override
                public boolean onSingleTapConfirmed(MotionEvent e) {
                  performClick();
                  handleTap(e.getX(), e.getY());
                  return true;
                }

                @Override
                public boolean onDoubleTap(MotionEvent e) {
                  fitView();
                  return true;
                }
              });
    }

    void set(String rootText, List<String> branchTexts) {
      root = rootText == null ? "" : rootText.trim();
      branches.clear();
      if (branchTexts != null)
        for (String b : branchTexts) if (b != null && !b.trim().isEmpty()) branches.add(b.trim());
      layout = null;
      needFit = true;
      requestLayout();
      invalidate();
    }

    float sp(float v) {
      return v * getResources().getDisplayMetrics().scaledDensity;
    }

    MindmapLayout.Spec spec() {
      return new MindmapLayout.Spec(
          sp(14f),
          sp(12f),
          sp(10.5f),
          dp(12),
          dp(7),
          dp(9),
          dp(6),
          sp(19f),
          sp(16f),
          dp(36),
          dp(28),
          dp(10),
          dp(6),
          dp(10),
          dp(12),
          dp(14),
          dp(128),
          dp(168),
          2);
    }

    MindmapLayout.Result computeLayout() {
      paint.setTypeface(Typeface.DEFAULT_BOLD);
      return MindmapLayout.compute(root, branches, spec(), measurer);
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
      int w = MeasureSpec.getSize(wSpec);
      if (w <= 0) w = dp(320);
      MindmapLayout.Result r = computeLayout();
      layout = r;
      int desired = Math.round(Math.max(dp(210), Math.min(dp(340), r.height + dp(8))));
      int h;
      if (fullscreenMode) {
        // v1.2.1: 전체화면에서는 창 높이를 100% 채운다(카드 안에서만 340dp 로 제한).
        h = MeasureSpec.getSize(hSpec);
        if (h <= 0) h = desired;
      } else {
        h = resolveSize(desired, hSpec);
        if (h <= 0) h = desired;
      }
      setMeasuredDimension(w, h);
      viewport.setView(w, h);
      viewport.setContent(r.width, r.height);
      if (needFit) {
        viewport.fit();
        needFit = false;
      } else {
        viewport.clamp();
      }
    }

    void fitView() {
      viewport.fit();
      invalidate();
    }

    void requestFit() {
      needFit = true;
      requestLayout();
      invalidate();
    }

    @Override
    public boolean performClick() {
      return super.performClick();
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
      ViewParent parent = getParent();
      if (parent != null) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN
            || action == MotionEvent.ACTION_POINTER_DOWN
            || e.getPointerCount() > 1) parent.requestDisallowInterceptTouchEvent(true);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
          parent.requestDisallowInterceptTouchEvent(false);
      }
      scaleDetector.onTouchEvent(e);
      tapDetector.onTouchEvent(e);
      switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN:
          lastX = e.getX();
          lastY = e.getY();
          dragging = true;
          break;
        case MotionEvent.ACTION_POINTER_DOWN:
          dragging = false;
          break;
        case MotionEvent.ACTION_MOVE:
          if (e.getPointerCount() == 1 && !scaleDetector.isInProgress()) {
            float x = e.getX(), y = e.getY();
            if (dragging) {
              viewport.panBy(x - lastX, y - lastY);
              invalidate();
            }
            lastX = x;
            lastY = y;
            dragging = true;
          } else {
            dragging = false;
          }
          break;
        case MotionEvent.ACTION_POINTER_UP:
          int remain = e.getActionIndex() == 0 ? 1 : 0;
          if (remain < e.getPointerCount()) {
            lastX = e.getX(remain);
            lastY = e.getY(remain);
          }
          dragging = true;
          break;
        case MotionEvent.ACTION_UP:
        case MotionEvent.ACTION_CANCEL:
          dragging = false;
          break;
        default:
          break;
      }
      return true;
    }

    void handleTap(float vx, float vy) {
      MindmapLayout.Result r = layout;
      if (r == null) return;
      float cx = viewport.toContentX(vx), cy = viewport.toContentY(vy);
      for (MindmapLayout.Node n : r.nodes) {
        if (n.contains(cx, cy) && n.text != null && !n.text.isEmpty()) {
          showFullText(n.text);
          return;
        }
      }
    }

    private void showFullText(String text) {
      try {
        new AlertDialog.Builder(getContext())
            .setTitle("마인드맵 가지")
            .setMessage(text)
            .setPositiveButton("확인", null)
            .show();
      } catch (Exception ignored) {
      }
    }

    @Override
    protected void onDraw(Canvas c) {
      super.onDraw(c);
      if (layout == null) layout = computeLayout();
      float vw = getWidth(), vh = getHeight();
      if (vw <= 0 || vh <= 0) return;
      MindmapLayout.Result r = layout;

      c.save();
      c.translate(viewport.tx, viewport.ty);
      c.scale(viewport.scale, viewport.scale);

      // 곡선을 먼저 그려 알약 아래로 지나가게 한다.
      MindmapLayout.Root rootNode = r.root;
      float rootCy = rootNode.y + rootNode.h / 2f;
      for (int i = 0; i < r.nodes.size(); i++) {
        MindmapLayout.Node node = r.nodes.get(i);
        int[] palette = theme.dark ? DARK : LIGHT;
        int color = palette[i % palette.length];
        boolean leftSide = node.x + node.w / 2f < rootNode.x + rootNode.w / 2f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(color);
        paint.setStrokeWidth(dp(1.6f));
        paint.setAlpha(210);
        Path path = new Path();
        float sx = leftSide ? rootNode.x : rootNode.x + rootNode.w;
        float ex = leftSide ? node.x + node.w : node.x;
        float by = node.y + node.h / 2f;
        path.moveTo(sx, rootCy);
        float mx = (sx + ex) / 2f;
        path.cubicTo(mx, rootCy, mx, by, ex, by);
        c.drawPath(path, paint);
        paint.setAlpha(255);
      }

      // 가운데 주제 알약
      paint.setStyle(Paint.Style.FILL);
      paint.setColor(theme.heroBg);
      RectF rootRect =
          new RectF(
              rootNode.x, rootNode.y, rootNode.x + rootNode.w, rootNode.y + rootNode.h);
      c.drawRoundRect(rootRect, rootNode.h / 2f, rootNode.h / 2f, paint);
      drawLines(
          c,
          rootNode.lines,
          rootRect.centerX(),
          rootRect.centerY(),
          rootNode.textPx,
          sp(19f),
          theme.heroText);

      // 좌우 가지 알약
      for (int i = 0; i < r.nodes.size(); i++) {
        MindmapLayout.Node node = r.nodes.get(i);
        int[] palette = theme.dark ? DARK : LIGHT;
        int color = palette[i % palette.length];
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        RectF pill = new RectF(node.x, node.y, node.x + node.w, node.y + node.h);
        c.drawRoundRect(pill, node.h / 2f, node.h / 2f, paint);
        drawLines(
            c,
            node.lines,
            pill.centerX(),
            pill.centerY(),
            node.textPx,
            sp(16f),
            theme.dark ? 0xffffffff : 0xff191f28);
      }
      c.restore();
    }

    private void drawLines(
        Canvas c,
        List<String> lines,
        float centerX,
        float centerY,
        float textPx,
        float lineHeight,
        int color) {
      if (lines == null || lines.isEmpty()) return;
      paint.setStyle(Paint.Style.FILL);
      paint.setTextSize(textPx);
      paint.setTextAlign(Paint.Align.CENTER);
      paint.setColor(color);
      Paint.FontMetrics fm = paint.getFontMetrics();
      float block = lines.size() * lineHeight;
      float first = centerY - block / 2f + lineHeight / 2f;
      for (int i = 0; i < lines.size(); i++) {
        float baseline = first + i * lineHeight - (fm.ascent + fm.descent) / 2f;
        c.drawText(lines.get(i), centerX, baseline, paint);
      }
      paint.setTextAlign(Paint.Align.LEFT);
    }
  }
}
