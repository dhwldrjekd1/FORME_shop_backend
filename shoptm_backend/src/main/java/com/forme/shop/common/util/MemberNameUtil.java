package com.forme.shop.common.util;

import com.forme.shop.member.entity.Member;

// 탈퇴/강퇴(isActive=false)한 회원이 쓴 게시글/댓글/리뷰/QnA도 member 연관관계가 그대로 남아있어,
// 각 ResponseDto.from()이 member.getName()을 그대로 읽으면 이미 탈퇴한 회원의 실명이 계속
// 노출된다(Board/Comment/Review/Qna 전부 같은 패턴이라 한 곳에 모음). 글/댓글 내용 자체는
// 삭제된 게 아니므로 그대로 보여주고, 식별 가능한 이름만 가린다.
public class MemberNameUtil {

    private MemberNameUtil() {}

    public static String displayName(Member member) {
        if (member == null || !Boolean.TRUE.equals(member.getIsActive())) {
            return "알 수 없음";
        }
        return member.getName();
    }
}
