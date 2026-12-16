package com.forme.shop.order.service;

import com.forme.shop.common.security.SecurityUtil;
import com.forme.shop.common.util.GradeCalculator;
import com.forme.shop.common.util.PriceUtil;
import com.forme.shop.member.entity.Member;
import com.forme.shop.member.repository.MemberRepository;
import com.forme.shop.member.service.MemberService;
import com.forme.shop.order.dto.OrderRequestDto;
import com.forme.shop.order.dto.OrderResponseDto;
import com.forme.shop.order.entity.OrderItem;
import com.forme.shop.order.entity.Orders;
import com.forme.shop.order.repository.OrderRepository;
import com.forme.shop.payment.entity.Payment;
import com.forme.shop.payment.service.PaymentService;
import com.forme.shop.product.entity.Product;
import com.forme.shop.product.repository.ProductRepository;
import com.forme.shop.product.repository.ProductSizeRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final OrderRepository orderRepository;
    private final MemberRepository memberRepository;
    private final MemberService memberService;
    private final ProductRepository productRepository;
    private final ProductSizeRepository productSizeRepository;
    private final PaymentService paymentService;

    // 주문 생성 (일반회원)
    @Transactional
    public OrderResponseDto createOrder(Long memberId, OrderRequestDto.Create dto) {

        // 본인(또는 관리자)만 자신의 이름으로 주문 생성 가능
        Member member = memberService.findSelfOrAdminMember(memberId);

        // 토스 결제를 거쳐 들어온 주문이면, 이 결제를 "지금 이 요청이" 쓰겠다고 먼저 선점한다.
        // 같은 paymentKey로 거의 동시에 두 번째 요청이 들어오면(더블클릭, 느린 응답 후 재시도)
        // 선점에 실패하므로, 하나의 결제로 주문이 두 번 만들어지는 것을 여기서 원천 차단한다.
        // 빈 문자열도 "결제 없음"과 동일하게 취급 (null과 구분해서 다르게 처리할 이유가 없음)
        String paymentKey = (dto.getPaymentKey() != null && !dto.getPaymentKey().isBlank())
                ? dto.getPaymentKey() : null;
        Payment claimedPayment = null;
        if (paymentKey != null) {
            // 선점(claim)을 시도하기 전에 이 결제를 실제로 승인받은 사람과 지금 주문을 만들
            // 대상 회원이 같은지부터 확인한다. paymentKey 값만 알아내면(성공 리다이렉트 URL
            // 쿼리 파라미터로 남는 값이라 브라우저 히스토리·Referer 등으로 노출될 수 있음)
            // 다른 계정으로 로그인해 남이 이미 결제한 건을 자기 주문으로 가로챌 수 있었음.
            // 선점부터 하고 소유자가 다르면 되돌리는 순서로 짜면, 그 사이의 아주 짧은 순간이라도
            // 진짜 소유자의 동시 요청이 "이미 처리 중"으로 잘못 거부될 수 있는 경쟁 상태가
            // 생기므로, 아예 선점 이전에 확인해 그 경쟁 자체를 없앤다.
            // memberEmail이 null이면(이 컬럼이 생기기 전에 이미 CONFIRMED로 남아있던 결제 —
            // 주문 생성 전 이탈 등으로 orphan된 기존 행) 소유자를 아예 모르는 상태이므로 이
            // 확인을 건너뛴다. null을 "내 게 아님"으로 취급해 막아버리면, 이 컬럼 도입 시점에
            // 우연히 남아있던 정상 결제의 진짜 소유자가 영구히 주문을 완료하지 못하고(자동 환불
            // 경로도 타지 않아 수동 확인 없이는 복구 불가) 발이 묶인다. 이 컬럼 도입 이후 생성되는
            // 결제는 TossController에서 항상 memberEmail을 채우므로 이 우회는 과거 데이터에만 적용된다.
            Payment existingPayment = paymentService.findByPaymentKeyOrNull(paymentKey);
            if (existingPayment != null && existingPayment.getMemberEmail() != null
                    && !member.getEmail().equals(existingPayment.getMemberEmail())) {
                throw new IllegalArgumentException("본인이 진행한 결제로만 주문을 생성할 수 있습니다.");
            }

            if (paymentService.claimForOrderCreation(paymentKey)) {
                claimedPayment = paymentService.getByPaymentKey(paymentKey);
            } else {
                // 선점 실패 — 이미 이 결제로 주문이 만들어져 있다면(재시도) 새로 만들지 않고
                // 원래 만들어진 주문을 그대로 돌려준다(진짜 멱등성). 아직 처리 중이거나
                // 이미 취소된 결제라면 명확한 안내와 함께 거부한다.
                Optional<Orders> existing = paymentService.findLinkedOrder(paymentKey);
                if (existing.isPresent() && existing.get().getMember().getId().equals(memberId)) {
                    return OrderResponseDto.from(existing.get());
                }
                // CONFIRM_UNKNOWN(토스 승인 API 응답을 못 받아 실제 승인 여부가 불확실한 상태,
                // TossController.confirmPayment 참고)은 claimForOrderCreation이 요구하는
                // CONFIRMED가 아니라서 이 분기로 떨어지는데, "이미 처리 중이거나 완료·취소된
                // 결제"라는 기존 안내는 이 경우엔 사실과 다르다 — 아무것도 처리 중이거나
                // 완료되지 않았고, 그냥 승인 자체가 재시도돼야 하는 상태다(교차검증에서
                // 발견). 재시도를 유도하는 더 정확한 안내로 구분한다.
                if (existingPayment != null && "CONFIRM_UNKNOWN".equals(existingPayment.getStatus())) {
                    throw new IllegalArgumentException(
                            "결제 승인 확인이 아직 끝나지 않았습니다. 잠시 후 다시 시도하거나, 계속되면 고객센터로 문의해주세요.");
                }
                throw new IllegalArgumentException("이미 처리 중이거나 완료·취소된 결제입니다. 잠시 후 다시 확인해주세요.");
            }
        }
        boolean paymentConfirmed = claimedPayment != null;
        // 결제 금액 검증은 클라이언트가 요청 본문에 실어 보낸 paidAmount가 아니라,
        // 결제 승인 시점에 서버가 이미 저장해 둔 진짜 승인 금액(Payment.amount)을 기준으로 한다.
        // (그렇지 않으면 실제로는 소액만 결제한 뒤 paidAmount만 크게 조작해 보내는 위변조가 가능함)
        // paymentKey가 없어(=결제를 거치지 않아) claimedPayment가 없는 경우 dto.getPaidAmount()를
        // 그대로 쓰면, 결제를 전혀 하지 않고도 paidAmount만 totalPrice와 맞춰 보내는 것만으로
        // 바로 PAID 처리가 가능했다(프런트는 이 조합을 쓰지 않지만 API를 직접 호출하면 가능했음).
        // 그래서 결제가 확인되지 않은 경우 클라이언트 값은 아예 무시하고 null로 취급 —
        // 이 경우 주문은 항상 PENDING(결제 없는 데모 주문)으로만 생성된다.
        Integer paidAmount = paymentConfirmed ? claimedPayment.getAmount() : null;

        Orders savedOrders;
        try {
            // 주문 엔티티 생성 (총액은 아래에서 계산 후 설정)
            Orders orders = Orders.builder()
                    .member(member)
                    .receiverName(dto.getReceiverName())
                    .receiverPhone(dto.getReceiverPhone())
                    .address(dto.getAddress())
                    .totalPrice(0)  //  BigDecimal.ZERO → 0 으로 변경
                    .build();

            // 주문 상품 목록 처리
            // subtotal: 세일 할인만 반영된(등급 할인 전) 합계 — 프론트(cartStore.totalPrice와
            // 동일)와 정확히 같은 기준으로, 최종 결제 금액 검증에만 쓴다. 등급 할인은 품목마다
            // 따로 반올림하지 않고 이 합계에 한 번만 반올림해서 적용한다(바로 아래 주석 참고).
            // 상품 가격에 이제 상한(1억원, ProductRequestDto 참고)이 있긴 하지만, 그 상한 자체가
            // 수량(최대 999, OrderRequestDto.OrderItemDto 참고)·품목 수(최대 100,
            // OrderRequestDto.Create.items 참고)와 결합했을 때의 int 오버플로를 전부 막아주진
            // 않는다(다른 방향에서 버그를 찾다가 발견 — 가격 상한만으로는 근본적인 안전장치가
            // 안 됨). 합계 자체를 long으로 누적해, 품목 하나하나의 곱셈이든 여러 품목의 합산이든
            // int 범위를 넘기는 순간에도 조용히 음수로 뒤집히는 대신 끝까지 정확한 값을 유지하게
            // 하고, 그 결과를 int로 좁히기 직전에 범위를 확인한다(아래 totalPrice 계산부 참고).
            long subtotal = 0;
            int gradeDiscount = getGradeDiscount(member.getGrade());

            for (OrderRequestDto.OrderItemDto itemDto : dto.getItems()) {
                // 상품 존재 여부 확인
                Product product = productRepository.findById(itemDto.getProductId())
                        .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 상품입니다."));

                // 관리자가 삭제(isActive=false) 처리한 상품은 재고가 남아있어도 주문할 수 없다.
                // ProductService.getProduct()는 상품 상세 페이지에서 이미 이 확인을 하는데,
                // 장바구니에 먼저 담아둔 뒤 그 상품이 삭제되면 장바구니/주문 생성 경로에는 같은
                // 확인이 없어 그대로 결제까지 완료될 수 있었다(교차검증에서 발견). 재고 차감
                // 직전에 확인해야, 이 확인과 차감 사이에 다른 요청이 끼어들 여지를 최소화한다.
                if (!product.getIsActive()) {
                    throw new IllegalArgumentException(product.getName() + "은(는) 더 이상 판매하지 않는 상품입니다.");
                }

                // 재고 확인 + 차감을 원자적 UPDATE 한 번으로 처리 (동시 주문으로 인한 오버셀 방지)
                int updated = productRepository.decreaseStockIfAvailable(product.getId(), itemDto.getQuantity());
                if (updated == 0) {
                    throw new IllegalArgumentException(product.getName() + "의 재고가 부족합니다.");
                }

                // 사이즈별로 재고를 관리하는 상품이면, 전체 재고와는 별개로 그 사이즈의 재고도
                // 같은 방식으로 확인+차감한다. 전체 재고만 확인하면 특정 사이즈가 품절이어도
                // 다른 사이즈에 재고가 남아있는 한(=전체 합계가 0이 아닌 한) 그 품절 사이즈
                // 주문이 그냥 통과해버렸다 — 화면에는 품절로 표시되는 사이즈인데 API를 직접
                // 호출하면 주문이 되는 문제였음. 이 확인이 실패하면 예외를 던져 이 메서드를
                // 감싼 트랜잭션 전체가 롤백되므로, 방금 위에서 차감한 전체 재고도 함께 원복된다.
                if (productSizeRepository.existsByProductId(product.getId())) {
                    String size = itemDto.getSize();
                    if (size == null || size.isBlank()) {
                        throw new IllegalArgumentException(product.getName() + "은(는) 사이즈를 선택해야 합니다.");
                    }
                    int sizeUpdated = productSizeRepository.decreaseStockIfAvailable(product.getId(), size, itemDto.getQuantity());
                    if (sizeUpdated == 0) {
                        // 재고가 진짜 부족한 것과, 애초에 그 이름의 사이즈가 이 상품에 없는 것(오래된
                        // 화면 캐시나 잘못된 값을 그대로 보낸 경우)을 구분해서 알려준다 — 둘 다
                        // "재고가 부족합니다"로 뭉뚱그리면, 사실은 사이즈명 자체가 안 맞는 문제인데
                        // 마치 품절인 것처럼 보여 원인 파악이 어려워진다.
                        if (productSizeRepository.existsByProductIdAndSize(product.getId(), size)) {
                            throw new IllegalArgumentException(product.getName() + "의 " + size + " 사이즈 재고가 부족합니다.");
                        }
                        throw new IllegalArgumentException(product.getName() + "에 존재하지 않는 사이즈입니다: " + size);
                    }
                }

                // 세일 할인 적용된 단가 계산 — CartResponseDto.from()이 장바구니 화면에 내려주는
                // 계산과 반드시 같은 결과를 내야 해서(프론트가 실제로 토스에 청구하는 금액은 이
                // 단가를 그대로 더해서 나옴) 복사해 어긋나지 않도록 PriceUtil로 공용화했다 —
                // 전에는 이 둘이 각자 다른 방식(반올림 vs 버림)을 써서, 할인율 적용 시 소수점이
                // .5 이상인 가격(예: 103원의 15% 할인 = 87.55원)에서 장바구니는 87원을 보여주고
                // 실제로 그 금액을 청구하는데 주문 생성은 88원을 기대해 "결제 금액과 주문 금액이
                // 일치하지 않습니다" 실패(이미 결제된 금액은 자동 환불)로 이어질 수 있었다.
                int saleUnitPrice = PriceUtil.applyDiscount(product.getPrice(), product.getDiscountRate());
                // saleUnitPrice * quantity를 int끼리 먼저 곱하면 subtotal에 더하기도 전에
                // 그 곱셈 자체에서 이미 int 범위를 넘겨 오버플로할 수 있어, PriceUtil.multiply()로
                // 곱셈 자체를 long 연산으로 만든다(CartResponseDto/OrderResponseDto/AdminService도
                // 전부 이 메서드 하나로 통일 — 교차검증에서 발견, 이 계산이 여러 곳에 따로
                // 복사돼 있어 한 곳을 고치고도 같은 패턴의 다른 호출부를 놓치는 일이 반복됐음).
                subtotal += PriceUtil.multiply(saleUnitPrice, itemDto.getQuantity());

                // 품목에 표시되는 단가 — 등급 할인도 여기 반영해서 보여준다(주문 내역 화면이
                // 품목별 소계를 따로 보여주지 않고 품목 가격만 보여주므로). 다만 이 값은 화면
                // 표시용일 뿐, 실제 결제 금액 검증·저장(아래 totalPrice)은 이 품목별로 반올림된
                // 값들의 합이 아니라 subtotal 기준 한 번의 반올림으로 별도 계산한다 — 품목이
                // 여러 개일 때 "품목마다 반올림 후 합산"과 "합산 후 한 번만 반올림"이 결과가
                // 달라질 수 있는데(예: 110원 x 3개, 5% 할인 → 전자는 315원, 후자는 313원),
                // 결제 화면(PaymentView.vue)은 항상 후자(합산 후 반올림) 방식으로 금액을
                // 계산해서 토스에 그 금액을 그대로 청구한다. 예전엔 여기서 전자 방식을 써서,
                // 등급 할인 적용 + 품목 2개 이상인 주문에서 실제 청구액과 서버가 기대하는
                // totalPrice가 몇 원 단위로 어긋나 "결제 금액과 주문 금액이 일치하지 않습니다"로
                // 주문 생성이 실패(이미 결제된 금액은 자동 환불)하는 사고로 이어질 수 있었다.
                int displayUnitPrice = saleUnitPrice;
                if (gradeDiscount > 0) {
                    displayUnitPrice = (int) Math.round(saleUnitPrice * (1 - gradeDiscount / 100.0));
                }

                OrderItem orderItem = OrderItem.builder()
                        .orders(orders)
                        .product(product)
                        .quantity(itemDto.getQuantity())
                        .unitPrice(displayUnitPrice)
                        .size(itemDto.getSize())
                        .build();

                orders.getOrderItems().add(orderItem);
            }

            // subtotal * gradeDiscount를 먼저 int끼리 곱하면(자바의 연산 순서상 /100.0 전에
            // 평가됨) 아주 큰 주문 금액에서 int 범위를 넘겨 조용히 오버플로할 수 있어, 곱하기
            // 전에 피연산자 하나를 double로 미리 바꿔 전체를 double 연산으로 만든다.
            // Math.round(double)는 이미 long을 반환하므로 gradeDiscountAmount도 subtotal과
            // 같이 끝까지 long으로 들고 간다.
            long gradeDiscountAmount = gradeDiscount > 0
                    ? Math.round((double) subtotal * gradeDiscount / 100.0) : 0;
            long totalPriceLong = subtotal - gradeDiscountAmount;
            // Orders.totalPrice 컬럼 자체가 Integer라 결국 int로 좁혀야 하는데, 그 전에 범위를
            // 먼저 확인한다 — 확인 없이 그냥 (int) 캐스팅하면 범위를 넘는 값이 조용히 음수
            // 등 엉뚱한 값으로 뒤집혀 저장될 수 있다(다른 방향에서 버그를 찾다가 발견). 여기
            // 도달했다는 건 상품 가격 상한(ProductRequestDto)만으로는 못 막은 조합(극단적인
            // 수량·품목 수가 겹친 경우 등)이 실제로 있었다는 뜻이라, 조용히 틀린 금액으로
            // 넘어가는 대신 바로 실패시켜 알아차릴 수 있게 한다.
            if (totalPriceLong > Integer.MAX_VALUE || totalPriceLong < Integer.MIN_VALUE) {
                throw new IllegalArgumentException("주문 금액이 너무 큽니다.");
            }
            int totalPrice = (int) totalPriceLong;
            orders.setTotalPrice(totalPrice);

            // 실제 결제 승인 금액(paidAmount)이 서버가 방금 계산한 진짜 주문 금액(totalPrice)과
            // 정확히 같은지 검증한다. (금액 위변조 방지 — 위에서 이미 클라이언트 값이 아니라
            // 서버에 저장된 Payment.amount로 대체됐으므로, 여기서는 그 값만 신뢰한다)
            if (paidAmount != null) {
                if (!paidAmount.equals(totalPrice)) {
                    throw new IllegalArgumentException(
                            "결제 금액과 주문 금액이 일치하지 않습니다. (결제: " + paidAmount + "원, 주문: " + totalPrice + "원)");
                }
                orders.setStatus("PAID");
                orders.setPaidAt(LocalDateTime.now());
            }

            // saveAndFlush로 즉시 INSERT를 실행해, DB 제약 위반 등의 실패가 트랜잭션 커밋
            // 시점까지 지연되지 않고 바로 이 try 블록 안에서(환불 로직이 잡을 수 있게) 드러나게 함
            savedOrders = orderRepository.saveAndFlush(orders);
        } catch (RuntimeException e) {
            // 이미 결제가 승인된 뒤였다면(재고 부족 등 어떤 이유로든) 주문을 만들지 못한 채
            // 카드만 결제된 상태로 남지 않도록 여기서 즉시 자동 환불한다.
            if (paymentConfirmed) {
                if (!(e instanceof IllegalArgumentException)) {
                    log.error("주문 생성 중 예기치 못한 오류 (paymentKey={})", paymentKey, e);
                }
                String detail = (e instanceof IllegalArgumentException) ? e.getMessage() : "일시적인 오류가 발생했습니다.";
                // refundAndMarkFailed 자체가 (아주 드물게, 예를 들어 그 트랜잭션의 커밋이 실패하는 등)
                // 또 예외를 던지더라도, 사용자에게는 최소한 "환불도 실패했으니 문의하라"는 안전한
                // 메시지가 반드시 나가야 한다 — 이 지점에서 원본 예외가 그대로 새어나가면 안 됨.
                boolean refunded;
                try {
                    refunded = paymentService.refundAndMarkFailed(paymentKey, e.getMessage());
                } catch (Exception refundError) {
                    log.error("환불 처리 자체가 실패함 (paymentKey={})", paymentKey, refundError);
                    refunded = false;
                }
                throw new IllegalArgumentException(refunded
                        ? "주문 처리 중 오류가 발생해 결제가 자동으로 취소되었습니다. (" + detail + ")"
                        : "주문 처리 중 오류가 발생했고 결제 자동 취소에도 실패했습니다. 고객센터로 문의해주세요. (" + detail + ")");
            }
            throw e;
        }

        OrderResponseDto result = OrderResponseDto.from(savedOrders);

        // 결제 연결/등급 재계산은 부가 처리일 뿐이므로, 여기서 실패하더라도 이미 정상 저장된
        // 주문 자체를 롤백시키거나(전체 트랜잭션 실패) 환불을 잘못 트리거해서는 안 된다.
        if (paymentConfirmed) {
            try {
                paymentService.markLinked(paymentKey, savedOrders);
            } catch (Exception e) {
                log.error("결제-주문 연결 실패 (paymentKey={}, orderId={}) — 주문 자체는 정상 생성됨",
                        paymentKey, savedOrders.getId(), e);
            }
        }

        try {
            // 누적 구매 금액 기반 등급 자동 업그레이드
            updateMemberGrade(member.getId());
        } catch (Exception e) {
            log.error("등급 자동 업그레이드 실패 (memberId={}, orderId={}) — 주문 자체는 정상 생성됨",
                    member.getId(), savedOrders.getId(), e);
        }

        return result;
    }

    // 등급별 할인율
    private int getGradeDiscount(String grade) {
        if (grade == null) return 0;
        return switch (grade.toUpperCase()) {
            case "SILVER" -> 5;
            case "GOLD" -> 8;
            case "VIP" -> 12;
            default -> 0;
        };
    }

    // 누적 구매 금액 계산 → 등급 자동 변경
    // Member 엔티티가 아니라 id만 받는다 — 교차검증에서 발견: 예전엔 호출자가 들고 있는 Member
    // 엔티티를 그대로 받아 등급 비교(newGrade.equals(member.getGrade()))에 그 스냅샷을 썼는데,
    // 그러면 호출자가 이 메서드를 부르기 전에 LAZY 연관관계로 들고 있던 미초기화 proxy를 미리
    // 강제로 초기화해둬야만 했다 — 그걸 깜빡하면(실제로 관리자 취소 경로에서 그랬음) detach된
    // proxy에 접근하면서 LazyInitializationException이 나고, 등급 재계산이 조용히 실패했다.
    // id만 받으면 그런 사전 조건이 전혀 필요 없고(아래에서 항상 DB로 직접 다시 읽어옴), 비교
    // 기준도 그 사이 다른 트랜잭션이 바꿔놨을 수 있는 호출자의 오래된 스냅샷이 아니라 지금
    // 막 잠궈서 읽은 최신 값이 된다.
    private void updateMemberGrade(Long memberId) {
        // 같은 회원이 거의 동시에 두 주문을 완료하면, 아래 totalSpent 계산이 서로의(아직 커밋
        // 안 된) 주문을 못 보고 각자 따로 진행돼 — 둘을 합치면 등급 상향 임계값을 넘는데도
        // 양쪽 다 상향을 건너뛸 수 있었다(교차검증에서 발견, 다음 주문에서 정정되긴 하지만
        // 그만큼 늦어짐). 이 회원 row를 먼저 잠궈서(PESSIMISTIC_WRITE) 두 번째 트랜잭션이
        // 첫 번째가 커밋할 때까지 기다리게 만들면, 그 다음 totalSpent를 다시 읽을 때는 이미
        // 첫 번째 주문이 반영된 값을 보게 된다.
        Member lockedMember = memberRepository.findByIdForUpdate(memberId).orElse(null);
        if (lockedMember == null) return; // 그 사이 회원이 삭제된 경우(현재는 하드 삭제 없음) 등 — 재계산할 대상 자체가 없음

        // 실제로 결제됐고, 그 뒤 취소/환불도 안 된 주문 금액만 합산한다.
        // - paidAt이 있어야 함: PENDING(결제 없는 데모 주문)은 애초에 결제 자체가 없으므로
        //   status만으로 걸러내면(예전엔 CANCELLED만 제외) 그 금액까지 누적 구매액에 들어가,
        //   실제로 한 푼도 안 낸 회원이 등급 할인 대상(SILVER/GOLD/VIP)이 될 수 있었다.
        // - status가 CANCELLED가 아니어야 함: 취소(cancelIfPaid/cancelIfNotCancelled)는
        //   status만 바꿀 뿐 paidAt은 그대로 남겨두므로, paidAt 조건만으로는 이미 전액 환불된
        //   주문(결제는 했지만 나중에 취소된 것)까지 계속 구매액으로 잡혀버린다 — 두 조건을
        //   모두 만족해야 "실제로 순수하게 결제된 채로 남아있는" 주문이다.
        int totalSpent = orderRepository.findByMemberIdOrderByCreatedAtDesc(memberId)
                .stream()
                .filter(o -> o.getPaidAt() != null && !"CANCELLED".equals(o.getStatus()))
                .mapToInt(Orders::getTotalPrice)
                .sum();

        String newGrade = GradeCalculator.fromTotalSpent(totalSpent);

        if (!newGrade.equals(lockedMember.getGrade())) {
            // 등급 비교는 바로 위에서 막 잠궈서 다시 읽은 lockedMember 기준이라 항상 최신이다.
            // 실제 저장은 이 lockedMember를 그대로 save(merge)하지 않고 grade 컬럼만 원자적으로
            // 갱신한다 — merge는 이 스냅샷의 모든 컬럼을 그대로 DB에 덮어써서, 이 메서드를 부르기
            // 전 다른 요청이 이 회원의 비밀번호/전화번호/주소 등을 바꿔 커밋했다면 그 변경을
            // 조용히 예전 값으로 되돌릴 수 있다(교차검증에서 발견). updateGradeIfNotManual의
            // WHERE절이 gradeManual=false까지 함께 확인하므로, 관리자가 MemberService.changeGrade()로
            // 등급을 수동 지정해둔 회원은 이 UPDATE가 조용히 0건 처리되어 자동 재계산이 적용되지
            // 않는다 — "관리자가 VIP로 올려줘도 다음 결제 한 번에 자동으로 되돌아간다"는 문제를
            // 막기 위함(교차검증에서 발견).
            memberRepository.updateGradeIfNotManual(memberId, newGrade);
        }
    }

    // cancelOrder(회원 본인 취소)/doUpdateOrderStatus(관리자 취소)/expireStalePendingOrder(방치된
    // PENDING 자동 만료) 모두 결제됐던(paidAt 존재) 주문을 취소할 때 호출한다. updateMemberGrade()는
    // 등급 상향만 다루는 게 아니라, 취소로 줄어든 totalSpent 기준으로 등급을 다시 계산해 "주문으로
    // 등급을 올린 뒤 그 주문만 취소"로 할인 등급을 영구히 유지하는 걸 막는다(다른 방향에서 버그를
    // 찾다가 발견 — 취소 경로 어디에서도 이 재계산이 호출되지 않아, 다음 주문을 하지 않는 한
    // 등급이 영원히 안 내려감). 주문 생성 때와 동일하게 실패해도 취소 자체는 그대로 성공시킨다
    // (등급 재계산은 부가 기능). 단, refundIfPaidByToss 바로 위 주석과 동일한 한계가 있다 —
    // updateMemberGrade() 내부의 findByIdForUpdate()가 진짜 DB/영속성 계층 예외(락 타임아웃,
    // 데드락 등)를 던지면 Hibernate가 이미 바깥 트랜잭션을 rollback-only로 표시해버린 뒤라, 이
    // try/catch로 잡아도 바깥 트랜잭션(취소 자체)의 커밋까지 막을 수는 없다 — 그런 드문 경우엔
    // 취소 자체도 실패로 응답되지만(재고 복구 등이 전부 원자적으로 롤백됨), 이 로그 메시지의
    // "취소 자체는 정상 처리됨"이라는 전제와는 달리 사용자에게는 실패로 보인다는 뜻.
    private void updateMemberGradeAfterCancellation(Long memberId, Long orderId) {
        try {
            updateMemberGrade(memberId);
        } catch (Exception e) {
            log.error("주문 취소 후 등급 재계산 실패 (memberId={}, orderId={}) — 취소 자체는 정상 처리됨",
                    memberId, orderId, e);
        }
    }

    // 내 주문 목록 조회 (일반회원)
    public List<OrderResponseDto> getMyOrders(Long memberId) {
        // 본인(또는 관리자)의 주문 목록만 조회 가능
        memberService.findSelfOrAdminMember(memberId);

        return orderRepository.findByMemberIdWithDetailsOrderByCreatedAtDesc(memberId)
                .stream()
                .map(OrderResponseDto::from)
                .collect(Collectors.toList());
    }

    // 주문 단건 조회
    public OrderResponseDto getOrder(Long orderId) {
        Orders orders = findSelfOrAdminOrder(orderId);
        return OrderResponseDto.from(orders);
    }

    // "주문 id로 대상을 찾되, 본인 것이거나 관리자일 때만 결과를 내어준다"를 한 번에 처리한다.
    // MemberService.findSelfOrAdminMember()와 같은 이유(존재 여부 열거 방지) — 대상을 먼저
    // 조회해서 없으면 400, 있는데 내 게 아니면 403을 따로 응답하면, 로그인만 한 상태로 남의
    // 주문 id를 넣어봤을 때 그 응답 차이만으로 유효한 주문 id를 하나씩 찾아낼 수 있었다.
    // DeliveryService도 같은 이유로 이 메서드를 그대로 재사용한다.
    public Orders findSelfOrAdminOrder(Long orderId) {
        Orders orders = orderRepository.findById(orderId).orElse(null);
        if (SecurityUtil.isAdmin()) {
            if (orders == null) {
                throw new IllegalArgumentException("존재하지 않는 주문입니다.");
            }
            return orders;
        }
        if (orders == null || !SecurityUtil.isSelf(orders.getMember().getEmail())) {
            throw new AccessDeniedException("본인의 정보만 접근할 수 있습니다.");
        }
        return orders;
    }

    // 주문 취소 (일반회원)
    // PAID 상태일 때만 취소 가능
    @Transactional
    public void cancelOrder(Long orderId) {
        Orders orders = findSelfOrAdminOrder(orderId);

        // PAID 상태가 아니면 취소 불가 (화면에 보여줄 안내용 사전 확인 — 실제로 "딱 한 번만
        // 취소되게" 보장하는 지점은 아래 cancelIfPaid의 WHERE절. 이 확인만 믿으면, 같은
        // 주문에 대한 취소 요청이 동시에 두 번 들어왔을 때 둘 다 통과해 재고를 두 번
        // 복구할 수 있음)
        if (!"PAID".equals(orders.getStatus())) {
            throw new IllegalArgumentException("취소할 수 없는 주문입니다.");
        }

        // status가 "PAID"였다고 해서 실제로 결제된 게 보장되진 않는다 — 관리자가
        // updateOrderStatus로 결제 없이도 상태만 "PAID"로 바꿔놓을 수 있고, 그 경로는 paidAt을
        // 세팅하지 않는다. 그래서 status 문자열이 아니라 paidAt이 실제로 찍혀있는지로 판단한다.
        // 아래 cancelIfPaid(벌크 UPDATE)가 영속성 컨텍스트를 비우기 전에, 지금 이미 로딩된
        // orders의 스칼라 값을 미리 읽어둔다(updateOrderStatus의 wasPaid와 동일한 이유).
        boolean wasPaid = orders.getPaidAt() != null;

        // member는 LAZY 연관관계라 getId()만으로는 초기화(DB 조회)가 일어나지 않지만(식별자는
        // 프록시 생성 시점부터 이미 알고 있음), 그 외 필드(grade 등)에 접근하려면 초기화가
        // 필요하다 — updateMemberGrade(Long)이 id만 받고 필요한 값은 그 안에서 다시 직접 읽어오게
        // 바꿔둔 이유도 이것이다(아래 updateMemberGrade 주석 참고 — 처음엔 Member 엔티티를 그대로
        // 넘겼다가, 관리자 취소 경로(doUpdateOrderStatus)에서 이 초기화를 깜빡해
        // LazyInitializationException으로 등급 재계산이 조용히 실패하는 걸 교차검증에서 발견).
        Long memberId = orders.getMember().getId();

        List<OrderItem> items = new ArrayList<>(orders.getOrderItems());

        int updated = orderRepository.cancelIfPaid(orderId);
        if (updated == 0) {
            // 그 사이 다른 요청이 먼저 취소를 처리한 것 — 중복 복구하지 않고 그대로 종료
            throw new IllegalArgumentException("취소할 수 없는 주문입니다.");
        }

        finishCancellation(orderId, memberId, wasPaid, items, "회원 요청에 의한 주문 취소");
    }

    // cancelOrder/doUpdateOrderStatus/expireStalePendingOrder 세 취소 경로가 공통으로 거쳐야
    // 하는 뒷정리(재고 복구 → 환불 시도 → wasPaid면 등급 재계산)를 한 곳에 모은다 — 이 세 단계를
    // 각 호출부에 따로 나열하면, 나중에 순서를 바꾸거나 단계를 하나 더 추가할 때 세 곳 모두
    // 똑같이 고쳐야 하고 하나라도 빠뜨리면 그 경로만 조용히 예전 동작으로 되돌아간다(교차검증에서
    // 발견 — 실제로 updateMemberGradeAfterCancellation 추가 당시 세 곳 중 한 곳을 먼저 빠뜨렸었음).
    private void finishCancellation(Long orderId, Long memberId, boolean wasPaid, List<OrderItem> items, String reason) {
        restoreStock(orderId, items);
        refundIfPaidByToss(orderId, wasPaid, reason);
        if (wasPaid) {
            updateMemberGradeAfterCancellation(memberId, orderId);
        }
    }

    // 실제 토스 결제로 대금을 받은 주문이었다면 취소 시 그 결제를 환불한다. 재고 복구까지 이미
    // 확정된 뒤에 호출해야 하며, 환불 API 호출 자체가 실패하더라도(네트워크 오류 등) 이미 정상
    // 처리된 주문 취소를 되돌리지 않는다 — PaymentService 쪽에 REFUND_FAILED로 남아 수동 확인
    // 대상이 될 뿐, 여기서 예외를 던져 취소 자체를 실패로 만들면 안 된다.
    // wasPaid: 취소되기 직전 이 주문에 실제로 결제(paidAt)가 있었는지 — PENDING(결제 없는 데모
    // 주문)이 취소되는 경우엔 애초에 연결된 결제가 없는 게 정상이라 구분이 필요함(PaymentService
    // 참고).
    // 실제 토스 환불 API 호출은 되돌릴 수 없는데, 이 메서드가 불리는 시점은 아직 주문 취소
    // 자체를 담은 바깥 트랜잭션이 커밋되기 전이다. 여기서 바로 실행하면 바깥 트랜잭션이 이후
    // 어떤 이유로든 커밋에 실패해 롤백될 경우 "주문은 그대로 PAID인데 환불은 이미 나간" 상태가
    // 생길 수 있어, 실제 호출은 바깥 트랜잭션이 커밋된 뒤(afterCommit)에만 하도록 등록해둔다.
    // 그 afterCommit 콜백은 순전히 메모리 안에서만 예약돼있는 것이라, 바깥 트랜잭션이 커밋된
    // 바로 그 직후 ~ 콜백이 실제로 실행되기 전 사이에 프로세스가 죽으면(배포 재시작, OOM 등)
    // 이 콜백 자체가 통째로 사라져 "환불해야 하는데 그 사실 자체가 어디에도 안 남는" 상황이
    // 생길 수 있다. 그래서 실제 환불 시도 전에, 주문 취소를 커밋하는 바로 그 트랜잭션 안에서
    // 먼저 연결된 결제를 "환불 대기중"으로 표시해 커밋해둔다 — 최악의 경우(콜백 자체가 못
    // 돌아도) 이 상태가 DB에 남아있어 나중에라도 찾아 수동으로 처리할 수 있다.
    // paymentService.refundForCancellation 자체는 @Async라 이 메서드는(그리고 이걸 부른
    // cancelOrder/updateOrderStatus도) 토스 API 응답을 기다리지 않고 바로 반환된다 — 실제
    // 환불 시도는 별도 스레드에서 이어서 처리됨(PaymentService 참고).
    private void refundIfPaidByToss(Long orderId, boolean wasPaid, String reason) {
        // 결제 없이 생성된 데모 주문(PENDING) 취소는 애초에 환불할 것도, 대기중으로 표시해둘
        // 것도 없다 — 커밋 후 별도 트랜잭션을 여는 콜백 자체를 등록하지 않아 그 오버헤드도 없앤다.
        if (!wasPaid) return;

        // 이 표시는 취소를 담은 바로 그 트랜잭션 안에서 함께 커밋되어야만 의미가 있다(그래야
        // "환불 필요"라는 사실이 취소와 원자적으로 함께 남는다) — 그래서 REQUIRES_NEW로 분리할
        // 수 없다. 이 try/catch는 애플리케이션 코드에서 던진 예외가 이 메서드 밖으로 새는 것만
        // 막을 뿐, 진짜 DB/영속성 계층 예외(커넥션 끊김, 데드락 등)라면 Hibernate가 이미 그
        // 트랜잭션을 rollback-only로 표시해버린 뒤라 여기서 잡아도 바깥 트랜잭션(취소 자체)의
        // 커밋 실패까지 막을 수는 없다 — 이런 경우 취소 자체가 실패로 응답되지만, 재고 복구나
        // 취소 상태 없이 전부 원자적으로 롤백되므로 어중간한 상태 없이 안전하게 실패하고, 사용자는
        // 다시 취소를 시도하면 된다. PaymentService의 markLinked와 동일한 종류의, 받아들인 한계.
        try {
            int marked = paymentService.markRefundPendingForOrder(orderId);
            if (marked == 0) {
                // wasPaid인데 연결된 결제가 하나도 없음 — 주문 생성 시 markLinked가 드물게
                // 실패해 결제-주문 연결이 아예 안 남아있던 경우(OrderService.createOrder 주석
                // 참고). 실제로는 결제가 됐는데 자동으로 환불할 방법이 없는 상황이므로 여기서
                // 바로 알린다(뒤이은 refundForCancellation은 이 경우 할 일이 없어 조용히 끝남).
                log.error("결제 완료 상태였던 주문이 취소됐는데 연결된 결제 기록을 찾지 못함 — " +
                        "수동으로 토스 결제 내역을 확인해 환불이 필요합니다 (orderId={})", orderId);
            }
        } catch (Exception e) {
            log.error("환불 대기중 표시 실패 (orderId={})", orderId, e);
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                // paymentService.refundForCancellation은 @Async라 정상적인 경우 즉시 반환되지만,
                // 스레드풀이 꽉 차 작업 자체를 받아주지 못하면(TaskRejectedException) 그 예외는
                // 비동기로 처리되지 않고 이 자리에서 바로 던져진다. afterCommit에서 던진 예외는
                // 트랜잭션이 이미 커밋된 뒤에도 그대로 컨트롤러까지 새어나가(스프링이 커밋 자체는
                // 취소하지 않음) "주문 취소는 이미 성공했는데 응답은 500"이라는 앞뒤가 안 맞는
                // 결과를 만든다 — 그래서 여기서 반드시 잡아야 한다.
                try {
                    paymentService.refundForCancellation(orderId, reason);
                } catch (Exception e) {
                    log.error("환불 작업 등록 실패 (orderId={}) — 환불 대기중 상태로 남아있어 수동 확인 필요", orderId, e);
                }
            }
        });
    }

    // 취소된 주문의 상품별 재고를 원자적으로 복구한다. 조회 후 다시 쓰는 방식이면 같은
    // 상품이 포함된 두 주문이 동시에 취소될 때 한쪽 복구분이 유실될 수 있어(재고 차감
    // 오버셀 방지와 동일한 이유) increaseStock(원자적 UPDATE)으로 처리한다.
    private void restoreStock(Long orderId, List<OrderItem> items) {
        for (OrderItem item : items) {
            int affected = productRepository.increaseStock(item.getProduct().getId(), item.getQuantity());
            if (affected == 0) {
                // 복구 대상 상품을 못 찾은 경우(현재는 상품을 하드 삭제하지 않아 일어날 수
                // 없지만) 일부 상품만 복구되고 주문은 취소된 채로 남는 반쪽짜리 상태를
                // 만들지 않기 위해, 조용히 넘어가지 않고 던져서 취소 자체를 롤백시킨다.
                throw new IllegalStateException(
                        "재고 복구 대상 상품을 찾지 못했습니다 (orderId=" + orderId + ", productId=" + item.getProduct().getId() + ")");
            }

            // 주문 당시 사이즈가 기록돼있으면(=사이즈별 재고를 관리하는 상품에서 주문한 것)
            // 그 사이즈 재고도 함께 복구한다. 영향받은 행이 0이어도(그 사이 관리자가 그
            // 사이즈를 삭제했거나 상품을 사이즈 미관리로 바꾼 경우) 오류로 취급하지 않는다 —
            // 전체 재고는 이미 위에서 정상 복구됐으므로, 복구할 사이즈 행이 없는 것뿐 주문
            // 취소 자체가 실패할 이유는 아니다.
            if (item.getSize() != null && !item.getSize().isBlank()) {
                int sizeAffected = productSizeRepository.increaseStock(
                        item.getProduct().getId(), item.getSize(), item.getQuantity());
                if (sizeAffected == 0) {
                    // 위 전체 재고 복구와 달리 이건 취소 자체를 실패시키지 않는다(정상적으로
                    // 있을 수 있는 상황이라 — 주석 참고). 대신 나중에 Product.stock과
                    // ProductSize 합계가 왜 안 맞는지 추적할 수 있도록 로그는 남긴다.
                    log.warn("주문 취소 시 사이즈별 재고 복구 대상을 찾지 못함 — 전체 재고만 복구됨 " +
                            "(orderId={}, productId={}, size={})", orderId, item.getProduct().getId(), item.getSize());
                }
            }
        }
    }

    // 관리자 - 전체 주문 목록 조회. 회원목록과 같은 이유로 페이지네이션 적용(교차검증에서
    // 발견 — 관리자 화면 전체에 공통된 문제). orderItems를 JOIN FETCH하는 쿼리에 Pageable을
    // 바로 못 붙이는 이유는 OrderRepository.findAllIdsOrderByCreatedAtDesc 주석 참고 —
    // id만 먼저 페이지네이션하고 그 id들로 상세를 다시 조회하는 2단계 방식을 쓴다.
    public Page<OrderResponseDto> getAllOrders(Pageable pageable) {
        SecurityUtil.requireAdmin();
        // 정렬 기준은 createdAt DESC로 고정이라(findAllIdsOrderByCreatedAtDesc 참고),
        // 호출부가 다른 sort를 넘겨도 그대로 무시한다 — 그 sort를 pageable에 남겨서 그대로
        // PageImpl에 넘기면, 응답 메타데이터(pageable.sort)는 요청받은 sort라고 거짓으로
        // 알리는데 content는 실제로 createdAt DESC로만 오는 불일치가 생긴다(교차검증에서 발견).
        Pageable pageOnly = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
        Page<Long> idPage = orderRepository.findAllIdsOrderByCreatedAtDesc(pageOnly);
        List<Orders> orders = orderRepository.findAllWithDetailsByIdIn(idPage.getContent());
        // IN절 결과는 id 목록 순서를 보장하지 않으므로, idPage가 이미 정한 순서(createdAt DESC)로 다시 정렬.
        orders.sort((a, b) -> b.getCreatedAt().compareTo(a.getCreatedAt()));
        List<OrderResponseDto> dtos = orders.stream().map(OrderResponseDto::from).collect(Collectors.toList());
        return new PageImpl<>(dtos, pageOnly, idPage.getTotalElements());
    }

    private static final java.util.Set<String> VALID_ORDER_STATUSES = java.util.Set.of(
            "PENDING", "PAID", "PREPARING", "SHIPPED", "DELIVERED", "CANCELLED");

    // Delivery.status가 바뀔 때 Orders.status를 어떤 값으로 맞출지 — DeliveryService.
    // updateDelivery()가 호출한다(DeliveryService.createDelivery()는 등록 시 기본값이 READY라
    // 이 동기화를 아예 호출하지 않는다 — 등록만으로 PAID→PREPARING까지 밀리면 아직 발송 전인
    // 주문의 회원 본인취소(cancelOrder, status=="PAID"만 허용)가 막혀버리는 회귀가 있었음,
    // 교차검증에서 발견). updateDelivery()에서는 READY도 매핑해둬야 한다 — 관리자가 실수로
    // DELIVERED까지 찍었다가 READY로 되돌리는 정정도 지원되는데(DeliveryService의 shippedAt/
    // deliveredAt 되돌림 로직 참고), 그때 주문 상태는 그대로 DELIVERED에 멈춰있으면 안 된다
    // (교차검증에서 발견). IN_TRANSIT과 OUT_FOR_DELIVERY는 둘 다 SHIPPED로 묶는다 —
    // Orders.status는 배송의 세부 진행 단계를 구분할 만큼 세분화돼 있지 않고(SHIPPED 하나뿐),
    // 고객 입장에선 어차피 둘 다 "배송 중"이다.
    private static final java.util.Map<String, String> DELIVERY_TO_ORDER_STATUS = java.util.Map.of(
            "READY", "PREPARING",
            "IN_TRANSIT", "SHIPPED",
            "OUT_FOR_DELIVERY", "SHIPPED",
            "DELIVERED", "DELIVERED");

    // DeliveryService.updateDelivery()가 배송 상태를 바꾼 뒤 호출 — 지금까지 주문 상태와
    // 배송 상태가 서로 완전히 독립돼 있어서, 배송 패널에서 배송완료까지 처리해도 주문목록엔
    // 그 이전 상태가 계속 보이는 불일치가 있었다(다른 방향에서 버그를 찾다가 발견). 매핑에
    // 없는 배송 상태는 그냥 무시한다. updateStatusIfPaidOrFurther를 써서 CANCELLED뿐 아니라
    // PENDING(결제 안 된 데모 주문)도 건드리지 않는다 — 배송 정보는 결제된 주문에만 등록되는
    // 게 정상이지만, 그 전제가 깨진 경우에도(교차검증에서 발견) 이 동기화가 결제 없이 생성된
    // 주문을 실수로 PREPARING/SHIPPED/DELIVERED로 밀어버리지 않도록 막는다.
    @Transactional
    public void syncStatusFromDelivery(Long orderId, String deliveryStatus) {
        String mapped = DELIVERY_TO_ORDER_STATUS.get(deliveryStatus);
        if (mapped != null) {
            orderRepository.updateStatusIfPaidOrFurther(orderId, mapped);
        }
    }

    // 관리자 - 주문 상태 변경
    @Transactional
    public OrderResponseDto updateOrderStatus(Long orderId, OrderRequestDto.UpdateStatus dto) {
        SecurityUtil.requireAdmin();
        Orders orders = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 주문입니다."));
        return doUpdateOrderStatus(orders, dto);
    }

    // OrderExpiryScheduler가 참조하는 만료 기준(시간) — 스케줄러 자신의 조회(findIdsByStatus...)와
    // 바로 아래 expireStalePendingOrder의 자체 재확인이 서로 다른 값을 쓰면 안 되므로 한 곳에만 둔다.
    public static final long EXPIRY_HOURS = 24;

    // 방치된 PENDING 데모 주문을 자동 만료시키는 배치(OrderExpiryScheduler)가 호출하는 경로 —
    // 배치는 스케줄러 스레드에서 돌아 인증된 SecurityContext가 없으므로 updateOrderStatus의
    // requireAdmin()을 거치면 항상 403으로 실패한다(교차검증에서 발견 — 관리자 메서드에
    // 서비스단 검증을 추가하며 생긴 회귀). admin 검사를 건너뛰는 대신, "PENDING이고 cutoff보다
    // 오래됨"이라는 조건을 findById로 미리 읽어서가 아니라 cancelIfStalePending의 원자적
    // UPDATE WHERE절 자체에 못박아, 설령 이 메서드가 다른 곳에서 호출되더라도 그 조건을 만족
    // 하는 주문 취소 이상의 일은 할 수 없게 만든다. 처음엔 findById로 미리 확인만 하고 실제
    // 취소는 doUpdateOrderStatus의 느슨한 cancelIfNotCancelled로 처리했는데, 그 확인과 취소가
    // 서로 다른 두 DB 호출이라 그 사이(검사 후 행동 사이의 시간차)에 실제로 결제가 확정돼
    // PAID로 바뀐 주문까지 취소되고 환불까지 나갈 수 있는 레이스가 있었다(교차검증에서 재발견).
    @Transactional
    public OrderResponseDto expireStalePendingOrder(Long orderId) {
        Orders orders = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 주문입니다."));
        List<OrderItem> items = new ArrayList<>(orders.getOrderItems());
        // status가 PENDING이라고 해서 paidAt이 항상 비어있다고 믿으면 안 된다 — 정상 플로우에서는
        // 맞지만, 관리자가 updateOrderStatus로 이미 PAID였던 주문의 status를 PENDING으로 직접
        // 되돌리는 것도(updateStatusIfNotCancelled는 status만 바꿀 뿐 paidAt은 그대로 둠) 막혀있지
        // 않다. 그런 주문이 생성된 지 오래됐다면 이 배치가 그걸 "방치된 PENDING"으로 잘못 집어서
        // 취소할 수 있는데, 그때 결제가 실제로 됐었다는 사실(paidAt)을 무시하고 환불을 건너뛰면
        // 돈은 그대로 받은 채 주문만 사라지는 사고가 난다(교차검증에서 발견) — 아래 원자적
        // UPDATE 전에 미리 읽어둔 이 값으로 정확히 판단한다.
        boolean wasPaid = orders.getPaidAt() != null;
        // cancelOrder()/doUpdateOrderStatus()와 동일한 이유 — wasPaid인 주문이면 이 취소로도
        // 등급을 재계산해야 한다(교차검증에서 발견 — 이 경로만 빠져있었음. 관리자가 PAID 주문을
        // PENDING으로 되돌려놓고 방치하면 이 배치가 집어 취소하는데, 그때도 등급 할인이 영구히
        // 남을 수 있는 건 다른 두 취소 경로와 똑같은 문제).
        Long memberId = orders.getMember().getId();

        LocalDateTime cutoff = LocalDateTime.now().minusHours(EXPIRY_HOURS);
        int updated = orderRepository.cancelIfStalePending(orderId, cutoff);
        if (updated == 0) {
            throw new IllegalArgumentException("아직 만료 대상이 아닌 주문입니다.");
        }
        finishCancellation(orderId, memberId, wasPaid, items, "방치된 PENDING 주문 자동 만료");

        Orders fresh = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 주문입니다."));
        return OrderResponseDto.from(fresh);
    }

    private OrderResponseDto doUpdateOrderStatus(Orders orders, OrderRequestDto.UpdateStatus dto) {
        if (!VALID_ORDER_STATUSES.contains(dto.getStatus())) {
            throw new IllegalArgumentException("올바르지 않은 주문 상태입니다.");
        }

        Long orderId = orders.getId();

        if ("CANCELLED".equals(dto.getStatus())) {
            // 이미 배송완료(DELIVERED)된 주문은 반품/배송비 차감 같은 별도 절차 없이 그대로
            // 전액환불+재고복구가 자동 실행되는 것을 막는다(다른 방향에서 버그를 찾다가 발견한
            // 정책 공백 — 사용자 확인 후 "DELIVERED는 취소 자체를 막는다"로 결정). 여기서
            // 먼저 명확한 메시지로 막고, orderRepository.cancelIfNotCancelled의 WHERE절에도
            // 같은 조건을 넣어 그 사이의 TOCTOU까지 방어한다.
            if ("DELIVERED".equals(orders.getStatus())) {
                throw new IllegalArgumentException("배송 완료된 주문은 취소할 수 없습니다. 반품/환불 절차를 이용해주세요.");
            }
            // 재고는 주문 생성 시점에 이미 차감돼 있으므로, 취소가 아니던 주문이 취소로
            // 바뀔 때(회원 본인 취소 cancelOrder()와 동일하게) 재고를 복구해야 함.
            // CANCELLED로의 전이 자체를 원자적 조건부 UPDATE로 처리해서, 같은 주문에 대한
            // 상태변경 요청이 동시에 여러 번 들어와도(관리자 이중클릭, 회원 취소와 겹침 등)
            // 실제로 전이시킨 단 하나의 요청만 재고를 복구하도록 한다.
            List<OrderItem> items = new ArrayList<>(orders.getOrderItems());
            // 원자적 UPDATE(cancelIfNotCancelled)로 실제 상태를 바꾸기 전, 이 주문이 결제된 적이
            // 있었는지를 미리 기억해둔다. 현재 status가 "PAID"인지가 아니라 paidAt이 찍혀있는지로
            // 판단해야 한다 — PAID 이후 PREPARING/SHIPPED 등으로 더 진행된 주문을 관리자가 취소할
            // 수도 있는데, 그 경우 현재 status는 더 이상 "PAID"가 아니지만 결제는 분명히 됐던
            // 것이므로 여전히 환불 대상이다. PENDING(결제 없는 데모 주문)만 paidAt이 비어있다.
            boolean wasPaid = orders.getPaidAt() != null;
            // cancelOrder()와 동일한 이유로 id만 미리 꺼내둔다 — 이 관리자 경로는 findSelfOrAdminOrder가
            // member를 전혀 들여다보지 않아(본인 확인 자체를 건너뜀) 여기 도달한 orders.getMember()가
            // 아예 한 번도 초기화되지 않은 LAZY 프록시인 경우가 더 흔한데, getId()는 식별자가 이미
            // 프록시에 들어있어 초기화(DB 조회) 없이도 안전하게 읽을 수 있다.
            Long memberId = orders.getMember().getId();
            int updated = orderRepository.cancelIfNotCancelled(orderId);
            if (updated > 0) {
                finishCancellation(orderId, memberId, wasPaid, items, "관리자에 의한 주문 취소");
            }
        } else {
            // 이 전이도 CANCELLED가 아닌 주문에서만 원자적으로 적용한다 — 그렇지 않으면
            // 회원이 막 취소해서 재고까지 복구된 주문을, 관리자의 다른 상태변경 요청이
            // 거의 동시에 덮어써서 "재고는 복구됐는데 주문은 취소 아님"으로 남을 수 있다.
            orderRepository.updateStatusIfNotCancelled(orderId, dto.getStatus());
        }

        // 위에서 원자적 UPDATE를 거쳤을 수 있어(영속성 컨텍스트가 비워짐) 최신 상태를
        // 다시 조회해서 응답한다 — 응답 조립을 "컨텍스트가 비워지기 전"에 해둬야 하는
        // 순서 의존적인 코드로 만들지 않기 위한 것 (실제로 그 순서를 놓쳐서
        // LazyInitializationException이 나는 걸 겪은 뒤 이 방식으로 정리함).
        Orders fresh = orderRepository.findById(orderId)
                .orElseThrow(() -> new IllegalArgumentException("존재하지 않는 주문입니다."));
        return OrderResponseDto.from(fresh);
    }
}