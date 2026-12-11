package com.forme.shop.common.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GradeCalculatorTest {

    @Test
    void 경계값_기준으로_등급을_정확히_나눈다() {
        assertEquals("BRONZE", GradeCalculator.fromTotalSpent(0));
        assertEquals("BRONZE", GradeCalculator.fromTotalSpent(499_999));
        assertEquals("SILVER", GradeCalculator.fromTotalSpent(500_000));
        assertEquals("SILVER", GradeCalculator.fromTotalSpent(999_999));
        assertEquals("GOLD", GradeCalculator.fromTotalSpent(1_000_000));
        assertEquals("GOLD", GradeCalculator.fromTotalSpent(1_499_999));
        assertEquals("VIP", GradeCalculator.fromTotalSpent(1_500_000));
    }
}
