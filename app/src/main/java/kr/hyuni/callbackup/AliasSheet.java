package kr.hyuni.callbackup;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.util.*;

// '상대 이름 지정' 시트(6개 테마 대응).
// - 전화번호만 뜨는 상대의 별칭을 직접 입력·저장·지우기. Android 연락처 앱은 건드리지 않는다.
// - AI 이름 추천: 이 통화의 대화 글만 글 전용 엔진(Gemini/Groq/ChatGPT)에 보내 짧은 알약 1~3개를 받는다.
//   배경 원패스에서 미리 받아 둔 추천이 있으면 시트를 열자마자 다시 부르지 않고 그대로 보여 준다.
// - 지금 AI 추천 이름을 보여 주는 중이면 그 이름(1번 추천)을 알약에서 강조 표시한다.
//   알약을 누르거나 직접 입력해 저장하면 '사용자 별칭'이 되어 AI 배지가 사라지고,
//   지우면 AI 추천이 남아 있을 때 그 이름(배지 포함)으로, 없으면 번호로 돌아간다.
// - 로컬 전용 모드·엔진 꺼짐·키 없음은 CallerNameSuggester/AiGuard/LocalModeLocks가 막고,
//   막힌 이유는 토스트 대신 시트 안 안내 문구로만 조용히 보여 준다.
final class AliasSheet {
  private AliasSheet() {}

  static void show(RoomActivity room, String rawTitle, String transcriptRaw, Runnable onChanged) {
    if (room == null || room.isFinishing() || room.isDestroyed()) return;
    Vault vault = new Vault(room);
    boolean phone = ContactAliases.isPhoneOnly(rawTitle);
    // 사용자가 정한 별칭만 입력칸에 채운다. AI 추천 이름은 알약에서 강조해 보여 준다.
    String current = AliasStore.alias(room, rawTitle);
    AliasRecommendations.Resolved opening = AliasStore.resolve(room, rawTitle);
    boolean aiShowing = opening.ai;
    Sheet s =
        Sheet.open(
            room,
            "상대 이름 지정",
            (phone ? rawTitle + " · " : "")
                + "이 앱에서만 보이는 이름이에요. 연락처 앱은 바꾸지 않아요.");
    final AppTheme.Palette pal = s.pal;

    final EditText input =
        s.field(
            aiShowing ? "AI 추천: " + opening.name : "예: SKT 고객센터, 김민수",
            InputType.TYPE_CLASS_TEXT,
            current);
    input.setSingleLine(true);
    input.setSelectAllOnFocus(false);
    input.setImeOptions(EditorInfo.IME_ACTION_DONE);
    s.add(input, 10);

    LinearLayout buttons = new LinearLayout(room);
    buttons.setOrientation(LinearLayout.HORIZONTAL);
    TextView save = button(room, pal, "저장", true, false);
    TextView clear = button(room, pal, "지우기", false, false);
    LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, -2, 1);
    bl.rightMargin = room.dp(8);
    buttons.addView(save, bl);
    buttons.addView(clear, new LinearLayout.LayoutParams(0, -2, 1));
    s.add(buttons, 12);

