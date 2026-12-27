package kr.hyuni.callbackup;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;
import java.util.*;

// AI 대화 정리 설정: Gemini · Groq · Deepgram · ChatGPT 카드 + 맥락 교정 토글 + 온디바이스 모델 관리.
// Connected (key saved) engines are listed first; connected & switched on cards get a rank badge
// and a restrained shimmer, disconnected cards sink to the bottom dimmed with a key-guide button.
final class AiSettingsPanel {
  static final int MINT = 0xffe0f4ea,
      PAPER = 0xfff7f8fa,
      INK = 0xff191f28,
      GRAY = 0xff6b7684,
      YELLOW = 0xfffee504,
      PILL_RED = 0xfffde7e3,
      CARD = 0xffffffff,
      CARD_ON = 0xfff4fbf8,
      CARD_OFF = 0xfff1f4f6,
      LINE = 0xffe6eaee,
      GREEN = 0xff1b7a5a;

  // v1.0.2: 실제 화면에 표시되는 순서대로 엔진 카드 View 를 돌려준다.
  // LinkedHashMap key: "gemini" · "deepgram" · "groq" · "openai" · "whisper"(온디바이스).
  // 튜토리얼 9~13/13 스포트라이트가 이 맵 순서(= 실제 표시 순서)대로 카드 하나씩 짚는다.
  static LinkedHashMap<String, View> build(MainActivity host, LinearLayout card) {
    LinkedHashMap<String, View> cardViews = new LinkedHashMap<>();
    host.label(card, "AI 대화 정리 설정");
    host.hint(
        card,
        "새 통화 대화 정리와 다시 정리에 쓸 엔진을 골라요. 앞 순위부터 쓰고, 연결된 키가 없으면 다음 순위로 넘어가요.");
    String csv = AiKeys.priority(host.p);
    boolean whisperReady = LocalModel.engineReady() && LocalModel.exists(host);
    Set<String> hasKey = new LinkedHashSet<>();
    for (String e : EngineSettings.parsePriority(csv, whisperReady))
      if (AiKeys.has(host.v, e)) hasKey.add(e);
    if (whisperReady) hasKey.add(EngineSettings.WHISPER);
    List<String> display = EngineSettings.ordered(csv, hasKey, whisperReady);
    int onRank = 0;
    for (String engine : display) {
      boolean connected =
          EngineSettings.WHISPER.equals(engine)
              ? true
              : (hasKey.contains(engine) && AiKeys.on(host.p, engine));
      int rank = connected ? onRank++ : -1;
      View cardView;
      if (EngineSettings.WHISPER.equals(engine)) {
        cardView = whisperCard(host, csv, rank, whisperReady, hasKey);
      } else {
        cardView = engineCard(host, csv, engine, rank, connected, hasKey, whisperReady);
      }
      card.addView(cardView);
      cardViews.put(engine, cardView);
    }
    host.btn(card, "키 발급 안내", false, () -> showKeyGuide(host));
    host.hint(
        card,
        "키는 이 기기에만 암호화해 저장돼요. 선택한 엔진으로 정리할 때만 해당 회사 서버로 녹음이 전송돼요.");

    card.addView(contextCorrection(host));
    card.addView(backlogSection(host));
    card.addView(summaryBackfillSection(host));
    card.addView(phoneLookupSection(host));

    if (host.p.getLong("enabled", 0) > 0) {
      host.btn(card, "기기 녹음 한 건 골라 대화 정리", false, host::choose);
    }
    View onDevice = onDeviceSection(host, card);
    // 온디바이스 엔진 카드가 따로 없을 때(네이티브 엔진 미포함 빌드)는 맨 아래 온디바이스
    // 관리 섹션을 그 카드 자리로 쓴다.
    if (!cardViews.containsKey(EngineSettings.WHISPER)) cardViews.put(EngineSettings.WHISPER, onDevice);
    return cardViews;
  }

