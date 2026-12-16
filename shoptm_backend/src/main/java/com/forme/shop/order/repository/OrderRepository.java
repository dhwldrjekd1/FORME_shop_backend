package com.forme.shop.order.repository;

import com.forme.shop.order.entity.Orders;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;

public interface OrderRepository extends JpaRepository<Orders, Long> {

    // 회원 본인 취소용: PAID 상태일 때만 원자적으로 CANCELLED로 전이한다. 반환값(영향받은
    // 행 수)이 0이면 그 사이 다른 요청이 먼저 상태를 바꾼 것 — 재고 복구를 딱 한 번만
    // 하도록(같은 주문을 동시에 두 번 취소해도 재고가 두 번 복구되지 않도록) 이 원자성이 필요함.
    // updatedAt은 @UpdateTimestamp가 엔티티 setter 경로에서만 자동 갱신되고 이런 벌크
    // UPDATE는 그 경로를 안 타므로, 취소 시각이 반영되도록 여기서 직접 세팅한다.
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Orders o SET o.status = 'CANCELLED', o.updatedAt = CURRENT_TIMESTAMP WHERE o.id = :orderId AND o.status = 'PAID'")
    int cancelIfPaid(@Param("orderId") Long orderId);

    // 관리자 상태변경용: CANCELLED가 아니었던 주문만 원자적으로 CANCELLED로 전이한다.
    // (관리자는 PAID 외의 상태에서도 취소 처리할 수 있어 cancelIfPaid보다 조건이 느슨함)
    // DELIVERED(배송완료)는 제외한다 — 반품/배송비 차감 같은 별도 절차 없이 그대로
    // 전액환불+재고복구가 자동 실행되던 정책 공백(다른 방향에서 버그를 찾다가 발견). 이미
    // 배송이 끝난 주문은 이 경로로 취소할 수 없고 반품 절차(이 레포 범위 밖)를 거쳐야 한다.
    // OrderService.doUpdateOrderStatus()가 호출 전에 미리 읽은 상태로 먼저 막아 관리자에게
    // 명확한 메시지를 주지만, 그 확인과 이 UPDATE 사이의 TOCTOU(그 사이 배송완료로 바뀌는
    // 경우)까지 막으려면 이 WHERE절에도 같은 조건이 있어야 한다.
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Orders o SET o.status = 'CANCELLED', o.updatedAt = CURRENT_TIMESTAMP " +
           "WHERE o.id = :orderId AND o.status <> 'CANCELLED' AND o.status <> 'DELIVERED'")
    int cancelIfNotCancelled(@Param("orderId") Long orderId);

    // 방치된 PENDING 주문 자동만료용(OrderService.expireStalePendingOrder): "PENDING이고
    // cutoff보다 오래됐다"는 조건을 이 원자적 UPDATE의 WHERE절에 직접 못박는다. 호출부에서
    // findById로 미리 읽어 애플리케이션 레벨에서만 PENDING·age를 확인하고 이 UPDATE는 그냥
    // cancelIfNotCancelled처럼 느슨한 조건으로 돌리면, 그 확인과 이 UPDATE 사이에 실제로
    // 결제가 확정돼 PAID로 바뀐 주문까지 취소되고(그리고 환불까지 나갈 수 있는) 레이스가
    // 생긴다(교차검증에서 발견) — 조건을 DB 쪽 WHERE절 자체에 넣어야 그 틈이 없어진다.
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Orders o SET o.status = 'CANCELLED', o.updatedAt = CURRENT_TIMESTAMP " +
           "WHERE o.id = :orderId AND o.status = 'PENDING' AND o.createdAt < :cutoff")
    int cancelIfStalePending(@Param("orderId") Long orderId, @Param("cutoff") LocalDateTime cutoff);

    // 관리자 상태변경용(취소 외 상태): CANCELLED가 아닌 주문만 원자적으로 상태를 바꾼다.
    // 이 조건이 없으면, 회원이 막 취소해서 재고까지 복구된 주문을 관리자의 다른 상태변경
    // 요청(예: SHIPPED)이 거의 동시에 덮어써서 "재고는 복구됐는데 주문은 취소 아님"으로
    // 남는 유실이 생길 수 있다(교차검증 중 재현 가능한 경로로 지적받아 반영).
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Orders o SET o.status = :newStatus, o.updatedAt = CURRENT_TIMESTAMP WHERE o.id = :orderId AND o.status <> 'CANCELLED'")
    int updateStatusIfNotCancelled(@Param("orderId") Long orderId, @Param("newStatus") String newStatus);

    // OrderService.syncStatusFromDelivery() 전용: 배송 상태 변경에 맞춰 주문 상태를 밀 때,
    // CANCELLED뿐 아니라 PENDING(결제 없는 데모 주문)도 건드리지 않는다 — 배송 정보는 결제된
    // 주문에만 생기는 게 정상이지만, 그 전제가 어떤 경로로든 깨져 있어도(교차검증에서 발견)
    // 결제 자체가 없는 주문을 배송 쪽 갱신만으로 PREPARING/SHIPPED/DELIVERED로 밀어버리는
    // 일은 막는다.
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Orders o SET o.status = :newStatus, o.updatedAt = CURRENT_TIMESTAMP " +
           "WHERE o.id = :orderId AND o.status NOT IN ('CANCELLED', 'PENDING')")
    int updateStatusIfPaidOrFurther(@Param("orderId") Long orderId, @Param("newStatus") String newStatus);

    // 결제 없이 생성된 데모 주문(PENDING)이 일정 시간 넘게 그대로 방치돼 있는지 찾는 데 사용
    // (OrderExpiryScheduler 참고) — 그런 주문은 생성 시점에 이미 실제 재고를 차감해가지만
    // 결제를 거치지 않으므로, 누군가 수동으로 취소하지 않는 한 그 재고가 영구히 묶여있게 된다.
    @Query("SELECT o.id FROM Orders o WHERE o.status = :status AND o.createdAt < :cutoff")
    List<Long> findIdsByStatusAndCreatedAtBefore(@Param("status") String status, @Param("cutoff") LocalDateTime cutoff);

    // SELECT * FROM orders WHERE member_id = ? ORDER BY created_at DESC
    // OrderService.updateMemberGrade() 전용 — paidAt/status/totalPrice 스칼라 값만 읽고
    // member/orderItems/product는 안 건드리므로 fetch join이 필요 없다. 목록 화면용으로는
    // 바로 아래 findByMemberIdWithDetailsOrderByCreatedAtDesc를 쓴다.
    List<Orders> findByMemberIdOrderByCreatedAtDesc(Long memberId);

    // 관리자 대시보드 전용 - member/orderItems/orderItems.product를 한 번에 JOIN FETCH.
    // AdminService.getDashboard()가 브랜드별 매출을 집계하며 주문마다 orderItems를,
    // 주문상품마다 product를 읽어서 LAZY 관계 그대로면 주문 수만큼 N+1이 발생했음.
    // 컬렉션(orderItems)을 JOIN FETCH하면 행이 중복될 수 있어 DISTINCT로 정리.
    //
    // OrderService.getAllOrders()(관리자 전체 주문 목록)도 OrderResponseDto.from()에서
    // 주문마다 member, orderItems, 품목마다 product를 읽어 똑같은 N+1이 났었는데(교차검증에서
    // 발견 — 이 메서드가 대시보드용으로 이미 존재하는데도 주문 목록 API 쪽엔 적용이 안 돼
    // 있었음), 그대로 재사용한다.
    @Query("SELECT DISTINCT o FROM Orders o " +
            "LEFT JOIN FETCH o.member " +
            "LEFT JOIN FETCH o.orderItems oi " +
            "LEFT JOIN FETCH oi.product " +
            "ORDER BY o.createdAt DESC")
    List<Orders> findAllWithDetailsOrderByCreatedAtDesc();

    // 관리자 - 전체 주문 목록 페이지네이션 전용. 위 findAllWithDetailsOrderByCreatedAtDesc()처럼
    // 컬렉션(orderItems)을 JOIN FETCH한 쿼리에 그대로 Pageable을 붙이면, Hibernate가 DB
    // LIMIT/OFFSET을 못 쓰고 전체 결과를 메모리에 올린 뒤 애플리케이션 레벨에서 잘라내
    // 버린다(fetch join + pagination의 알려진 한계) — 페이지네이션의 목적 자체가 무력화됨.
    // 그래서 2단계로 나눈다: 1) id만 DB 페이지네이션으로 가져오고, 2) 그 id들만 IN절로
    // fetch join해서 상세를 채운다. 전체 건수(count)도 이 1단계 쿼리에서 나온다.
    @Query("SELECT o.id FROM Orders o ORDER BY o.createdAt DESC")
    Page<Long> findAllIdsOrderByCreatedAtDesc(Pageable pageable);

    // 위 findAllIdsOrderByCreatedAtDesc가 골라준 id들만 상세 조회(DISTINCT + IN절이라 결과
    // 순서가 id 목록 순서와 같다는 보장이 없음 — 호출부에서 createdAt 기준으로 다시 정렬해야 함).
    @Query("SELECT DISTINCT o FROM Orders o " +
            "LEFT JOIN FETCH o.member " +
            "LEFT JOIN FETCH o.orderItems oi " +
            "LEFT JOIN FETCH oi.product " +
            "WHERE o.id IN :ids")
    List<Orders> findAllWithDetailsByIdIn(@Param("ids") List<Long> ids);

    // OrderService.getMyOrders()(내 주문 목록) 전용 — 위와 같은 이유로 member/orderItems/
    // orderItems.product를 한 번에 JOIN FETCH한다. member는 항상 호출한 그 회원 한 명뿐이라
    // fetch join 없이도 N+1은 안 나지만, orderItems/product는 주문·품목 수만큼 났었다.
    @Query("SELECT DISTINCT o FROM Orders o " +
            "LEFT JOIN FETCH o.member " +
            "LEFT JOIN FETCH o.orderItems oi " +
            "LEFT JOIN FETCH oi.product " +
            "WHERE o.member.id = :memberId " +
            "ORDER BY o.createdAt DESC")
    List<Orders> findByMemberIdWithDetailsOrderByCreatedAtDesc(@Param("memberId") Long memberId);
}