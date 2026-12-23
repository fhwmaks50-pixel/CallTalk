package kr.hyuni.callbackup;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.ImageView;

// 대화 목록 한 줄: 오른쪽으로 밀면 초록 전화 아이콘이 드러나고, 손을 떼면 전화 앱을 연다.
// 가로로 밀기 전에는 일반 탭(performClick → 줄 클릭 리스너)과 세로 스크롤에 맡기고,
// 가로 스와이프가 확인된 뒤에만 내용을 움직인다.
final class SwipeCallRow extends FrameLayout {
  interface OnSwipeCall {
    void onCall();
  }

  static final int GREEN = 0xff1fbf6b;
  // 밀어서 드러난 너비의 이 비율 이상이면 손을 뗄 때 전화 앱을 연다.
  static final float DIAL_RATIO = 0.55f;

  final int pageBg;
  final float density;
  final int slop;
  final int reveal;
  final int longPressTimeout;
  View content;
  View behind;
  boolean enabled = true;
  OnSwipeCall callback;
  float downX, downY;
  boolean swiping;
  boolean longFired;
  // 꾹 누르기: 밀지 않고 길게 누르면 performLongClick()으로 다중 선택 등을 연다.
  final Runnable longPress =
      new Runnable() {
        public void run() {
          if (longFired) return;
          longFired = true;
          swiping = false;
          cancelSnap();
          performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
          performLongClick();
        }
      };

  SwipeCallRow(Context c, int pageBg) {
    super(c);
    this.pageBg = pageBg;
    density = c.getResources().getDisplayMetrics().density;
    slop = ViewConfiguration.get(c).getScaledTouchSlop();
    reveal = Math.round(88 * density);
    longPressTimeout = ViewConfiguration.getLongPressTimeout();
    setBackgroundColor(pageBg);

    behind = new FrameLayout(c);
    GradientDrawable g = new GradientDrawable();
    g.setColor(GREEN);
    behind.setBackground(g);
    ImageView icon = new ImageView(c);
    icon.setImageResource(R.drawable.ic_call);
    icon.setImageTintList(ColorStateList.valueOf(0xffffffff));
    FrameLayout.LayoutParams ilp =
        new FrameLayout.LayoutParams(
            Math.round(28 * density), Math.round(28 * density), Gravity.START | Gravity.CENTER_VERTICAL);
    ilp.leftMargin = Math.round(26 * density);
    ((FrameLayout) behind).addView(icon, ilp);
    addView(behind, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
  }

  // 가로로 오른쪽으로 민 것이 맞는지 판단한다 (세로 스크롤과 대각선 흔들림 제외).
  static boolean passesSwipeStart(float dx, float dy, int slop) {
    return dx > slop && dx > Math.abs(dy) * 1.4f;
  }

  // 손을 떼는 순간 일반 탭인지: 좌우·상하 이동 모두 터치 허용 거리 이내일 때만 탭으로 본다.
  // 왼쪽으로 길게 밀었다가 떼는 동작이 대화방 열기로 오인되지 않게 한다.
  static boolean isTap(float dx, float dy, int slop) {
    return Math.abs(dx) <= slop && Math.abs(dy) <= slop;
  }

  // 손을 떼는 순간: 실제로 스와이프 중이었고 오른쪽으로 충분히 밀렸을 때만 전화를 연다.
  static boolean shouldDial(boolean swiping, float releasedX, int reveal) {
    return swiping && releasedX >= reveal * DIAL_RATIO;
  }

  void setContent(View v) {
    content = v;
    content.setBackgroundColor(pageBg);
    addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
  }

  void setOnSwipeCall(OnSwipeCall cb) {
    callback = cb;
  }

  void reset() {
    swiping = false;
    if (content != null) {
      content.animate().cancel();
      content.setTranslationX(0f);
    }
  }

  // 애니메이션 도중 다시 누르면 남은 이동값이 다음 스와이프에 섞이지 않게 즉시 멈추고 0으로 돌린다.
  void cancelSnap() {
    if (content == null) return;
    content.animate().cancel();
    content.setTranslationX(0f);
  }

  @Override
  public boolean onInterceptTouchEvent(MotionEvent ev) {
    if (!enabled || content == null) return super.onInterceptTouchEvent(ev);
    switch (ev.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        downX = ev.getX();
        downY = ev.getY();
        swiping = false;
        cancelSnap();
        return false;
      case MotionEvent.ACTION_MOVE:
        float dx = ev.getX() - downX, dy = ev.getY() - downY;
        if (!swiping && passesSwipeStart(dx, dy, slop)) {
          swiping = true;
          ViewParent parent = getParent();
          if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
          return true;
        }
        return false;
      case MotionEvent.ACTION_UP:
      case MotionEvent.ACTION_CANCEL:
        swiping = false;
        return false;
      default:
        return false;
    }
  }

  @Override
  public boolean onTouchEvent(MotionEvent ev) {
    if (!enabled || content == null) return super.onTouchEvent(ev);
    switch (ev.getActionMasked()) {
      case MotionEvent.ACTION_DOWN:
        // 자식이 소비하지 않은 DOWN: 이후 MOVE 를 받아 가로 스와이프만 가로챈다.
        // 짧은 탭은 ACTION_UP 에서 performClick() 으로 줄 클릭 리스너에 넘긴다.
        downX = ev.getX();
        downY = ev.getY();
        swiping = false;
        longFired = false;
        removeCallbacks(longPress);
        if (isLongClickable()) postDelayed(longPress, longPressTimeout);
        cancelSnap();
        return true;
      case MotionEvent.ACTION_MOVE:
        float dx = ev.getX() - downX, dy = ev.getY() - downY;
        if (!swiping && (Math.abs(dx) > slop || Math.abs(dy) > slop))
          removeCallbacks(longPress);
        if (!swiping && passesSwipeStart(dx, dy, slop)) {
          swiping = true;
          ViewParent parent = getParent();
          if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
        }
        if (swiping) {
          float tx = Math.max(0f, Math.min(reveal, dx));
          content.setTranslationX(tx);
        }
        return true;
      case MotionEvent.ACTION_UP:
        removeCallbacks(longPress);
        if (longFired) {
          longFired = false;
          return true;
        }
        boolean wasSwiping = swiping;
        swiping = false;
        float released = content.getTranslationX();
        snapBack();
        if (shouldDial(wasSwiping, released, reveal)) {
          if (callback != null) callback.onCall();
        } else if (!wasSwiping
            && isTap(ev.getX() - downX, ev.getY() - downY, slop)) {
          // 일반 탭만 줄 클릭(대화방 열기)에 그대로 전달한다.
          performClick();
        }
        return true;
      case MotionEvent.ACTION_CANCEL:
        removeCallbacks(longPress);
        swiping = false;
        longFired = false;
        snapBack();
        return true;
      default:
        return true;
    }
  }

  void snapBack() {
    if (content == null) return;
    content.animate().translationX(0f).setDuration(140).start();
  }
}