  // 미저장 번호의 상호명을 Gemini 구글 검색 그라운딩으로 먼저 확인(v1.2.0). 기본 꺼짐.
  // 무료 외부 번호 검색 버튼은 상대 이름 지정 시트에 항상 들어 있다.
  static View phoneLookupSection(MainActivity host) {
    LinearLayout box = new LinearLayout(host);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setBackground(host.bg(host.t.surfaceAlt, 16));
    box.setPadding(host.dp(14), host.dp(12), host.dp(14), host.dp(12));

    final boolean local = PhoneLookup.localOnly(host.v);
    final boolean on = !local && PhoneLookup.enabled(host.p);

    LinearLayout head = new LinearLayout(host);
    head.setOrientation(LinearLayout.HORIZONTAL);
    head.setGravity(Gravity.CENTER_VERTICAL);
    TextView label = new TextView(host);
    label.setText("미저장 번호 자동 조회 (웹검색 우선)");
    label.setTextSize(16);
    label.setTextColor(host.t.ink);
    label.setTypeface(Typeface.DEFAULT_BOLD);
    head.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
    if (local) {
      ImageView lock = new ImageView(host);
      lock.setImageResource(R.drawable.lock_chain_overlay);
      lock.setScaleType(ImageView.ScaleType.FIT_CENTER);
      lock.setContentDescription(LocalModeLocks.CAPTION);
      lock.setAlpha(0.9f);
      lock.setClickable(true);
      lock.setOnClickListener(v -> host.showUnlockSheet());
      LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(host.dp(52), host.dp(34));
      llp.leftMargin = host.dp(6);
      head.addView(lock, llp);
    }
    Switch sw = new Switch(host);
    sw.setText("사용");
    sw.setTextSize(13);
    sw.setTextColor(host.t.ink);
    sw.setChecked(on);
    ThemeUi.tintSwitch(sw, host.t);
    if (local) {
      sw.setEnabled(false);
      sw.setAlpha(0.75f);
      sw.setVisibility(View.GONE);
    }
    sw.setOnCheckedChangeListener(
        (b, checked) -> {
          if (local) {
            host.toast(LocalModeLocks.UNLOCK_MESSAGE);
            host.rebuild();
            return;
          }
          if (!checked) {
            PhoneLookup.setEnabled(host.v, false);
            host.rebuild();
            return;
          }
          new android.app.AlertDialog.Builder(host).setTitle("번호 자동 조회를 허용할까요?")
              .setMessage(PhoneLookup.DISCLOSURE)
              .setNegativeButton("취소", null)
              .setPositiveButton("허용", (dialog, which) -> PhoneLookup.setEnabled(host.v, true))
              .setOnDismissListener(d -> host.rebuild()).show();
        });
    head.addView(sw);
    box.addView(head);

    TextView desc = new TextView(host);
    desc.setText(
        "켜면 Gemini가 구글 검색으로 미저장 번호의 상호명·업체명을 먼저 확인해요. 웹에서 확실히 확인되면 대화 내용 기반 AI 추천을 생략하고, 안 나올 때만 AI 이름 추천으로 넘어가요. 꺼져 있어도 상대 이름 지정 시트의 무료 번호 검색 버튼(네이버·Google)은 항상 쓸 수 있어요.");
    desc.setTextSize(13);
    desc.setTextColor(host.t.sub);
    desc.setLineSpacing(host.dp(2), 1f);
    LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
    dl.topMargin = host.dp(6);
    box.addView(desc, dl);

    TextView cost = new TextView(host);
    cost.setText(
        "※ API 비용 안내: Gemini 구글 검색 그라운딩을 쓰면 검색 호출에 따라 Gemini API 무료 한도가 더 빨리 차거나 소액 비용이 들 수 있어요.");
    cost.setTextSize(12);
    cost.setTextColor(host.t.sub);
    cost.setLineSpacing(host.dp(2), 1f);
    LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
    cl.topMargin = host.dp(4);
    box.addView(cost, cl);

    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = host.dp(10);
    box.setLayoutParams(lp);
    return box;
  }

  static int strong(MainActivity host) {
    return host.t.dark ? 0xff7fe0b8 : GREEN;
  }

  static int badgeColor(MainActivity host, String engine) {
    if (EngineSettings.OPENAI.equals(engine)) return host.t.pillRed;
    if (EngineSettings.DEEPGRAM.equals(engine)) return host.t.accent;
    return host.t.pillMint;
  }

  static View contextCorrection(MainActivity host) {
    LinearLayout box = new LinearLayout(host);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setBackground(host.bg(host.t.surfaceAlt, 16));
    box.setPadding(host.dp(14), host.dp(12), host.dp(14), host.dp(12));
    LinearLayout head = new LinearLayout(host);
    head.setOrientation(LinearLayout.HORIZONTAL);
    head.setGravity(Gravity.CENTER_VERTICAL);
    TextView label = new TextView(host);
    label.setText("AI 맥락 교정");
    label.setTextSize(16);
    label.setTextColor(host.t.ink);
    label.setTypeface(Typeface.DEFAULT_BOLD);
    head.addView(label);
    View gap = new View(host);
    head.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
    Switch sw = new Switch(host);
    sw.setText("사용");
    sw.setTextSize(13);
    sw.setTextColor(host.t.ink);
    sw.setChecked(ContextCorrector.enabled(host.p));
    ThemeUi.tintSwitch(sw, host.t);
    sw.setOnCheckedChangeListener(
        (b, on) -> ContextCorrector.setEnabled(host.v, on));
    head.addView(sw);
    box.addView(head);
    TextView desc = new TextView(host);
    desc.setText(
        "자주 쓰는 단어와 상대 이름을 참고해 확실한 오타만 조용히 고치고, 애매하면 확인 알림을 띄워요. 내 Gemini·ChatGPT 키의 무료 한도 안에서 하루 조금씩만 써요.");
    desc.setTextSize(13);
    desc.setTextColor(host.t.sub);
    desc.setLineSpacing(host.dp(2), 1f);
    LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
    dl.topMargin = host.dp(6);
    box.addView(desc, dl);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = host.dp(10);
    box.setLayoutParams(lp);
    return box;
  }

