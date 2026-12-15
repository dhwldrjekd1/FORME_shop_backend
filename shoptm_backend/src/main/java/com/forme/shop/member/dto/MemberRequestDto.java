package com.forme.shop.member.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

// DTO(Data Transfer Object): 클라이언트 ↔ 서버 간 데이터 전달 전용 객체
// Entity를 직접 노출하지 않고 DTO를 사용해 필요한 데이터만 주고받음
public class MemberRequestDto {

    // 회원가입 요청 시 받을 데이터
    @Getter @Setter
    public static class Register {

        @Email(message = "이메일 형식이 아닙니다.")       // 이메일 형식 검증
        @NotBlank(message = "이메일을 입력해주세요.")      // null, 빈 문자열 불가
        private String email;

        // "필수 입력"/"공백뿐 아님"/"8자 이상"/"72바이트 이하"를 각각 별도 애노테이션(@NotBlank,
        // @Size 등)으로 걸면, 같은 필드에서 두 개 이상이 동시에 실패하는 입력(빈 문자열 등)에서
        // GlobalExceptionHandler의 필드별 에러 HashMap이 한쪽 메시지를 덮어쓰는 문제가 반복해서
        // 발견됐다(교차검증에서 발견). ValidPassword 하나로 네 조건을 통합해 이 필드에 위반이
        // 항상 최대 1개만 나오게 한다.
        @ValidPassword(required = true)
        private String password;

        // Member.name 컬럼 길이(50)와 맞춤 — 없으면 DB가 거부하는 DataIntegrityViolationException이
        // 그대로 500으로 노출됨(주문/게시판/QnA DTO에서 고쳤던 것과 같은 종류인데 회원 쪽만
        // 빠져있었음 — 다른 방향에서 버그를 찾다가 발견). @NotBlank와 @Size를 따로 두면
        // 공백만 51자처럼 둘 다 동시에 실패하는 입력에서 GlobalExceptionHandler가 필드별
        // 에러를 HashMap에 담다가 한쪽 메시지를 덮어써버리는 문제가 있어(BoardRequestDto.Update.title과
        // 동일한 이유 — 교차검증에서 발견), 하나의 정규식으로 합친다. 길이 확인에 "\z"를 쓰는
        // 이유도 그쪽과 동일("$"는 끝의 줄바꿈 앞에서도 매칭돼 길이 제한이 우회될 수 있었음).
        @Pattern(regexp = "(?sU)(?=^.{0,50}\\z).*\\S.*", message = "이름을 1~50자로 입력해주세요.")
        private String name;

        @Size(max = 20, message = "전화번호는 20자 이하여야 합니다.")
        private String phone;

        @Size(max = 255, message = "주소는 255자 이하여야 합니다.")
        private String address;

        // 주석엔 "필수"라고 돼 있었지만 정작 검증 애노테이션이 없어서, 프론트(SignupView.vue)는
        // 이미 키 100~250cm·몸무게 30~200kg으로 막고 있는데도 API를 직접 호출하면 이 범위를
        // 벗어나거나 아예 없는 값으로도 가입이 그대로 통과했음. 프론트의 검증 범위와 동일하게 맞춤.
        @NotNull(message = "키를 입력해주세요.")
        @DecimalMin(value = "100", message = "키는 100cm 이상이어야 합니다.")
        @DecimalMax(value = "250", message = "키는 250cm 이하여야 합니다.")
        private Double height;     // 키 (cm) - 필수

        @NotNull(message = "몸무게를 입력해주세요.")
        @DecimalMin(value = "30", message = "몸무게는 30kg 이상이어야 합니다.")
        @DecimalMax(value = "200", message = "몸무게는 200kg 이하여야 합니다.")
        private Double weight;     // 몸무게 (kg) - 필수

