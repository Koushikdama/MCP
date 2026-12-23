package com.shopmcp.user.client.dto;

public record NewIdentity(String uid, String email, String password, String displayName, boolean emailVerified) {

    public static NewIdentity withPassword(String uid, String email, String password, String displayName,
                                           boolean emailVerified) {
        return new NewIdentity(uid, email, password, displayName, emailVerified);
    }

    public static NewIdentity federated(String uid, String email, String displayName) {
        return new NewIdentity(uid, email, null, displayName, true);
    }

    public boolean hasPassword() {
        return password != null;
    }

    @Override
    public String toString() {
        return "NewIdentity[uid=" + uid + ", emailVerified=" + emailVerified + "]";
    }
}