  // 기존 미정리 녹음 천천히 정리(v2.10): 기본 꺼짐, 하루 한도 20/50/100건, 한 줄 상태.
  static View backlogSection(MainActivity host) {
    LinearLayout box = new LinearLayout(host);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setBackground(host.bg(host.t.surfaceAlt, 16));
    box.setPadding(host.dp(14), host.dp(12), host.dp(14), host.dp(12));

    final boolean local = Backlog.localOnly(host.v);
    final boolean on = !local && Backlog.enabled(host.p);

    LinearLayout head = new LinearLayout(host);
    head.setOrientation(LinearLayout.HORIZONTAL);
    head.setGravity(Gravity.CENTER_VERTICAL);
    TextView label = new TextView(host);
    label.setText("기존 미정리 녹음 천천히 정리");
    label.setTextSize(16);
    label.setTextColor(host.t.ink);
    label.setTypeface(Typeface.DEFAULT_BOLD);
    head.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
    if (local) {
      // 로컬 전용 모드에서는 기존 잠금 표시(lock_chain_overlay)를 얹고 스위치를 막는다.
      ImageView lock = new ImageView(host);
      lock.setImageResource(R.drawable.lock_chain_overlay);
      lock.setScaleType(ImageView.ScaleType.FIT_CENTER);
      lock.setContentDescription(LocalModeLocks.CAPTION);
      lock.setAlpha(0.9f);
      lock.setClickable(true);
      lock.setOnClickListener(v -> host.showUnlockSheet());
      LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(host.dp(52), host.dp(34));
      llp.leftMargin = host.dp(6);
      head.addView(lock, llp);
    }
    Switch sw = new Switch(host);
    sw.setText("사용");
    sw.setTextSize(13);
    sw.setTextColor(host.t.ink);
    sw.setChecked(on);
    ThemeUi.tintSwitch(sw, host.t);
    if (local) {
      sw.setEnabled(false);
      sw.setAlpha(0.75f);
      sw.setVisibility(View.GONE);
    }
    sw.setOnCheckedChangeListener(
        (b, checked) -> {
          if (local) {
            host.toast(LocalModeLocks.UNLOCK_MESSAGE);
            host.rebuild();
            return;
          }
          Backlog.setEnabled(host.v, checked);
          host.rebuild();
        });
    head.addView(sw);
    box.addView(head);

    TextView desc = new TextView(host);
    desc.setText(
        "이미 Drive에 백업된 예전 녹음 가운데 대화 정리가 없는 것만 최신순으로 한 건씩 조용히 정리해요. Wi-Fi·충전 등 백업 조건일 때만 돌고, 이미 정리본이 있는 녹음은 건드리지 않아요.");
    desc.setTextSize(13);
    desc.setTextColor(host.t.sub);
    desc.setLineSpacing(host.dp(2), 1f);
    LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
    dl.topMargin = host.dp(6);
    box.addView(desc, dl);

    LinearLayout capRow = new LinearLayout(host);
    capRow.setOrientation(LinearLayout.HORIZONTAL);
    capRow.setGravity(Gravity.CENTER_VERTICAL);
    TextView capLabel = new TextView(host);
    capLabel.setText("하루 한도");
    capLabel.setTextSize(13);
    capLabel.setTextColor(host.t.ink);
    capLabel.setTypeface(Typeface.DEFAULT_BOLD);
    capRow.addView(capLabel, new LinearLayout.LayoutParams(0, -2, 1));
    int currentCap = Backlog.cap(host.p);
    for (int choice : BacklogPolicy.CAP_CHOICES) {
      boolean selected = currentCap == choice;
      TextView b = smallButton(host, BacklogPolicy.capLabel(choice), selected);
      b.setAlpha(local ? 0.75f : 1f);
      b.setOnClickListener(
          v -> {
            if (local) {
              host.toast(LocalModeLocks.UNLOCK_MESSAGE);
              return;
            }
            Backlog.setCap(host.v, choice);
            host.rebuild();
          });
      LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
      cl.leftMargin = host.dp(6);
      capRow.addView(b, cl);
    }
    LinearLayout.LayoutParams crl = new LinearLayout.LayoutParams(-1, -2);
    crl.topMargin = host.dp(10);
    box.addView(capRow, crl);

    final TextView status = new TextView(host);
    status.setText(Backlog.status(host.v));
    status.setTextSize(12);
    status.setTextColor(host.t.sub);
    status.setSingleLine(true);
    status.setTypeface(Typeface.DEFAULT_BOLD);
    LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
    sl.topMargin = host.dp(8);
    box.addView(status, sl);

    final Handler ui = new Handler(Looper.getMainLooper());
    final Runnable refresh =
        new Runnable() {
          public void run() {
            if (!status.isAttachedToWindow()) return;
            status.setText(Backlog.status(host.v));
            ui.postDelayed(this, 2000);
          }
        };
    box.addOnAttachStateChangeListener(
        new View.OnAttachStateChangeListener() {
          public void onViewAttachedToWindow(View v) {
            ui.removeCallbacks(refresh);
            ui.postDelayed(refresh, 2000);
          }

          public void onViewDetachedFromWindow(View v) {
            ui.removeCallbacks(refresh);
          }
        });

    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = host.dp(10);
    box.setLayoutParams(lp);
    return box;
  }

