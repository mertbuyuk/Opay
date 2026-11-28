package com.opay.orderservices.service;

import com.opay.orderservices.Mapper.OrderMapper;
import com.opay.orderservices.dto.CreateOrderRequest;
import com.opay.orderservices.dto.OrderItemRequest;
import com.opay.orderservices.dto.OrderResponse;
import com.opay.orderservices.exception.OrderNotFoundException;
import com.opay.orderservices.messaging.OrderCreatedApplicationEvent;
import com.opay.orderservices.messaging.OrderEventPublisher;
import com.opay.orderservices.model.Order;
import com.opay.orderservices.model.OrderItem;
import com.opay.orderservices.repository.OrderRepository;
import com.opay.CurrentMerchant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Phase 6: who may create, read and list which orders. Plain Mockito, no Spring context. */
class OrderServiceTenancyTest {

    private static final UUID MERCHANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID MERCHANT_B = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private OrderRepository orderRepository;
    private OrderMapper orderMapper;
    private OrderEventPublisher orderEventPublisher;
    private OrderService orderService;

    @BeforeEach
    void setUp() {
        orderRepository = mock(OrderRepository.class);
        orderMapper = mock(OrderMapper.class);
        orderEventPublisher = mock(OrderEventPublisher.class);
        orderService = new OrderService(orderRepository, orderMapper, orderEventPublisher, new CurrentMerchant());
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static void loginAs(String role, UUID merchantId) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("sub", "user-1");
        if (merchantId != null) {
            claims.put("merchant_id", merchantId.toString());
        }
        Jwt jwt = new Jwt("token", Instant.now(), Instant.now().plusSeconds(60), Map.of("alg", "none"), claims);
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private static Order orderOf(UUID merchantId) {
        return Order.builder().merchantId(merchantId).build();
    }

    private static CreateOrderRequest requestFor(UUID merchantId) {
        OrderItemRequest item = new OrderItemRequest("SKU-1", 2, new BigDecimal("10.00"));
        return new CreateOrderRequest(merchantId, List.of(item));
    }

    private void stubCreateMappings() {
        when(orderMapper.toOrderItem(any())).thenAnswer(inv -> {
            OrderItemRequest r = inv.getArgument(0);
            return OrderItem.builder().sku(r.getSku()).quantity(r.getQuantity()).unitPrice(r.getUnitPrice()).build();
        });
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(orderMapper.toOrderResponse(any(Order.class))).thenReturn(mock(OrderResponse.class));
    }

    // ---- create ----

    @Test
    void merchantCreatesOrderForOwnMerchantEvenWhenBodyHasNoMerchantId() {
        loginAs("MERCHANT", MERCHANT_A);
        stubCreateMappings();

        orderService.createOrder(requestFor(null));

        ArgumentCaptor<Order> saved = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).save(saved.capture());
        assertThat(saved.getValue().getMerchantId()).isEqualTo(MERCHANT_A);
        // Publisher'a giden olayin merchantId'si token'daki merchant olmali.
        ArgumentCaptor<OrderCreatedApplicationEvent> olay = ArgumentCaptor.forClass(OrderCreatedApplicationEvent.class);
        verify(orderEventPublisher).publishOrderCreated(olay.capture());
        assertThat(olay.getValue().merchantId()).isEqualTo(MERCHANT_A);
    }

    @Test
    void merchantCannotCreateOrderForAnotherMerchant() {
        loginAs("MERCHANT", MERCHANT_A);

        assertThatThrownBy(() -> orderService.createOrder(requestFor(MERCHANT_B)))
                .isInstanceOf(AccessDeniedException.class);

        verify(orderRepository, never()).save(any());
        verify(orderEventPublisher, never()).publishOrderCreated(any());
    }

    @Test
    void adminCreatesOrderForTheNamedMerchant() {
        loginAs("ADMIN", null);
        stubCreateMappings();

        orderService.createOrder(requestFor(MERCHANT_B));

        ArgumentCaptor<Order> saved = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository).save(saved.capture());
        assertThat(saved.getValue().getMerchantId()).isEqualTo(MERCHANT_B);
    }

    // ---- read one ----

    @Test
    void merchantReadsOwnOrder() {
        loginAs("MERCHANT", MERCHANT_A);
        UUID id = UUID.randomUUID();
        Order order = orderOf(MERCHANT_A);
        OrderResponse response = mock(OrderResponse.class);
        when(orderRepository.findById(id)).thenReturn(java.util.Optional.of(order));
        when(orderMapper.toOrderResponse(order)).thenReturn(response);

        assertThat(orderService.getOrder(id)).isSameAs(response);
    }

    @Test
    void anotherMerchantsOrderLooksLikeItDoesNotExist() {
        loginAs("MERCHANT", MERCHANT_A);
        UUID id = UUID.randomUUID();
        when(orderRepository.findById(id)).thenReturn(java.util.Optional.of(orderOf(MERCHANT_B)));

        assertThatThrownBy(() -> orderService.getOrder(id)).isInstanceOf(OrderNotFoundException.class);
        verify(orderMapper, never()).toOrderResponse(any(Order.class));
    }

    @Test
    void adminReadsAnyOrder() {
        loginAs("ADMIN", null);
        UUID id = UUID.randomUUID();
        Order order = orderOf(MERCHANT_B);
        when(orderRepository.findById(id)).thenReturn(java.util.Optional.of(order));
        when(orderMapper.toOrderResponse(order)).thenReturn(mock(OrderResponse.class));

        assertThat(orderService.getOrder(id)).isNotNull();
    }

    // ---- list ----

    @Test
    void merchantListIsAlwaysLimitedToOwnOrders() {
        loginAs("MERCHANT", MERCHANT_A);
        var pageable = PageRequest.of(0, 20);
        when(orderRepository.findByMerchantId(MERCHANT_A, pageable)).thenReturn(new PageImpl<>(List.of()));

        orderService.listOrders(null, pageable);

        verify(orderRepository).findByMerchantId(MERCHANT_A, pageable);
        verify(orderRepository, never()).findAll(any(org.springframework.data.domain.Pageable.class));
    }

    @Test
    void merchantCannotListAnotherMerchantsOrders() {
        loginAs("MERCHANT", MERCHANT_A);

        assertThatThrownBy(() -> orderService.listOrders(MERCHANT_B, PageRequest.of(0, 20)))
                .isInstanceOf(AccessDeniedException.class);
        Mockito.verifyNoInteractions(orderRepository);
    }

    @Test
    void adminWithoutFilterSeesAllOrders() {
        loginAs("ADMIN", null);
        var pageable = PageRequest.of(0, 20);
        when(orderRepository.findAll(pageable)).thenReturn(new PageImpl<>(List.of()));

        orderService.listOrders(null, pageable);

        verify(orderRepository).findAll(pageable);
    }

    @Test
    void adminWithFilterSeesOneMerchant() {
        loginAs("ADMIN", null);
        var pageable = PageRequest.of(0, 20);
        when(orderRepository.findByMerchantId(MERCHANT_B, pageable)).thenReturn(new PageImpl<>(List.of()));

        orderService.listOrders(MERCHANT_B, pageable);

        verify(orderRepository).findByMerchantId(MERCHANT_B, pageable);
    }
}
