package com.shopmcp.product.service;

import com.shopmcp.product.dto.response.WishlistItemResponse;

public record WishlistEntry(WishlistItemResponse item, boolean created) {
}
