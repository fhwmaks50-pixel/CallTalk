package kr.hyuni.callbackup;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.View;
import android.view.animation.LinearInterpolator;
import java.lang.ref.WeakReference;
import java.util.ArrayList;

// Connected engine cards get a very subtle, wide, slowly drifting ambient glow plus a thin
// theme-matched border. v2.11: replaced the abrupt narrow diagonal stripe (hard cutoff, felt like
// a broken low-fps gif) with a large soft radial glow that always fades to zero before the card
// edge, so there is no visible band edge at all. The animation only runs while the view is
// attached, the window is visible and the app is in the foreground (setAllActive from onPause /
// onResume), so it never burns battery offscreen.
final class Shimmer extends View {
  private static final ArrayList<WeakReference<Shimmer>> LIVE = new ArrayList<>();
  private static boolean active = true;

  private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
  private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path clip = new Path();
  private final float radius, strokeW;
  private final int glowRgb, glowAlpha;
  private final int borderA, borderB;
  private LinearGradient borderShader;
  private RadialGradient glowShader;
  private float shaderW = -1, shaderH = -1, glowRadius;
  private ValueAnimator anim;
  private float phase;
  private boolean windowVisible = true;

  Shimmer(Context c, float radiusPx, float strokePx, AppTheme.Palette p) {
    super(c);
    radius = radiusPx;
    strokeW = strokePx;
    glowPaint.setStyle(Paint.Style.FILL);
    borderPaint.setStyle(Paint.Style.STROKE);
    borderPaint.setStrokeWidth(strokePx);
    int glow = p == null ? 0xffffffff : p.glow;
    glowRgb = glow & 0x00ffffff;
    glowAlpha = p != null && p.dark ? 0x16 : 0x24;
    int a = p == null ? 0xffe2e8ee : p.borderA;
    int b = p == null ? 0xffffffff : p.borderB;
    borderA = (a & 0x00ffffff) | 0x55000000;
    borderB = (b & 0x00ffffff) | 0x99000000;
    setClickable(false);
    setFocusable(false);
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }

  static void setAllActive(boolean on) {
    active = on;
    for (int i = LIVE.size() - 1; i >= 0; i--) {
      Shimmer s = LIVE.get(i).get();
      if (s == null) {
        LIVE.remove(i);
        continue;
      }
      if (on) s.sync();
      else s.stop();
    }
  }

  @Override
  protected void onAttachedToWindow() {
    super.onAttachedToWindow();
    LIVE.add(new WeakReference<>(this));
    sync();
  }

  @Override
  protected void onDetachedFromWindow() {
    stop();
    for (int i = LIVE.size() - 1; i >= 0; i--) {
      Shimmer s = LIVE.get(i).get();
      if (s == null || s == this) LIVE.remove(i);
    }
    super.onDetachedFromWindow();
  }

  @Override
  protected void onWindowVisibilityChanged(int visibility) {
    super.onWindowVisibilityChanged(visibility);
    windowVisible = visibility == VISIBLE;
    sync();
  }

  @Override
  protected void onVisibilityChanged(View changedView, int visibility) {
    super.onVisibilityChanged(changedView, visibility);
    sync();
  }

  private boolean shouldRun() {
    return active && windowVisible && isAttachedToWindow() && getVisibility() == VISIBLE;
  }

  private void sync() {
    if (shouldRun()) start();
    else stop();
  }

  private void start() {
    if (anim != null && anim.isRunning()) return;
    if (anim == null) {
      anim = ValueAnimator.ofFloat(0f, 1f);
      anim.setDuration(6000);
      anim.setRepeatCount(ValueAnimator.INFINITE);
      anim.setInterpolator(new LinearInterpolator());
      anim.addUpdateListener(
          a -> {
            phase = (float) a.getAnimatedValue();
            invalidate();
          });
    }
    anim.start();
  }

  private void stop() {
    if (anim != null && anim.isRunning()) anim.cancel();
  }

  @Override
  protected void onDraw(Canvas canvas) {
    float w = getWidth(), h = getHeight();
    if (w <= 0 || h <= 0) return;
    RectF r = new RectF(strokeW / 2f, strokeW / 2f, w - strokeW / 2f, h - strokeW / 2f);
    if (borderShader == null || w != shaderW || h != shaderH) {
      shaderW = w;
      shaderH = h;
      borderShader =
          new LinearGradient(
              0,
              h,
              w,
              0,
              new int[] {borderA, borderB, borderA},
              new float[] {0f, 0.5f, 1f},
              Shader.TileMode.CLAMP);
      // 홈(0,0) 기준으로 한 번만 만든 넓은 방사형 그라디언트. 카드 대각선보다 큰 반경이라
      // 어떤 위치에서도 가장자리에 닿기 전에 알파가 0으로 완전히 사라진다.
      glowRadius = Math.max(w, h) * 1.45f;
      int peak = (glowAlpha << 24) | glowRgb;
      int mid = (((int) (glowAlpha * 0.42f)) << 24) | glowRgb;
      glowShader =
          new RadialGradient(
              0,
              0,
              glowRadius,
              new int[] {peak, mid, glowRgb},
              new float[] {0f, 0.42f, 1f},
              Shader.TileMode.CLAMP);
    }
    borderPaint.setShader(borderShader);
    canvas.drawRoundRect(r, radius, radius, borderPaint);

    // 천천히 좌우로 떠다니는 은은한 환경광(주기 경계에서 끊김 없이 이어지도록 cos/sin 사용).
    double ang = phase * 2.0 * Math.PI;
    float drift = (float) (0.5 - 0.5 * Math.cos(ang));
    float cx = w * (0.10f + 0.80f * drift);
    float cy = h * (0.42f + 0.16f * (float) Math.sin(ang * 2.0));
    glowPaint.setShader(glowShader);
    clip.reset();
    clip.addRoundRect(r, radius, radius, Path.Direction.CW);
    int save = canvas.save();
    canvas.clipPath(clip);
    canvas.translate(cx, cy);
    canvas.scale(1.55f, 1f);
    canvas.drawCircle(0f, 0f, glowRadius, glowPaint);
    canvas.restoreToCount(save);
  }
}
