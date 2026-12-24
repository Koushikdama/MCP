package com.shopmcp.order.controller;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.order.client.UserClient;
import com.shopmcp.order.mapper.FulfilmentMapper;
import com.shopmcp.order.mapper.OrderMapper;
import com.shopmcp.order.service.CheckoutService;
import com.shopmcp.order.service.CouponService;
import com.shopmcp.order.service.DashboardService;
import com.shopmcp.order.service.FulfilmentService;
import com.shopmcp.order.service.OrderCancellationService;
import com.shopmcp.order.service.OrderQueryService;
import com.shopmcp.order.service.PaymentOrchestrationService;
import com.shopmcp.order.service.PayoutService;
import com.shopmcp.order.service.ReturnService;
import com.shopmcp.order.service.SupportQueryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(properties = {"shopmcp.scheduling.enabled=false", "shopmcp.firebase.project-id=demo-order-test"})
@AutoConfigureWebTestClient
abstract class ControllerTestBase {

    static final OrderMapper ORDER_MAPPER = new OrderMapper();
    static final FulfilmentMapper FULFILMENT_MAPPER = new FulfilmentMapper(ORDER_MAPPER);

    @Autowired
    WebTestClient webTestClient;

    @MockitoBean
    Firestore firestore;

    @MockitoBean
    CheckoutService checkoutService;

    @MockitoBean
    PaymentOrchestrationService paymentService;

    @MockitoBean
    OrderQueryService queryService;

    @MockitoBean
    OrderCancellationService cancellationService;

    @MockitoBean
    FulfilmentService fulfilmentService;

    @MockitoBean
    DashboardService dashboardService;

    @MockitoBean
    CouponService couponService;

    @MockitoBean
    ReturnService returnService;

    @MockitoBean
    SupportQueryService supportQueryService;

    @MockitoBean
    PayoutService payoutService;

    @MockitoBean
    UserClient userClient;
}