  // 빈 요약 자동 채우기(v2.12): 기본 꺼짐. 헤더 요약이 비어 있는 .txt만 한 줄 요약을 조용히 채운다.
  static View summaryBackfillSection(MainActivity host) {
    LinearLayout box = new LinearLayout(host);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setBackground(host.bg(host.t.surfaceAlt, 16));
    box.setPadding(host.dp(14), host.dp(12), host.dp(14), host.dp(12));

    final boolean local = SummaryBackfill.localOnly(host.v);
    final boolean on = !local && SummaryBackfill.enabled(host.p);

    LinearLayout head = new LinearLayout(host);
    head.setOrientation(LinearLayout.HORIZONTAL);
    head.setGravity(Gravity.CENTER_VERTICAL);
    TextView label = new TextView(host);
    label.setText("빈 요약 자동 채우기");
    label.setTextSize(16);
    label.setTextColor(host.t.ink);
    label.setTypeface(Typeface.DEFAULT_BOLD);
    head.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
    if (local) {
      // 로컬 전용 모드에서는 기존 잠금 표시(lock_chain_overlay)를 얹고 스위치를 막는다.
      ImageView lock = new ImageView(host);
      lock.setImageResource(R.drawable.lock_chain_overlay);
      lock.setScaleType(ImageView.ScaleType.FIT_CENTER);
      lock.setContentDescription(LocalModeLocks.CAPTION);
      lock.setAlpha(0.9f);
      lock.setClickable(true);
      lock.setOnClickListener(v -> host.showUnlockSheet());
      LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(host.dp(52), host.dp(34));
      llp.leftMargin = host.dp(6);
      head.addView(lock, llp);
    }
    Switch sw = new Switch(host);
    sw.setText("사용");
    sw.setTextSize(13);
    sw.setTextColor(host.t.ink);
    sw.setChecked(on);
    ThemeUi.tintSwitch(sw, host.t);
    if (local) {
      sw.setEnabled(false);
      sw.setAlpha(0.75f);
      sw.setVisibility(View.GONE);
    }
    sw.setOnCheckedChangeListener(
        (b, checked) -> {
          if (local) {
            host.toast(LocalModeLocks.UNLOCK_MESSAGE);
            host.rebuild();
            return;
          }
          SummaryBackfill.setEnabled(host.v, checked);
          host.rebuild();
        });
    head.addView(sw);
    box.addView(head);

    // 토글 바로 아래 한 줄 상태(토스트·알림 없이 조용히 갱신).
    final TextView status = new TextView(host);
    status.setText(SummaryBackfill.status(host.v));
    status.setTextSize(12);
    status.setTextColor(host.t.sub);
    status.setSingleLine(true);
    status.setTypeface(Typeface.DEFAULT_BOLD);
    LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
    sl.topMargin = host.dp(6);
    box.addView(status, sl);

    TextView desc = new TextView(host);
    desc.setText(
        "Deepgram 전사처럼 요약이 비어 있는 대화만 찾아, 첫 번째 AI 엔진에 대화 글만 보내 한 줄 요약을 채워요. 구분선 아래 대화 내용은 그대로 두고, Wi-Fi·충전 등 백업 조건일 때만 조금씩 채워요.");
    desc.setTextSize(13);
    desc.setTextColor(host.t.sub);
    desc.setLineSpacing(host.dp(2), 1f);
    LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
    dl.topMargin = host.dp(6);
    box.addView(desc, dl);

    final Handler ui = new Handler(Looper.getMainLooper());
    final Runnable refresh =
        new Runnable() {
          public void run() {
            if (!status.isAttachedToWindow()) return;
            status.setText(SummaryBackfill.status(host.v));
            ui.postDelayed(this, 2000);
          }
        };
    box.addOnAttachStateChangeListener(
        new View.OnAttachStateChangeListener() {
          public void onViewAttachedToWindow(View v) {
            ui.removeCallbacks(refresh);
            ui.postDelayed(refresh, 2000);
          }

          public void onViewDetachedFromWindow(View v) {
            ui.removeCallbacks(refresh);
          }
        });

    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = host.dp(10);
    box.setLayoutParams(lp);
    return box;
  }

  static View onDeviceSection(MainActivity host, LinearLayout card) {
    LinearLayout box = new LinearLayout(host);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setBackground(host.bg(host.t.surfaceAlt, 16));
    box.setPadding(host.dp(14), host.dp(12), host.dp(14), host.dp(12));

    TextView title = new TextView(host);
    title.setText("내 폰에서 정리 (키 없음)");
    title.setTextSize(16);
    title.setTextColor(host.t.ink);
    title.setTypeface(Typeface.DEFAULT_BOLD);
    box.addView(title);

    box.addView(smallLine(host, "✓ 외부 유출 없이 폰 내부에서만 안전하게 처리 · 요금 0원", strong(host)));
    box.addView(smallLine(host, "· 화자 분리는 직접 셀프 수정으로 나눠야 함", host.t.sub));
    box.addView(
        smallLine(
            host,
            LocalModel.engineReady() ? "폰 안 정리 엔진 연결됨" : "모델 파일 관리 지원 · 엔진 연결 준비 중",
            host.t.sub));

    TextView modelName = new TextView(host);
    modelName.setText("Whisper Small (약 190MB)");
    modelName.setTextSize(14);
    modelName.setTextColor(host.t.ink);
    modelName.setTypeface(Typeface.DEFAULT_BOLD);
    LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(-1, -2);
    ml.topMargin = host.dp(10);
    box.addView(modelName, ml);

    final TextView state = new TextView(host);
    state.setTextSize(13);
    state.setTextColor(host.t.sub);
    LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-1, -2);
    sl.topMargin = host.dp(3);
    box.addView(state, sl);

