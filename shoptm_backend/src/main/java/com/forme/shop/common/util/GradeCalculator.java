package com.forme.shop.common.util;

// 누적 구매액 기준 회원 등급 산정 기준을 한 곳에 모은 것. OrderService.updateMemberGrade()
// (주문 완료/취소마다 자동 재계산)와 MemberService.resetGradeToAutomatic()(관리자가 수동
// 지정을 자동 계산으로 되돌릴 때 즉시 재계산) 양쪽이 같은 기준을 써야 하는데, 복사해두면
// 한쪽만 임계값을 바꾸고 다른 쪽을 놓쳐 등급 기준이 어긋나는 사고로 이어질 수 있다.
public class GradeCalculator {

    private GradeCalculator() {}

    public static String fromTotalSpent(int totalSpent) {
        if (totalSpent >= 1500000) {
            return "VIP";        // 150만원 이상
        } else if (totalSpent >= 1000000) {
            return "GOLD";       // 100만원 이상
        } else if (totalSpent >= 500000) {
            return "SILVER";     // 50만원 이상
        } else {
            return "BRONZE";     // 50만원 미만
        }
    }
}
