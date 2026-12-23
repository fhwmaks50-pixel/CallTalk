package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.Test;

public class LiveTranscriberTest {
  @Test
  public void wavHeaderIs44ByteRiffWavePcm16() {
    byte[] h = LiveTranscriber.wavHeader(32000, 16000, 1, 16);
    assertEquals(44, h.length);
    assertEquals("RIFF", new String(h, 0, 4, StandardCharsets.US_ASCII));
    assertEquals("WAVE", new String(h, 8, 4, StandardCharsets.US_ASCII));
    assertEquals("fmt ", new String(h, 12, 4, StandardCharsets.US_ASCII));
    assertEquals("data", new String(h, 36, 4, StandardCharsets.US_ASCII));
    ByteBuffer b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
    assertEquals(36 + 32000, b.getInt(4)); // RIFF chunk size
    assertEquals(16, b.getInt(16)); // PCM fmt size
    assertEquals(1, b.getShort(20)); // PCM format
    assertEquals(1, b.getShort(22)); // mono
    assertEquals(16000, b.getInt(24)); // sample rate
    assertEquals(32000, b.getInt(28)); // byte rate
    assertEquals(2, b.getShort(32)); // block align
    assertEquals(16, b.getShort(34)); // bits per sample
    assertEquals(32000, b.getInt(40)); // data size
  }

  @Test
  public void wavBytesPrependsHeader() {
    byte[] pcm = new byte[100];
    for (int i = 0; i < pcm.length; i++) pcm[i] = (byte) i;
    byte[] wav = LiveTranscriber.wavBytes(pcm, pcm.length);
    assertEquals(144, wav.length);
    for (int i = 0; i < 4; i++) assertEquals(pcm[i], wav[44 + i]);
    ByteBuffer b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
    assertEquals(100, b.getInt(40));
  }

  @Test
  public void rmsAndSilence() {
    byte[] zeros = new byte[3200];
    assertEquals(0.0, LiveTranscriber.rms(zeros, zeros.length), 1e-9);
    assertTrue(LiveTranscriber.isSilent(zeros, zeros.length));

    byte[] tone = new byte[3200];
    for (int i = 0; i < 1600; i++) {
      short s = 1000;
      tone[i * 2] = (byte) (s & 0xff);
      tone[i * 2 + 1] = (byte) ((s >> 8) & 0xff);
    }
    assertEquals(1000.0 / 32768.0, LiveTranscriber.rms(tone, tone.length), 0.001);
    assertFalse(LiveTranscriber.isSilent(tone, tone.length));
  }

  @Test
  public void chunkerSplitsPcmEveryChunkWithStartTimes() {
    // 1초(32000바이트) 단위로 자르는 작은 설정으로 검증
    LiveTranscriber.Chunker c = new LiveTranscriber.Chunker(32000);
    byte[] pcm = new byte[32000];
    assertTrue(c.add(pcm, pcm.length).isEmpty() == false);
    List<LiveTranscriber.Chunk> out = c.add(pcm, pcm.length);
    assertEquals(1, out.size());
    assertEquals(1000, out.get(0).startMs);
    assertEquals(32000, out.get(0).pcm.length);

    // 40000바이트 → 1조각(2000ms) + 8000바이트 남음
    out = c.add(new byte[40000], 40000);
    assertEquals(1, out.size());
    assertEquals(2000, out.get(0).startMs);
    assertEquals(8000, c.pendingBytes());

    // 이어서 10000바이트 → 18000바이트 남음(0.5625초) → 마무리 조각으로 꺼낸다
    assertTrue(c.add(new byte[10000], 10000).isEmpty());
    assertEquals(18000, c.pendingBytes());
    LiveTranscriber.Chunk tail = c.drain();
    assertNotNull(tail);
    assertEquals(3000, tail.startMs);
    assertEquals(18000, tail.pcm.length);
    // 아주 짧은 남은 조각(0.5초 미만)은 마무리 조각으로 만들지 않는다
    assertTrue(c.add(new byte[8000], 8000).isEmpty());
    assertNull(c.drain());
    assertEquals(0, c.pendingBytes());
  }

