package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class RecorderDiscardTest {
  @Test
  public void underThreeSecondsIsDiscardedEvenWhenLoud() {
    assertTrue(Recorder.isTooShortOrSilent(0, 0.5, 0.9));
    assertTrue(Recorder.isTooShortOrSilent(2900, 0.3, 0.8));
    assertTrue(Recorder.isTooShortOrSilent(2999, 0.3, 0.8));
  }

  @Test
  public void threeSecondsOrMoreWithSoundIsKept() {
    assertFalse(Recorder.isTooShortOrSilent(3000, 0.3, 0.8));
    assertFalse(Recorder.isTooShortOrSilent(10000, 0.05, 0.2));
  }

  @Test
  public void silentRecordingIsDiscardedEvenWhenLongEnough() {
    // 전체 RMS·최대 피크가 둘 다 매우 낮으면 버린다.
    assertTrue(Recorder.isTooShortOrSilent(3000, 0.0, 0.0));
    assertTrue(Recorder.isTooShortOrSilent(5000, 0.002, 0.02));
    assertTrue(Recorder.isTooShortOrSilent(5000, 0.0039, 0.0299));
  }

  @Test
  public void silenceThresholdIsConservative() {
    // 경계값: rms == 0.004 이거나 peak == 0.03 이면 버리지 않는다.
    assertFalse(Recorder.isTooShortOrSilent(5000, 0.004, 0.001));
    assertFalse(Recorder.isTooShortOrSilent(5000, 0.001, 0.03));
    // 피크가 한 번이라도 크면 말소리가 있는 것으로 본다.
    assertFalse(Recorder.isTooShortOrSilent(5000, 0.001, 0.2));
    // 평균 RMS 가 있으면 조용해도 버리지 않는다.
    assertFalse(Recorder.isTooShortOrSilent(5000, 0.02, 0.01));
  }
}