        // 검증 없이 그대로 저장하면 임의의 문자열(오타 등)이 들어갈 수 있었다(다른 방향에서
        // 버그를 찾다가 발견) — SizeRecommendController 등 "slim/standard/wide" 셋 중 하나를
        // 가정하는 로직에 엉뚱한 값이 들어가면 전부 "할인/보정 없음"과 동급으로 조용히
        // 무시된다. @NotNull(null 거부)과 @Pattern(화이트리스트, null은 통과시키므로 서로
        // 겹치는 입력이 없어 필드당 위반이 항상 최대 1개) 두 개로 나눈다 — 어차피 화이트리스트
        // 자체가 빈 문자열/공백을 포함하지 않으므로 별도의 NotBlank는 필요 없다.
        @NotNull(message = "선호 핏을 선택해주세요.")
        @Pattern(regexp = "slim|standard|wide", message = "선호 핏은 slim, standard, wide 중 하나여야 합니다.")
        private String fit;        // 선호 핏 (slim, standard, wide) - 필수
    }

    // 로그인 요청 시 받을 데이터
    @Getter @Setter
    public static class Login {

        @NotBlank(message = "이메일을 입력해주세요.")
        private String email;

        @NotBlank(message = "비밀번호를 입력해주세요.")
        private String password;
    }

    // 회원정보 수정 요청 시 받을 데이터
    // 수정할 항목만 보내면 되므로 전부 선택 입력 (null 허용) — @NotBlank는 null 자체를 막아버려
    // 이 선택 입력 방식과 안 맞으므로 쓸 수 없고, @Size/@Pattern은 null은 통과시키고 "보냈는데
    // 비어있음/공백뿐임/너무 짧음"만 걸러내므로 이 방식과 호환된다.
    @Getter @Setter
    public static class Update {
        // 공백만 있는 이름(" " 등)도 걸러내야 해서 @Size(min=1) 대신 "공백이 아닌 문자가 하나라도
        // 있어야 함"을 뜻하는 정규식을 씀 — Register.name의 @NotBlank(trim 후 빈 문자열 판정)와
        // 동일한 기준을 null 허용 필드에서도 유지하기 위함.
        // 플래그: s(DOTALL) 없으면 개행이 포함된 이름이 매치 실패하고, U(UNICODE_CHARACTER_CLASS)
        // 없으면 \S가 ASCII 공백만 인식해 전각 공백(U+3000, 한국어 IME에서 흔함)이나 줄바꿈
        // 없는 공백(U+00A0, 복사-붙여넣기에서 흔함)만으로 된 이름을 걸러내지 못한다.
        // Member.name 컬럼 길이(50)와도 맞춰야 해서, "비어있지 않음"과 "길이 제한"을 하나의
        // 정규식으로 합친다(BoardRequestDto.Update.title과 동일한 이유 — @Pattern과 @Size를
        // 따로 두면 둘 다 동시에 실패하는 입력에서 GlobalExceptionHandler가 필드별 에러를
        // HashMap에 담다가 한쪽 메시지를 덮어씀). 길이 확인에 "$" 대신 "\z"를 쓰는 이유도
        // BoardRequestDto.Update.title 참고("$"는 끝의 줄바꿈 앞에서도 매칭돼 길이 제한이
        // 우회될 수 있었음).
        @Pattern(regexp = "(?sU)(?=^.{0,50}\\z).*\\S.*", message = "이름을 1~50자로 입력해주세요.")
        private String name;

        // phone은 Register(가입)에서도 애초에 필수가 아니라(@NotBlank 없음) 실제로 빈 값으로
        // 남아있는 계정이 있을 수 있다 — 마이페이지(MyPageView.vue)가 저장할 때마다 폼의 현재
        // phone 값을 그대로 다시 보내므로(전화번호를 등록한 적 없으면 빈 문자열), 여기에 공백
        // 거부를 걸면 그런 회원이 이름 등 다른 항목만 바꾸려 해도 요청 전체가 실패한다. 길이
        // 제한(Member.phone 컬럼 길이 20)만 추가 — @Size는 빈 문자열(length 0)도 그대로 통과
        // 시키므로 이 "빈 값 허용" 특성과 충돌하지 않는다.
        @Size(max = 20, message = "전화번호는 20자 이하여야 합니다.")
        private String phone;

