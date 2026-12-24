package com.shopmcp.vendor.exception;

public class OwnStoreApprovalException extends VendorException {

    public OwnStoreApprovalException() {
        super(VendorErrorCode.CANNOT_APPROVE_OWN_STORE,
                "You cannot approve or reactivate your own store. Ask another admin.");
    }
}
