package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import okhttp3.Request;
import okio.Buffer;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SpeechEnginesTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();

  static String body(Request request) throws Exception {
    Buffer buffer = new Buffer();
    request.body().writeTo(buffer);
    return buffer.readUtf8();
  }

  @Test
  public void groqRequestIsOpenAiCompatibleMultipart() throws Exception {
    File clip = tmp.newFile("통화 녹음 민수❤️_261221_213023.m4a");
    try (FileOutputStream out = new FileOutputStream(clip)) {
      out.write("hello-audio".getBytes(StandardCharsets.UTF_8));
    }
    Request req = SpeechEngines.groqRequest("gsk_test", clip);
    assertEquals(SpeechEngines.GROQ_URL, req.url().toString());
    assertEquals("https://api.groq.com/openai/v1/audio/transcriptions", req.url().toString());
    assertEquals("Bearer gsk_test", req.header("Authorization"));
    String multipart = body(req);
    assertTrue(multipart.contains("name=\"model\""));
    assertTrue(multipart.contains("whisper-large-v3-turbo"));
    assertTrue(multipart.contains("name=\"language\""));
    assertTrue(multipart.contains("verbose_json"));
    assertTrue(multipart.contains("name=\"file\""));
    assertTrue(multipart.contains("hello-audio"));
    assertTrue(req.body().contentType().toString().startsWith("multipart/form-data"));
  }

  @Test
  public void deepgramRequestUsesTokenHeaderAndDiarization() throws Exception {
    File clip = tmp.newFile("call.m4a");
    Request req = SpeechEngines.deepgramRequest("dg_test", clip);
    assertTrue(req.url().toString().startsWith("https://api.deepgram.com/v1/listen?model=nova-2&language=ko&diarize=true"));
    assertEquals("Token dg_test", req.header("Authorization"));
    assertEquals("audio/mp4", req.body().contentType().toString());
  }

  @Test
  public void openaiVerboseRequestUsesSelectedModel() throws Exception {
    File clip = tmp.newFile("call.mp3");
    Request req = SpeechEngines.openaiVerboseRequest("sk-test", "whisper-1", clip);
    assertEquals(SpeechEngines.OPENAI_URL, req.url().toString());
    String multipart = body(req);
    assertTrue(multipart.contains("whisper-1"));
    assertTrue(multipart.contains("verbose_json"));
  }

  @Test
  public void groqResponseParsesSegmentsIntoTranscript() {
    String json =
        "{\"text\":\"여보세요. 네, 예약 확인하려고요. 고맙습니다.\",\"segments\":["
            + "{\"start\":0.0,\"end\":1.2,\"text\":\" 여보세요.\"},"
            + "{\"start\":5.4,\"end\":8.0,\"text\":\" 네, 예약 확인하려고요.\"},"
            + "{\"start\":65.2,\"end\":67.0,\"text\":\" 고맙습니다.\"}]}";
    String out = SpeechEngines.groqTranscript(json);
    assertTrue(out.startsWith("요약: 여보세요.\n" + Transcript.SEPARATOR_LINE + "\n"));
    assertTrue(out.contains("[00:00] 상대: 여보세요."));
    assertTrue(out.contains("[00:05] 상대: 네, 예약 확인하려고요."));
    assertTrue(out.contains("[01:05] 상대: 고맙습니다."));
    assertTrue(Continuous.formatted(out));
  }

  @Test
  public void groqAndOpenaiFallBackToPlainText() {
    String out = SpeechEngines.segmentsTranscript("{\"text\":\"안녕하세요\"}", "상대");
    assertEquals(
        "요약: 안녕하세요\n" + Transcript.SEPARATOR_LINE + "\n[00:00] 상대: 안녕하세요", out);
    assertEquals("", SpeechEngines.groqTranscript("{\"text\":\"  \"}"));
    assertEquals("", SpeechEngines.groqTranscript("not json"));
  }

  @Test
  public void deepgramUtterancesBecomeSpeakerBubbles() {
    String json =
        "{\"results\":{\"utterances\":["
            + "{\"start\":1.2,\"end\":3.0,\"transcript\":\"여보세요\",\"speaker\":0},"
            + "{\"start\":4.0,\"end\":6.5,\"transcript\":\"네 예약 확인이요\",\"speaker\":1},"
            + "{\"start\":66.0,\"end\":68.0,\"transcript\":\"고맙습니다\",\"speaker\":0}]}}";
    String out = SpeechEngines.deepgramTranscript(json);
    assertTrue(out.contains("[00:01] 나: 여보세요"));
    assertTrue(out.contains("[00:04] 상대: 네 예약 확인이요"));
    assertTrue(out.contains("[01:06] 나: 고맙습니다"));
    assertTrue(Continuous.formatted(out));
  }

  @Test
  public void deepgramWordLevelFallbackGroupsBySpeakerAndPunctuation() {
    String json =
        "{\"results\":{\"channels\":[{\"alternatives\":[{\"transcript\":\"여보세요. 네 예약이요.\",\"words\":["
            + "{\"word\":\"여보세요\",\"punctuated_word\":\"여보세요.\",\"start\":0.5,\"end\":1.0,\"speaker\":0},"
            + "{\"word\":\"네\",\"punctuated_word\":\"네\",\"start\":1.2,\"end\":1.5,\"speaker\":1},"
            + "{\"word\":\"예약이요\",\"punctuated_word\":\"예약이요.\",\"start\":1.6,\"end\":2.2,\"speaker\":1}]}]}]}}";
    String out = SpeechEngines.deepgramTranscript(json);
    assertTrue(out.contains("[00:00] 나: 여보세요."));
    assertTrue(out.contains("[00:01] 상대: 네 예약이요."));
    assertTrue(Continuous.formatted(out));
    assertEquals("", SpeechEngines.deepgramTranscript("{\"results\":{}}"));
    assertEquals("", SpeechEngines.deepgramTranscript("broken"));
  }

  @Test
  public void manualEntryAcceptsLooseLines() {
    String out =
        SpeechEngines.manual(
            "갈비 예약 확인", "안녕하세요\n나: 여보세요\n[00:07] 상대방: 네 예약 확인이요\n[00:12] 나: 고맙습니다");
    assertTrue(out.startsWith("요약: 갈비 예약 확인\n" + Transcript.SEPARATOR_LINE + "\n"));
    assertTrue(out.contains("[00:00] 상대: 안녕하세요"));
    assertTrue(out.contains("[00:00] 나: 여보세요"));
    assertTrue(out.contains("[00:07] 상대: 네 예약 확인이요"));
    assertTrue(out.contains("[00:12] 나: 고맙습니다"));
    assertTrue(Continuous.formatted(out));
    assertTrue( SpeechEngines.manual("", "한 줄 메모").startsWith("요약: 한 줄 메모\n"));
    assertEquals("", SpeechEngines.manual("요약", "   "));
  }

  @Test
  public void deepgramThreeSpeakersBecomeGroupLabels() {
    String json =
        "{\"results\":{\"utterances\":["
            + "{\"start\":0.5,\"end\":2.0,\"transcript\":\"오늘 회의 시작할게요\",\"speaker\":0},"
            + "{\"start\":2.5,\"end\":4.0,\"transcript\":\"네 알겠습니다\",\"speaker\":1},"
            + "{\"start\":4.5,\"end\":6.0,\"transcript\":\"주문은 제가 볼게요\",\"speaker\":2},"
            + "{\"start\":7.0,\"end\":8.0,\"transcript\":\"감사합니다\",\"speaker\":0}]}}";
    String out = SpeechEngines.deepgramTranscript(json);
    assertTrue(out.contains("[00:00] 나: 오늘 회의 시작할게요"));
    assertTrue(out.contains("[00:02] 화자 1: 네 알겠습니다"));
    assertTrue(out.contains("[00:04] 화자 2: 주문은 제가 볼게요"));
    assertTrue(out.contains("[00:07] 나: 감사합니다"));
    assertFalse(out.contains("상대"));
    assertTrue(Continuous.formatted(out));
    assertEquals(3, Transcript.speakerCount(new Transcript(out)));
  }

  @Test
  public void deepgramTwoSpeakersKeepMeAndPartnerLabels() {
    String json =
        "{\"results\":{\"utterances\":["
            + "{\"start\":0.0,\"end\":1.0,\"transcript\":\"여보세요\",\"speaker\":0},"
            + "{\"start\":1.5,\"end\":2.0,\"transcript\":\"네\",\"speaker\":1}]}}";
    String out = SpeechEngines.deepgramTranscript(json);
    assertTrue(out.contains("[00:00] 나: 여보세요"));
    assertTrue(out.contains("[00:01] 상대: 네"));
    assertFalse(out.contains("화자"));
    assertTrue(Continuous.formatted(out));
  }

  @Test
  public void deepgramWordLevelThreeSpeakersExpandLabels() {
    String json =
        "{\"results\":{\"channels\":[{\"alternatives\":[{\"transcript\":\"...\",\"words\":["
            + "{\"punctuated_word\":\"하나\",\"start\":0.2,\"end\":0.5,\"speaker\":0},"
            + "{\"punctuated_word\":\"둘.\",\"start\":1.0,\"end\":1.4,\"speaker\":1},"
            + "{\"punctuated_word\":\"셋.\",\"start\":2.0,\"end\":2.4,\"speaker\":2}]}]}]}}";
    String out = SpeechEngines.deepgramTranscript(json);
    assertTrue(out.contains("나: 하나"));
    assertTrue(out.contains("화자 1: 둘."));
    assertTrue(out.contains("화자 2: 셋."));
    assertTrue(Continuous.formatted(out));
  }

  @Test
  public void explainMapsCommonFailures() {
    assertEquals("키를 확인해 주세요", SpeechEngines.explain(new IOException("HTTP 401")));
    assertEquals("한도 초과 · 잠시 뒤 다시 시도해 주세요", SpeechEngines.explain(new IOException("HTTP 429")));
    assertEquals("대화 정리 결과가 비어 있어요", SpeechEngines.explain(new IOException("incomplete")));
    assertTrue(SpeechEngines.explain(new java.net.UnknownHostException()).contains("인터넷"));
    assertEquals("다시 시도해 주세요", SpeechEngines.explain(new IOException("weird")));
  }
}
