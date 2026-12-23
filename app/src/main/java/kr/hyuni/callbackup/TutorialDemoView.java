package kr.hyuni.callbackup;

import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

// v1.0.1: 인터랙티브 튜토리얼(1~8/13단계)이 실제 통화 목록·대화 대신 보여 주는 가짜 화면.
// v1.0.2: android.R.id.content 에 동적으로 붙는 root 의 상단 인셋이 0 으로 들어와 상단 바가
// 상태바 뒤로 잘리던 문제를 수정. 실제 WindowInsets + status_bar_height 리소스 fallback 을
// 쓰되, root 의 창 내 위치를 빼서 부모가 이미 패딩을 준 경우 중복 패딩이 생기지 않게 한다.
// 실제 화면과 같은 테마(AppTheme)·AI 마크(AiBadge)·말풍선 스타일(RoomStyle)을 그대로 쓰되,
// 내용은 전부 TutorialDemo 의 가상 데이터만 사용한다. 실제 데이터·Drive·워커는 건드리지 않는다.
final class TutorialDemoView {
  final InboxActivity host;
  final FrameLayout root;
  final LinearLayout listScreen, roomScreen;

  View tools; // 1/13 상단 검색·설정
  TextView status; // 2/13 전체 건수 상태 줄
  LinearLayout aiNameArea; // 3/13 '열쇠 수리점' 이름 + AI 마크 영역
  LinearLayout focusRow; // 4/13 들어갈 가짜 대화방 1줄
  TextView bubbleTap; // 5/13 탭해서 재생할 말풍선
  TextView bubbleEdit; // 6/13 길게 눌러 수정할 말풍선
  LinearLayout roomTools; // 7/13 상단 검색(🔍)·메뉴(≡)
  LinearLayout bottomArea; // 8/13 하단 미니 플레이어 · AI 별칭

  TutorialDemoView(InboxActivity h) {
    host = h;
    root = new FrameLayout(h);
    root.setBackgroundColor(host.theme.bg);
    root.setOnApplyWindowInsetsListener(
        (v, in) -> {
          applyInsets(in);
          return in;
        });
    listScreen = buildList();
    roomScreen = buildRoom();
    root.addView(listScreen, new FrameLayout.LayoutParams(-1, -1));
    root.addView(roomScreen, new FrameLayout.LayoutParams(-1, -1));
    showList();
    // 나중에 content 에 붙는 뷰는 인셋이 자동 재전달되지 않을 수 있으므로 직접 요청하고,
    // 레이아웃·인셋이 자리 잡은 뒤 한 번 더 보정한다.
    final android.view.ViewTreeObserver.OnGlobalLayoutListener layoutListener =
        () -> applyInsets(null);
    root.addOnAttachStateChangeListener(
        new View.OnAttachStateChangeListener() {
          public void onViewAttachedToWindow(View v) {
            v.getViewTreeObserver().addOnGlobalLayoutListener(layoutListener);
            v.post(
                () -> {
                  v.requestApplyInsets();
                  applyInsets(null);
                });
            v.postDelayed(() -> applyInsets(null), 280);
          }

          public void onViewDetachedFromWindow(View v) {
            if (v.getViewTreeObserver().isAlive())
              v.getViewTreeObserver().removeOnGlobalLayoutListener(layoutListener);
          }
        });
  }

  // 윈도우 인셋(실제 인셋 → 없거나 0 이면 status_bar_height 리소스 fallback)을 root 의 창 내
  // 위치에 맞춰 패딩으로 적용한다. root 가 이미 상태바 아래에 놓여 있으면 top 패딩은 0 이다.
  void applyInsets(WindowInsets in) {
    if (host == null || root.getWidth() == 0 || root.getHeight() == 0) return;
    WindowInsets wi = in != null ? in : root.getRootWindowInsets();
    int[] inset = WindowSafe.insetsFrom(wi, host);
    int[] loc = new int[2];
    root.getLocationInWindow(loc);
    View rv = root.getRootView();
    int padL = TutorialLayout.localInset(inset[0], loc[0]);
    int padT = TutorialLayout.localInset(inset[1], loc[1]);
    int padR = TutorialLayout.localEndInset(inset[2], rv.getWidth(), loc[0] + root.getWidth());
    int padB = TutorialLayout.localEndInset(inset[3], rv.getHeight(), loc[1] + root.getHeight());
    if (root.getPaddingLeft() == padL
        && root.getPaddingTop() == padT
        && root.getPaddingRight() == padR
        && root.getPaddingBottom() == padB) return;
    root.setPadding(padL, padT, padR, padB);
  }

