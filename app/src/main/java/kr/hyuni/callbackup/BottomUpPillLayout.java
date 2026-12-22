package kr.hyuni.callbackup;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import java.util.*;

// '자주 쓰는 단어' 알약들을 1층(가장 아래·입력칸 바로 위)부터 왼쪽→오른쪽으로 채우고,
// 1층이 꽉 차면 2층(그 위)·3층(더 위)로 올라가 쌓는 뷰그룹.
// 행 배치는 순수 자바 WordPills.packRows 로 계산하므로 단위 테스트로 규칙을 검증한다.
final class BottomUpPillLayout extends ViewGroup {
  final int gapX;
  final int gapY;
  private final List<List<Integer>> rows = new ArrayList<>();
  private Runnable afterNextLayout;

  BottomUpPillLayout(Context context, int gapX, int gapY) {
    super(context);
    this.gapX = Math.max(0, gapX);
    this.gapY = Math.max(0, gapY);
    setClipChildren(false);
    setClipToPadding(false);
  }

  // 마지막 onMeasure 가 계산한 행 목록(0번째가 1층=맨 아래).
  List<List<Integer>> lastRows() {
    return Collections.unmodifiableList(rows);
  }

  // 다음 레이아웃 패스가 끝난 직후 한 번 실행할 콜백. (삭제 뒤 재배치 애니메이션 등)
  void afterNextLayout(Runnable run) {
    afterNextLayout = run;
    requestLayout();
  }

  @Override
  protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
    int widthMode = MeasureSpec.getMode(widthMeasureSpec);
    int widthSize = MeasureSpec.getSize(widthMeasureSpec);
    int padL = getPaddingLeft(), padR = getPaddingRight();
    int padT = getPaddingTop(), padB = getPaddingBottom();
    int available = Math.max(0, widthSize - padL - padR);

    int count = getChildCount();
    int[] widths = new int[count];
    int[] heights = new int[count];
    for (int i = 0; i < count; i++) {
      View child = getChildAt(i);
      if (child.getVisibility() == GONE) continue;
      child.measure(
          MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST),
          MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
      widths[i] = Math.min(child.getMeasuredWidth(), available);
      heights[i] = child.getMeasuredHeight();
    }

    rows.clear();
    rows.addAll(WordPills.packRows(widths, gapX, available));

    int contentHeight = padT + padB;
    int widest = 0;
    for (int r = 0; r < rows.size(); r++) {
      int rowHeight = 0;
      int rowWidth = 0;
      int n = 0;
      for (int idx : rows.get(r)) {
        rowHeight = Math.max(rowHeight, heights[idx]);
        rowWidth += (n == 0 ? 0 : gapX) + widths[idx];
        n++;
      }
      contentHeight += rowHeight + (r > 0 ? gapY : 0);
      widest = Math.max(widest, rowWidth);
    }

    int measuredWidth;
    if (widthMode == MeasureSpec.EXACTLY) {
      measuredWidth = widthSize;
    } else if (widthMode == MeasureSpec.UNSPECIFIED) {
      measuredWidth = widest + padL + padR;
    } else {
      measuredWidth = Math.min(widthSize, widest + padL + padR);
    }

    // ScrollView(fillViewport) 가 정확한 높이를 주면 그 높이 안에서 아래쪽에 붙여 쌓는다.
    // 내용이 더 길면 내용 높이를 그대로 돌려 스크롤되게 한다.
    int measuredHeight;
    if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
      measuredHeight = Math.max(contentHeight, MeasureSpec.getSize(heightMeasureSpec));
    } else {
      measuredHeight = contentHeight;
    }
    setMeasuredDimension(measuredWidth, measuredHeight);
  }

  @Override
  protected void onLayout(boolean changed, int l, int t, int r, int b) {
    int left = getPaddingLeft();
    int bottom = getHeight() - getPaddingBottom();
    for (int rIdx = 0; rIdx < rows.size(); rIdx++) {
      List<Integer> row = rows.get(rIdx);
      if (row.isEmpty()) continue;
      int rowHeight = 0;
      for (int idx : row) {
        View child = getChildAt(idx);
        if (child.getVisibility() != GONE) rowHeight = Math.max(rowHeight, child.getMeasuredHeight());
      }
      int rowTop = bottom - rowHeight;
      int x = left;
      int n = 0;
      for (int idx : row) {
        View child = getChildAt(idx);
        if (child.getVisibility() == GONE) continue;
        int cw = Math.min(child.getMeasuredWidth(), Math.max(0, getWidth() - getPaddingLeft() - getPaddingRight()));
        int ch = child.getMeasuredHeight();
        if (n > 0) x += gapX;
        int top = rowTop + (rowHeight - ch) / 2;
        child.layout(x, top, x + cw, top + ch);
        x += cw;
        n++;
      }
      // row 0 이 1층(맨 아래), 다음 행은 그 위(gapY 만큼 위)로 쌓인다.
      bottom = rowTop - gapY;
    }
    if (afterNextLayout != null) {
      final Runnable run = afterNextLayout;
      afterNextLayout = null;
      post(run);
    }
  }
}