  @Test
  public void chunkerKeepsFirstChunkAtZero() {
    LiveTranscriber.Chunker c = new LiveTranscriber.Chunker(32000);
    List<LiveTranscriber.Chunk> out = c.add(new byte[32000], 32000);
    assertEquals(1, out.size());
    assertEquals(0, out.get(0).startMs);
    assertEquals(32000, out.get(0).pcm.length);
  }

  @Test
  public void parseFormattedOffsetsTimestampsAndKeepsSpeakers() {
    String formatted =
        "요약: 예약 확인\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:02] 나: 안녕하세요\n[00:05] 화자 1: 예약 확인하려고요\n[01:00] 상대: 네 알겠습니다";
    List<LiveTranscriber.Line> lines = LiveTranscriber.parseFormatted(formatted, 60000);
    assertEquals(3, lines.size());
    assertEquals(62000, lines.get(0).ms);
    assertEquals("나", lines.get(0).speaker);
    assertEquals("안녕하세요", lines.get(0).text);
    assertEquals(65000, lines.get(1).ms);
    assertEquals("화자 1", lines.get(1).speaker);
    assertEquals(120000, lines.get(2).ms);
    assertEquals("상대", lines.get(2).speaker);
  }

  @Test
  public void chunkTranscribeToggleDefaultsOffAndHasStableKey() {
    assertEquals("liveChunkTranscribe", LiveTranscriber.PREF_CHUNK_ON);
    assertFalse(LiveTranscriber.DEFAULT_CHUNK_ON);
    assertFalse(LiveTranscriber.chunkOnValue(null)); // 저장값 없음 → 기본 꺼짐
    assertTrue(LiveTranscriber.chunkOnValue(true));
    assertFalse(LiveTranscriber.chunkOnValue(false));
    // 끔 상태 안내 문구 / 켬 상태는 원래 엔진 안내 유지
    assertEquals(LiveTranscriber.OFF_STATUS, LiveTranscriber.statusFor(false, "Deepgram로 1분마다 전사하고 있어요"));
    assertEquals("Deepgram로 1분마다 전사하고 있어요", LiveTranscriber.statusFor(true, "Deepgram로 1분마다 전사하고 있어요"));
  }

  @Test
  public void chunkerSkipAdvancesTimelineWithoutBuffering() {
    // 꺼둔 동안 skip 한 구간은 버퍼에 담지 않지만 조각 시각은 실제 녹음 시각대로 흘러가야 한다
    LiveTranscriber.Chunker c = new LiveTranscriber.Chunker(32000);
    c.add(new byte[32000], 32000); // 0ms 조각
    c.skip(32000); // 꺼짐 동안 1초
    assertEquals(0, c.pendingBytes());
    List<LiveTranscriber.Chunk> out = c.add(new byte[32000], 32000);
    assertEquals(1, out.size());
    assertEquals(2000, out.get(0).startMs);
    assertEquals(32000, out.get(0).pcm.length);
  }

  @Test
  public void buildDraftUsesExistingFormat() {
    assertEquals("", LiveTranscriber.buildDraft(new ArrayList<>()));
    List<LiveTranscriber.Line> lines =
        Arrays.asList(
            new LiveTranscriber.Line(2000, "나", "안녕하세요"),
            new LiveTranscriber.Line(5000, "화자 1", "예약 확인하려고요"));
    String draft = LiveTranscriber.buildDraft(lines);
    assertEquals(
        "요약: 실시간 녹음 초안\n"
            + Transcript.SEPARATOR_LINE
            + "\n[00:02] 나: 안녕하세요\n[00:05] 화자 1: 예약 확인하려고요",
        draft);
  }
}