        // address는 phone과 달리 마이페이지 저장 요청에 아예 포함되지 않는(그 화면에 입력
        // UI 자체가 없음) 필드라 그 문제가 없다 — name과 동일하게 "비어있지 않음"+"길이 제한"을
        // 하나로 합친다(Member.address 컬럼 길이 255).
        @Pattern(regexp = "(?sU)(?=^.{0,255}\\z).*\\S.*", message = "주소를 1~255자로 입력해주세요.")
        private String address;

        // 가입 시(Register.password)와 동일한 검증(ValidPassword, required=false — null은
        // "변경 안 함"으로 통과). 예전엔 여기에 검증이 전혀 없어서 빈 문자열/공백뿐인 값/
        // 한 글자짜리 비밀번호로도 그대로 변경될 수 있었음.
        @ValidPassword(required = false)
        private String password;

        // 본인이 자기 비밀번호를 바꿀 때만 필요(MemberService.update() 참고) — 세션이 탈취돼도
        // 현재 비밀번호를 모르면 새 비밀번호로 덮어쓸 수 없도록 막기 위함. 관리자가 다른 회원의
        // 비밀번호를 대신 바꿔줄 땐 필요 없음.
        private String currentPassword;

        // Register.height/weight와 동일한 범위(가입 화면과 같은 기준) — 이 Update 쪽엔
        // 검증이 전혀 없어서, 마이페이지에서 키/몸무게를 음수나 비현실적인 값으로 바꿔도
        // 그대로 저장되고 그 값이 /size/recommend(사이즈 추천)에 그대로 들어가 엉뚱한 사이즈를
        // 추천하는 문제가 있었음(다른 방향에서 버그를 찾다가 발견). @DecimalMin/@Max는
        // null이면 통과시키므로(선택 입력이라 null 허용) Register처럼 @NotNull은 안 둔다.
        @DecimalMin(value = "100", message = "키는 100cm 이상이어야 합니다.")
        @DecimalMax(value = "250", message = "키는 250cm 이하여야 합니다.")
        private Double height;

        @DecimalMin(value = "30", message = "몸무게는 30kg 이상이어야 합니다.")
        @DecimalMax(value = "200", message = "몸무게는 200kg 이하여야 합니다.")
        private Double weight;

        // Register.fit과 동일한 화이트리스트(slim/standard/wide) — null이면 "변경 안 함"으로
        // 통과시키고(선택 입력), 값을 보냈다면 이 세 값 중 하나여야 한다. 예전엔 "공백이 아님"만
        // 확인해서 화이트리스트 밖의 임의 문자열(오타 등)이 그대로 저장될 수 있었다(다른 방향에서
        // 버그를 찾다가 발견) — SizeRecommendController 등 이 값을 가정하는 로직에 엉뚱한
        // 값이 들어가면 조용히 무시된다.
        @Pattern(regexp = "slim|standard|wide", message = "선호 핏은 slim, standard, wide 중 하나여야 합니다.")
        private String fit;
    }

    // 회원탈퇴 요청 시 받을 데이터. 본인이 자기 계정을 탈퇴할 때만 currentPassword가 필요하고
    // (MemberService.withdraw() 참고), 관리자가 다른 회원을 대신 탈퇴 처리할 땐 필요 없어서
    // 필수(@NotBlank)로 두지 않는다 — 대신 서비스 계층에서 본인 여부에 따라 조건부로 확인한다.
    @Getter @Setter
    public static class Withdraw {
        private String currentPassword;
    }

    // 관리자 - 회원 강퇴 요청 시 받을 데이터. 관리자가 자기 자신의 계정을 대상으로 강퇴를
    // 호출할 때만 currentPassword가 필요하고(MemberService.banMember() 참고), 다른 회원을
    // 강퇴할 땐 필요 없어서 필수(@NotBlank)로 두지 않는다.
    @Getter @Setter
    public static class Ban {
        private String currentPassword;
    }
}