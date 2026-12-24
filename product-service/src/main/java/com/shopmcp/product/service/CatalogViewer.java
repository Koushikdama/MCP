package com.shopmcp.product.service;

public record CatalogViewer(boolean seesEverything, String ownVendorId) {

    private static final CatalogViewer PUBLIC_ONLY = new CatalogViewer(false, null);
    private static final CatalogViewer EVERYTHING = new CatalogViewer(true, null);

    public static CatalogViewer publicOnly() {
        return PUBLIC_ONLY;
    }

    public static CatalogViewer everything() {
        return EVERYTHING;
    }

    public static CatalogViewer owner(String vendorId) {
        return new CatalogViewer(false, vendorId);
    }

    public String hiddenVendorId() {
        return seesEverything ? null : ownVendorId;
    }

    public CatalogView viewOf(String vendorId) {
        return CatalogView.of(seesEverything || (ownVendorId != null && ownVendorId.equals(vendorId)));
    }
}
