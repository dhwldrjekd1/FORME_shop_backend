package com.forme.shop.product.service;

import com.forme.shop.product.dto.ProductRequestDto;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

// ProductService.sumSizeStocks 참고 — 사이즈별 재고(각각 MAX_STOCK 이하로 검증됨)를 그대로
// int끼리 sum()하면, 사이즈 입력 개수에 상한이 없어 각 값이 안전해도 합계가 int 범위를 조용히
// 넘길 수 있던 문제(다른 방향에서 버그를 찾다가 발견)를 고친 뒤 검증. private static 메서드를
// 리플렉션으로 직접 호출해, 서비스 전체(Repository/EntityManager 등)를 모킹하지 않고 이 계산
// 로직만 순수하게 확인한다.
class ProductServiceSizeStockOverflowTest {

    private int sumSizeStocks(List<ProductRequestDto.SizeStock> sizeStocks) throws Exception {
        Method method = ProductService.class.getDeclaredMethod("sumSizeStocks", List.class);
        method.setAccessible(true);
        try {
            return (int) method.invoke(null, sizeStocks);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException re) throw re;
            throw e;
        }
    }

    private ProductRequestDto.SizeStock sizeStock(String size, int stock) {
        var ss = new ProductRequestDto.SizeStock();
        ss.setSize(size);
        ss.setStock(stock);
        return ss;
    }

    @Test
    void 사이즈별_재고_합계가_int_범위를_넘기면_명확히_실패한다() throws Exception {
        List<ProductRequestDto.SizeStock> sizeStocks = List.of(
                sizeStock("A", Integer.MAX_VALUE),
                sizeStock("B", 1000));

        assertThrows(IllegalArgumentException.class, () -> sumSizeStocks(sizeStocks));
    }

    @Test
    void 사이즈별_재고_합계가_int_범위_이내면_정확히_계산된다() throws Exception {
        List<ProductRequestDto.SizeStock> sizeStocks = List.of(
                sizeStock("S", 100),
                sizeStock("M", 200),
                sizeStock("L", 300));

        assertEquals(600, sumSizeStocks(sizeStocks));
    }

    @Test
    void 재고가_null인_사이즈는_0으로_취급된다() throws Exception {
        var noStock = new ProductRequestDto.SizeStock();
        noStock.setSize("FREE");

        assertEquals(100, sumSizeStocks(List.of(sizeStock("S", 100), noStock)));
    }
}
