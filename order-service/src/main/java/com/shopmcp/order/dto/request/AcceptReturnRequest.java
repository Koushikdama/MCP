package com.shopmcp.order.dto.request;

import jakarta.validation.constraints.Size;

public record AcceptReturnRequest(Boolean restock, @Size(max = 500) String note) {

    public AcceptReturnRequest {
        restock = restock == null || restock;
    }
}