    // ── 번호 웹검색 (무료 · 기본 탑재, v1.2.0) ──
    if (phone) {
      LinearLayout webHead = new LinearLayout(room);
      webHead.setOrientation(LinearLayout.HORIZONTAL);
      webHead.setGravity(Gravity.CENTER_VERTICAL);
      TextView webTitle = new TextView(room);
      webTitle.setText("번호 웹검색");
      webTitle.setTextSize(15);
      webTitle.setTypeface(Typeface.DEFAULT_BOLD);
      webTitle.setTextColor(pal.ink);
      webHead.addView(webTitle);
      TextView freePill = Sheet.pill(room, "무료", Sheet.MINT, pal.ink);
      LinearLayout.LayoutParams fpl = new LinearLayout.LayoutParams(-2, -2);
      fpl.leftMargin = room.dp(8);
      webHead.addView(freePill, fpl);
      s.add(webHead, 8);

      TextView webCaption = new TextView(room);
      webCaption.setText("브라우저에서 이 번호를 검색해요. 비용은 0원이에요.");
      webCaption.setTextSize(13);
      webCaption.setTextColor(pal.sub);
      s.add(webCaption, 4);

      LinearLayout webButtons = new LinearLayout(room);
      webButtons.setOrientation(LinearLayout.HORIZONTAL);
      TextView naver = button(room, pal, "네이버에서 검색", false, true);
      naver.setOnClickListener(v -> openUrl(room, PhoneLookup.naverUrl(rawTitle)));
      TextView google = button(room, pal, "Google에서 검색", false, true);
      google.setOnClickListener(v -> openUrl(room, PhoneLookup.googleUrl(rawTitle)));
      LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, -2, 1);
      nlp.rightMargin = room.dp(8);
      webButtons.addView(naver, nlp);
      webButtons.addView(google, new LinearLayout.LayoutParams(0, -2, 1));
      s.add(webButtons, 6);
    }

    // ── AI 이름 추천 ──
    LinearLayout aiHead = new LinearLayout(room);
    aiHead.setOrientation(LinearLayout.HORIZONTAL);
    aiHead.setGravity(Gravity.CENTER_VERTICAL);
    ImageView aiIcon = AiBadge.view(room);
    LinearLayout.LayoutParams ilp =
        new LinearLayout.LayoutParams(room.dp(AiBadge.SHEET_DP), room.dp(AiBadge.SHEET_DP));
    ilp.rightMargin = room.dp(AiBadge.GAP_DP);
    aiHead.addView(aiIcon, ilp);
    TextView aiTitle = new TextView(room);
    aiTitle.setText("AI 이름 추천");
    aiTitle.setTextSize(15);
    aiTitle.setTypeface(Typeface.DEFAULT_BOLD);
    aiTitle.setTextColor(pal.ink);
    aiHead.addView(aiTitle);
    TextView onlyText = Sheet.pill(room, "대화 글만 전송", Sheet.MINT, pal.ink);
    LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(-2, -2);
    pl.leftMargin = room.dp(8);
    aiHead.addView(onlyText, pl);
    s.add(aiHead, 4);

    TextView aiCaption = new TextView(room);
    aiCaption.setText("일반 추천은 전화번호를 가린 대화 글만 보내요. 번호 자동 조회는 별도 동의가 필요해요.");
    aiCaption.setTextSize(13);
    aiCaption.setTextColor(pal.sub);
    s.add(aiCaption, 8);

    // ── AI 자동 조회 토글(기본 OFF · Gemini 구글 검색 그라운딩, API 비용 안내) ──
    if (phone) {
      LinearLayout autoRow = new LinearLayout(room);
      autoRow.setOrientation(LinearLayout.HORIZONTAL);
      autoRow.setGravity(Gravity.CENTER_VERTICAL);
      TextView autoLabel = new TextView(room);
      autoLabel.setText("번호 자동 조회 (웹검색 우선)");
      autoLabel.setTextSize(14);
      autoLabel.setTypeface(Typeface.DEFAULT_BOLD);
      autoLabel.setTextColor(pal.ink);
      autoRow.addView(autoLabel, new LinearLayout.LayoutParams(0, -2, 1));
      final Switch autoSwitch = new Switch(room);
      autoSwitch.setChecked(PhoneLookup.enabled(vault.p));
      ThemeUi.tintSwitch(autoSwitch, pal);
      autoRow.addView(autoSwitch);
      s.add(autoRow, 8);

      final TextView autoNote = new TextView(room);
      autoNote.setTextSize(12);
      autoNote.setTextColor(pal.sub);
      autoNote.setLineSpacing(room.dp(2), 1f);
      final String noteOn =
          "켜짐 · Gemini가 구글 검색으로 상호명을 먼저 확인해요. 확인되면 대화 내용 추측을 생략하고, 안 나오면 아래 AI 이름 추천을 써요. Google 검색 그라운딩은 Gemini API 호출 비용이 조금 더 들 수 있어요.";
      final String noteOff =
          "꺼짐(기본) · 켜면 Gemini가 구글 검색으로 상호명·업체명을 먼저 확인해요. 확인되면 AI 추천을 생략하고, 안 나올 때만 대화 내용으로 추천해요. Google 검색 그라운딩 사용 시 API 호출 비용이 조금 더 들 수 있어요.";
      autoNote.setText(PhoneLookup.enabled(vault.p) ? noteOn : noteOff);
      s.add(autoNote, 4);
      autoSwitch.setOnCheckedChangeListener(
          (b, on) -> {
            if (!on) {
              PhoneLookup.setEnabled(vault, false);
              autoNote.setText(noteOff);
              return;
            }
            new android.app.AlertDialog.Builder(room).setTitle("번호 자동 조회를 허용할까요?")
                .setMessage(PhoneLookup.DISCLOSURE)
                .setNegativeButton("취소", null)
                .setPositiveButton("허용", (dialog, which) -> {
                  PhoneLookup.setEnabled(vault, true);
                  autoNote.setText(noteOn);
                }).setOnDismissListener(d -> autoSwitch.setChecked(PhoneLookup.enabled(vault.p))).show();
          });
    }

    final TextView aiButton = button(room, pal, "AI 이름 추천", false, true);
    s.add(aiButton, 8);

    final TextView status = new TextView(room);
    status.setTextSize(13);
    status.setTextColor(pal.sub);
    status.setLineSpacing(room.dp(2), 1f);
    s.add(status, 8);

    final LinearLayout pills = new LinearLayout(room);
    pills.setOrientation(LinearLayout.HORIZONTAL);
    HorizontalScrollView pillScroll = new HorizontalScrollView(room);
    pillScroll.setHorizontalScrollBarEnabled(false);
    pillScroll.addView(pills, new FrameLayout.LayoutParams(-2, -2));
    s.add(pillScroll, 4);

    final boolean[] busy = {false};

    save.setOnClickListener(
        v -> {
          String value = input.getText().toString().trim().replaceAll("\\s+", " ");
          AliasStore.setAlias(room, rawTitle, value); // 빈 값이면 별칭을 지운다
          s.dismiss();
          if (onChanged != null) onChanged.run();
        });
    clear.setOnClickListener(
        v -> {
          input.setText("");
          AliasStore.clearAlias(room, rawTitle);
          s.dismiss();
          if (onChanged != null) onChanged.run();
        });
    input.setOnEditorActionListener(
        (tv, actionId, event) -> {
          if (actionId == EditorInfo.IME_ACTION_DONE) {
            save.performClick();
            return true;
          }
          return false;
        });

    String blocked = CallerNameSuggester.blockedReason(room, vault);
    List<String> cached = AliasStore.suggestions(room, rawTitle);
    if (cached.isEmpty() && aiShowing) cached = Collections.singletonList(opening.name);
    if (!cached.isEmpty()) {
      String activeAi = aiShowing ? opening.name : null;
      renderPills(room, pal, pills, cached, activeAi, s, rawTitle, onChanged);
      status.setText(
          aiShowing
              ? "지금 보이는 이름은 AI 추천이에요 · 알약을 누르거나 직접 입력해 저장하면 AI 표시가 사라져요"
              : "AI가 미리 추천해 둔 이름이에요 · 누르면 바로 저장되고 목록·대화방에 적용돼요");
      aiButton.setText("AI 이름 다시 추천");
    }
    if (!blocked.isEmpty()) {
      status.setText(
          cached.isEmpty() ? blocked : blocked + "\n미리 받아 둔 추천은 아래 알약에서 누를 수 있어요.");
      aiButton.setAlpha(0.55f);
    }

    aiButton.setOnClickListener(
        v -> {
          if (busy[0]) return;
          String reason = CallerNameSuggester.blockedReason(room, vault);
          if (!reason.isEmpty()) {
            status.setText(reason);
            return;
          }
          if ((transcriptRaw == null || transcriptRaw.trim().isEmpty())
              && !PhoneLookup.enabled(vault.p)) {
            status.setText("대화 내용이 없어서 이름을 추천할 수 없어요");
            return;
          }
          busy[0] = true;
          aiButton.setAlpha(0.55f);
          aiButton.setText("추천 중…");
          status.setText(
              PhoneLookup.enabled(vault.p)
                  ? "번호를 웹에서 먼저 확인하고, 안 나오면 통화 대화 글만 읽어 이름을 추천하고 있어요…"
                  : "통화 대화 글만 읽어 이름을 추천하고 있어요…");
          final Context app = room.getApplicationContext();
          new Thread(
                  () -> {
                    CallerNameSuggester.Outcome out =
                        CallerNameSuggester.suggest(
                            app, new Vault(app), rawTitle, transcriptRaw, false);
                    room.runOnUiThread(
                        () -> {
                          busy[0] = false;
                          if (room.isFinishing() || room.isDestroyed()) return;
                          boolean showing = false;
                          try {
                            showing = s.dialog.isShowing();
                          } catch (Exception ignored) {
                          }
                          if (!showing) return;
                          aiButton.setAlpha(1f);
                          aiButton.setText("AI 이름 다시 추천");
                          if (out.ok()) {
                            renderPills(
                                room,
                                pal,
                                pills,
                                out.suggestions,
                                out.suggestions.get(0),
                                s,
                                rawTitle,
                                onChanged);
                            status.setText(
                                "AI가 추천한 이름이에요 · 알약을 누르면 그 이름으로 확정되고 AI 표시가 사라져요");
                            // 새 추천이 캐시되면 지금 보이는 이름(1번 추천 + AI 배지)도 바로 바뀐다.
                            if (onChanged != null) onChanged.run();
                          } else {
                            String msg =
                                out.message == null || out.message.isEmpty()
                                    ? "이름을 추천하지 못했어요 · 다시 시도해 주세요"
                                    : out.message;
                            status.setText(msg);
                          }
                        });
                  })
              .start();
        });
  }

  // 추천 알약들. 누르면 '사용자 별칭'으로 저장하고(→ AI 배지 없음) 시트를 닫은 뒤 목록·대화방에 적용한다.
  // active는 지금 AI 추천 이름으로 보이고 있는 값(없으면 null). 그 알약만 강조하고 AI 마크를 붙인다.
  private static void renderPills(
      RoomActivity room,
      AppTheme.Palette pal,
      LinearLayout pills,
      List<String> list,
      String active,
      Sheet s,
      String rawTitle,
      Runnable onChanged) {
    pills.removeAllViews();
    if (list == null) return;
    for (String name : list) {
      if (name == null || name.trim().isEmpty()) continue;
      boolean isActive = active != null && active.equals(name.trim());
      TextView pill = new TextView(room);
      pill.setText(name);
      pill.setTextSize(14);
      pill.setTypeface(Typeface.DEFAULT_BOLD);
      pill.setTextColor(isActive ? pal.onAccent : pal.ink);
      pill.setSingleLine(true);
      pill.setEllipsize(TextUtils.TruncateAt.END);
      pill.setPadding(room.dp(14), room.dp(9), room.dp(14), room.dp(9));
      GradientDrawable g = new GradientDrawable();
      g.setColor(isActive ? pal.accent : pal.accentSoft);
      g.setCornerRadius(room.dp(20));
      g.setStroke(Math.max(1, room.dp(1)), isActive ? pal.accent : pal.cardBorder);
      pill.setBackground(g);
      if (isActive) AiBadge.attachStart(pill, AiBadge.SPEAKER_DP, AiBadge.GAP_DP);
      pill.setContentDescription(
          isActive ? "지금 보이는 AI 추천 이름 · 눌러서 확정: " + name : "별칭으로 저장: " + name);
      pill.setOnClickListener(
          v -> {
            AliasStore.setAlias(room, rawTitle, name);
            s.dismiss();
            if (onChanged != null) onChanged.run();
          });
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
      lp.rightMargin = room.dp(8);
      pills.addView(pill, lp);
    }
  }

  private static void openUrl(RoomActivity room, String url) {
    try {
      room.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    } catch (Exception ignored) {
    }
  }

  private static TextView button(
      RoomActivity room, AppTheme.Palette pal, String text, boolean primary, boolean outline) {
    TextView b = new TextView(room);
    b.setText(text);
    b.setTextSize(15);
    b.setTypeface(Typeface.DEFAULT_BOLD);
    b.setGravity(Gravity.CENTER);
    b.setTextColor(primary ? pal.onAccent : pal.ink);
    b.setPadding(room.dp(14), room.dp(13), room.dp(14), room.dp(13));
    GradientDrawable g = new GradientDrawable();
    g.setColor(primary ? pal.accent : pal.field);
    g.setCornerRadius(room.dp(16));
    if (outline) g.setStroke(Math.max(1, room.dp(1)), pal.cardBorder);
    b.setBackground(g);
    return b;
  }
}
