package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.File;
import java.util.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class ContextCorrectTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  static final String RAW =
      "요약: 갈비 예약 확인\n"
          + Transcript.SEPARATOR_LINE
          + "\n[00:01] 나: 여보세요 샘플식당인데요\n[00:05] 상대: 네 예약 하나 확인할게요";

  @Test
  public void parsesFencedJsonAndArrayForms() {
    String reply =
        "```json\n{\"changes\":[{\"before\":\"샘플식당\",\"after\":\"샘플 식당\",\"reason\":\"띄어쓰기\",\"needsConfirm\":false},"
            + "{\"before\":\"\",\"after\":\"x\"},{\"before\":\"same\",\"after\":\"same\"},"
            + "{\"before\":\"예약 하나\",\"after\":\"예약을 하나\",\"needsConfirm\":true}]}\n```";
    List<ContextCorrect.Change> changes = ContextCorrect.parse(reply);
    assertEquals(2, changes.size());
    assertEquals("샘플식당", changes.get(0).before);
    assertEquals("샘플 식당", changes.get(0).after);
    assertFalse(changes.get(0).needsConfirm);
    assertTrue(changes.get(1).needsConfirm);
    List<ContextCorrect.Change> arr = ContextCorrect.parse("[{\"before\":\"a\",\"after\":\"b\"}]");
    assertEquals(1, arr.size());
    assertTrue(ContextCorrect.parse("no json here").isEmpty());
    assertTrue(ContextCorrect.parse(null).isEmpty());
  }

  @Test
  public void appliesConfidentFixesAndKeepsUncertainAsPending() {
    List<ContextCorrect.Change> changes =
        Arrays.asList(
            new ContextCorrect.Change("샘플식당인데요", "샘플식당인데요?", "물음표", false),
            new ContextCorrect.Change("예약 하나 확인할게요", "예약을 하나 확인할게요", "조사", false),
            new ContextCorrect.Change("여보세요", "여보세요. 안녕하세요", "인사", true),
            new ContextCorrect.Change("없는 문장", "바뀜", "", false));
    ContextCorrect.Result r = ContextCorrect.apply(RAW, changes);
    assertEquals(2, r.applied);
    assertTrue(r.text.contains("샘플식당인데요?"));
    assertTrue(r.text.contains("예약을 하나 확인할게요"));
    assertFalse(r.text.contains("없는 문장"));
    assertEquals(1, r.pending.size());
    assertEquals("여보세요", r.pending.get(0).before);
    assertTrue(r.pending.get(0).needsConfirm);
    // Original header stays intact.
    assertTrue(r.text.startsWith("요약: 갈비 예약 확인\n" + Transcript.SEPARATOR_LINE));
  }

  @Test
  public void riskyChangesAreNeverWrittenSilently() {
    assertTrue(ContextCorrect.risky("여보세요", "안녕하세요 반갑습니다"));
    assertTrue(ContextCorrect.risky("줄\n바꿈", "줄 바꿈"));
    assertTrue(ContextCorrect.risky("아", "아아"));
    assertTrue(ContextCorrect.risky("짧은 문장 하나", "완전히 다른 긴 문장으로 바뀌었어요 정말로"));
    assertFalse(ContextCorrect.risky("샘플식당", "샘플 식당"));
    ContextCorrect.Result r =
        ContextCorrect.apply(
            RAW, Collections.singletonList(new ContextCorrect.Change("여보세요", "안녕하세요 반갑습니다", "", false)));
    assertEquals(0, r.applied);
    assertEquals(1, r.pending.size());
    assertEquals(RAW, r.text);
  }

  @Test
  public void systemPromptCarriesCorrectExtraJsonRuleAndHint() {
    PromptConfig cfg =
        PromptConfig.parse("{\"version\":2,\"correct\":{\"extra\":\"고유명사는 그대로 둔다.\"}}");
    String prompt = ContextCorrect.systemPrompt(cfg, "- 자주 쓰는 단어: 갈비");
    assertTrue(prompt.contains("고유명사는 그대로 둔다."));
    assertTrue(prompt.contains("changes"));
    assertTrue(prompt.contains("필요한") || prompt.contains("needsConfirm"));
    assertTrue(prompt.contains("자주 쓰는 단어: 갈비"));
    assertFalse(ContextCorrect.systemPrompt(cfg, "").contains("[참고]"));
  }

  @Test
  public void pendingSuggestionsRoundTripInFile() throws Exception {
    File f = new File(tmp.getRoot(), ContextPending.FILE);
    List<ContextCorrect.Change> changes =
        Arrays.asList(
            new ContextCorrect.Change("여보세요", "여보세요.", "문장부호", true),
            new ContextCorrect.Change("여보세요", "여보세요.", "중복", true));
    assertTrue(ContextPending.add(f, "call-1", "사장님", changes, 1000L));
    assertTrue(ContextPending.add(f, "call-2", "엄마", Collections.singletonList(new ContextCorrect.Change("엄마", "어머니", "", true)), 2000L));
    List<ContextPending.Item> forOne = ContextPending.forCall(f, "call-1");
    assertEquals(1, forOne.size());
    assertEquals("사장님", forOne.get(0).title);
    assertEquals("여보세요", forOne.get(0).before);
    assertEquals(2, ContextPending.load(f).size());
    assertTrue(ContextPending.remove(f, "call-1", "여보세요"));
    assertTrue(ContextPending.forCall(f, "call-1").isEmpty());
    assertEquals(1, ContextPending.load(f).size());
    assertTrue(ContextPending.removeCall(f, "call-2"));
    assertTrue(ContextPending.load(f).isEmpty());
  }

  @Test
  public void promptWithHintAppendsReferenceBlock() {
    PromptConfig cfg = PromptConfig.defaults();
    String p = cfg.promptWithHint("correct", "자주 쓰는 단어: 갈비");
    assertTrue(p.startsWith(PromptConfig.CORRECT_BASE));
    assertTrue(p.contains("[참고]\n자주 쓰는 단어: 갈비"));
    assertEquals(PromptConfig.CORRECT_BASE, cfg.promptWithHint("correct", "  "));
  }

  @Test
  public void transcribePromptWiresSummaryAndSpeakerExtras() {
    PromptConfig cfg =
        PromptConfig.parse(
            "{\"version\":2,\"transcribe\":{\"extra\":\"T extra\"},\"summary\":{\"extra\":\"S extra\"},\"speaker\":{\"extra\":\"P extra\"}}");
    assertNotNull(cfg);
    String p = Gemini.transcribePrompt(cfg, "상대: 사장님");
    assertTrue(p.contains("T extra"));
    assertTrue(p.contains("[요약 추가 지침]\nS extra"));
    assertTrue(p.contains("[화자 추가 지침]\nP extra"));
    assertTrue(p.contains("[참고]\n상대: 사장님"));
    assertEquals(PromptConfig.TRANSCRIBE_BASE, Gemini.transcribePrompt(PromptConfig.defaults(), ""));
  }

  @Test
  public void numberChangesAlwaysNeedConfirmation() {
    String raw = RAW.replace("예약 하나", "7만원 예약 하나");
    ContextCorrect.Result r =
        ContextCorrect.apply(
            raw,
            Collections.singletonList(new ContextCorrect.Change("7만원", "9만원", "금액", false)));
    assertEquals(0, r.applied);
    assertEquals(1, r.pending.size());
    assertTrue(r.text.contains("7만원"));
    assertTrue(ContextCorrect.risky("7만원", "9만원"));
    assertTrue(ContextCorrect.changesNumbers("010-1234-5678", "010-1234-5679"));
    assertFalse(ContextCorrect.changesNumbers("샘플식당", "샘플 식당"));
  }

  @Test
  public void repeatedExpressionsInBodyAreLeftForConfirmation() {
    String raw =
        "요약: 예약 확인\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:01] 나: 예약 하나 확인할게요\n[00:05] 상대: 예약 다시 확인할게요";
    ContextCorrect.Result r =
        ContextCorrect.apply(
            raw,
            Collections.singletonList(new ContextCorrect.Change("예약 ", "예약을 ", "조사", false)));
    assertEquals(0, r.applied);
    assertEquals(1, r.pending.size());
    assertEquals(raw, r.text);
  }

  @Test
  public void headerNeverChangesAndConfirmedReplacementStaysInDialogue() {
    ContextCorrect.Result header =
        ContextCorrect.apply(
            RAW,
            Collections.singletonList(
                new ContextCorrect.Change("갈비 예약 확인", "갈비 예약 확인!", "문장부호", false)));
    assertEquals(0, header.applied);
    assertEquals(RAW, header.text);
    String next = ContextCorrect.applyConfirmed(RAW, "여보세요", "여보세요.");
    assertTrue(next.contains("[00:01] 나: 여보세요. 샘플식당인데요"));
    assertTrue(next.startsWith("요약: 갈비 예약 확인\n" + Transcript.SEPARATOR_LINE));
    assertEquals(RAW, ContextCorrect.applyConfirmed(RAW, "갈비 예약 확인", "바뀜"));
  }

  @Test
  public void customReplacementRejectsBlankAndOriginalText() {
    String before = "[00:07] 나: 샘플식당 누를게?";
    assertEquals("", ContextCorrect.customReplacement(before, null));
    assertEquals("", ContextCorrect.customReplacement(before, "   "));
    assertEquals("", ContextCorrect.customReplacement(before, before));
    assertEquals("", ContextCorrect.customReplacement(before, "  " + before + " "));
    assertEquals("샘플 식당", ContextCorrect.customReplacement(before, "  샘플 식당 "));
    assertEquals("첫 줄\n둘째 줄", ContextCorrect.customReplacement(before, "첫 줄\r\n둘째 줄"));
  }

  @Test
  public void customInputReplacesOnlyTheConfirmedSegmentInTheBody() {
    String before = "샘플식당인데요";
    String word = ContextCorrect.customReplacement(before, " 다른 식당 ");
    assertEquals("다른 식당", word);
    String next = ContextCorrect.applyConfirmed(RAW, before, word);
    assertTrue(next.contains("[00:01] 나: 여보세요 다른 식당"));
    assertTrue(next.startsWith("요약: 갈비 예약 확인\n" + Transcript.SEPARATOR_LINE));
    // 원문이 이미 바뀐 통화에서는 아무 것도 바꾸지 않는다.
    assertEquals(RAW, ContextCorrect.applyConfirmed(RAW, "없는 문장", word));
  }

}