  void showList() {
    listScreen.setVisibility(View.VISIBLE);
    roomScreen.setVisibility(View.GONE);
  }

  void showRoom() {
    listScreen.setVisibility(View.GONE);
    roomScreen.setVisibility(View.VISIBLE);
  }

  int dp(int n) {
    return host.dp(n);
  }

  TextView icon(String glyph, int sizeSp, String desc) {
    TextView t = new TextView(host);
    t.setText(glyph);
    t.setTextSize(sizeSp);
    t.setGravity(Gravity.CENTER);
    t.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(48)));
    t.setContentDescription(desc);
    return t;
  }

  ImageView avatar(String name, int sizeDp) {
    ImageView iv = new ImageView(host);
    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
    iv.setBackground(host.shape(new ProfileKey(name).color(), sizeDp / 2));
    iv.setClipToOutline(true);
    iv.setImageResource(R.drawable.profile_person);
    iv.setContentDescription(name);
    return iv;
  }

  // ── 가짜 통화 목록 (1~4/9) ──
  LinearLayout buildList() {
    AppTheme.Palette theme = host.theme;
    LinearLayout page = new LinearLayout(host);
    page.setOrientation(LinearLayout.VERTICAL);
    page.setBackgroundColor(theme.bg);

    LinearLayout bar = new LinearLayout(host);
    bar.setOrientation(LinearLayout.HORIZONTAL);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    bar.setBackgroundColor(theme.topBar);
    bar.setPadding(dp(20), dp(8), dp(8), dp(6));

    TextView title = new TextView(host);
    title.setText(TutorialDemo.LIST_TITLE);
    title.setTextSize(25);
    title.setTypeface(Typeface.DEFAULT_BOLD);
    title.setTextColor(theme.ink);
    title.setSingleLine();
    title.setEllipsize(TextUtils.TruncateAt.END);
    bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

    LinearLayout toolsRow = new LinearLayout(host);
    toolsRow.setOrientation(LinearLayout.HORIZONTAL);
    toolsRow.setGravity(Gravity.CENTER_VERTICAL);

    TextView search = icon("", 21, "검색");
    search.setCompoundDrawablesWithIntrinsicBounds(0, android.R.drawable.ic_menu_search, 0, 0);
    search.setCompoundDrawableTintList(ColorStateList.valueOf(theme.ink));
    search.setPadding(0, dp(8), 0, 0);
    toolsRow.addView(search);

    TextView gear = icon("⚙︎", 25, "설정");
    gear.setTextColor(theme.ink);
    toolsRow.addView(gear);
    tools = toolsRow;
    bar.addView(toolsRow);
    page.addView(bar);

    status = new TextView(host);
    status.setText(TutorialDemo.STATUS);
    status.setTextColor(theme.sub);
    status.setTextSize(14);
    status.setPadding(dp(20), dp(6), dp(16), dp(12));
    page.addView(status);

    ScrollView sc = new ScrollView(host);
    sc.setFillViewport(true);
    LinearLayout rows = new LinearLayout(host);
    rows.setOrientation(LinearLayout.VERTICAL);
    rows.setPadding(0, dp(5), 0, dp(16));
    for (TutorialDemo.Call c : TutorialDemo.CALLS) {
      LinearLayout row = new LinearLayout(host);
      row.setOrientation(LinearLayout.HORIZONTAL);
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setPadding(dp(18), dp(13), dp(17), dp(13));
      row.addView(avatar(c.name, 52), new LinearLayout.LayoutParams(dp(52), dp(52)));

      LinearLayout body = new LinearLayout(host);
      body.setOrientation(LinearLayout.VERTICAL);
      body.setPadding(dp(14), 0, 0, 0);
      row.addView(body, new LinearLayout.LayoutParams(0, -2, 1f));

      LinearLayout head = new LinearLayout(host);
      head.setOrientation(LinearLayout.HORIZONTAL);
      head.setGravity(Gravity.CENTER_VERTICAL);

      LinearLayout nameWrap = new LinearLayout(host);
      nameWrap.setOrientation(LinearLayout.HORIZONTAL);
      nameWrap.setGravity(Gravity.CENTER_VERTICAL);
      TextView who = new TextView(host);
      who.setText(c.name);
      who.setTextSize(17);
      who.setTextColor(theme.ink);
      who.setTypeface(Typeface.DEFAULT_BOLD);
      who.setSingleLine();
      who.setEllipsize(TextUtils.TruncateAt.END);
      nameWrap.addView(who);
      if (c.ai) {
        ImageView mark = AiBadge.view(host);
        LinearLayout.LayoutParams ml =
            new LinearLayout.LayoutParams(dp(AiBadge.ROW_DP), dp(AiBadge.ROW_DP));
        ml.leftMargin = dp(AiBadge.GAP_DP);
        nameWrap.addView(mark, ml);
      }
      head.addView(nameWrap);
      View gap = new View(host);
      head.addView(gap, new LinearLayout.LayoutParams(0, 1, 1f));
      TextView when = new TextView(host);
      when.setText(c.when);
      when.setTextSize(12);
      when.setTextColor(theme.sub);
      head.addView(when);
      body.addView(head);

      TextView preview = new TextView(host);
      preview.setText(c.preview);
      preview.setTextSize(14);
      preview.setTextColor(theme.sub);
      preview.setMaxLines(2);
      preview.setEllipsize(TextUtils.TruncateAt.END);
      preview.setPadding(0, dp(4), 0, 0);
      body.addView(preview);

      rows.addView(row, new LinearLayout.LayoutParams(-1, -2));
      if (TutorialDemo.FOCUS_CALL.equals(c.name)) {
        aiNameArea = nameWrap;
        focusRow = row;
      }
      View hair = new View(host);
      hair.setBackgroundColor(theme.hairline);
      LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
      hl.leftMargin = dp(18 + 52 + 14);
      rows.addView(hair, hl);
    }
    sc.addView(rows);
    page.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1f));
    return page;
  }

  // ── 가짜 대화방 (5~8/9) ──
  LinearLayout buildRoom() {
    RoomStyle rs = RoomStyle.of(RoomBackgrounds.DEFAULT, false);
    LinearLayout room = new LinearLayout(host);
    room.setOrientation(LinearLayout.VERTICAL);
    room.setBackgroundColor(rs.bg);

    LinearLayout bar = new LinearLayout(host);
    bar.setOrientation(LinearLayout.HORIZONTAL);
    bar.setGravity(Gravity.CENTER_VERTICAL);
    bar.setBackgroundColor(rs.headerBar);
    bar.setPadding(dp(2), dp(8), dp(8), dp(6));

    TextView back = icon("‹", 32, "뒤로");
    back.setTextColor(rs.headerText);
    bar.addView(back);

    TextView rtitle = new TextView(host);
    rtitle.setTextSize(16);
    rtitle.setTextColor(rs.headerText);
    rtitle.setTypeface(Typeface.DEFAULT_BOLD);
    rtitle.setSingleLine(false);
    rtitle.setMaxLines(2);
    rtitle.setText(
        AiBadge.titleWithBadge(
            host, TutorialDemo.ROOM_NAME, TutorialDemo.ROOM_WHEN, true, AiBadge.TITLE_DP));
    bar.addView(rtitle, new LinearLayout.LayoutParams(0, -2, 1f));

    // 실제 대화방 상단 바와 똑같이 검색(🔍)·메뉴(≡)만 둔다.
    roomTools = new LinearLayout(host);
    roomTools.setOrientation(LinearLayout.HORIZONTAL);
    roomTools.setGravity(Gravity.CENTER_VERTICAL);
    TextView rsearch = icon("", 21, "검색");
    rsearch.setCompoundDrawablesWithIntrinsicBounds(0, android.R.drawable.ic_menu_search, 0, 0);
    rsearch.setCompoundDrawableTintList(ColorStateList.valueOf(rs.headerText));
    rsearch.setPadding(0, dp(8), 0, 0);
    roomTools.addView(rsearch);
    TextView menu = icon("≡", 26, "메뉴");
    menu.setTextColor(rs.headerText);
    menu.setPadding(0, dp(4), 0, 0);
    roomTools.addView(menu);
    bar.addView(roomTools);
    room.addView(bar);

    ScrollView sc = new ScrollView(host);
    sc.setFillViewport(false);
    LinearLayout col = new LinearLayout(host);
    col.setOrientation(LinearLayout.VERTICAL);
    col.setPadding(0, dp(4), 0, dp(10));

    LinearLayout badgeRow = new LinearLayout(host);
    badgeRow.setOrientation(LinearLayout.HORIZONTAL);
    badgeRow.setGravity(Gravity.CENTER);
    badgeRow.setPadding(dp(8), dp(10), dp(8), dp(4));
    TextView badge = new TextView(host);
    badge.setText(TutorialDemo.ROOM_BADGE);
    badge.setTextSize(12);
    badge.setTextColor(0xf2ffffff);
    badge.setGravity(Gravity.CENTER);
    badge.setSingleLine();
    badge.setPadding(dp(14), dp(6), dp(14), dp(6));
    badge.setBackground(host.shape(0x2e000000, 16));
    badgeRow.addView(badge);
    col.addView(badgeRow);

    for (TutorialDemo.Bubble b : TutorialDemo.BUBBLES) {
      TextView bubble = addBubble(col, b, rs);
      if (!b.mine && bubbleTap == null) bubbleTap = bubble;
      if (b.mine && bubbleEdit == null) bubbleEdit = bubble;
    }
    sc.addView(col);
    room.addView(sc, new LinearLayout.LayoutParams(-1, 0, 1f));

    // 하단 미니 플레이어 + AI 별칭 안내 줄.
    bottomArea = new LinearLayout(host);
    bottomArea.setOrientation(LinearLayout.VERTICAL);
    bottomArea.setBackgroundColor(rs.playerBar);

    LinearLayout aliasRow = new LinearLayout(host);
    aliasRow.setOrientation(LinearLayout.HORIZONTAL);
    aliasRow.setGravity(Gravity.CENTER_VERTICAL);
    aliasRow.setPadding(dp(14), dp(8), dp(14), dp(4));
    TextView aliasLabel = new TextView(host);
    aliasLabel.setText(TutorialDemo.ALIAS_LABEL);
    aliasLabel.setTextSize(11);
    aliasLabel.setTextColor(rs.stamp);
    aliasLabel.setTypeface(Typeface.DEFAULT_BOLD);
    aliasRow.addView(aliasLabel);
    TextView aliasName = new TextView(host);
    aliasName.setText(TutorialDemo.ROOM_NAME);
    aliasName.setTextSize(13);
    aliasName.setTextColor(rs.headerText);
    aliasName.setTypeface(Typeface.DEFAULT_BOLD);
    LinearLayout.LayoutParams anl = new LinearLayout.LayoutParams(-2, -2);
    anl.leftMargin = dp(6);
    aliasRow.addView(aliasName, anl);
    ImageView aliasMark = AiBadge.view(host);
    LinearLayout.LayoutParams aml = new LinearLayout.LayoutParams(dp(13), dp(13));
    aml.leftMargin = dp(3);
    aliasRow.addView(aliasMark, aml);
    View agap = new View(host);
    aliasRow.addView(agap, new LinearLayout.LayoutParams(0, 1, 1f));
    TextView aliasHint = new TextView(host);
    aliasHint.setText(TutorialDemo.ALIAS_HINT);
    aliasHint.setTextSize(12);
    aliasHint.setTextColor(rs.speaker);
    aliasRow.addView(aliasHint);
    bottomArea.addView(aliasRow);

    LinearLayout player = new LinearLayout(host);
    player.setOrientation(LinearLayout.HORIZONTAL);
    player.setGravity(Gravity.CENTER_VERTICAL);
    player.setBackgroundColor(rs.playerBar);
    player.setPadding(dp(3), dp(6), dp(12), dp(6));
    TextView play = icon("▶", 21, "재생 또는 일시정지");
    play.setTextColor(rs.playerText);
    player.addView(play);
    SeekBar seek = new SeekBar(host);
    seek.setMax(84);
    seek.setProgress(12);
    seek.setEnabled(false);
    seek.setProgressTintList(ColorStateList.valueOf(rs.seekTint));
    seek.setThumbTintList(ColorStateList.valueOf(rs.seekTint));
    seek.setProgressBackgroundTintList(ColorStateList.valueOf(rs.seekTrack));
    player.addView(seek, new LinearLayout.LayoutParams(0, -2, 1f));
    TextView time = new TextView(host);
    time.setText(TutorialDemo.PLAYER_TIME);
    time.setTextSize(12);
    time.setTextColor(rs.playerText);
    player.addView(time);
    bottomArea.addView(player);

    room.addView(bottomArea, new LinearLayout.LayoutParams(-1, -2));
    return room;
  }

  TextView addBubble(LinearLayout col, TutorialDemo.Bubble b, RoomStyle rs) {
    boolean mine = b.mine;
    LinearLayout item = new LinearLayout(host);
    item.setOrientation(LinearLayout.HORIZONTAL);
    item.setGravity(Gravity.TOP | (mine ? Gravity.END : Gravity.START));
    item.setPadding(dp(12), dp(6), dp(12), dp(6));
    if (!mine) {
      item.addView(avatar(TutorialDemo.ROOM_NAME, 40), new LinearLayout.LayoutParams(dp(40), dp(40)));
    }
    LinearLayout group = new LinearLayout(host);
    group.setOrientation(LinearLayout.VERTICAL);
    group.setGravity(mine ? Gravity.END : Gravity.START);
    group.setPadding(mine ? 0 : dp(9), 0, 0, 0);
    if (mine) {
      View spacer = new View(host);
      item.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
      item.addView(
          group,
          new LinearLayout.LayoutParams(
              LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    } else {
      item.addView(
          group, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    }
    if (!mine) {
      LinearLayout speakerRow = new LinearLayout(host);
      speakerRow.setOrientation(LinearLayout.HORIZONTAL);
      speakerRow.setGravity(Gravity.CENTER_VERTICAL);
      speakerRow.setPadding(dp(3), 0, 0, dp(4));
      TextView sp = new TextView(host);
      sp.setText(TutorialDemo.ROOM_NAME);
      sp.setTextSize(13);
      sp.setTextColor(rs.speaker);
      sp.setTypeface(Typeface.DEFAULT_BOLD);
      speakerRow.addView(sp);
      ImageView mark = AiBadge.view(host);
      LinearLayout.LayoutParams ml =
          new LinearLayout.LayoutParams(dp(AiBadge.SPEAKER_DP), dp(AiBadge.SPEAKER_DP));
      ml.leftMargin = dp(AiBadge.GAP_DP);
      speakerRow.addView(mark, ml);
      group.addView(speakerRow);
    }
    LinearLayout row = new LinearLayout(host);
    row.setOrientation(LinearLayout.HORIZONTAL);
    row.setGravity(Gravity.BOTTOM);
    group.addView(
        row,
        new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    if (mine) {
      TextView stamp = new TextView(host);
      stamp.setText(b.stamp + "  ");
      stamp.setTextSize(11);
      stamp.setTextColor(rs.stamp);
      row.addView(stamp);
    }
    TextView bubble = new TextView(host);
    bubble.setText(b.text);
    bubble.setTextSize(16);
    bubble.setTextColor(mine ? rs.myText : rs.otherText);
    int avail = host.getResources().getDisplayMetrics().widthPixels;
    bubble.setMaxWidth(
        Math.max(dp(90), Math.min((int) (avail * .71), avail - dp(mine ? 86 : 135))));
    bubble.setBackground(host.shape(mine ? rs.myBubble : rs.otherBubble, 15));
    bubble.setPadding(dp(13), dp(10), dp(13), dp(10));
    row.addView(bubble);
    if (!mine) {
      TextView stamp = new TextView(host);
      stamp.setText("  " + b.stamp);
      stamp.setTextSize(11);
      stamp.setTextColor(rs.stamp);
      row.addView(stamp);
    }
    col.addView(item, new LinearLayout.LayoutParams(-1, -2));
    return bubble;
  }
}
