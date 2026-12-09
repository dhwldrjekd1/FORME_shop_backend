package com.forme.shop.common.util;

import com.forme.shop.member.entity.Member;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

// 탈퇴/강퇴(isActive=false)한 회원의 작성자 이름을 가리는 MemberNameUtil 검증.
// 실제 DB/Spring 컨텍스트 없이 Member 엔티티만 직접 구성하는 순수 유닛 테스트.
class MemberNameUtilTest {

    @Test
    void 활성_회원은_이름을_그대로_반환한다() {
        Member member = Member.builder().name("홍길동").isActive(true).build();

        assertEquals("홍길동", MemberNameUtil.displayName(member));
    }

    @Test
    void 탈퇴한_회원은_이름을_가린다() {
        Member member = Member.builder().name("홍길동").isActive(false).build();

        assertEquals("알 수 없음", MemberNameUtil.displayName(member));
    }

    @Test
    void member가_null이면_이름을_가린다() {
        assertEquals("알 수 없음", MemberNameUtil.displayName(null));
    }
}
