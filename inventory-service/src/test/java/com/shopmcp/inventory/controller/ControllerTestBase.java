package com.shopmcp.inventory.controller;

import com.google.cloud.firestore.Firestore;
import com.shopmcp.inventory.service.InventoryService;
import com.shopmcp.inventory.service.ReservationService;
import com.shopmcp.inventory.service.StockMovementService;
import com.shopmcp.inventory.service.StockReturnService;
import com.shopmcp.inventory.service.StoreContextService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;

@SpringBootTest(properties = "shopmcp.inventory.expiry.enabled=false")
@AutoConfigureWebTestClient
abstract class ControllerTestBase {

    @Autowired
    WebTestClient webTestClient;

    @MockitoBean
    Firestore firestore;

    @MockitoBean
    InventoryService inventoryService;

    @MockitoBean
    StockMovementService stockMovementService;

    @MockitoBean
    StoreContextService storeContextService;

    @MockitoBean
    ReservationService reservationService;

    @MockitoBean
    StockReturnService stockReturnService;
}
