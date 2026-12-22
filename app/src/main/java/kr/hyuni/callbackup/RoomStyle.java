package kr.hyuni.callbackup;

// 통화방(RoomActivity) 안쪽 색 팔레트. 앱 테마(AppTheme)와 별개로, 그 톡방에 고른 배경화면
// 색(또는 사진)을 기준으로 말풍선·시간·상단바·재생바·편집바 색을 정한다.
// 순수 자바라서 단위 테스트로 다크/라이트 명암비를 바로 검증한다.
final class RoomStyle {
  final boolean dark;
  final int bg;
  final int myBubble, myText;
  final int otherBubble, otherText;
  final int speaker, stamp;
  final int headerBar, headerText, statusBar;
  final int badgeBg, badgeText;
  final int playerBar, playerText, seekTint, seekTrack;
  final int editorPanel, editorField, editorText, editorHint;
  final int chipBg, chipText, chipOnBg, chipOnText, disabledBg;
  final int divider;
  final int highlightMine, highlightMineCur, highlightOther, highlightOtherCur;
  final int draftBorder, jumpBorder;
  final int flipBg, flipText;
  final int editBannerBg, editBannerText;

  private RoomStyle(
      boolean dark,
      int bg,
      int myBubble,
      int myText,
      int otherBubble,
      int otherText,
      int speaker,
      int stamp,
      int headerBar,
      int headerText,
      int statusBar,
      int badgeBg,
      int badgeText,
      int playerBar,
      int playerText,
      int seekTint,
      int seekTrack,
      int editorPanel,
      int editorField,
      int editorText,
      int editorHint,
      int chipBg,
      int chipText,
      int chipOnBg,
      int chipOnText,
      int disabledBg,
      int divider,
      int highlightMine,
      int highlightMineCur,
      int highlightOther,
      int highlightOtherCur,
      int draftBorder,
      int jumpBorder,
      int flipBg,
      int flipText,
      int editBannerBg,
      int editBannerText) {
    this.dark = dark;
    this.bg = bg;
    this.myBubble = myBubble;
    this.myText = myText;
    this.otherBubble = otherBubble;
    this.otherText = otherText;
    this.speaker = speaker;
    this.stamp = stamp;
    this.headerBar = headerBar;
    this.headerText = headerText;
    this.statusBar = statusBar;
    this.badgeBg = badgeBg;
    this.badgeText = badgeText;
    this.playerBar = playerBar;
    this.playerText = playerText;
    this.seekTint = seekTint;
    this.seekTrack = seekTrack;
    this.editorPanel = editorPanel;
    this.editorField = editorField;
    this.editorText = editorText;
    this.editorHint = editorHint;
    this.chipBg = chipBg;
    this.chipText = chipText;
    this.chipOnBg = chipOnBg;
    this.chipOnText = chipOnText;
    this.disabledBg = disabledBg;
    this.divider = divider;
    this.highlightMine = highlightMine;
    this.highlightMineCur = highlightMineCur;
    this.highlightOther = highlightOther;
    this.highlightOtherCur = highlightOtherCur;
    this.draftBorder = draftBorder;
    this.jumpBorder = jumpBorder;
    this.flipBg = flipBg;
    this.flipText = flipText;
    this.editBannerBg = editBannerBg;
    this.editBannerText = editBannerText;
  }

  // 사진 배경은 사진 위에 기존 라이트 색(흰 헤더막 등)을 그대로 쓴다.
  static RoomStyle of(int bg, boolean photo) {
    if (!photo && RoomBackgrounds.dark(bg)) return darkStyle(bg);
    return lightStyle(bg, photo);
  }

  static RoomStyle darkStyle(int bg) {
    return new RoomStyle(
        true,
        bg,
        0xfffee500, // 내 말풍선: 따뜻한 노란색
        0xff191f28, // 내 말풍선 글자: 짙은 색(노랑 위에서 또렷)
        0xff2a313a, // 상대 말풍선: 살짝 뜬 짙은 회색
        0xfff2f5f8, // 상대 말풍선 글자: 밝은 흰색
        0xffcbd5e1, // 상대 이름 표시
        0xff9aa7b4, // 시간
        0xff15181d, // 상단 헤더 바
        0xfff2f5f8, // 헤더 제목·뒤로·메뉴 아이콘
        0xff15181d, // 상태바
        0xff2a313a, // 날짜·길이 배지
        0xfff2f5f8,
        0xff1e242b, // 하단 재생 바
        0xffe8edf3, // 재생 아이콘·시간 글자
        0xfff2c94c, // 시크바 진행색/썸
        0xff3a434e, // 시크바 트랙
        0xff161a20, // 편집 패널
        0xff242b33, // 입력칸
        0xfff2f5f8, // 입력 글자
        0xff9aa7b4, // 입력 힌트
        0xff2b333c, // 보조 버튼(화자 변경·복사)
        0xffe8edf3,
        0xfffee500, // 선택/활성 버튼
        0xff191f28,
        0xff2a3038, // 비활성 전송 버튼
        0xff2e3640, // 구분선
        0xff7ee8c4, // 내 말풍선 검색 강조(어두운 글자)
        0xffff9646,
        0xff2f6f5c, // 상대 말풍선 검색 강조(밝은 글자)
        0xff8a5a20,
        0xff7fb2e0, // 편집 중 말풍선 테두리
        0xfff2c94c, // 점프 말풍선 테두리
        0xff2b6f5c, // 화자 바꾸기 화살표
        0xffffffff,
        0xff123c34, // 셀프 화자 수정 배너
        0xff94f1cd);
  }

  static RoomStyle lightStyle(int bg, boolean photo) {
    return new RoomStyle(
        false,
        bg,
        0xfffee500,
        0xff20242a,
        0xffffffff,
        0xff20242a,
        0xff20242a,
        0xff445663,
        photo ? 0xccffffff : 0x00000000,
        0xff20242a,
        photo ? 0xffe9eef3 : bg,
        0xff647687,
        0xffffffff,
        0xfff6f9fc,
        0xff20242a,
        0xff1f7a63,
        0xffdce3ea,
        0xffffffff,
        0xfff2f3f6,
        0xff20242a,
        0xff727780,
        0xffeef0f4,
        0xff20242a,
        0xfffee500,
        0xff20242a,
        0xffe6e8ec,
        0xffe3e7ec,
        0xff8af3ce,
        0xffff9646,
        0xff8af3ce,
        0xffff9646,
        0xff40759c,
        0xffd9a400,
        0xff123c34,
        0xffffffff,
        0xff123c34,
        0xff94f1cd);
  }
}
