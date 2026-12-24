package kr.hyuni.callbackup;

// v1.2.0: 마인드맵 패닝·핀치 줌 상태 계산(순수 자바, 단위 테스트 대상).
// - 화면(View) 좌표와 콘텐츠 좌표 사이 변환: viewX = tx + contentX * scale.
// - 배율은 0.4x ~ 2.5x.
// - 콘텐츠가 화면보다 크면 가장자리 이상으로 빈 공간이 보이지 않게 번역을 제한하고,
//   화면 안에 다 들어가면 가운데에 둔다.
final class MindmapViewport {
  static final float MIN_SCALE = 0.4f, MAX_SCALE = 2.5f;

  float viewW = 1f, viewH = 1f, contentW = 1f, contentH = 1f;
  float scale = 1f, tx = 0f, ty = 0f;

  void setView(float w, float h) {
    viewW = Math.max(1f, w);
    viewH = Math.max(1f, h);
    clamp();
  }

  void setContent(float w, float h) {
    contentW = Math.max(1f, w);
    contentH = Math.max(1f, h);
    clamp();
  }

  // 전체가 보기 좋게 들어오는 초기 배율(확대는 최대 1x까지만)로 맞추고 가운데에 둔다.
  void fit() {
    float fit = Math.min(viewW / contentW, viewH / contentH);
    scale = clampScale(Math.min(1f, fit));
    center();
  }

  void center() {
    tx = (viewW - contentW * scale) / 2f;
    ty = (viewH - contentH * scale) / 2f;
    clamp();
  }

  void panBy(float dx, float dy) {
    tx += dx;
    ty += dy;
    clamp();
  }

  // 두 손가락 핀치: (focusX, focusY) 화면 지점 아래의 콘텐츠가 그대로 그 지점에 남도록 확대·축소한다.
  void zoomBy(float factor, float focusX, float focusY) {
    if (factor <= 0f || Float.isNaN(factor)) return;
    float old = scale;
    float next = clampScale(old * factor);
    if (next == old) {
      clamp();
      return;
    }
    float cx = (focusX - tx) / old;
    float cy = (focusY - ty) / old;
    scale = next;
    tx = focusX - cx * next;
    ty = focusY - cy * next;
    clamp();
  }

  void clamp() {
    float sw = contentW * scale;
    if (sw <= viewW) tx = (viewW - sw) / 2f;
    else tx = clamp(tx, viewW - sw, 0f);
    float sh = contentH * scale;
    if (sh <= viewH) ty = (viewH - sh) / 2f;
    else ty = clamp(ty, viewH - sh, 0f);
  }

  float toContentX(float vx) {
    return (vx - tx) / scale;
  }

  float toContentY(float vy) {
    return (vy - ty) / scale;
  }

  float toViewX(float cx) {
    return tx + cx * scale;
  }

  float toViewY(float cy) {
    return ty + cy * scale;
  }

  static float clampScale(float s) {
    return clamp(s, MIN_SCALE, MAX_SCALE);
  }

  static float clamp(float v, float min, float max) {
    return Math.max(min, Math.min(max, v));
  }
}
