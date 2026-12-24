package kr.hyuni.callbackup;

import static org.junit.Assert.*;

import org.junit.Test;

public class MindmapViewportTest {
  static MindmapViewport make(float viewW, float viewH, float contentW, float contentH) {
    MindmapViewport vp = new MindmapViewport();
    vp.setView(viewW, viewH);
    vp.setContent(contentW, contentH);
    return vp;
  }

  @Test
  public void fitShowsWholeMapCenteredAndNeverUpscales() {
    MindmapViewport vp = make(300, 600, 600, 400);
    vp.fit();
    assertEquals(0.5f, vp.scale, 0.0001f);
    // 콘텐츠 전체가 화면 안에 들어오고 가운데에 온다.
    assertEquals(0f, vp.toViewX(0), 0.01f);
    assertEquals(300f, vp.toViewX(600), 0.01f);
    assertEquals(200f, vp.ty, 0.01f);
    assertEquals(200f, vp.toViewY(0), 0.01f);
    assertEquals(400f, vp.toViewY(400), 0.01f);

    // 작은 맵은 1x보다 확대하지 않고 가운데에 둔다.
    MindmapViewport small = make(300, 600, 100, 100);
    small.fit();
    assertEquals(1f, small.scale, 0.0001f);
    assertEquals(100f, small.tx, 0.01f);
    assertEquals(250f, small.ty, 0.01f);
  }

  @Test
  public void fitIsClampedToMinimumScaleForHugeMaps() {
    MindmapViewport vp = make(300, 300, 5000, 1000);
    vp.fit();
    assertEquals(MindmapViewport.MIN_SCALE, vp.scale, 0.0001f);
  }

  @Test
  public void pinchZoomClampsToMinAndMaxAndKeepsFocusPoint() {
    MindmapViewport vp = make(500, 500, 1000, 1000);
    vp.fit(); // 0.5x, tx=ty=0
    float focusX = 250f, focusY = 250f;
    float contentX = vp.toContentX(focusX), contentY = vp.toContentY(focusY);
    assertEquals(500f, contentX, 0.01f);
    vp.zoomBy(2f, focusX, focusY); // 1.0x
    assertEquals(1f, vp.scale, 0.0001f);
    // 확대 기준점 아래의 콘텐츠가 그대로 남는다.
    assertEquals(contentX, vp.toContentX(focusX), 0.01f);
    assertEquals(contentY, vp.toContentY(focusY), 0.01f);

    vp.zoomBy(100f, focusX, focusY);
    assertEquals(MindmapViewport.MAX_SCALE, vp.scale, 0.0001f);
    vp.zoomBy(0.0001f, focusX, focusY);
    assertEquals(MindmapViewport.MIN_SCALE, vp.scale, 0.0001f);
    // 잘못된 배율은 무시한다.
    float before = vp.scale;
    vp.zoomBy(0f, focusX, focusY);
    vp.zoomBy(Float.NaN, focusX, focusY);
    assertEquals(before, vp.scale, 0.0001f);
  }

  @Test
  public void panNeverLeavesBlankSpaceBeyondEdges() {
    MindmapViewport vp = make(500, 500, 1000, 1000);
    vp.fit();
    vp.zoomBy(2f, 250, 250); // 1.0x → scaled content 1000x1000 > view 500
    vp.panBy(100000f, 100000f);
    assertEquals(0f, vp.tx, 0.01f);
    assertEquals(0f, vp.ty, 0.01f);
    vp.panBy(-100000f, -100000f);
    assertEquals(-500f, vp.tx, 0.01f);
    assertEquals(-500f, vp.ty, 0.01f);
    vp.panBy(120f, -80f);
    assertEquals(-380f, vp.tx, 0.01f);
    assertEquals(-500f, vp.ty, 0.01f);
  }

  @Test
  public void smallContentStaysCenteredEvenWhenPanned() {
    MindmapViewport vp = make(500, 500, 100, 100);
    vp.fit(); // 1x centered at 200,200
    vp.panBy(300f, -150f);
    assertEquals(200f, vp.tx, 0.01f);
    assertEquals(200f, vp.ty, 0.01f);
  }

  @Test
  public void viewAndContentCoordinatesRoundTrip() {
    MindmapViewport vp = make(400, 600, 800, 300);
    vp.fit(); // 0.5x
    vp.zoomBy(1.5f, 200f, 300f);
    for (float x : new float[] {0f, 100f, 800f}) {
      assertEquals(x, vp.toContentX(vp.toViewX(x)), 0.01f);
    }
    for (float y : new float[] {0f, 50f, 300f}) {
      assertEquals(y, vp.toContentY(vp.toViewY(y)), 0.01f);
    }
  }
}
