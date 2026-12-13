package com.forme.shop.config.jwt;

import com.forme.shop.member.entity.Member;
import com.forme.shop.member.repository.MemberRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

// 탈퇴 회원의 이메일 재사용을 허용하는 정책 변경으로, 같은 이메일을 가진 비활성 회원 행이
// 2개 이상(탈퇴 → 재가입 → 재탈퇴) 생길 수 있게 됐다. 병합 함수 없는 Collectors.toMap은 키가
// 중복되면 IllegalStateException을 던져 @PostConstruct인 restoreRevocations()가 애플리케이션
// 기동 자체를 실패시켰을 것(교차검증에서 발견)을 고쳤는지 확인한다. 실제 DB 없이
// MemberRepository/TokenBlacklistService를 모킹한 순수 유닛 테스트.
class TokenBlacklistInitializerTest {

    @Test
    void 같은_이메일로_탈퇴한_회원이_여러_명이어도_기동이_실패하지_않고_최신_탈퇴시각만_남긴다() {
        MemberRepository memberRepository = mock(MemberRepository.class);
        TokenBlacklistService tokenBlacklistService = mock(TokenBlacklistService.class);

        LocalDateTime older = LocalDateTime.now().minusDays(10);
        LocalDateTime newer = LocalDateTime.now().minusDays(1);
        Member firstWithdrawal = Member.builder().email("user@test.com").isActive(false).deactivatedAt(older).build();
        Member secondWithdrawal = Member.builder().email("user@test.com").isActive(false).deactivatedAt(newer).build();
        when(memberRepository.findByIsActiveFalseAndDeactivatedAtIsNotNull())
                .thenReturn(List.of(firstWithdrawal, secondWithdrawal));

        TokenBlacklistInitializer initializer = new TokenBlacklistInitializer(memberRepository, tokenBlacklistService);

        assertDoesNotThrow(initializer::restoreRevocations);

        @SuppressWarnings("unchecked")
        java.util.Map<String, java.time.Instant>[] captured = new java.util.Map[1];
        verify(tokenBlacklistService).restoreRevocations(argThat(map -> {
            captured[0] = map;
            return true;
        }));
        assertEquals(newer.atZone(java.time.ZoneId.systemDefault()).toInstant(), captured[0].get("user@test.com"));
    }
}