    final ProgressBar bar = new ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal);
    bar.setMax(100);
    LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, host.dp(8));
    bl.topMargin = host.dp(8);
    box.addView(bar, bl);

    final TextView action = smallButton(host, "모델 다운로드", true);
    LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(-1, -2);
    al.topMargin = host.dp(10);
    box.addView(action, al);

    TextView note = smallLine(host, "모델 파일은 이 앱 안에만 저장되고, 지금 빌드에서는 파일 관리까지만 지원해요.", host.t.sub);
    LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-1, -2);
    nl.topMargin = host.dp(8);
    box.addView(note, nl);

    final Handler ui = new Handler(Looper.getMainLooper());
    final Runnable[] refresh = new Runnable[1];
    refresh[0] =
        new Runnable() {
          public void run() {
            if (!box.isAttachedToWindow()) return;
            if (LocalModel.running) {
              int pct = LocalModel.percent();
              bar.setVisibility(View.VISIBLE);
              bar.setIndeterminate(pct < 0);
              if (pct >= 0) bar.setProgress(pct);
              long doneMb = LocalModel.done / (1024L * 1024L);
              long totalMb = LocalModel.total > 0 ? LocalModel.total / (1024L * 1024L) : 190;
              state.setText("내려받는 중 · " + (pct >= 0 ? pct + "%" : "연결 중") + " (" + doneMb + "MB / " + totalMb + "MB)");
              action.setText("다운로드 취소");
            } else if (LocalModel.exists(host)) {
              bar.setVisibility(View.GONE);
              long mb = LocalModel.file(host).length() / (1024L * 1024L);
              state.setText("모델 준비됨 · " + mb + "MB · 엔진 연결 준비 중");
              action.setText("모델 삭제");
            } else {
              bar.setVisibility(View.GONE);
              state.setText("모델 없음 · 약 190MB를 받아요");
              action.setText("모델 다운로드");
            }
            if (LocalModel.running) ui.postDelayed(this, 450);
          }
        };
    action.setOnClickListener(
        v -> {
          if (LocalModel.running) {
            LocalModel.cancel();
          } else if (LocalModel.exists(host)) {
            host.confirm(
                "모델 파일을 지울까요?",
                "폰 안에 받아 둔 Whisper 모델 파일만 삭제해요. Drive의 녹음과 대화는 그대로예요.",
                () -> {
                  LocalModel.delete(host);
                  ui.removeCallbacks(refresh[0]);
                  refresh[0].run();
                });
          } else {
            LocalModel.start(host);
          }
          ui.removeCallbacks(refresh[0]);
          refresh[0].run();
        });
    box.addOnAttachStateChangeListener(
        new View.OnAttachStateChangeListener() {
          public void onViewAttachedToWindow(View v) {
            ui.removeCallbacks(refresh[0]);
            refresh[0].run();
          }

          public void onViewDetachedFromWindow(View v) {
            ui.removeCallbacks(refresh[0]);
          }
        });

    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = host.dp(10);
    box.setLayoutParams(lp);
    card.addView(box);
    return box;
  }

  static TextView smallLine(MainActivity host, String text, int color) {
    TextView t = new TextView(host);
    t.setText(text);
    t.setTextSize(12);
    t.setTextColor(color);
    t.setLineSpacing(host.dp(2), 1f);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.topMargin = host.dp(3);
    t.setLayoutParams(lp);
    return t;
  }

  static int badgeColor(String engine) {
    if (EngineSettings.OPENAI.equals(engine)) return PILL_RED;
    if (EngineSettings.DEEPGRAM.equals(engine)) return YELLOW;
    return MINT;
  }

  static View engineCard(
      MainActivity host,
      String csv,
      String engine,
      int rank,
      boolean connected,
      Set<String> hasKeySet,
      boolean whisperReady) {
    final boolean hasKey = AiKeys.has(host.v, engine);
    final boolean disconnected = !hasKey;
    FrameLayout frame = new FrameLayout(host);
    GradientDrawable base = new GradientDrawable();
    base.setColor(
        disconnected
            ? host.t.surfaceAlt
            : (connected
                ? AppTheme.mix(host.t.surface, host.t.accentSoft, host.t.dark ? 0.2f : 0.35f)
                : host.t.surface));
    base.setCornerRadius(host.dp(18));
    base.setStroke(
        Math.max(1, host.dp(1)),
        disconnected
            ? host.t.divider
            : (connected ? AppTheme.mix(host.t.divider, host.t.accent, 0.35f) : host.t.divider));
    frame.setBackground(base);

    LinearLayout box = new LinearLayout(host);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(host.dp(14), host.dp(12), host.dp(14), host.dp(12));
    frame.addView(box, new FrameLayout.LayoutParams(-1, -2));

    float dim = disconnected ? 0.66f : 1f;

    // header: rank chip (connected & on only) + engine name + badge + ON/OFF switch
    LinearLayout header = new LinearLayout(host);
    header.setOrientation(LinearLayout.HORIZONTAL);
    header.setGravity(Gravity.CENTER_VERTICAL);
    if (rank >= 0) {
      TextView rankChip = new TextView(host);
      rankChip.setText((rank + 1) + "순위");
      rankChip.setTextSize(11);
      rankChip.setTextColor(host.t.onAccent);
      rankChip.setTypeface(Typeface.DEFAULT_BOLD);
      rankChip.setPadding(host.dp(8), host.dp(3), host.dp(8), host.dp(3));
      rankChip.setBackground(host.bg(host.t.accent, 10));
      header.addView(rankChip);
    }
    TextView name = new TextView(host);
    name.setText(EngineSettings.name(engine));
    name.setTextSize(17);
    name.setTextColor(host.t.ink);
    name.setTypeface(Typeface.DEFAULT_BOLD);
    LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2);
    nl.leftMargin = rank >= 0 ? host.dp(8) : 0;
    header.addView(name, nl);
    int badgeTone = badgeColor(host, engine);
    TextView badge = new TextView(host);
    badge.setText(EngineSettings.badge(engine));
    badge.setTextSize(11);
    badge.setTextColor(badgeTone == host.t.accent ? host.t.onAccent : host.t.ink);
    badge.setTypeface(Typeface.DEFAULT_BOLD);
    badge.setPadding(host.dp(7), host.dp(3), host.dp(7), host.dp(3));
    badge.setBackground(host.bg(badgeTone, 10));
    LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
    bl.leftMargin = host.dp(6);
    header.addView(badge, bl);
    View gap = new View(host);
    header.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
    Switch sw = new Switch(host);
    sw.setText("사용");
    sw.setTextSize(13);
    sw.setTextColor(host.t.ink);
    sw.setChecked(AiKeys.on(host.p, engine));
    ThemeUi.tintSwitch(sw, host.t);
    sw.setOnCheckedChangeListener(
        (b, on) -> {
          AiKeys.setOn(host.v, engine, on);
          if (on) {
            Backlog.clearAuthStop(host.v);
            SummaryBackfill.clearAuthStop(host.v);
            Backup.clearAuthStop(host.v);
          }
          host.rebuild();
        });
    header.addView(sw);
    header.setAlpha(dim);
    box.addView(header);

    TextView desc = new TextView(host);
    desc.setText(EngineSettings.summary(engine));
    desc.setTextSize(13);
    desc.setTextColor(host.t.sub);
    desc.setPadding(0, host.dp(6), 0, 0);
    desc.setAlpha(dim);
    box.addView(desc);

    // Key input stays crisp and fully tappable even on a dimmed disconnected card.
    LinearLayout keyRow = new LinearLayout(host);
    keyRow.setOrientation(LinearLayout.HORIZONTAL);
    keyRow.setGravity(Gravity.CENTER_VERTICAL);
    EditText key = new EditText(host);
    key.setHint(hasKey ? "키 연결됨 · 바꾸려면 새 키 붙여넣기" : "키 붙여넣기");
    key.setHintTextColor(host.t.sub);
    key.setTextColor(host.t.ink);
    key.setTextSize(14);
    key.setSingleLine(true);
    key.setSaveEnabled(false);
    key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    key.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
    key.setBackground(host.bg(host.t.field, 12));
    key.setPadding(host.dp(10), host.dp(8), host.dp(10), host.dp(8));
    keyRow.addView(key, new LinearLayout.LayoutParams(0, -2, 1));
    TextView save = smallButton(host, "저장", true);
    save.setOnClickListener(
        v -> {
          String value = key.getText().toString().trim();
          if (value.isEmpty()) {
            host.toast("키를 붙여넣어 주세요");
            return;
          }
          if (!AiKeys.save(host.v, engine, value)) {
            host.toast("암호화 저장에 실패했어요");
            return;
          }
          AiKeys.setOn(host.v, engine, true);
          Backlog.clearAuthStop(host.v);
          SummaryBackfill.clearAuthStop(host.v);
          Backup.clearAuthStop(host.v);
          host.rebuild();
        });
    LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(-2, -2);
    sl.leftMargin = host.dp(6);
    keyRow.addView(save, sl);
    LinearLayout.LayoutParams krl = new LinearLayout.LayoutParams(-1, -2);
    krl.topMargin = host.dp(8);
    box.addView(keyRow, krl);

    // 단계별 발급 안내: 아직 키가 없는 카드에만 보여 준다. 이미 연결된 카드는 깔끔하게 두고,
    // 버튼과 오른쪽 설명문 사이에 좌우 여백(10dp)을 두어 붙지 않게 한다.
    if (!hasKey) {
      LinearLayout stepRow = new LinearLayout(host);
      stepRow.setOrientation(LinearLayout.HORIZONTAL);
      stepRow.setGravity(Gravity.CENTER_VERTICAL);
      TextView stepBtn = smallButton(host, "단계별로 도와주기", true);
      stepBtn.setOnClickListener(v -> KeyGuide.open(host, engine));
      stepRow.addView(stepBtn);
      TextView stepHint = new TextView(host);
      stepHint.setText("발급 페이지를 열고 누를 버튼을 하나씩 알려 드려요");
      stepHint.setTextSize(12);
      stepHint.setTextColor(host.t.sub);
      stepHint.setLineSpacing(host.dp(2), 1f);
      LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(0, -2, 1);
      hl.leftMargin = host.dp(10);
      stepRow.addView(stepHint, hl);
      LinearLayout.LayoutParams srl = new LinearLayout.LayoutParams(-1, -2);
      srl.topMargin = host.dp(8);
      box.addView(stepRow, srl);
    }

    // v1.0.3: 내 AI에게 부탁하기 — 평소 쓰는 AI 채팅에 붙여넣을 키 발급 요청문을 복사한다.
    LinearLayout askRow = new LinearLayout(host);
    askRow.setOrientation(LinearLayout.HORIZONTAL);
    askRow.setGravity(Gravity.CENTER_VERTICAL);
    TextView askBtn = smallButton(host, AiAsk.BUTTON, false);
    askBtn.setOnClickListener(v -> askAi(host, engine));
    askRow.addView(askBtn);
    TextView askHint = new TextView(host);
    askHint.setText(AiAsk.HINT);
    askHint.setTextSize(12);
    askHint.setTextColor(host.t.sub);
    askHint.setLineSpacing(host.dp(2), 1f);
    LinearLayout.LayoutParams ahl = new LinearLayout.LayoutParams(0, -2, 1);
    ahl.leftMargin = host.dp(10);
    askRow.addView(askHint, ahl);
    LinearLayout.LayoutParams arl = new LinearLayout.LayoutParams(-1, -2);
    arl.topMargin = host.dp(8);
    box.addView(askRow, arl);

    // foot: status + reorder (connected only) / key-guide (disconnected) / key delete
    LinearLayout foot = new LinearLayout(host);
    foot.setOrientation(LinearLayout.HORIZONTAL);
    foot.setGravity(Gravity.CENTER_VERTICAL);
    TextView st = new TextView(host);
    st.setText(connected ? "연결됨" : hasKey ? "잠시 꺼짐" : "키 없음");
    st.setTextSize(12);
    st.setTextColor(connected ? strong(host) : host.t.sub);
    st.setTypeface(Typeface.DEFAULT_BOLD);
    foot.addView(st);
    View fgap = new View(host);
    foot.addView(fgap, new LinearLayout.LayoutParams(0, 1, 1));
    if (hasKey) {
      if (EngineSettings.canMoveConnected(csv, engine, -1, hasKeySet, whisperReady)) {
        TextView up = smallButton(host, "▲ 위로", false);
        up.setOnClickListener(v -> movePriority(host, engine, -1, hasKeySet, whisperReady));
        foot.addView(up);
      }
      if (EngineSettings.canMoveConnected(csv, engine, 1, hasKeySet, whisperReady)) {
        TextView down = smallButton(host, "▼ 아래로", false);
        down.setOnClickListener(v -> movePriority(host, engine, 1, hasKeySet, whisperReady));
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-2, -2);
        dl.leftMargin = host.dp(6);
        foot.addView(down, dl);
      }
      // 키가 저장돼 있으면 사용 스위치가 꺼져 있어도 삭제 버튼을 보여 준다.
      TextView del = smallButton(host, "키 삭제", false);
      del.setOnClickListener(
          v -> {
            boolean ok = AiKeys.remove(host.v, engine);
            if (!ok)
              host.toast(EngineSettings.name(engine) + " 키를 삭제하지 못했어요 · 다시 시도해 주세요");
            host.rebuild();
          });
      LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-2, -2);
      dl.leftMargin = host.dp(6);
      foot.addView(del, dl);
    } else {
      TextView guide = smallButton(host, "키 발급하러 가기", true);
      guide.setOnClickListener(v -> KeyGuide.openSite(host, engine));
      foot.addView(guide);
    }
    LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, -2);
    fl.topMargin = host.dp(8);
    box.addView(foot, fl);

    if (connected) {
      float stroke = Math.max(1.5f * host.getResources().getDisplayMetrics().density, host.dp(1));
      Shimmer shimmer = new Shimmer(host, host.dp(18), stroke, host.t);
      frame.addView(shimmer, new FrameLayout.LayoutParams(-1, -1));
    }
    LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
    cardLp.bottomMargin = host.dp(10);
    frame.setLayoutParams(cardLp);
    return frame;
  }

  // On-device whisper.cpp card shown when its native lib + model are ready. It is always
  // connected (no key needed) and can be reordered among connected engines with ▲/▼.
  static View whisperCard(
      MainActivity host, String csv, int rank, boolean whisperReady, Set<String> hasKeySet) {
    FrameLayout frame = new FrameLayout(host);
    GradientDrawable base = new GradientDrawable();
    base.setColor(AppTheme.mix(host.t.surface, host.t.accentSoft, host.t.dark ? 0.2f : 0.35f));
    base.setCornerRadius(host.dp(18));
    base.setStroke(Math.max(1, host.dp(1)), AppTheme.mix(host.t.divider, host.t.accent, 0.35f));
    frame.setBackground(base);

    LinearLayout box = new LinearLayout(host);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(host.dp(14), host.dp(12), host.dp(14), host.dp(12));
    frame.addView(box, new FrameLayout.LayoutParams(-1, -2));

    LinearLayout header = new LinearLayout(host);
    header.setOrientation(LinearLayout.HORIZONTAL);
    header.setGravity(Gravity.CENTER_VERTICAL);
    if (rank >= 0) {
      TextView rankChip = new TextView(host);
      rankChip.setText((rank + 1) + "순위");
      rankChip.setTextSize(11);
      rankChip.setTextColor(host.t.onAccent);
      rankChip.setTypeface(Typeface.DEFAULT_BOLD);
      rankChip.setPadding(host.dp(8), host.dp(3), host.dp(8), host.dp(3));
      rankChip.setBackground(host.bg(host.t.accent, 10));
      header.addView(rankChip);
    }
    TextView name = new TextView(host);
    name.setText(EngineSettings.name(EngineSettings.WHISPER));
    name.setTextSize(17);
    name.setTextColor(host.t.ink);
    name.setTypeface(Typeface.DEFAULT_BOLD);
    LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(-2, -2);
    nl.leftMargin = rank >= 0 ? host.dp(8) : 0;
    header.addView(name, nl);
    TextView badge = new TextView(host);
    badge.setText(EngineSettings.badge(EngineSettings.WHISPER));
    badge.setTextSize(11);
    badge.setTextColor(host.t.ink);
    badge.setTypeface(Typeface.DEFAULT_BOLD);
    badge.setPadding(host.dp(7), host.dp(3), host.dp(7), host.dp(3));
    badge.setBackground(host.bg(host.t.pillMint, 10));
    LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
    bl.leftMargin = host.dp(6);
    header.addView(badge, bl);
    View gap = new View(host);
    header.addView(gap, new LinearLayout.LayoutParams(0, 1, 1));
    TextView ready = new TextView(host);
    ready.setText("연결됨");
    ready.setTextSize(12);
    ready.setTextColor(strong(host));
    ready.setTypeface(Typeface.DEFAULT_BOLD);
    header.addView(ready);
    box.addView(header);

    TextView desc = new TextView(host);
    desc.setText(EngineSettings.summary(EngineSettings.WHISPER));
    desc.setTextSize(13);
    desc.setTextColor(host.t.sub);
    desc.setPadding(0, host.dp(6), 0, 0);
    box.addView(desc);

    LinearLayout foot = new LinearLayout(host);
    foot.setOrientation(LinearLayout.HORIZONTAL);
    foot.setGravity(Gravity.CENTER_VERTICAL);
    TextView st = new TextView(host);
    st.setText("모델 준비됨 · 키 없이 폰 안에서 정리");
    st.setTextSize(12);
    st.setTextColor(strong(host));
    st.setTypeface(Typeface.DEFAULT_BOLD);
    foot.addView(st);
    View fgap = new View(host);
    foot.addView(fgap, new LinearLayout.LayoutParams(0, 1, 1));
    if (EngineSettings.canMoveConnected(csv, EngineSettings.WHISPER, -1, hasKeySet, whisperReady)) {
      TextView up = smallButton(host, "▲ 위로", false);
      up.setOnClickListener(
          v -> movePriority(host, EngineSettings.WHISPER, -1, hasKeySet, whisperReady));
      foot.addView(up);
    }
    if (EngineSettings.canMoveConnected(csv, EngineSettings.WHISPER, 1, hasKeySet, whisperReady)) {
      TextView down = smallButton(host, "▼ 아래로", false);
      down.setOnClickListener(
          v -> movePriority(host, EngineSettings.WHISPER, 1, hasKeySet, whisperReady));
      LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-2, -2);
      dl.leftMargin = host.dp(6);
      foot.addView(down, dl);
    }
    LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(-1, -2);
    fl.topMargin = host.dp(8);
    box.addView(foot, fl);

    float stroke = Math.max(1.5f * host.getResources().getDisplayMetrics().density, host.dp(1));
    Shimmer shimmer = new Shimmer(host, host.dp(18), stroke, host.t);
    frame.addView(shimmer, new FrameLayout.LayoutParams(-1, -1));
    LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
    cardLp.bottomMargin = host.dp(10);
    frame.setLayoutParams(cardLp);
    return frame;
  }

  static TextView smallButton(MainActivity host, String text, boolean yellow) {
    TextView b = new TextView(host);
    b.setText(text);
    b.setTextSize(13);
    b.setTypeface(Typeface.DEFAULT_BOLD);
    b.setTextColor(yellow ? host.t.onAccent : host.t.ink);
    b.setGravity(Gravity.CENTER);
    b.setPadding(host.dp(10), host.dp(7), host.dp(10), host.dp(7));
    b.setBackground(host.bg(yellow ? host.t.accent : host.t.field, 12));
    b.setClickable(true);
    return b;
  }

  static void movePriority(
      MainActivity host, String engine, int delta, Set<String> hasKeySet, boolean whisperReady) {
    String next =
        EngineSettings.moveConnected(
            AiKeys.priority(host.p), engine, delta, hasKeySet, whisperReady);
    host.p.edit().putString(EngineSettings.PREF_PRIORITY, next).apply();
    host.rebuild();
  }

  // v1.0.3/v1.2.2: 요청문을 클립보드에 복사하고 "사용 중인 AI에게 붙여넣어 주세요." 안내 창을 띄운다.
  // 안내 창은 앱의 6종 테마를 그대로 따르는 Sheet 로 띄워, 시스템 라이트/다크와 앱 테마가
  // 달라도 글자색과 배경이 어긋나지 않게 한다.
  static void askAi(MainActivity host, String engine) {
    if (host == null || host.isFinishing() || host.isDestroyed()) return;
    String prompt = AiAsk.prompt(engine);
    if (prompt.isEmpty()) return;
    boolean copied = false;
    try {
      ClipboardManager cm = host.getSystemService(ClipboardManager.class);
      if (cm != null) {
        cm.setPrimaryClip(ClipData.newPlainText(AiAsk.CLIP_LABEL, prompt));
        copied = true;
      }
    } catch (Exception ignored) {
    }
    showAskDialog(host, engine, prompt, copied);
  }

  static void showAskDialog(MainActivity host, String engine, String prompt, boolean copied) {
    final Sheet s =
        Sheet.open(
            host, AiAsk.dialogTitle(engine), copied ? AiAsk.COPIED_MESSAGE : AiAsk.FAILED_MESSAGE);
    TextView preview = new TextView(host);
    preview.setText(prompt);
    preview.setTextSize(13);
    preview.setTextColor(host.t.ink);
    preview.setLineSpacing(host.dp(3), 1f);
    preview.setTextIsSelectable(true);
    preview.setBackground(host.bg(host.t.field, 14));
    preview.setPadding(host.dp(14), host.dp(12), host.dp(14), host.dp(12));
    s.add(preview, 10);
    s.button("확인", true, () -> s.dismiss());
  }

  static void showKeyGuide(MainActivity host) {
    Sheet s = Sheet.open(host, "키 발급 안내", "엔진을 누르면 발급 페이지가 열려요. 키는 한 번만 연결하면 계속 써요.");
    for (String e : EngineSettings.ENGINES) {
      final String engine = e;
      s.row(
          EngineSettings.name(engine),
          EngineSettings.summary(engine),
          EngineSettings.badge(engine),
          badgeColor(engine) == PILL_RED ? Sheet.PILL_RED : badgeColor(engine),
          () -> KeyGuide.open(host, engine));
    }
    s.caption("엔진을 누르면 발급 페이지와 단계별 안내가 열려요. 키를 복사해 돌아오면 ‘이 키로 등록할까요?’라고 물어봐요.");
  }

  static void openSite(Activity a, String engine) {
    try {
      a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(EngineSettings.site(engine))));
    } catch (Exception ignored) {
    }
  }
}
